package com.zweb.browser.service

import android.media.MediaCodec
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.util.Log
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch

/**
 * Concatenated seekable MediaDataSource over downloaded HLS .ts segments,
 * avoiding a duplicate intermediate merged .ts file on disk before MP4 muxing.
 */
class SegmentedTsMediaDataSource(
    private val segmentFiles: List<File>,
) : MediaDataSource() {

    private val slices: List<TsToMp4Remuxer.PayloadSlice>
    private val prefixOffsets: LongArray
    private val totalSize: Long
    private var cachedIdx: Int = -1
    private var cachedRaf: RandomAccessFile? = null

    @Volatile
    var maxPositionRead: Long = 0L
        private set

    init {
        slices = segmentFiles.map { TsToMp4Remuxer.findTsPayloadSlice(it) }
        prefixOffsets = LongArray(segmentFiles.size + 1)
        var acc = 0L
        slices.forEachIndexed { index, slice ->
            prefixOffsets[index] = acc
            acc += slice.length.coerceAtLeast(0L)
        }
        prefixOffsets[segmentFiles.size] = acc
        totalSize = acc
    }

    override fun getSize(): Long = totalSize

    private fun getRaf(segIdx: Int): RandomAccessFile {
        if (cachedIdx == segIdx && cachedRaf != null) {
            return cachedRaf!!
        }
        runCatching { cachedRaf?.close() }
        val raf = RandomAccessFile(segmentFiles[segIdx], "r")
        cachedIdx = segIdx
        cachedRaf = raf
        return raf
    }

    @Synchronized
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (position >= totalSize) return -1
        if (size <= 0) return 0

        var remaining = minOf(size.toLong(), totalSize - position).toInt()
        var pos = position
        var dstOffset = offset
        var totalRead = 0

        var segIdx = findSegmentIndex(pos)
        while (remaining > 0 && segIdx < segmentFiles.size) {
            val segStart = prefixOffsets[segIdx]
            val segEnd = prefixOffsets[segIdx + 1]
            val localOffset = pos - segStart
            val available = (segEnd - pos).toInt()
            if (available <= 0) {
                segIdx++
                continue
            }
            val toRead = minOf(remaining, available)
            val raf = getRaf(segIdx)
            raf.seek(slices[segIdx].startOffset + localOffset)
            val read = raf.read(buffer, dstOffset, toRead)
            if (read > 0) {
                if (slices[segIdx].patchFirstByteTo0x47 && localOffset == 0L) {
                    buffer[dstOffset] = 0x47.toByte()
                }
                pos += read
                dstOffset += read
                remaining -= read
                totalRead += read
            } else {
                remaining = 0
            }
            segIdx++
        }

        if (pos > maxPositionRead) {
            maxPositionRead = pos
        }
        return if (totalRead == 0) -1 else totalRead
    }

    private fun findSegmentIndex(position: Long): Int {
        var lo = 0
        var hi = segmentFiles.size - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (position < prefixOffsets[mid]) {
                hi = mid - 1
            } else if (position >= prefixOffsets[mid + 1]) {
                lo = mid + 1
            } else {
                return mid
            }
        }
        return segmentFiles.size
    }

    @Synchronized
    override fun close() {
        runCatching { cachedRaf?.close() }
        cachedRaf = null
        cachedIdx = -1
    }
}

object TsToMp4Remuxer {
    private const val IO_BUFFER_BYTES = 256 * 1024
    private const val STALE_SCRATCH_MS = 7L * 24L * 3600L * 1000L

    data class PayloadSlice(
        val startOffset: Long,
        val length: Long,
        val patchFirstByteTo0x47: Boolean = false,
    )

