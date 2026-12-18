package com.zweb.browser.service

import android.content.Context
import android.webkit.CookieManager
import com.zweb.browser.model.FileDownloadStatus
import com.zweb.browser.model.GenericDownloadPrompt
import com.zweb.browser.model.GenericFileDownloadTask
import com.zweb.browser.network.CronetHttpClient
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Built-in Cronet-backed downloader for web APK & generic files, replacing Android's
 * system DownloadManager so downloads run over HTTP/2/QUIC with browser cookies/UA
 * and appear directly inside KinoBrowser's Downloads screen.
 */
object GenericFileDownloadManager {
    private const val STORE_FILE_NAME = "file_downloads.json"
    private const val MAX_PERSISTED_TASKS = 200

    private val json = Json { ignoreUnknownKeys = true }
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val initialized = AtomicBoolean(false)
    private val stateLock = Any()
    private val persistLock = Any()

    private data class RetryHeaders(
        val userAgent: String,
        val cookie: String,
    )

    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val cancelFlags = ConcurrentHashMap<String, AtomicBoolean>()
    private val sessionHeaders = ConcurrentHashMap<String, RetryHeaders>()

    @Volatile
    private var appContextRef: Context? = null

    @Volatile
    var onStateChanged: (() -> Unit)? = null

    private val _tasks = MutableStateFlow<List<GenericFileDownloadTask>>(emptyList())
    val tasks: StateFlow<List<GenericFileDownloadTask>> = _tasks.asStateFlow()

    private val _hasActiveDownloads = MutableStateFlow(false)
    val hasActiveDownloads: StateFlow<Boolean> = _hasActiveDownloads.asStateFlow()

    fun init(context: Context) {
        val appCtx = context.applicationContext
        appContextRef = appCtx
        if (!initialized.compareAndSet(false, true)) return

        runCatching {
            val dir = filesDownloadDir(appCtx)
            dir.listFiles()?.forEach { f ->
                if (f.isFile && f.name.endsWith(".tmp", ignoreCase = true)) {
                    f.delete()
                }
            }
            val storeFile = File(appCtx.filesDir, STORE_FILE_NAME)
            val loaded = if (storeFile.isFile) {
                runCatching {
                    json.decodeFromString<List<GenericFileDownloadTask>>(storeFile.readText())
                }.getOrDefault(emptyList())
            } else {
                emptyList()
            }
            val normalized = loaded.mapNotNull { task ->
                when (task.status) {
                    FileDownloadStatus.DOWNLOADING -> task.copy(
                        status = FileDownloadStatus.FAILED,
                        speedBytesPerSec = 0L,
                        errorMessage = "下载已中断，点击重试",
                    )
                    FileDownloadStatus.COMPLETED -> {
                        val file = task.localPath.takeIf { it.isNotBlank() }?.let(::File)
                        if (file != null && file.isFile && file.length() > 0L) {
                            task.copy(speedBytesPerSec = 0L)
                        } else {
                            null
                        }
                    }
                    else -> task.copy(speedBytesPerSec = 0L)
                }
            }.sortedByDescending { it.createdAtMs }.take(MAX_PERSISTED_TASKS)

            synchronized(stateLock) {
                _tasks.value = normalized
                updateHasActiveLocked()
            }
            persistSnapshot(appCtx, normalized)
            onStateChanged?.invoke()
        }
    }

