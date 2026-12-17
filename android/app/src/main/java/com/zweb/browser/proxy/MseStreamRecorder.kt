package com.zweb.browser.proxy

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.util.Log
import com.zweb.browser.service.MediaDownloadService
import com.zweb.browser.service.TsToMp4Remuxer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.UUID

data class MseRecordingState(
    val active: Boolean = false,
    val sessionId: String = "",
    val title: String = "",
    val playlistGroup: String = "默认",
    val fastMode: Boolean = true,
    val videoBytes: Long = 0L,
    val audioBytes: Long = 0L,
    val chunkCount: Int = 0,
    val bufferedSec: Double = 0.0,
    val durationSec: Double = 0.0,
    val exporting: Boolean = false,
    val statusMessage: String = "",
    val hasDiscontinuity: Boolean = false,
    val abrSwitchCount: Int = 0,
    val containerHint: String = "mp4",
) {
    val totalBytes: Long get() = videoBytes + audioBytes
    val progressFraction: Float
        get() = if (durationSec > 1.0) (bufferedSec / durationSec).toFloat().coerceIn(0f, 1f) else 0f
}

/**
 * 3-layer MSE stream recorder:
 * - Tracks chunks per `(track, bufferId)` and splits init-segment generations cleanly on ABR switches.
 * - Parses ISO-BMFF `moof/traf/tfdt` decode timestamps to deduplicate, detect gaps, and order segments.
 * - Exports MP4 (fMP4/H.264/HEVC/AAC) or MKV (WebM/VP9/Opus) adaptively without cross-codec corruption.
 */
object MseStreamRecorder {
    private const val TAG = "ZBrowserMseRec"

    private val _state = MutableStateFlow(MseRecordingState())
    val state: StateFlow<MseRecordingState> = _state.asStateFlow()

    @Volatile
    var onAutoFinishRequested: (() -> Unit)? = null

    fun notifyPlaybackEnded() {
        if (_state.value.active) {
            onAutoFinishRequested?.invoke()
        }
    }

    private data class SegmentRecord(
        val seq: Int,
        val file: File,
        val decodeTime: Long?,
        val sizeBytes: Long,
    )

    private class TrackGeneration(
        val genId: Int,
        val bufferId: String,
        val isWebm: Boolean,
        val dir: File,
        var initSignature: String,
        var initFile: File? = null,
        var initBytes: Long = 0L,
        var mediaBytes: Long = 0L,
        var lastDecodeTime: Long? = null,
        var lastStep: Long? = null,
        val seenMediaKeys: MutableSet<String> = HashSet(),
        val segments: MutableList<SegmentRecord> = mutableListOf(),
    )

    private data class Mp4Inspection(
        val initEndOffset: Int,
        val decodeTime: Long?,
    )

    private data class ExportTrackPlan(
        val initFile: File?,
        val segments: List<SegmentRecord>,
        val isWebm: Boolean,
        val mediaBytes: Long,
    )

    private val lock = Any()
    private val generationsByTrack = mutableMapOf<String, MutableList<TrackGeneration>>()
    private val activeGenByBuffer = mutableMapOf<String, TrackGeneration>()
    private val activeExportDirs = mutableSetOf<String>()
    private var nextGenId = 1
    private var nextSegSeq = 1
    private var abrSwitchCount = 0
    private var discontinuityDetected = false
    private var sessionIsWebm = false

    @Volatile
    private var activeDir: File? = null

    fun startSession(
        context: Context,
        title: String,
        playlistGroup: String,
        fastMode: Boolean,
        durationSec: Double,
    ): String {
        synchronized(lock) {
            if (!_state.value.exporting) {
                activeDir?.deleteRecursively()
            }
            resetTrackingLocked()
            val sid = UUID.randomUUID().toString()
            val dir = File(context.filesDir, "mse_rec/$sid").apply { mkdirs() }
            activeDir = dir

            val safeGroup = playlistGroup
                .replace("..", "_")
                .replace(Regex("[\\\\/:*?\"<>|\\x00-\\x1f]"), "_")
                .replace(Regex("\\s+"), " ")
                .trim()
                .trim('.')
                .take(48)
                .ifBlank { "默认" }
            _state.value = MseRecordingState(
                active = true,
                sessionId = sid,
                title = title.ifBlank { "网页录制视频" },
                playlistGroup = safeGroup,
                fastMode = fastMode,
                durationSec = durationSec,
                statusMessage = if (fastMode) "正在静音极速追缓冲…" else "正在边播边缓存…",
                containerHint = "mp4",
            )
            Log.i(TAG, "Started MSE recording sid=$sid fastMode=$fastMode title=$title")
            return sid
        }
    }