    fun findTsPayloadSlice(file: File): PayloadSlice {
        val fileLen = file.length()
        if (!file.exists() || fileLen <= 0L) return PayloadSlice(0L, 0L)
        val probeLen = minOf(fileLen, 65_536L).toInt()
        val head = ByteArray(probeLen)
        val readLen = runCatching {
            FileInputStream(file).use { it.read(head) }
        }.getOrDefault(0)
        if (readLen >= 8) {
            val tag = String(head, 4, 4, Charsets.US_ASCII)
            if (tag == "ftyp" || tag == "styp" || tag == "moov" || tag == "moof" ||
                tag == "sidx" || tag == "ssix" || tag == "uuid" || tag == "free" || tag == "skip"
            ) {
                return PayloadSlice(0L, fileLen)
            }
        }
        if (readLen > 376 &&
            (head[0].toInt() and 0xFF) != 0x47 &&
            (head[188].toInt() and 0xFF) == 0x47 &&
            (head[376].toInt() and 0xFF) == 0x47
        ) {
            val aligned = if (fileLen >= 376L) (fileLen / 188L) * 188L else fileLen
            return PayloadSlice(0L, aligned, patchFirstByteTo0x47 = true)
        }
        for (i in 0 until readLen) {
            if ((head[i].toInt() and 0xFF) != 0x47) continue
            val matched = when {
                i + 564 < readLen ->
                    (head[i + 188].toInt() and 0xFF) == 0x47 &&
                        (head[i + 376].toInt() and 0xFF) == 0x47 &&
                        (head[i + 564].toInt() and 0xFF) == 0x47
                i + 376 < readLen ->
                    (head[i + 188].toInt() and 0xFF) == 0x47 &&
                        (head[i + 376].toInt() and 0xFF) == 0x47
                i + 188 < readLen ->
                    (head[i + 188].toInt() and 0xFF) == 0x47
                else -> false
            }
            if (matched) {
                val rem = fileLen - i.toLong()
                val aligned = if (rem >= 376L) (rem / 188L) * 188L else rem
                return PayloadSlice(i.toLong(), aligned)
            }
        }
        return PayloadSlice(0L, fileLen)
    }

    fun cleanupStaleScratch(scratchRoot: File) {
        if (!scratchRoot.exists()) return
        val cutoff = System.currentTimeMillis() - STALE_SCRATCH_MS
        scratchRoot.listFiles()?.forEach { child ->
            if (child.lastModified() < cutoff) {
                child.deleteRecursively()
            }
        }
    }

    fun isFmp4File(file: File): Boolean {
        if (!file.exists() || file.length() < 8L) return false
        return runCatching {
            FileInputStream(file).use { inp ->
                val head = ByteArray(8)
                if (inp.read(head) < 8) return@use false
                val tag = String(head, 4, 4, Charsets.US_ASCII)
                tag == "ftyp" || tag == "styp" || tag == "moov" || tag == "moof"
            }
        }.getOrDefault(false)
    }

