package com.zweb.browser.service

import android.media.MediaCodec
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.util.Log
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer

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
            RandomAccessFile(segmentFiles[segIdx], "r").use { raf ->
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
            }
            segIdx++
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

    override fun close() = Unit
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

    fun remuxSegmentsToMp4(segmentPaths: List<String>, outputMp4Path: String, scratchDir: File? = null) {
        val files = segmentPaths.map(::File).filter { it.exists() && it.length() > 0L }
        require(files.isNotEmpty()) { "No downloaded segments found to mux" }

        val outFile = File(outputMp4Path)
        outFile.parentFile?.mkdirs()

        if (outputMp4Path.endsWith(".ts", ignoreCase = true)) {
            mergeFilesBuffered(files, outFile, stripTsPrefix = !isFmp4File(files.first()))
            return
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
                    mergeFilesBuffered(files, mergedFmp4, stripTsPrefix = false)
                    val remuxOk = runCatching {
                        muxFromExtractor(outFile = scratchMp4) { extractor ->
                            extractor.setDataSource(mergedFmp4.absolutePath)
                            null
                        }
                    }.isSuccess
                    if (remuxOk && scratchMp4.exists() && scratchMp4.length() > 0L) {
                        if (scratchMp4.absolutePath != outFile.absolutePath) {
                            copyFileBuffered(scratchMp4, outFile)
                        }
                    } else {
                        copyFileBuffered(mergedFmp4, outFile)
                    }
                } finally {
                    mergedFmp4.delete()
                }
                return
            }

            val directRes = runCatching {
                val ds = SegmentedTsMediaDataSource(files)
                muxFromExtractor(outFile = scratchMp4) { extractor ->
                    extractor.setDataSource(ds)
                    ds
                }
            }
            directRes.exceptionOrNull()?.let { directErr ->
                Log.w("ZBrowserDownload", "Direct segmented mux failed, falling back to merged TS", directErr)
                val mergedTs = File(scratchDir ?: outFile.parentFile!!, "merged_${System.currentTimeMillis()}.ts")
                try {
                    mergeFilesBuffered(files, mergedTs, stripTsPrefix = true)
                    muxFromExtractor(outFile = scratchMp4) { extractor ->
                        extractor.setDataSource(mergedTs.absolutePath)
                        null
                    }
                } finally {
                    mergedTs.delete()
                }
            }

            if (scratchMp4.absolutePath != outFile.absolutePath) {
                copyFileBuffered(scratchMp4, outFile)
            }
        } finally {
            if (scratchMp4.absolutePath != outFile.absolutePath) {
                scratchMp4.delete()
            }
        }
    }

    fun muxVideoAndAudioToMp4(videoPath: String, audioPath: String, outputMp4Path: String) {
        val outFile = File(outputMp4Path)
        outFile.parentFile?.mkdirs()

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
        configureSource: (MediaExtractor) -> AutoCloseable?,
    ) {
        val extractor = MediaExtractor()
        var closeable: AutoCloseable? = null
        val muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val trackMap = HashMap<Int, Int>()
        val audioTracks = HashSet<Int>()
        val lastAudioPtsByTrack = HashMap<Int, Long>()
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
                    var ptsUs = extractor.sampleTime.coerceAtLeast(0L)
                    val flags = extractor.sampleFlags
                    if (audioTracks.contains(trackIndex)) {
                        val prev = lastAudioPtsByTrack[trackIndex]
                        if (prev != null && ptsUs <= prev) {
                            ptsUs = prev + 1L
                        }
                        lastAudioPtsByTrack[trackIndex] = ptsUs
                        writeNormalizedAdtsOrRaw(muxer, dstTrack, buffer, sampleSize, ptsUs, flags, info)
                    } else {
                        info.size = sampleSize
                        info.presentationTimeUs = ptsUs
                        info.flags = flags
                        muxer.writeSampleData(dstTrack, buffer, info)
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

    private fun mergeFilesBuffered(inputs: List<File>, output: File, stripTsPrefix: Boolean = false) {
        val buf = ByteArray(IO_BUFFER_BYTES)
        BufferedOutputStream(FileOutputStream(output), IO_BUFFER_BYTES).use { out ->
            inputs.forEach { file ->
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
                    if (slice.length <= 0L) return@forEach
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