    fun appendChunk(
        sessionId: String,
        track: String,
        bytes: ByteArray,
        bufferId: String = "",
        mime: String = "",
        isInitHint: Boolean = false,
    ): Boolean {
        if (bytes.isEmpty()) return false
        val current = _state.value
        if (!current.active || current.sessionId != sessionId) return false

        val trackKey = if (track.equals("audio", ignoreCase = true)) "audio" else "video"
        val effectiveBid = bufferId.ifBlank { trackKey }
        val isWebm = isWebmChunk(bytes, mime)

        synchronized(lock) {
            val stateSnap = _state.value
            if (!stateSnap.active || stateSnap.sessionId != sessionId) return false
            val rootDir = activeDir ?: return false

            if (isWebm) {
                sessionIsWebm = true
            }

            if (!isWebm) {
                val mp4Info = inspectMp4Chunk(bytes)
                if (mp4Info.initEndOffset > 0 && mp4Info.initEndOffset < bytes.size) {
                    val initSlice = bytes.copyOfRange(0, mp4Info.initEndOffset)
                    val mediaSlice = bytes.copyOfRange(mp4Info.initEndOffset, bytes.size)
                    handleInitChunkLocked(rootDir, trackKey, effectiveBid, isWebm = false, initBytes = initSlice)
                    val mediaInfo = inspectMp4Chunk(mediaSlice)
                    return handleMediaChunkLocked(
                        rootDir = rootDir,
                        trackKey = trackKey,
                        bufferId = effectiveBid,
                        isWebm = false,
                        mediaBytes = mediaSlice,
                        decodeTime = mediaInfo.decodeTime ?: mp4Info.decodeTime,
                    )
                }
                if (mp4Info.initEndOffset > 0 || isInitHint) {
                    return handleInitChunkLocked(rootDir, trackKey, effectiveBid, isWebm = false, initBytes = bytes)
                }
                return handleMediaChunkLocked(
                    rootDir = rootDir,
                    trackKey = trackKey,
                    bufferId = effectiveBid,
                    isWebm = false,
                    mediaBytes = bytes,
                    decodeTime = mp4Info.decodeTime,
                )
            } else {
                val ebmlInit = hasEbmlMagic(bytes)
                if (ebmlInit || isInitHint) {
                    return handleInitChunkLocked(rootDir, trackKey, effectiveBid, isWebm = true, initBytes = bytes)
                }
                return handleMediaChunkLocked(
                    rootDir = rootDir,
                    trackKey = trackKey,
                    bufferId = effectiveBid,
                    isWebm = true,
                    mediaBytes = bytes,
                    decodeTime = null,
                )
            }
        }
    }