    fun remuxSegmentsToMp4(
        segmentPaths: List<String>,
        outputMp4Path: String,
        scratchDir: File? = null,
        onProgress: (Int, String) -> Unit = { _, _ -> },
    ): String {
        val files = segmentPaths.map(::File).filter { it.exists() && it.length() > 0L }
        require(files.isNotEmpty()) { "No downloaded segments found to mux" }

        val outFile = File(outputMp4Path)
        outFile.parentFile?.mkdirs()

        if (outputMp4Path.endsWith(".ts", ignoreCase = true)) {
            mergeFilesBuffered(files, outFile, stripTsPrefix = !isFmp4File(files.first())) { pct ->
                onProgress(pct, "合并 TS")
            }
            onProgress(100, "已完成")
            return outFile.absolutePath
        }

        val scratchMp4 = if (scratchDir != null) {
            scratchDir.mkdirs()
            File(scratchDir, "mux_${System.currentTimeMillis()}.mp4")
        } else {
            outFile
        }

        try {
            if (isFmp4File(files.first())) {
                val mergedFmp4 = File(scratchDir ?: outFile.parentFile!!, "fmp4_${System.currentTimeMillis()}.mp4")
                try {
                    mergeFilesBuffered(files, mergedFmp4, stripTsPrefix = false) { pct ->
                        onProgress((pct * 0.45f).toInt(), "合并分片")
                    }
                    val totalBytes = mergedFmp4.length().coerceAtLeast(1L)
                    val ffOk = runFfmpegRemux(
                        args = arrayOf(
                            "-hide_banner", "-loglevel", "error",
                            "-fflags", "+genpts",
                            "-i", mergedFmp4.absolutePath,
                            "-map", "0:v?", "-map", "0:a?",
                            "-c", "copy",
                            "-movflags", "+faststart",
                            "-y", scratchMp4.absolutePath,
                        ),
                        expectedBytes = totalBytes,
                        onProgress = { pct -> onProgress(45 + (pct * 0.52f).toInt(), "封装 MP4") },
                    )
                    if (ffOk && scratchMp4.exists() && scratchMp4.length() > 1024L) {
                        if (scratchMp4.absolutePath != outFile.absolutePath) {
                            onProgress(99, "写入文件")
                            copyFileBuffered(scratchMp4, outFile)
                        }
                    } else {
                        copyFileBuffered(mergedFmp4, outFile)
                    }
                } finally {
                    mergedFmp4.delete()
                }
                onProgress(100, "已完成")
                return outFile.absolutePath
            }

            // Primary path (matching m3u8-dl): repair disguised TS prefixes -> FFmpeg -fflags +genpts -c copy -movflags +faststart
            val mergedTs = File(scratchDir ?: outFile.parentFile!!, "merged_${System.currentTimeMillis()}.ts")
            try {
                mergeFilesBuffered(files, mergedTs, stripTsPrefix = true) { pct ->
                    onProgress((pct * 0.45f).toInt(), "整理分片")
                }
                val totalBytes = mergedTs.length().coerceAtLeast(1L)
                val ffOk = runFfmpegRemux(
                    args = arrayOf(
                        "-hide_banner", "-loglevel", "error",
                        "-fflags", "+genpts",
                        "-f", "mpegts",
                        "-i", mergedTs.absolutePath,
                        "-map", "0:v?", "-map", "0:a?",
                        "-c", "copy",
                        "-movflags", "+faststart",
                        "-y", scratchMp4.absolutePath,
                    ),
                    expectedBytes = totalBytes,
                    onProgress = { pct -> onProgress(45 + (pct * 0.52f).toInt(), "封装 MP4") },
                )
                if (ffOk && scratchMp4.exists() && scratchMp4.length() > 1024L) {
                    if (scratchMp4.absolutePath != outFile.absolutePath) {
                        onProgress(99, "写入文件")
                        copyFileBuffered(scratchMp4, outFile)
                    }
                    onProgress(100, "已完成")
                    return outFile.absolutePath
                }

                // Fallback 1: Android MediaExtractor + MediaMuxer
                Log.w("ZBrowserDownload", "FFmpeg TS remux failed, falling back to Android MediaMuxer")
                val mergedMuxRes = runCatching {
                    muxFromExtractor(
                        outFile = scratchMp4,
                        totalSizeBytes = totalBytes,
                        onProgress = { pct -> onProgress(50 + (pct * 0.48f).toInt(), "封装 MP4") },
                    ) { extractor ->
                        extractor.setDataSource(mergedTs.absolutePath)
                        null
                    }
                }
                if (mergedMuxRes.isSuccess && scratchMp4.exists() && scratchMp4.length() > 1024L) {
                    if (scratchMp4.absolutePath != outFile.absolutePath) {
                        onProgress(99, "写入文件")
                        copyFileBuffered(scratchMp4, outFile)
                    }
                    onProgress(100, "已完成")
                    return outFile.absolutePath
                }

                // Fallback 2 (m3u8-dl stream_concat_raw style): preserve clean playable .ts file so zero downloaded data is lost
                Log.w("ZBrowserDownload", "MediaMuxer also failed, saving clean merged .ts instead", mergedMuxRes.exceptionOrNull())
                val fallbackTsPath = outputMp4Path.substringBeforeLast('.') + ".ts"
                val fallbackTsFile = File(fallbackTsPath)
                onProgress(96, "保存 TS")
                copyFileBuffered(mergedTs, fallbackTsFile)
                onProgress(100, "已完成")
                return fallbackTsFile.absolutePath
            } finally {
                mergedTs.delete()
            }
        } finally {
            if (scratchMp4.absolutePath != outFile.absolutePath) {
                scratchMp4.delete()
            }
        }
    }