    fun enqueue(
        context: Context,
        prompt: GenericDownloadPrompt,
    ): Result<GenericFileDownloadTask> = runCatching {
        val appCtx = context.applicationContext
        init(appCtx)

        val cleanUrl = prompt.url.trim()
        if (!cleanUrl.startsWith("http://", ignoreCase = true) &&
            !cleanUrl.startsWith("https://", ignoreCase = true)
        ) {
            error("不支持的下载协议")
        }

        val dir = filesDownloadDir(appCtx)
        val desiredName = sanitizeFileName(prompt.suggestedFileName.ifBlank { "download_${System.currentTimeMillis()}" })
        val existingNames = dir.list()?.toSet().orEmpty()
        val uniqueName = resolveUniqueFileName(existingNames, desiredName)
        val targetFile = File(dir, uniqueName)
        val isApk = prompt.isApk || isApkFileName(uniqueName, prompt.mimeType)

        val task = GenericFileDownloadTask(
            id = "file_${UUID.randomUUID()}",
            fileName = uniqueName,
            url = cleanUrl,
            pageUrl = prompt.pageUrl.trim(),
            mimeType = prompt.mimeType.trim(),
            isApk = isApk,
            localPath = targetFile.absolutePath,
            totalBytes = prompt.contentLength.coerceAtLeast(0L),
            status = FileDownloadStatus.DOWNLOADING,
            createdAtMs = System.currentTimeMillis(),
        )
        sessionHeaders[task.id] = RetryHeaders(
            userAgent = prompt.userAgent.trim(),
            cookie = prompt.cookie.trim(),
        )

        synchronized(stateLock) {
            _tasks.value = (listOf(task) + _tasks.value).take(MAX_PERSISTED_TASKS)
            updateHasActiveLocked()
        }
        persistCurrent(appCtx)
        onStateChanged?.invoke()
        MediaDownloadService.ensureServiceRunningForGenericDownloads(appCtx)
        startDownloadJob(appCtx, task)
        task
    }

    fun cancel(context: Context, taskId: String) {
        val appCtx = context.applicationContext
        appContextRef = appCtx
        cancelFlags[taskId]?.set(true)
        activeJobs.remove(taskId)?.cancel()
        updateTask(appCtx, taskId, persistNow = true) { cur ->
            if (cur.status == FileDownloadStatus.DOWNLOADING) {
                cur.copy(
                    status = FileDownloadStatus.CANCELED,
                    speedBytesPerSec = 0L,
                    errorMessage = "已取消下载",
                )
            } else {
                cur
            }
        }
    }

    fun cancelAllActive(context: Context) {
        val activeIds = synchronized(stateLock) {
            _tasks.value.filter { it.status == FileDownloadStatus.DOWNLOADING }.map { it.id }
        }
        activeIds.forEach { id ->
            cancelFlags[id]?.set(true)
            activeJobs.remove(id)?.cancel()
            updateTask(context, id, persistNow = false) { cur ->
                if (cur.status == FileDownloadStatus.DOWNLOADING) {
                    cur.copy(
                        status = FileDownloadStatus.FAILED,
                        speedBytesPerSec = 0L,
                        errorMessage = "后台下载超时，点击重试",
                    )
                } else {
                    cur
                }
            }
        }
        persistCurrent(context)
    }

    fun retry(context: Context, taskId: String) {
        val appCtx = context.applicationContext
        init(appCtx)
        val existing = synchronized(stateLock) {
            _tasks.value.firstOrNull { it.id == taskId }
        } ?: return
        if (existing.status == FileDownloadStatus.DOWNLOADING || existing.status == FileDownloadStatus.COMPLETED) {
            return
        }
        val resetTask = existing.copy(
            status = FileDownloadStatus.DOWNLOADING,
            downloadedBytes = 0L,
            speedBytesPerSec = 0L,
            errorMessage = null,
        )
        updateTask(appCtx, taskId, persistNow = true) { resetTask }
        MediaDownloadService.ensureServiceRunningForGenericDownloads(appCtx)
        startDownloadJob(appCtx, resetTask)
    }

    fun delete(context: Context, taskId: String) {
        val appCtx = context.applicationContext
        appContextRef = appCtx
        cancelFlags[taskId]?.set(true)
        activeJobs.remove(taskId)?.cancel()
        cancelFlags.remove(taskId)
        sessionHeaders.remove(taskId)

        var removedPath = ""
        synchronized(stateLock) {
            val target = _tasks.value.firstOrNull { it.id == taskId }
            removedPath = target?.localPath.orEmpty()
            _tasks.value = _tasks.value.filterNot { it.id == taskId }
            updateHasActiveLocked()
        }
        if (removedPath.isNotBlank()) {
            runCatching { File(removedPath).delete() }
            runCatching { File("$removedPath.tmp").delete() }
        }
        persistCurrent(appCtx)
        onStateChanged?.invoke()
    }