    private fun handleInitChunkLocked(
        rootDir: File,
        trackKey: String,
        bufferId: String,
        isWebm: Boolean,
        initBytes: ByteArray,
    ): Boolean {
        val sig = fastChunkHash(trackKey, initBytes)
        val gens = generationsByTrack.getOrPut(trackKey) { mutableListOf() }
        val existingSameSig = gens.firstOrNull { it.initSignature == sig }
        if (existingSameSig != null) {
            activeGenByBuffer["$trackKey:$bufferId"] = existingSameSig
            return true
        }

        val hadMediaBefore = gens.any { it.mediaBytes > 0L }
        if (hadMediaBefore) {
            abrSwitchCount += 1
        }
        val genId = nextGenId++
        val genDir = File(rootDir, "${trackKey}_g$genId").apply { mkdirs() }
        val initFile = File(genDir, "init.bin")
        val written = runCatching {
            FileOutputStream(initFile, false).use { it.write(initBytes) }
            true
        }.getOrDefault(false)
        if (!written) return false

        val gen = TrackGeneration(
            genId = genId,
            bufferId = bufferId,
            isWebm = isWebm,
            dir = genDir,
            initSignature = sig,
            initFile = initFile,
            initBytes = initBytes.size.toLong(),
        )
        gens.add(gen)
        activeGenByBuffer["$trackKey:$bufferId"] = gen

        _state.update { s ->
            s.copy(
                videoBytes = if (trackKey == "video") s.videoBytes + initBytes.size else s.videoBytes,
                audioBytes = if (trackKey == "audio") s.audioBytes + initBytes.size else s.audioBytes,
                chunkCount = s.chunkCount + 1,
                abrSwitchCount = abrSwitchCount,
                containerHint = if (sessionIsWebm) "mkv" else "mp4",
            )
        }
        return true
    }

    private fun handleMediaChunkLocked(
        rootDir: File,
        trackKey: String,
        bufferId: String,
        isWebm: Boolean,
        mediaBytes: ByteArray,
        decodeTime: Long?,
    ): Boolean {
        val gens = generationsByTrack.getOrPut(trackKey) { mutableListOf() }
        val gen = activeGenByBuffer["$trackKey:$bufferId"]
            ?: gens.lastOrNull()
            ?: run {
                val genId = nextGenId++
                val genDir = File(rootDir, "${trackKey}_g$genId").apply { mkdirs() }
                TrackGeneration(
                    genId = genId,
                    bufferId = bufferId,
                    isWebm = isWebm,
                    dir = genDir,
                    initSignature = "raw_$bufferId",
                ).also {
                    gens.add(it)
                    activeGenByBuffer["$trackKey:$bufferId"] = it
                }
            }

        val contentKey = "h:${fastChunkHash(trackKey, mediaBytes)}"
        val dtKey = decodeTime?.let { "dt:$it:${mediaBytes.size}" }
        if (contentKey in gen.seenMediaKeys || (dtKey != null && dtKey in gen.seenMediaKeys)) {
            return true
        }

        val seq = nextSegSeq++
        val segFile = File(gen.dir, "seg_${seq.toString().padStart(6, '0')}.bin")
        val written = runCatching {
            FileOutputStream(segFile, false).use { it.write(mediaBytes) }
            true
        }.getOrDefault(false)
        if (!written) return false

        gen.seenMediaKeys.add(contentKey)
        if (dtKey != null) gen.seenMediaKeys.add(dtKey)

        if (decodeTime != null) {
            val prev = gen.lastDecodeTime
            if (prev != null) {
                if (decodeTime < prev) {
                    discontinuityDetected = true
                } else {
                    val step = decodeTime - prev
                    val expectedMax = gen.lastStep?.let { maxOf(it * 4L, 1_000_000L) }
                    if (expectedMax != null && step > expectedMax) {
                        discontinuityDetected = true
                    } else if (step > 0L) {
                        gen.lastStep = step
                    }
                }
            }
            if (prev == null || decodeTime > prev) {
                gen.lastDecodeTime = decodeTime
            }
        }

        gen.mediaBytes += mediaBytes.size.toLong()
        gen.segments.add(
            SegmentRecord(
                seq = seq,
                file = segFile,
                decodeTime = decodeTime,
                sizeBytes = mediaBytes.size.toLong(),
            ),
        )

        _state.update { s ->
            s.copy(
                videoBytes = if (trackKey == "video") s.videoBytes + mediaBytes.size else s.videoBytes,
                audioBytes = if (trackKey == "audio") s.audioBytes + mediaBytes.size else s.audioBytes,
                chunkCount = s.chunkCount + 1,
                hasDiscontinuity = discontinuityDetected,
                abrSwitchCount = abrSwitchCount,
                containerHint = if (sessionIsWebm) "mkv" else "mp4",
            )
        }
        return true
    }

