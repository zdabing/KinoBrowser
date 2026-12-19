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
import android.webkit.CookieManager
import androidx.core.app.NotificationCompat
import com.zweb.browser.bridge.CoreBridge
import com.zweb.browser.browser.SilentTokenRelayManager
import com.zweb.browser.model.FileDownloadStatus
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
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
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import uniffi.zbrowser_core.DownloadTaskSnapshot
import uniffi.zbrowser_core.DownloadTaskState

@Serializable
internal data class PersistedTaskHeaderEntry(
    val taskId: String = "",
    val referer: String = "",
    val userAgent: String = "",
    val cookie: String = "",
    val cacheDir: String = "",
)

class MediaDownloadService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inFlightRelays = ConcurrentHashMap.newKeySet<String>()
    private val inFlightMuxes = ConcurrentHashMap.newKeySet<String>()
    private val mergeMutex = Mutex()
    private var monitorJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        appContextRef = applicationContext
        createChannel()
        GenericFileDownloadManager.onStateChanged = { syncCombinedActiveState() }
        GenericFileDownloadManager.init(applicationContext)
        TsToMp4Remuxer.cleanupStaleScratch(File(cacheDir, "dl_scratch"))
        ensureForegroundNotification("准备下载任务…", 0)
        startPolling()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        appContextRef = applicationContext
        ensureForegroundNotification("准备下载任务…", 0)
        if (monitorJob?.isActive != true) {
            startPolling()
        }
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

    private fun ensureForegroundNotification(text: String, progress: Int) {
        val notif = buildNotification(text, progress)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(NOTIFICATION_ID, notif)
            }
        }.onFailure { err ->
            Log.w("ZBrowserDownload", "startForeground skipped: ${err.message}")
        }
    }

    override fun onTimeout(startId: Int) {
        handleServiceTimeout(startId)
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        handleServiceTimeout(startId)
    }

    private fun handleServiceTimeout(startId: Int) {
        Log.w("ZBrowserDownload", "Foreground service timeout reached, pausing active downloads")
        _tasks.value
            .filter {
                it.state == DownloadTaskState.DOWNLOADING ||
                    it.state == DownloadTaskState.RELAYING ||
                    it.state == DownloadTaskState.REFRESHING_TOKEN ||
                    it.state == DownloadTaskState.MUXING
            }
            .forEach {
                if (it.state == DownloadTaskState.MUXING) {
                    runCatching { CoreBridge.markFailed(it.taskId, "系统后台封装超时，请重试封装") }
                } else {
                    runCatching { CoreBridge.engine.pauseTask(it.taskId) }
                }
            }
        GenericFileDownloadManager.cancelAllActive(applicationContext)
        refreshSnapshots()
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        stopSelf(startId)
    }

    private fun startPolling() {
        monitorJob?.cancel()
        monitorJob = serviceScope.launch {
            while (isActive) {
                refreshSnapshots()

                // 1. Trigger multi-tier 403 Auto-Relay (L1 active tab -> L2 manifest re-fetch -> L3 offscreen WebView)
                CoreBridge.engine.tasksNeedingRelay().forEach { relayTask ->
                    if (inFlightRelays.add(relayTask.taskId)) {
                        launch {
                            try {
                                val ctx = taskRelayContexts[relayTask.taskId]
                                val preferHls = relayTask.streamUrl.contains(".m3u8", ignoreCase = true)
                                val effectiveCookie = ctx?.cookie?.takeIf { it.isNotBlank() } ?: if (ctx?.isIncognito != true) {
                                    runCatching { CookieManager.getInstance().getCookie(relayTask.pageUrl).orEmpty() }.getOrDefault("")
                                } else {
                                    ""
                                }
                                val l1Url = activeTabRelayProvider?.invoke(
                                    relayTask.pageUrl,
                                    relayTask.streamUrl,
                                    preferHls,
                                )?.takeIf { it.isNotBlank() }
                                val l2Url = if (l1Url == null) {
                                    SilentTokenRelayManager.tryRefreshViaManifestFetch(
                                        streamUrl = relayTask.streamUrl,
                                        referer = ctx?.referer?.ifBlank { relayTask.pageUrl } ?: relayTask.pageUrl,
                                        userAgent = ctx?.userAgent.orEmpty(),
                                        cookie = effectiveCookie,
                                    )?.takeIf { it.isNotBlank() }
                                } else {
                                    null
                                }
                                val freshUrl = l1Url ?: l2Url ?: SilentTokenRelayManager.fetchFreshStreamUrl(
                                    context = applicationContext,
                                    pageUrl = relayTask.pageUrl,
                                    preferHls = preferHls,
                                    userAgent = ctx?.userAgent.orEmpty(),
                                    cookie = effectiveCookie,
                                    isIncognito = ctx?.isIncognito ?: false,
                                )
                                if (!freshUrl.isNullOrBlank()) {
                                    CoreBridge.engine.applyRelayUrl(relayTask.taskId, freshUrl)
                                } else {
                                    CoreBridge.engine.markRelayNeeded(relayTask.taskId, "自动续签未捕获到有效流")
                                }
                            } catch (err: Throwable) {
                                runCatching {
                                    CoreBridge.engine.markRelayNeeded(
                                        relayTask.taskId,
                                        err.message?.take(120) ?: "自动续签异常",
                                    )
                                }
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
                                    val finalOutputPath = if (audioPath != null && segs.isNotEmpty()) {
                                        updateMuxProgress(task.taskId, 30, "合成音视频")
                                        TsToMp4Remuxer.muxVideoAndAudioToMp4(segs.first(), audioPath, task.outputPath)
                                        updateMuxProgress(task.taskId, 100, "已完成")
                                        task.outputPath
                                    } else if (segs.isNotEmpty()) {
                                        TsToMp4Remuxer.remuxSegmentsToMp4(segs, task.outputPath, scratchDir) { pct, label ->
                                            updateMuxProgress(task.taskId, pct, label)
                                        }
                                    } else {
                                        task.outputPath
                                    }
                                    TsToMp4Remuxer.copySidecarSubtitle(task.subtitlePath, finalOutputPath)
                                    CoreBridge.engine.markCompleted(task.taskId, finalOutputPath)
                                    clearRelayContext(task.taskId)
                                    if (isPlaybackCachePinned(task.taskId)) {
                                        deferredCacheCleanupIds.add(task.taskId)
                                    } else {
                                        File(filesDir, "dl_cache/${task.taskId}").deleteRecursively()
                                    }
                                    refreshNow(applicationContext, forceDiskScan = true)
                                }
                            } catch (err: Throwable) {
                                Log.e("ZBrowserDownload", "Mux failed for task=${task.taskId}, out=${task.outputPath}", err)
                                CoreBridge.markFailed(task.taskId, "封装失败：${err.message ?: "未知错误"}")
                                refreshSnapshots()
                            } finally {
                                clearMuxProgress(task.taskId)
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
                val activeFile = GenericFileDownloadManager.tasks.value.firstOrNull {
                    it.status == FileDownloadStatus.DOWNLOADING
                }
                if (active != null) {
                    val muxInfo = _muxProgress.value[active.taskId]
                    val pct = if (active.state == DownloadTaskState.MUXING && muxInfo != null) {
                        muxInfo.first.coerceIn(0, 100)
                    } else if (active.totalSegments > 0) {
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
                        DownloadTaskState.MUXING -> "${muxInfo?.second ?: "封装 MP4"} $pct% · ${active.title}"
                        else -> "${active.title} · $pct% · $speedStr$etaStr"
                    }
                    val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    nm.notify(NOTIFICATION_ID, buildNotification(statusText, pct))
                } else if (activeFile != null) {
                    val pct = if (activeFile.totalBytes > 0L) {
                        ((activeFile.downloadedBytes * 100L) / activeFile.totalBytes).toInt().coerceIn(0, 100)
                    } else {
                        0
                    }
                    val speedKb = activeFile.speedBytesPerSec / 1024.0
                    val speedStr = if (speedKb >= 1024.0) String.format(java.util.Locale.US, "%.1f MB/s", speedKb / 1024.0)
                    else String.format(java.util.Locale.US, "%.0f KB/s", speedKb)
                    val pctPart = if (activeFile.totalBytes > 0L) "$pct% · " else ""
                    val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    nm.notify(NOTIFICATION_ID, buildNotification("${activeFile.fileName} · $pctPart$speedStr", pct))
                } else if (snapshots.none {
                        it.state == DownloadTaskState.QUEUED ||
                            it.state == DownloadTaskState.REFRESHING_TOKEN
                    } && !GenericFileDownloadManager.hasActiveDownloads.value
                ) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
                delay(700L)
            }
        }
    }

    private fun refreshSnapshots() {
        refreshNow(applicationContext)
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
            .setContentTitle("KinoBrowser 下载引擎")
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
        const val ACTION_GENERIC_KEEP_ALIVE = "com.zweb.browser.ACTION_GENERIC_KEEP_ALIVE"
        const val EXTRA_TASK_ID = "task_id"

        @Volatile
        private var appContextRef: Context? = null
        @Volatile
        private var cachedExtras: List<DownloadTaskSnapshot>? = null
        private val ioCompanionScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        data class RelayTaskContext(
            val referer: String,
            val userAgent: String,
            val cookie: String,
            val isIncognito: Boolean,
        )

        data class ResolvedDownloadContext(
            val referer: String,
            val userAgent: String,
            val cookie: String,
            val cacheDir: File,
        )

        private val taskContextJson = Json { ignoreUnknownKeys = true }
        private val taskRelayContexts = ConcurrentHashMap<String, RelayTaskContext>()
        private val pinnedPlaybackCounts = ConcurrentHashMap<String, AtomicInteger>()
        private val deferredCacheCleanupIds = ConcurrentHashMap.newKeySet<String>()

        @Volatile
        var activeTabRelayProvider: (suspend (pageUrl: String, currentStreamUrl: String, preferHls: Boolean) -> String?)? = null

        fun acquirePlaybackCachePin(taskId: String) {
            if (taskId.isBlank()) return
            pinnedPlaybackCounts.computeIfAbsent(taskId) { AtomicInteger(0) }.incrementAndGet()
        }

        fun releasePlaybackCachePin(context: Context, taskId: String) {
            if (taskId.isBlank()) return
            val counter = pinnedPlaybackCounts[taskId] ?: return
            if (counter.decrementAndGet() <= 0) {
                pinnedPlaybackCounts.remove(taskId, counter)
                if (deferredCacheCleanupIds.remove(taskId)) {
                    val appCtx = context.applicationContext
                    ioCompanionScope.launch {
                        runCatching { File(appCtx.filesDir, "dl_cache/$taskId").deleteRecursively() }
                    }
                }
            }
        }

        fun isPlaybackCachePinned(taskId: String): Boolean {
            if (taskId.isBlank()) return false
            return (pinnedPlaybackCounts[taskId]?.get() ?: 0) > 0
        }

        fun cleanupOrphanedDownloadCaches(context: Context) {
            runCatching {
                val root = File(context.filesDir, "dl_cache")
                if (!root.isDirectory) return@runCatching
                val listed = runCatching { CoreBridge.engine.listTasks() }.getOrNull() ?: return@runCatching
                val tasksById = listed.associateBy { it.taskId }
                root.listFiles()?.forEach { child ->
                    if (!child.isDirectory) return@forEach
                    val taskId = child.name
                    if (isPlaybackCachePinned(taskId)) return@forEach
                    val task = tasksById[taskId]
                    if (task == null || task.state == DownloadTaskState.COMPLETED) {
                        runCatching { child.deleteRecursively() }
                    }
                }
            }
        }

        fun resolveDownloadContext(context: Context, task: DownloadTaskSnapshot): ResolvedDownloadContext {
            val memCtx = taskRelayContexts[task.taskId]
            val persisted = runCatching {
                val dbFile = File(context.filesDir, "downloads_db/tasks.json")
                if (!dbFile.isFile) return@runCatching null
                val entries = taskContextJson.decodeFromString<List<PersistedTaskHeaderEntry>>(
                    dbFile.readText(Charsets.UTF_8),
                )
                entries.firstOrNull { it.taskId == task.taskId }
            }.getOrNull()

            val referer = memCtx?.referer?.takeIf { it.isNotBlank() }
                ?: persisted?.referer?.takeIf { it.isNotBlank() }
                ?: task.pageUrl
            val userAgent = memCtx?.userAgent?.takeIf { it.isNotBlank() }
                ?: persisted?.userAgent.orEmpty()
            val isIncognito = memCtx?.isIncognito ?: false
            val cookie = memCtx?.cookie?.takeIf { it.isNotBlank() }
                ?: persisted?.cookie?.takeIf { it.isNotBlank() }
                ?: if (!isIncognito && task.pageUrl.isNotBlank()) {
                    runCatching { CookieManager.getInstance().getCookie(task.pageUrl).orEmpty() }.getOrDefault("")
                } else {
                    ""
                }
            val cacheDir = persisted?.cacheDir?.takeIf { it.isNotBlank() }?.let { File(it) }
                ?: File(context.filesDir, "dl_cache/${task.taskId}")
            return ResolvedDownloadContext(
                referer = referer,
                userAgent = userAgent,
                cookie = cookie,
                cacheDir = cacheDir,
            )
        }

        fun registerRelayContext(
            taskId: String,
            referer: String,
            userAgent: String,
            cookie: String,
            isIncognito: Boolean,
        ) {
            if (taskId.isBlank()) return
            taskRelayContexts[taskId] = RelayTaskContext(
                referer = referer,
                userAgent = userAgent,
                cookie = cookie,
                isIncognito = isIncognito,
            )
        }

        fun clearRelayContext(taskId: String) {
            taskRelayContexts.remove(taskId)
        }

        private val _tasks = MutableStateFlow<List<DownloadTaskSnapshot>>(emptyList())
        val tasks: StateFlow<List<DownloadTaskSnapshot>> = _tasks.asStateFlow()

        private val _hasActiveDownloads = MutableStateFlow(false)
        val hasActiveDownloads: StateFlow<Boolean> = _hasActiveDownloads.asStateFlow()

        private val _muxProgress = MutableStateFlow<Map<String, Pair<Int, String>>>(emptyMap())
        val muxProgress: StateFlow<Map<String, Pair<Int, String>>> = _muxProgress.asStateFlow()

        private fun updateMuxProgress(taskId: String, pct: Int, label: String) {
            _muxProgress.value = _muxProgress.value + (taskId to (pct.coerceIn(0, 100) to label))
        }

        private fun clearMuxProgress(taskId: String) {
            _muxProgress.value = _muxProgress.value - taskId
        }

        private fun scanLocalDownloadedFiles(
            context: Context,
            knownPaths: Set<String>,
        ): List<DownloadTaskSnapshot> {
            val baseDir = File(context.getExternalFilesDir(null) ?: context.filesDir, "downloads")
            if (!baseDir.exists() || !baseDir.isDirectory) return emptyList()
            val mediaExts = setOf("mp4", "mkv", "ts", "webm", "mov")
            val results = mutableListOf<DownloadTaskSnapshot>()
            baseDir.walkTopDown().maxDepth(3).forEach { file ->
                if (!file.isFile || file.length() <= 1024L) return@forEach
                val ext = file.extension.lowercase(java.util.Locale.US)
                if (ext !in mediaExts) return@forEach
                val absPath = file.absolutePath
                if (absPath in knownPaths) return@forEach
                val group = file.parentFile?.name?.takeIf { it.isNotBlank() && it != "downloads" } ?: "默认"
                results += DownloadTaskSnapshot(
                    taskId = "local:$absPath",
                    title = file.nameWithoutExtension,
                    pageUrl = "",
                    streamUrl = "",
                    audioUrl = null,
                    subtitleUrl = null,
                    audioPath = null,
                    subtitlePath = null,
                    playlistGroup = group,
                    state = DownloadTaskState.COMPLETED,
                    completedSegments = 1,
                    totalSegments = 1,
                    failedSegments = 0,
                    downloadedBytes = file.length(),
                    totalBytesEstimate = file.length(),
                    speedBytesPerSec = 0L,
                    etaSeconds = 0L,
                    containerType = ext,
                    createdAtMs = file.lastModified(),
                    relayAttempts = 0,
                    maxRelayAttempts = 0,
                    outputPath = absPath,
                    errorMessage = null,
                )
            }
            return results
        }

        fun refreshNow(context: Context? = null, forceDiskScan: Boolean = false) {
            if (context != null) appContextRef = context.applicationContext
            runCatching {
                val dbTasks = CoreBridge.engine.listTasks()
                val activeOrRetryableIds = dbTasks
                    .asSequence()
                    .filter { it.state != DownloadTaskState.COMPLETED }
                    .mapTo(HashSet()) { it.taskId }
                val relayIterator = taskRelayContexts.keys.iterator()
                while (relayIterator.hasNext()) {
                    if (relayIterator.next() !in activeOrRetryableIds) {
                        relayIterator.remove()
                    }
                }
                val ctx = appContextRef
                val knownPaths = dbTasks.mapNotNull { it.outputPath.takeIf(String::isNotBlank) }.toSet()
                val extras = if (ctx != null && (forceDiskScan || cachedExtras == null)) {
                    scanLocalDownloadedFiles(ctx, knownPaths).also { cachedExtras = it }
                } else {
                    cachedExtras.orEmpty().filter { it.outputPath !in knownPaths }
                }
                val combined = (dbTasks + extras).sortedByDescending { it.createdAtMs }
                _tasks.value = combined
                syncCombinedActiveState()
            }
        }

        private fun syncCombinedActiveState() {
            val videoActive = _tasks.value.any {
                it.state == DownloadTaskState.DOWNLOADING || it.state == DownloadTaskState.MUXING
            }
            _hasActiveDownloads.value = videoActive || GenericFileDownloadManager.hasActiveDownloads.value
        }

        fun ensureServiceRunningForGenericDownloads(context: Context) {
            appContextRef = context.applicationContext
            val intent = Intent(context, MediaDownloadService::class.java).apply {
                action = ACTION_GENERIC_KEEP_ALIVE
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }
        }

        fun deleteTask(context: Context, task: DownloadTaskSnapshot) {
            appContextRef = context.applicationContext
            if (task.taskId.startsWith("local:")) {
                deleteMediaAndSidecars(task.outputPath)
            } else {
                runCatching { CoreBridge.engine.cancelTask(task.taskId) }
                clearRelayContext(task.taskId)
                deleteMediaAndSidecars(task.outputPath)
                if (isPlaybackCachePinned(task.taskId)) {
                    deferredCacheCleanupIds.add(task.taskId)
                } else {
                    runCatching { File(context.filesDir, "dl_cache/${task.taskId}").deleteRecursively() }
                }
            }
            refreshNow(context, forceDiskScan = true)
        }

        private fun deleteMediaAndSidecars(outputPath: String) {
            if (outputPath.isBlank()) return
            runCatching {
                val mainFile = File(outputPath)
                if (mainFile.exists()) mainFile.delete()
                val parent = mainFile.parentFile ?: return@runCatching
                val baseName = mainFile.nameWithoutExtension
                if (baseName.isBlank()) return@runCatching
                val subExts = setOf("vtt", "srt", "ass", "ssa")
                parent.listFiles()?.forEach { candidate ->
                    if (!candidate.isFile) return@forEach
                    val ext = candidate.extension.lowercase(java.util.Locale.US)
                    if (ext !in subExts) return@forEach
                    val nameNoExt = candidate.nameWithoutExtension
                    if (nameNoExt == baseName || nameNoExt.startsWith("$baseName.")) {
                        candidate.delete()
                    }
                }
            }
        }

        fun resumePendingMuxesIfNeeded(context: Context) {
            appContextRef = context.applicationContext
            refreshNow(context, forceDiskScan = true)
            cleanupOrphanedDownloadCaches(context)
            val pending = runCatching { CoreBridge.engine.listTasks() }.getOrDefault(emptyList())
                .any { it.state == DownloadTaskState.MUXING }
            if (pending) {
                val intent = Intent(context, MediaDownloadService::class.java)
                runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        context.startForegroundService(intent)
                    } else {
                        context.startService(intent)
                    }
                }.onFailure { err ->
                    Log.w("ZBrowserDownload", "Could not start download service for pending muxes: ${err.message}")
                }
            }
        }

        fun startTask(context: Context, taskId: String) {
            appContextRef = context.applicationContext
            val intent = Intent(context, MediaDownloadService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_TASK_ID, taskId)
            }
            val launched = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
                true
            }.getOrDefault(false)
            if (!launched) {
                ioCompanionScope.launch {
                    runCatching { CoreBridge.engine.startOrResumeTask(taskId) }
                    refreshNow(context)
                }
            }
        }

        fun pauseTask(context: Context, taskId: String) {
            appContextRef = context.applicationContext
            ioCompanionScope.launch {
                runCatching { CoreBridge.engine.pauseTask(taskId) }
                refreshNow(context)
            }
        }
    }
}