    private fun startDownloadJob(context: Context, initialTask: GenericFileDownloadTask) {
        val cancelFlag = AtomicBoolean(false)
        cancelFlags[initialTask.id] = cancelFlag
        activeJobs.remove(initialTask.id)?.cancel()

        val job = ioScope.launch {
            CronetHttpClient.init(context)
            val targetFile = File(initialTask.localPath)
            targetFile.parentFile?.mkdirs()
            val tmpFile = File("${targetFile.absolutePath}.tmp")
            tmpFile.delete()

            val cachedHeaders = sessionHeaders[initialTask.id]
            val ua = cachedHeaders?.userAgent.orEmpty()
            val cookie = cachedHeaders?.cookie?.takeIf { it.isNotBlank() }
                ?: runCatching { CookieManager.getInstance().getCookie(initialTask.url).orEmpty() }.getOrDefault("")
            val extraHeaders = buildMap {
                if (initialTask.pageUrl.startsWith("http", ignoreCase = true)) {
                    put("Referer", initialTask.pageUrl)
                }
                if (cookie.isNotBlank()) {
                    put("Cookie", cookie)
                }
            }

            var lastSampleMs = System.currentTimeMillis()
            var lastSampleBytes = 0L
            var smoothedSpeed = 0L

            try {
                CronetHttpClient.downloadFileWithRedirects(
                    startUrl = initialTask.url,
                    destFile = tmpFile,
                    userAgent = ua,
                    headers = extraHeaders,
                    idleTimeoutMs = 30_000,
                    shouldCancel = { cancelFlag.get() },
                    onProgress = { downloaded, total ->
                        val now = System.currentTimeMillis()
                        val elapsed = now - lastSampleMs
                        if (elapsed >= 180L || (total > 0L && downloaded >= total)) {
                            val dt = elapsed.coerceAtLeast(1L)
                            val delta = (downloaded - lastSampleBytes).coerceAtLeast(0L)
                            smoothedSpeed = (delta * 1000L) / dt
                            lastSampleMs = now
                            lastSampleBytes = downloaded
                            updateTask(context, initialTask.id, persistNow = false) { cur ->
                                if (cur.status != FileDownloadStatus.DOWNLOADING) {
                                    cur
                                } else {
                                    cur.copy(
                                        downloadedBytes = downloaded,
                                        totalBytes = if (total > 0L) total else cur.totalBytes,
                                        speedBytesPerSec = smoothedSpeed,
                                    )
                                }
                            }
                        }
                    },
                )

                if (cancelFlag.get()) {
                    throw CancellationException("下载已取消")
                }
                if (!tmpFile.isFile || tmpFile.length() <= 0L) {
                    error("下载文件为空")
                }
                if (targetFile.exists()) targetFile.delete()
                if (!tmpFile.renameTo(targetFile)) {
                    tmpFile.copyTo(targetFile, overwrite = true)
                    tmpFile.delete()
                }

                val finalSize = targetFile.length()
                val publicExportPath = MediaExportHelper.exportFileToPublicDownloads(
                    context = context,
                    sourceFile = targetFile,
                    displayName = initialTask.fileName,
                    mimeType = initialTask.mimeType,
                ).getOrDefault("")

                updateTask(context, initialTask.id, persistNow = true) { cur ->
                    cur.copy(
                        localPath = targetFile.absolutePath,
                        publicPath = publicExportPath,
                        downloadedBytes = finalSize,
                        totalBytes = finalSize,
                        speedBytesPerSec = 0L,
                        status = FileDownloadStatus.COMPLETED,
                        errorMessage = null,
                    )
                }
            } catch (_: CancellationException) {
                tmpFile.delete()
                updateTask(context, initialTask.id, persistNow = true) { cur ->
                    if (cur.status == FileDownloadStatus.DOWNLOADING) {
                        cur.copy(
                            status = FileDownloadStatus.CANCELED,
                            speedBytesPerSec = 0L,
                            errorMessage = "已取消下载",
                        )
                    } else {
                        cur
                    }
                }
            } catch (t: Throwable) {
                tmpFile.delete()
                updateTask(context, initialTask.id, persistNow = true) { cur ->
                    cur.copy(
                        status = FileDownloadStatus.FAILED,
                        speedBytesPerSec = 0L,
                        errorMessage = t.message?.take(140) ?: "下载失败",
                    )
                }
            } finally {
                activeJobs.remove(initialTask.id)
                cancelFlags.remove(initialTask.id)
            }
        }
        activeJobs[initialTask.id] = job
    }