    fun remuxMseFilesWithFfmpeg(
        videoInput: File?,
        audioInput: File?,
        outputFile: File,
        isWebm: Boolean = false,
    ): Boolean {
        val args = mutableListOf("-hide_banner", "-loglevel", "error", "-fflags", "+genpts")
        var totalBytes = 0L
        if (videoInput != null && videoInput.exists() && videoInput.length() > 1024L) {
            args.add("-i")
            args.add(videoInput.absolutePath)
            totalBytes += videoInput.length()
        }
        if (audioInput != null && audioInput.exists() && audioInput.length() > 1024L) {
            args.add("-i")
            args.add(audioInput.absolutePath)
            totalBytes += audioInput.length()
        }
        if (totalBytes <= 0L) return false
        args.addAll(listOf("-c", "copy"))
        if (!isWebm) {
            args.addAll(listOf("-movflags", "+faststart"))
        }
        args.addAll(listOf("-y", outputFile.absolutePath))
        return runFfmpegRemux(args.toTypedArray(), totalBytes) {}
    }

    private fun runFfmpegRemux(
        args: Array<String>,
        expectedBytes: Long,
        onProgress: (Int) -> Unit,
    ): Boolean {
        return runCatching {
            val latch = CountDownLatch(1)
            var success = false
            var lastPct = -1
            val session = FFmpegKit.executeWithArgumentsAsync(
                args,
                { completed ->
                    success = ReturnCode.isSuccess(completed.returnCode)
                    if (!success) {
                        Log.w("ZBrowserDownload", "FFmpeg failed rc=${completed.returnCode}: ${completed.failStackTrace ?: completed.output?.takeLast(400)}")
                    }
                    latch.countDown()
                },
                { /* suppress verbose log spam */ },
                { stats ->
                    if (expectedBytes > 0L && stats.size > 0L) {
                        val pct = ((stats.size * 100L) / expectedBytes).toInt().coerceIn(1, 98)
                        if (pct != lastPct) {
                            lastPct = pct
                            onProgress(pct)
                        }
                    }
                },
            )
            val timeoutSec = (180L + (expectedBytes / (10L * 1024L * 1024L))).coerceIn(180L, 600L)
            val finished = latch.await(timeoutSec, java.util.concurrent.TimeUnit.SECONDS)
            if (!finished) {
                Log.w("ZBrowserDownload", "FFmpeg remux timed out after ${timeoutSec}s, cancelling session ${session.sessionId}")
                runCatching { FFmpegKit.cancel(session.sessionId) }
                return false
            }
            success
        }.getOrElse { err ->
            Log.w("ZBrowserDownload", "FFmpeg invocation error: ${err.message}")
            false
        }
    }

    fun muxVideoAndAudioToMp4(videoPath: String, audioPath: String, outputMp4Path: String) {
        val outFile = File(outputMp4Path)
        outFile.parentFile?.mkdirs()

        val totalBytes = File(videoPath).length() + File(audioPath).length()
        val ffOk = runFfmpegRemux(
            args = arrayOf(
                "-hide_banner", "-loglevel", "error",
                "-i", videoPath,
                "-i", audioPath,
                "-map", "0:v:0", "-map", "1:a:0",
                "-c", "copy",
                "-movflags", "+faststart",
                "-y", outFile.absolutePath,
            ),
            expectedBytes = totalBytes.coerceAtLeast(1L),
            onProgress = {},
        )
        if (ffOk && outFile.exists() && outFile.length() > 1024L) {
            return
        }

        val vExtractor = MediaExtractor()
        val aExtractor = MediaExtractor()
        val muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

        try {
            vExtractor.setDataSource(videoPath)
            aExtractor.setDataSource(audioPath)

            var vOutTrack = -1
            var vSrcTrack = -1
            for (i in 0 until vExtractor.trackCount) {
                val fmt = vExtractor.getTrackFormat(i)
                if (fmt.getString(MediaFormat.KEY_MIME).orEmpty().startsWith("video/")) {
                    vSrcTrack = i
                    vOutTrack = muxer.addTrack(fmt)
                    vExtractor.selectTrack(i)
                    break
                }
            }

            var aOutTrack = -1
            var aSrcTrack = -1
            for (i in 0 until aExtractor.trackCount) {
                val fmt = aExtractor.getTrackFormat(i)
                if (fmt.getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/")) {
                    aSrcTrack = i
                    aOutTrack = muxer.addTrack(ensureAacCsd0(fmt))
                    aExtractor.selectTrack(i)
                    break
                }
            }

            require(vOutTrack >= 0) { "No video track found in DASH video file" }
            muxer.start()

            val buf = ByteBuffer.allocateDirect(512 * 1024)
            val info = MediaCodec.BufferInfo()
            if (vSrcTrack >= 0) {
                pumpSingleTrack(vExtractor, muxer, vOutTrack, buf, info, isAac = false)
            }
            if (aSrcTrack >= 0 && aOutTrack >= 0) {
                pumpSingleTrack(aExtractor, muxer, aOutTrack, buf, info, isAac = true)
            }
            muxer.stop()
        } finally {
            runCatching { muxer.release() }
            runCatching { vExtractor.release() }
            runCatching { aExtractor.release() }
        }
    }