    fun updatePlaybackProgress(bufferedSec: Double, durationSec: Double) {
        if (!_state.value.active) return
        _state.update { s ->
            s.copy(
                bufferedSec = maxOf(s.bufferedSec, bufferedSec),
                durationSec = if (durationSec > 1.0) durationSec else s.durationSec,
            )
        }
    }

    fun cancelSession() {
        synchronized(lock) {
            if (_state.value.exporting) {
                return
            }
            activeDir?.deleteRecursively()
            resetTrackingLocked()
            _state.value = MseRecordingState()
        }
    }

    /**
     * Cleans up abandoned temporary MSE recording directories left behind after a crash or force-kill.
     * Never touches the currently active or exporting session directory.
     */
    fun cleanupStaleRecordings(context: Context) {
        val root = File(context.filesDir, "mse_rec")
        if (!root.exists() || !root.isDirectory) return
        val protectedPaths = synchronized(lock) {
            buildSet {
                if (_state.value.active) {
                    activeDir?.absolutePath?.let { add(it) }
                }
                addAll(activeExportDirs)
            }
        }
        root.listFiles()?.forEach { child ->
            if (child.absolutePath !in protectedPaths) {
                runCatching { child.deleteRecursively() }
            }
        }
    }

    /**
     * Selects the dominant generation per track, assembles ordered segments with their init header,
     * and remuxes into `.mp4` or `.mkv` inside `externalFilesDir/downloads/<playlistGroup>/`.
     */
    fun stopAndExport(context: Context): Result<File> {
        val snapshot: MseRecordingState
        val videoPlan: ExportTrackPlan?
        val audioPlan: ExportTrackPlan?
        val recDir: File?
        val exportWebm: Boolean

        synchronized(lock) {
            snapshot = _state.value
            if (snapshot.exporting) {
                return Result.failure(IllegalStateException("正在封装导出，请稍候"))
            }
            if (!snapshot.active && snapshot.totalBytes <= 0L) {
                return Result.failure(IllegalStateException("没有正在进行的缓存录制"))
            }
            val bestVideo = pickBestGenerationLocked("video")
            val bestAudio = pickBestGenerationLocked("audio")
            videoPlan = bestVideo?.takeIf { it.mediaBytes > 1024L }?.let {
                ExportTrackPlan(
                    initFile = it.initFile,
                    segments = it.segments.toList(),
                    isWebm = it.isWebm,
                    mediaBytes = it.mediaBytes,
                )
            }
            audioPlan = bestAudio?.takeIf { it.mediaBytes > 1024L }?.let {
                ExportTrackPlan(
                    initFile = it.initFile,
                    segments = it.segments.toList(),
                    isWebm = it.isWebm,
                    mediaBytes = it.mediaBytes,
                )
            }
            exportWebm = sessionIsWebm || (bestVideo?.isWebm == true) || (bestAudio?.isWebm == true)
            recDir = activeDir
            recDir?.absolutePath?.let { activeExportDirs.add(it) }
            _state.update {
                it.copy(
                    active = false,
                    exporting = true,
                    containerHint = if (exportWebm) "mkv" else "mp4",
                    statusMessage = if (exportWebm) "正在封装 MKV…" else "正在封装 MP4…",
                )
            }
        }

        return runCatching {
            val hasVideo = videoPlan != null
            val hasAudio = audioPlan != null
            if (!hasVideo && !hasAudio) {
                error("暂未捕获到有效视频数据，请确保视频已开始播放后再保存")
            }

            val scratchDir = recDir ?: File(context.filesDir, "mse_rec/export_${System.currentTimeMillis()}").apply { mkdirs() }
            val assembledVideo = videoPlan?.let { plan ->
                val ext = if (plan.isWebm) "webm" else "mp4"
                File(scratchDir, "assembled_video.$ext").also { out ->
                    assembleGeneration(plan, out)
                }
            }

            val assembledAudio = audioPlan?.let { plan ->
                val ext = if (plan.isWebm) "webm" else "mp4"
                File(scratchDir, "assembled_audio.$ext").also { out ->
                    assembleGeneration(plan, out)
                }
            }

            val safeTitle = snapshot.title
                .replace(Regex("[\\\\/:*?\"<>|\\r\\n\\t]"), "_")
                .replace(Regex("\\s+"), " ")
                .trim()
                .trimEnd('.', ' ')
                .take(72)
                .ifBlank { "video_${System.currentTimeMillis() % 100000}" }
            val downloadsRoot = File(context.getExternalFilesDir(null) ?: context.filesDir, "downloads")
            downloadsRoot.mkdirs()
            val safeGroup = snapshot.playlistGroup
                .replace("..", "_")
                .replace(Regex("[\\\\/:*?\"<>|\\x00-\\x1f]"), "_")
                .trim()
                .trim('.')
                .take(48)
                .ifBlank { "默认" }
            val candidateDir = File(downloadsRoot, safeGroup)
            val outDir = if (candidateDir.canonicalPath.startsWith(downloadsRoot.canonicalPath + File.separator)) {
                candidateDir
            } else {
                File(downloadsRoot, "默认")
            }
            outDir.mkdirs()

            val outExt = if (exportWebm) "mkv" else "mp4"
            var outFile = File(outDir, "$safeTitle.$outExt")
            if (outFile.exists()) {
                outFile = File(outDir, "${safeTitle}_${System.currentTimeMillis() % 10000}.$outExt")
            }

            val remuxed = runCatching {
                TsToMp4Remuxer.remuxMseFilesWithFfmpeg(
                    videoInput = assembledVideo,
                    audioInput = assembledAudio,
                    outputFile = outFile,
                    isWebm = exportWebm,
                ) || (!exportWebm && remuxToStandardMp4(
                    videoInput = assembledVideo,
                    audioInput = assembledAudio,
                    outputFile = outFile,
                ))
            }.getOrElse { err ->
                Log.w(TAG, "MSE remux failed (${err.message}), falling back to raw stream copy")
                false
            }

            if (!remuxed) {
                val primary = assembledVideo ?: assembledAudio
                primary?.copyTo(outFile, overwrite = true)
            }

            recDir?.deleteRecursively()
            synchronized(lock) {
                recDir?.absolutePath?.let { activeExportDirs.remove(it) }
                if (_state.value.sessionId == snapshot.sessionId) {
                    resetTrackingLocked()
                    _state.value = MseRecordingState()
                }
            }
            Log.i(TAG, "Exported MSE recording to ${outFile.absolutePath} (${outFile.length()} bytes)")
            MediaDownloadService.refreshNow(context)
            outFile
        }.onFailure { err ->
            Log.e(TAG, "MSE export failed", err)
            synchronized(lock) {
                recDir?.absolutePath?.let { activeExportDirs.remove(it) }
                if (_state.value.sessionId == snapshot.sessionId) {
                    _state.update { it.copy(active = false, exporting = false, statusMessage = err.message ?: "封装失败") }
                }
            }
        }
    }

