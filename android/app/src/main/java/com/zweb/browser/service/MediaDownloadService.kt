package com.zweb.browser.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import com.zweb.browser.bridge.CoreBridge
import com.zweb.browser.browser.SilentTokenRelayManager
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import uniffi.zbrowser_core.DownloadTaskSnapshot
import uniffi.zbrowser_core.DownloadTaskState

class MediaDownloadService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inFlightRelays = ConcurrentHashMap.newKeySet<String>()
    private val inFlightMuxes = ConcurrentHashMap.newKeySet<String>()
    private val mergeMutex = Mutex()
    private var monitorJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        TsToMp4Remuxer.cleanupStaleScratch(File(cacheDir, "dl_scratch"))
        val initialNotif = buildNotification("准备下载任务…", 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, initialNotif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, initialNotif)
        }
        startPolling()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        val taskId = intent?.getStringExtra(EXTRA_TASK_ID).orEmpty()
        when (action) {
            ACTION_START -> if (taskId.isNotBlank()) {
                serviceScope.launch {
                    runCatching { CoreBridge.engine.startOrResumeTask(taskId) }
                    refreshSnapshots()
                }
            }
            ACTION_PAUSE -> if (taskId.isNotBlank()) {
                serviceScope.launch {
                    runCatching { CoreBridge.engine.pauseTask(taskId) }
                    refreshSnapshots()
                }
            }
        }
        return START_STICKY
    }

    private fun startPolling() {
        monitorJob?.cancel()
        monitorJob = serviceScope.launch {
            while (isActive) {
                refreshSnapshots()

                // 1. Trigger headless WebView 403 Auto-Relay for tasks waiting on token renewal
                CoreBridge.engine.tasksNeedingRelay().forEach { relayTask ->
                    if (inFlightRelays.add(relayTask.taskId)) {
                        launch {
                            try {
                                val freshUrl = SilentTokenRelayManager.fetchFreshStreamUrl(
                                    context = applicationContext,
                                    pageUrl = relayTask.pageUrl,
                                    preferHls = relayTask.streamUrl.contains(".m3u8", ignoreCase = true),
                                )
                                if (!freshUrl.isNullOrBlank()) {
                                    CoreBridge.engine.applyRelayUrl(relayTask.taskId, freshUrl)
                                } else {
                                    // Retry via applyRelayUrl cooldown path or surface failure
                                    CoreBridge.engine.markRelayNeeded(relayTask.taskId, "自动续签未捕获到有效流")
                                }
                            } catch (_: Throwable) {
                                // Handled via Rust relay retry limit
                            } finally {
                                inFlightRelays.remove(relayTask.taskId)
                            }
                        }
                    }
                }

                // 2. Package completed HLS segments or DASH tracks into final MP4/TS + sidecar subtitle
                val snapshots = _tasks.value
                snapshots.filter { it.state == DownloadTaskState.MUXING }.forEach { task ->
                    if (inFlightMuxes.add(task.taskId)) {
                        launch {
                            try {
                                mergeMutex.withLock {
                                    val scratchDir = File(cacheDir, "dl_scratch")
                                    val segs = CoreBridge.engine.completedSegmentPaths(task.taskId)
                                    val audioPath = task.audioPath
                                    if (audioPath != null && segs.isNotEmpty()) {
                                        TsToMp4Remuxer.muxVideoAndAudioToMp4(segs.first(), audioPath, task.outputPath)
                                    } else if (segs.isNotEmpty()) {
                                        TsToMp4Remuxer.remuxSegmentsToMp4(segs, task.outputPath, scratchDir)
                                    }
                                    TsToMp4Remuxer.copySidecarSubtitle(task.subtitlePath, task.outputPath)
                                    CoreBridge.engine.markCompleted(task.taskId, task.outputPath)
                                    File(filesDir, "dl_cache/${task.taskId}").deleteRecursively()
                                    refreshSnapshots()
                                }
                            } catch (err: Throwable) {
                                Log.e("ZBrowserDownload", "Mux failed for task=${task.taskId}, out=${task.outputPath}", err)
                                CoreBridge.markFailed(task.taskId, "封装失败：${err.message ?: "未知错误"}")
                                refreshSnapshots()
                            } finally {
                                inFlightMuxes.remove(task.taskId)
                            }
                        }
                    }
                }

                // 3. Update foreground notification
                val active = snapshots.firstOrNull {
                    it.state == DownloadTaskState.DOWNLOADING ||
                        it.state == DownloadTaskState.RELAYING ||
                        it.state == DownloadTaskState.MUXING
                }
                if (active != null) {
                    val pct = if (active.totalSegments > 0) {
                        ((active.completedSegments * 100) / active.totalSegments).coerceIn(0, 100)
                    } else 0
                    val speedKb = active.speedBytesPerSec / 1024.0
                    val speedStr = if (speedKb >= 1024.0) String.format(java.util.Locale.US, "%.1f MB/s", speedKb / 1024.0)
                    else String.format(java.util.Locale.US, "%.0f KB/s", speedKb)
                    val etaStr = if (active.etaSeconds > 0) {
                        val m = active.etaSeconds / 60
                        val s = active.etaSeconds % 60
                        String.format(java.util.Locale.US, " · 剩余 %02d:%02d", m, s)
                    } else ""
                    val statusText = when (active.state) {
                        DownloadTaskState.RELAYING -> "正在后台续签 Token (${active.relayAttempts}/${active.maxRelayAttempts})…"
                        DownloadTaskState.MUXING -> "正在封装 MP4：${active.title}"
                        else -> "${active.title} · $pct% · $speedStr$etaStr"
                    }
                    val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    nm.notify(NOTIFICATION_ID, buildNotification(statusText, pct))
                } else if (snapshots.none {
                        it.state == DownloadTaskState.QUEUED ||
                            it.state == DownloadTaskState.REFRESHING_TOKEN
                    }
                ) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
                delay(700L)
            }
        }
    }

    private fun refreshSnapshots() {
        _tasks.value = CoreBridge.engine.listTasks().sortedByDescending { it.createdAtMs }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "视频下载任务",
                NotificationManager.IMPORTANCE_LOW,
            )
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(text: String, progress: Int): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("ZBrowser 下载引擎")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setOngoing(true)
            .setProgress(100, progress, progress == 0)
            .build()

    override fun onDestroy() {
        monitorJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "zbrowser_downloads"
        private const val NOTIFICATION_ID = 2001
        const val ACTION_START = "com.zweb.browser.ACTION_START_DOWNLOAD"
        const val ACTION_PAUSE = "com.zweb.browser.ACTION_PAUSE_DOWNLOAD"
        const val EXTRA_TASK_ID = "task_id"

        private val _tasks = MutableStateFlow<List<DownloadTaskSnapshot>>(emptyList())
        val tasks: StateFlow<List<DownloadTaskSnapshot>> = _tasks.asStateFlow()

        fun refreshNow() {
            runCatching {
                _tasks.value = CoreBridge.engine.listTasks().sortedByDescending { it.createdAtMs }
            }
        }

        fun startTask(context: Context, taskId: String) {
            val intent = Intent(context, MediaDownloadService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_TASK_ID, taskId)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun pauseTask(context: Context, taskId: String) {
            val intent = Intent(context, MediaDownloadService::class.java).apply {
                action = ACTION_PAUSE
                putExtra(EXTRA_TASK_ID, taskId)
            }
            context.startService(intent)
        }
    }
}