    fun copySidecarSubtitle(subtitleCachePath: String?, outputMp4Path: String) {
        if (subtitleCachePath.isNullOrBlank()) return
        val src = File(subtitleCachePath)
        if (!src.exists() || src.length() <= 0L) return
        val ext = src.extension.ifBlank { "vtt" }
        val target = File(outputMp4Path.substringBeforeLast('.') + "." + ext)
        copyFileBuffered(src, target)
    }

    private fun muxFromExtractor(
        outFile: File,
        totalSizeBytes: Long = 0L,
        bytesReadProvider: (() -> Long)? = null,
        onProgress: (Int) -> Unit = {},
        configureSource: (MediaExtractor) -> AutoCloseable?,
    ) {
        val extractor = MediaExtractor()
        var closeable: AutoCloseable? = null
        val muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val trackMap = HashMap<Int, Int>()
        val audioTracks = HashSet<Int>()
        val ptsOffsetByTrack = HashMap<Int, Long>()
        val maxRawPtsByTrack = HashMap<Int, Long>()
        val lastOutPtsByTrack = HashMap<Int, Long>()
        var sharedBasePtsUs: Long? = null
        var maxInputSize = 2 * 1024 * 1024

        try {
            closeable = configureSource(extractor)
            for (i in 0 until extractor.trackCount) {
                val rawFormat = extractor.getTrackFormat(i)
                val mime = rawFormat.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("video/") || mime.startsWith("audio/")) {
                    val isAudio = mime.startsWith("audio/")
                    val finalFormat = if (isAudio) ensureAacCsd0(rawFormat) else rawFormat
                    val outTrack = muxer.addTrack(finalFormat)
                    trackMap[i] = outTrack
                    if (isAudio) audioTracks.add(i)
                    extractor.selectTrack(i)
                    if (rawFormat.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                        maxInputSize = maxOf(maxInputSize, rawFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE))
                    }
                }
            }

            require(trackMap.isNotEmpty()) { "No audio/video tracks found in TS segments" }
            muxer.start()