    private fun pickBestGenerationLocked(trackKey: String): TrackGeneration? {
        val gens = generationsByTrack[trackKey].orEmpty()
        return gens.filter { it.mediaBytes > 0L }.maxByOrNull { it.mediaBytes }
            ?: gens.maxByOrNull { it.initBytes }
    }

    private fun assembleGeneration(gen: ExportTrackPlan, output: File) {
        val orderedSegments = gen.segments.sortedWith(
            compareBy<SegmentRecord>({ it.decodeTime ?: Long.MAX_VALUE }, { it.seq }),
        )
        val buffer = ByteArray(64 * 1024)
        BufferedOutputStream(FileOutputStream(output, false), 256 * 1024).use { out ->
            gen.initFile?.takeIf { it.exists() && it.length() > 0L }?.let { init ->
                copyFileToStream(init, out, buffer)
            }
            for (seg in orderedSegments) {
                if (seg.file.exists() && seg.file.length() > 0L) {
                    copyFileToStream(seg.file, out, buffer)
                }
            }
            out.flush()
        }
    }

    private fun copyFileToStream(file: File, out: BufferedOutputStream, buffer: ByteArray) {
        FileInputStream(file).use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                out.write(buffer, 0, read)
            }
        }
    }

    private fun resetTrackingLocked() {
        activeDir = null
        generationsByTrack.clear()
        activeGenByBuffer.clear()
        nextGenId = 1
        nextSegSeq = 1
        abrSwitchCount = 0
        discontinuityDetected = false
        sessionIsWebm = false
    }

    private fun isWebmChunk(bytes: ByteArray, mime: String): Boolean {
        if (hasEbmlMagic(bytes)) return true
        return mime.contains("webm", ignoreCase = true) ||
            mime.contains("vp8", ignoreCase = true) ||
            mime.contains("vp9", ignoreCase = true) ||
            mime.contains("opus", ignoreCase = true) ||
            mime.contains("vorbis", ignoreCase = true)
    }

    private fun hasEbmlMagic(bytes: ByteArray): Boolean =
        bytes.size >= 4 &&
            bytes[0] == 0x1A.toByte() &&
            bytes[1] == 0x45.toByte() &&
            bytes[2] == 0xDF.toByte() &&
            bytes[3] == 0xA3.toByte()

    private fun inspectMp4Chunk(bytes: ByteArray): Mp4Inspection {
        var offset = 0
        var initEndOffset = 0
        var decodeTime: Long? = null
        while (offset + 8 <= bytes.size) {
            val rawSize = readUint32(bytes, offset)
            var headerSize = 8
            val boxSize: Long = when {
                rawSize == 1L && offset + 16 <= bytes.size -> {
                    headerSize = 16
                    readInt64(bytes, offset + 8)
                }
                rawSize == 0L -> (bytes.size - offset).toLong()
                else -> rawSize
            }
            if (boxSize < headerSize || offset + boxSize > bytes.size) break
            val end = (offset + boxSize).toInt()
            val type = boxType(bytes, offset + 4)
            if ((type == "ftyp" || type == "moov") && end > initEndOffset && decodeTime == null) {
                initEndOffset = end
            } else if (type == "moof" && decodeTime == null) {
                decodeTime = parseMoofTfdt(bytes, offset + headerSize, end)
            }
            offset = end
        }
        return Mp4Inspection(initEndOffset = initEndOffset, decodeTime = decodeTime)
    }

    private fun parseMoofTfdt(bytes: ByteArray, start: Int, end: Int): Long? {
        var pos = start
        while (pos + 8 <= end) {
            val size = readUint32(bytes, pos).toInt()
            if (size < 8 || pos + size > end) break
            val boxEnd = pos + size
            if (boxType(bytes, pos + 4) == "traf") {
                var child = pos + 8
                while (child + 8 <= boxEnd) {
                    val childSize = readUint32(bytes, child).toInt()
                    if (childSize < 8 || child + childSize > boxEnd) break
                    val childEnd = child + childSize
                    if (boxType(bytes, child + 4) == "tfdt") {
                        val payload = child + 8
                        if (payload + 8 <= childEnd) {
                            val version = bytes[payload].toInt() and 0xFF
                            return if (version == 1 && payload + 12 <= childEnd) {
                                readInt64(bytes, payload + 4).coerceAtLeast(0L)
                            } else {
                                readUint32(bytes, payload + 4)
                            }
                        }
                    }
                    child = childEnd
                }
            }
            pos = boxEnd
        }
        return null
    }

    private fun boxType(bytes: ByteArray, offset: Int): String = String(
        charArrayOf(
            bytes[offset].toInt().toChar(),
            bytes[offset + 1].toInt().toChar(),
            bytes[offset + 2].toInt().toChar(),
            bytes[offset + 3].toInt().toChar(),
        ),
    )

    private fun readUint32(bytes: ByteArray, offset: Int): Long =
        ((bytes[offset].toLong() and 0xFFL) shl 24) or
            ((bytes[offset + 1].toLong() and 0xFFL) shl 16) or
            ((bytes[offset + 2].toLong() and 0xFFL) shl 8) or
            (bytes[offset + 3].toLong() and 0xFFL)

    private fun readInt64(bytes: ByteArray, offset: Int): Long =
        ((bytes[offset].toLong() and 0xFFL) shl 56) or
            ((bytes[offset + 1].toLong() and 0xFFL) shl 48) or
            ((bytes[offset + 2].toLong() and 0xFFL) shl 40) or
            ((bytes[offset + 3].toLong() and 0xFFL) shl 32) or
            ((bytes[offset + 4].toLong() and 0xFFL) shl 24) or
            ((bytes[offset + 5].toLong() and 0xFFL) shl 16) or
            ((bytes[offset + 6].toLong() and 0xFFL) shl 8) or
            (bytes[offset + 7].toLong() and 0xFFL)

    private fun remuxToStandardMp4(videoInput: File?, audioInput: File?, outputFile: File): Boolean {
        val tempOut = File(outputFile.parentFile, ".${outputFile.name}.tmp.mp4")
        val muxer = MediaMuxer(tempOut.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val extractors = mutableListOf<Pair<MediaExtractor, List<Pair<Int, Int>>>>()
        try {
            var addedTracks = 0
            fun registerSource(file: File?, preferAudioOnly: Boolean) {
                if (file == null || !file.exists() || file.length() < 1024L) return
                val ex = MediaExtractor()
                ex.setDataSource(file.absolutePath)
                val mapping = mutableListOf<Pair<Int, Int>>()
                for (i in 0 until ex.trackCount) {
                    val fmt: MediaFormat = ex.getTrackFormat(i)
                    val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                    if (preferAudioOnly && !mime.startsWith("audio/")) continue
                    if (mime.startsWith("video/") || mime.startsWith("audio/")) {
                        val outIdx = muxer.addTrack(fmt)
                        mapping.add(i to outIdx)
                        addedTracks++
                    }
                }
                if (mapping.isNotEmpty()) {
                    extractors.add(ex to mapping)
                } else {
                    ex.release()
                }
            }

            registerSource(videoInput, preferAudioOnly = false)
            registerSource(audioInput, preferAudioOnly = videoInput != null)
            if (addedTracks == 0) return false

            muxer.start()
            val buf = ByteBuffer.allocate(1024 * 1024)
            val info = MediaCodec.BufferInfo()
            for ((ex, mapping) in extractors) {
                for ((srcTrack, dstTrack) in mapping) {
                    ex.selectTrack(srcTrack)
                    ex.seekTo(0, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                    var lastPts = -1L
                    while (true) {
                        buf.clear()
                        val sampleSize = ex.readSampleData(buf, 0)
                        if (sampleSize < 0) break
                        var pts = ex.sampleTime
                        if (pts < 0L) pts = (lastPts + 1L).coerceAtLeast(0L)
                        if (pts <= lastPts) pts = lastPts + 1L
                        lastPts = pts
                        info.offset = 0
                        info.size = sampleSize
                        info.presentationTimeUs = pts
                        info.flags = ex.sampleFlags
                        muxer.writeSampleData(dstTrack, buf, info)
                        ex.advance()
                    }
                    ex.unselectTrack(srcTrack)
                }
            }
            muxer.stop()
            if (!tempOut.exists() || tempOut.length() <= 1024L) return false
            if (!tempOut.renameTo(outputFile)) {
                tempOut.copyTo(outputFile, overwrite = true)
            }
            return outputFile.exists() && outputFile.length() > 1024L
        } finally {
            extractors.forEach { runCatching { it.first.release() } }
            runCatching { muxer.release() }
            runCatching { if (tempOut.exists()) tempOut.delete() }
        }
    }

    private fun fastChunkHash(track: String, bytes: ByteArray): String {
        val md = MessageDigest.getInstance("SHA-256")
        md.update(track.toByteArray())
        md.update(bytes.size.toString().toByteArray())
        val headLen = bytes.size.coerceAtMost(256)
        md.update(bytes, 0, headLen)
        if (bytes.size > 1024) {
            md.update(bytes, (bytes.size / 2) - 128, 256)
        }
        if (bytes.size > 512) {
            md.update(bytes, bytes.size - 256, 256)
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