    private inline fun updateTask(
        context: Context,
        taskId: String,
        persistNow: Boolean,
        crossinline transform: (GenericFileDownloadTask) -> GenericFileDownloadTask,
    ) {
        var changed = false
        val snapshot = synchronized(stateLock) {
            val next = _tasks.value.map { item ->
                if (item.id == taskId) {
                    val updated = transform(item)
                    if (updated != item) changed = true
                    updated
                } else {
                    item
                }
            }
            if (changed) {
                _tasks.value = next
                updateHasActiveLocked()
            }
            next
        }
        if (changed) {
            if (persistNow) {
                persistSnapshot(context, snapshot)
            }
            onStateChanged?.invoke()
        }
    }

    private fun updateHasActiveLocked() {
        _hasActiveDownloads.value = _tasks.value.any { it.status == FileDownloadStatus.DOWNLOADING }
    }

    private fun persistCurrent(context: Context) {
        val snapshot = synchronized(stateLock) { _tasks.value }
        persistSnapshot(context, snapshot)
    }

    private fun persistSnapshot(context: Context, snapshot: List<GenericFileDownloadTask>) {
        synchronized(persistLock) {
            runCatching {
                val storeFile = File(context.filesDir, STORE_FILE_NAME)
                val tmpFile = File(context.filesDir, "$STORE_FILE_NAME.tmp")
                tmpFile.writeText(json.encodeToString(snapshot))
                if (!tmpFile.renameTo(storeFile)) {
                    tmpFile.copyTo(storeFile, overwrite = true)
                    tmpFile.delete()
                }
            }
        }
    }

    fun registerLocalCompletedFile(
        context: Context,
        file: File,
        sourceUrl: String,
        mimeType: String,
        exportedPath: String = "",
    ): GenericFileDownloadTask {
        val appCtx = context.applicationContext
        init(appCtx)
        val sizeBytes = file.length().coerceAtLeast(0L)
        val task = GenericFileDownloadTask(
            id = UUID.randomUUID().toString(),
            url = sourceUrl,
            fileName = file.name,
            mimeType = mimeType,
            totalBytes = sizeBytes,
            downloadedBytes = sizeBytes,
            speedBytesPerSec = 0L,
            status = FileDownloadStatus.COMPLETED,
            localPath = file.absolutePath,
            publicPath = exportedPath,
            isApk = false,
            createdAtMs = System.currentTimeMillis(),
        )
        val snapshot = synchronized(stateLock) {
            val next = (listOf(task) + _tasks.value).take(MAX_PERSISTED_TASKS)
            _tasks.value = next
            updateHasActiveLocked()
            next
        }
        persistSnapshot(appCtx, snapshot)
        onStateChanged?.invoke()
        return task
    }

    fun filesDownloadDir(context: Context): File =
        File(context.getExternalFilesDir(null) ?: context.filesDir, "downloads/files").apply { mkdirs() }

    internal fun sanitizeFileName(raw: String): String {
        val cleaned = raw.trim().replace(Regex("""[\\/:*?"<>|\r\n]+"""), "_").trim('.')
        return cleaned.take(120).ifBlank { "kino_${System.currentTimeMillis()}" }
    }

    internal fun resolveUniqueFileName(existingNames: Set<String>, desiredName: String): String {
        if (desiredName !in existingNames) return desiredName
        val dotIdx = desiredName.lastIndexOf('.')
        val hasExt = dotIdx > 0 && dotIdx < desiredName.lastIndex
        val stem = if (hasExt) desiredName.substring(0, dotIdx) else desiredName
        val ext = if (hasExt) desiredName.substring(dotIdx + 1) else ""
        var idx = 1
        while (idx < 999) {
            val candidate = if (ext.isNotEmpty()) "$stem ($idx).$ext" else "$stem ($idx)"
            if (candidate !in existingNames) return candidate
            idx++
        }
        return "${System.currentTimeMillis()}_$desiredName"
    }

    internal fun isApkFileName(fileName: String, mimeType: String): Boolean {
        val cleanMime = mimeType.substringBefore(';').trim().lowercase()
        return fileName.trim().lowercase().endsWith(".apk") ||
            cleanMime == "application/vnd.android.package-archive"
    }
}