            val buffer = ByteBuffer.allocateDirect(maxInputSize)
            val info = MediaCodec.BufferInfo()
            var writtenBytes = 0L
            var lastProgressMs = 0L
            var lastPct = -1
            while (true) {
                info.offset = 0
                val sampleSize = extractor.readSampleData(buffer, 0)
                if (sampleSize < 0) break
                if (sampleSize == 0) {
                    extractor.advance()
                    continue
                }
                val trackIndex = extractor.sampleTrackIndex
                val dstTrack = trackMap[trackIndex]
                if (dstTrack != null) {
                    val rawPtsUs = extractor.sampleTime.coerceAtLeast(0L)
                    val flags = extractor.sampleFlags
                    val isAudio = audioTracks.contains(trackIndex)

                    // Smoothly rebase PTS ONLY on real #EXT-X-DISCONTINUITY resets (>2s backwards from max raw PTS)
                    // so normal H.264/HEVC B-frame reordering never triggers false timeline drift.
                    var offsetUs = ptsOffsetByTrack[trackIndex]
                    val maxRaw = maxRawPtsByTrack[trackIndex]
                    val prevOut = lastOutPtsByTrack[trackIndex]
                    if (offsetUs == null) {
                        val base = sharedBasePtsUs ?: rawPtsUs.also { sharedBasePtsUs = it }
                        offsetUs = -base
                        ptsOffsetByTrack[trackIndex] = offsetUs
                        maxRawPtsByTrack[trackIndex] = rawPtsUs
                    } else if (maxRaw != null && prevOut != null) {
                        val backwardFromMax = rawPtsUs - maxRaw
                        if (backwardFromMax < -2_000_000L || backwardFromMax > 30_000_000L) {
                            val stepUs = if (isAudio) 23_220L else 40_000L
                            offsetUs = (prevOut + stepUs) - rawPtsUs
                            ptsOffsetByTrack[trackIndex] = offsetUs
                            maxRawPtsByTrack[trackIndex] = rawPtsUs
                        } else if (rawPtsUs > maxRaw) {
                            maxRawPtsByTrack[trackIndex] = rawPtsUs
                        }
                    }

                    var outPtsUs = (rawPtsUs + offsetUs).coerceAtLeast(0L)
                    if (isAudio) {
                        if (prevOut != null && outPtsUs <= prevOut) {
                            outPtsUs = prevOut + 1_000L
                        }
                        lastOutPtsByTrack[trackIndex] = outPtsUs
                        writeNormalizedAdtsOrRaw(muxer, dstTrack, buffer, sampleSize, outPtsUs, flags, info)
                    } else {
                        if (prevOut == null || outPtsUs > prevOut) {
                            lastOutPtsByTrack[trackIndex] = outPtsUs
                        }
                        info.size = sampleSize
                        info.presentationTimeUs = outPtsUs
                        info.flags = flags
                        muxer.writeSampleData(dstTrack, buffer, info)
                    }
                    writtenBytes += sampleSize
                    if (totalSizeBytes > 0L) {
                        val now = System.currentTimeMillis()
                        if (now - lastProgressMs >= 250L) {
                            lastProgressMs = now
                            val currentRead = bytesReadProvider?.invoke() ?: writtenBytes
                            val pct = ((currentRead * 100L) / totalSizeBytes).toInt().coerceIn(1, 98)
                            if (pct != lastPct) {
                                lastPct = pct
                                onProgress(pct)
                            }
                        }
                    }
                }
                extractor.advance()
            }
            muxer.stop()
        } finally {
            runCatching { muxer.release() }
            runCatching { extractor.release() }
            runCatching { closeable?.close() }
        }
    }

    private fun pumpSingleTrack(
        extractor: MediaExtractor,
        muxer: MediaMuxer,
        dstTrack: Int,
        buffer: ByteBuffer,
        info: MediaCodec.BufferInfo,
        isAac: Boolean,
    ) {
        while (true) {
            info.offset = 0
            val size = extractor.readSampleData(buffer, 0)
            if (size < 0) break
            val pts = extractor.sampleTime
            val flags = extractor.sampleFlags
            if (isAac) {
                writeNormalizedAdtsOrRaw(muxer, dstTrack, buffer, size, pts, flags, info)
            } else {
                info.size = size
                info.presentationTimeUs = pts
                info.flags = flags
                muxer.writeSampleData(dstTrack, buffer, info)
            }
            extractor.advance()
        }
    }

    /**
     * Strips 7/9-byte ADTS header when AAC packets carry ADTS framing inside TS streams.
     */
    private fun writeNormalizedAdtsOrRaw(
        muxer: MediaMuxer,
        dstTrack: Int,
        buffer: ByteBuffer,
        sampleSize: Int,
        ptsUs: Long,
        flags: Int,
        info: MediaCodec.BufferInfo,
    ) {
        if (sampleSize >= 7) {
            val b0 = buffer.get(0).toInt() and 0xFF
            val b1 = buffer.get(1).toInt() and 0xFF
            if (b0 == 0xFF && (b1 and 0xF0) == 0xF0) {
                val protectionAbsent = (b1 and 0x01) != 0
                val headerSize = if (protectionAbsent) 7 else 9
                if (sampleSize > headerSize) {
                    info.offset = headerSize
                    info.size = sampleSize - headerSize
                    info.presentationTimeUs = ptsUs
                    info.flags = flags
                    muxer.writeSampleData(dstTrack, buffer, info)
                    return
                }
            }
        }
        info.offset = 0
        info.size = sampleSize
        info.presentationTimeUs = ptsUs
        info.flags = flags
        muxer.writeSampleData(dstTrack, buffer, info)
    }

    /**
     * Synthesizes a 2-byte AudioSpecificConfig csd-0 when missing on AAC audio formats.
     */
    private fun ensureAacCsd0(format: MediaFormat): MediaFormat {
        val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
        if (mime != MediaFormat.MIMETYPE_AUDIO_AAC || format.containsKey("csd-0")) {
            return format
        }
        val sampleRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) format.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 44100
        val channels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 2
        val freqIdx = when (sampleRate) {
            96000 -> 0
            88200 -> 1
            64000 -> 2
            48000 -> 3
            44100 -> 4
            32000 -> 5
            24000 -> 6
            22050 -> 7
            16000 -> 8
            12000 -> 9
            11025 -> 10
            8000 -> 11
            else -> 4
        }
        val audioObjectType = 2 // AAC-LC
        val csd0 = ByteBuffer.allocate(2)
        csd0.put(((audioObjectType shl 3) or (freqIdx shr 1)).toByte())
        csd0.put((((freqIdx and 1) shl 7) or (channels shl 3)).toByte())
        csd0.flip()
        format.setByteBuffer("csd-0", csd0)
        return format
    }

    private fun mergeFilesBuffered(
        inputs: List<File>,
        output: File,
        stripTsPrefix: Boolean = false,
        onProgress: (Int) -> Unit = {},
    ) {
        val buf = ByteArray(IO_BUFFER_BYTES)
        val totalCount = inputs.size.coerceAtLeast(1)
        var lastPct = -1
        BufferedOutputStream(FileOutputStream(output), IO_BUFFER_BYTES).use { out ->
            inputs.forEachIndexed { idx, file ->
                val pct = (((idx + 1) * 100) / totalCount).coerceIn(1, 99)
                if (pct != lastPct) {
                    lastPct = pct
                    onProgress(pct)
                }
                if (!stripTsPrefix) {
                    BufferedInputStream(FileInputStream(file), IO_BUFFER_BYTES).use { inp ->
                        while (true) {
                            val read = inp.read(buf)
                            if (read <= 0) break
                            out.write(buf, 0, read)
                        }
                    }
                } else {
                    val slice = findTsPayloadSlice(file)
                    if (slice.length <= 0L) return@forEachIndexed
                    RandomAccessFile(file, "r").use { raf ->
                        raf.seek(slice.startOffset)
                        var remaining = slice.length
                        var firstChunk = true
                        while (remaining > 0L) {
                            val toRead = minOf(remaining, buf.size.toLong()).toInt()
                            val read = raf.read(buf, 0, toRead)
                            if (read <= 0) break
                            if (firstChunk && slice.patchFirstByteTo0x47) {
                                buf[0] = 0x47.toByte()
                            }
                            firstChunk = false
                            out.write(buf, 0, read)
                            remaining -= read
                        }
                    }
                }
            }
        }
    }

    private fun copyFileBuffered(src: File, dst: File) {
        dst.parentFile?.mkdirs()
        val buf = ByteArray(IO_BUFFER_BYTES)
        BufferedInputStream(FileInputStream(src), IO_BUFFER_BYTES).use { inp ->
            BufferedOutputStream(FileOutputStream(dst), IO_BUFFER_BYTES).use { out ->
                while (true) {
                    val read = inp.read(buf)
                    if (read <= 0) break
                    out.write(buf, 0, read)
                }
            }
        }
    }
}
