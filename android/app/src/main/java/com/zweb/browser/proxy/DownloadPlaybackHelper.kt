package com.zweb.browser.proxy

import java.io.File
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.math.ceil
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class PlaybackSegmentEntry(
    val index: Int = 0,
    val file: String = "",
    val url: String = "",
    val durationSecs: Double = 0.0,
    val byteRange: String? = null,
    val keyUri: String? = null,
    val keyIvHex: String? = null,
)

@Serializable
data class HlsPlaybackManifest(
    val version: Int = 1,
    val mediaSequence: Long = 0L,
    val targetDurationSecs: Double = 0.0,
    val isLive: Boolean = false,
    val segExt: String = "ts",
    val initSegmentFile: String? = null,
    val initSegmentUrl: String? = null,
    val initByteRange: String? = null,
    val keysHex: Map<String, String> = emptyMap(),
    val segments: List<PlaybackSegmentEntry> = emptyList(),
)

@Serializable
data class DirectFileStateJson(
    val url: String = "",
    val etag: String? = null,
    val lastModified: String? = null,
    val total: Long? = null,
)

data class HttpByteRange(
    val start: Long,
    val end: Long,
    val isRangeRequest: Boolean,
)

object DownloadPlaybackHelper {
    private val json = Json { ignoreUnknownKeys = true }

    fun parseHlsPlaybackManifest(file: File): HlsPlaybackManifest? {
        if (!file.isFile || file.length() <= 0L) return null
        return runCatching {
            val parsed = json.decodeFromString<HlsPlaybackManifest>(file.readText(Charsets.UTF_8))
            parsed.takeIf { it.segments.isNotEmpty() }
        }.getOrNull()
    }

    fun readDirectFileTotalBytes(stateFile: File): Long? {
        if (!stateFile.isFile || stateFile.length() <= 0L) return null
        return runCatching {
            val st = json.decodeFromString<DirectFileStateJson>(stateFile.readText(Charsets.UTF_8))
            st.total?.takeIf { it > 0L }
        }.getOrNull()
    }

    fun buildLocalHlsPlaylist(
        manifest: HlsPlaybackManifest,
        baseUrlPrefix: String,
        authToken: String,
    ): String {
        val cleanPrefix = baseUrlPrefix.trimEnd('/')
        val maxSegDur = manifest.segments.maxOfOrNull { it.durationSecs } ?: 0.0
        val targetBase = maxOf(manifest.targetDurationSecs, maxSegDur, 1.0)
        val targetDuration = ceil(targetBase).toInt().coerceAtLeast(1)
        val segExt = manifest.segExt.ifBlank { "ts" }

        val sb = StringBuilder()
        sb.append("#EXTM3U\n")
        sb.append("#EXT-X-VERSION:6\n")
        sb.append("#EXT-X-TARGETDURATION:").append(targetDuration).append('\n')
        sb.append("#EXT-X-MEDIA-SEQUENCE:").append(manifest.mediaSequence).append('\n')
        sb.append("#EXT-X-PLAYLIST-TYPE:VOD\n")
        if (!manifest.initSegmentFile.isNullOrBlank()) {
            sb.append("#EXT-X-MAP:URI=\"")
                .append(cleanPrefix)
                .append("/init.mp4?tok=")
                .append(authToken)
                .append("\"\n")
        }
        for (seg in manifest.segments) {
            val dur = if (seg.durationSecs > 0.0) seg.durationSecs else 4.0
            sb.append("#EXTINF:")
                .append(String.format(Locale.US, "%.3f", dur))
                .append(",\n")
            sb.append(cleanPrefix)
                .append("/seg/")
                .append(seg.index)
                .append('.')
                .append(segExt)
                .append("?tok=")
                .append(authToken)
                .append('\n')
        }
        sb.append("#EXT-X-ENDLIST\n")
        return sb.toString()
    }

    fun parseHttpRangeHeader(rangeHeader: String?, totalBytes: Long): HttpByteRange? {
        if (totalBytes <= 0L) return null
        val trimmed = rangeHeader?.trim().orEmpty()
        if (trimmed.isEmpty()) {
            return HttpByteRange(start = 0L, end = totalBytes - 1L, isRangeRequest = false)
        }
        if (!trimmed.startsWith("bytes=", ignoreCase = true)) return null
        val spec = trimmed.substringAfter('=').trim()
        // Multi-range requests are not supported here.
        if (spec.isEmpty() || spec.contains(',')) return null
        val dashIdx = spec.indexOf('-')
        if (dashIdx < 0) return null
        val startStr = spec.substring(0, dashIdx).trim()
        val endStr = spec.substring(dashIdx + 1).trim()

        if (startStr.isEmpty()) {
            val suffixLen = endStr.toLongOrNull() ?: return null
            if (suffixLen <= 0L) return null
            val start = (totalBytes - suffixLen).coerceAtLeast(0L)
            return HttpByteRange(start = start, end = totalBytes - 1L, isRangeRequest = true)
        }

        val start = startStr.toLongOrNull() ?: return null
        if (start < 0L || start >= totalBytes) return null
        val end = if (endStr.isEmpty()) {
            totalBytes - 1L
        } else {
            val parsedEnd = endStr.toLongOrNull() ?: return null
            if (parsedEnd < start) return null
            minOf(parsedEnd, totalBytes - 1L)
        }
        return HttpByteRange(start = start, end = end, isRangeRequest = true)
    }

    /**
     * Parses HLS BYTERANGE spec "length@offset" into Pair(offset, length).
     */
    fun parseByteRangeSpec(spec: String?): Pair<Long, Long>? {
        val trimmed = spec?.trim().orEmpty()
        val atIdx = trimmed.indexOf('@')
        if (atIdx <= 0 || atIdx >= trimmed.lastIndex) return null
        val length = trimmed.substring(0, atIdx).trim().toLongOrNull() ?: return null
        val offset = trimmed.substring(atIdx + 1).trim().toLongOrNull() ?: return null
        if (length <= 0L || offset < 0L) return null
        return offset to length
    }

    fun decodeHexBytes(hex: String): ByteArray? {
        val cleaned = hex.trim()
        if (cleaned.isEmpty() || cleaned.length % 2 != 0) return null
        val out = ByteArray(cleaned.length / 2)
        for (i in out.indices) {
            val hi = cleaned[i * 2].digitToIntOrNull(16) ?: return null
            val lo = cleaned[i * 2 + 1].digitToIntOrNull(16) ?: return null
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }

    fun decryptAes128Cbc(
        ciphertext: ByteArray,
        key: ByteArray,
        ivHex: String?,
        mediaSequence: Long,
    ): ByteArray {
        require(key.size == 16) { "AES-128 key must be 16 bytes, got ${key.size}" }
        if (ciphertext.isEmpty()) return ByteArray(0)
        val iv = parseIv(ivHex, mediaSequence)
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        return cipher.doFinal(ciphertext)
    }

    private fun parseIv(ivHex: String?, mediaSequence: Long): ByteArray {
        if (!ivHex.isNullOrBlank()) {
            val trimmed = ivHex.trim()
            val cleaned = when {
                trimmed.startsWith("0x", ignoreCase = true) -> trimmed.substring(2)
                else -> trimmed
            }
            val padded = if (cleaned.length < 32) cleaned.padStart(32, '0') else cleaned
            require(padded.length == 32) { "Invalid AES-128 IV hex length: $ivHex" }
            return decodeHexBytes(padded)
                ?: throw IllegalArgumentException("Invalid AES-128 IV hex character in: $ivHex")
        }
        val iv = ByteArray(16)
        var seq = mediaSequence.coerceAtLeast(0L)
        for (i in 15 downTo 8) {
            iv[i] = (seq and 0xffL).toByte()
            seq = seq ushr 8
        }
        return iv
    }

    private fun isFmp4Header(buf: ByteArray): Boolean {
        if (buf.size < 8) return false
        val b4 = buf[4].toInt().toChar()
        val b5 = buf[5].toInt().toChar()
        val b6 = buf[6].toInt().toChar()
        val b7 = buf[7].toInt().toChar()
        val box = "$b4$b5$b6$b7"
        return box == "ftyp" || box == "styp" || box == "moov" || box == "moof" ||
            box == "sidx" || box == "ssix" || box == "uuid" || box == "free" || box == "skip"
    }

    fun findTsSyncOffset(buf: ByteArray): Int? {
        if (isFmp4Header(buf)) return null
        if (buf.size > 376 &&
            buf[0] != 0x47.toByte() &&
            buf[188] == 0x47.toByte() &&
            buf[376] == 0x47.toByte()
        ) {
            return 0
        }
        val limit = minOf(buf.size, 65_536)
        for (i in 0 until limit) {
            if (buf[i] != 0x47.toByte()) continue
            val matched = when {
                i + 564 < buf.size ->
                    buf[i + 188] == 0x47.toByte() &&
                        buf[i + 376] == 0x47.toByte() &&
                        buf[i + 564] == 0x47.toByte()
                i + 376 < buf.size ->
                    buf[i + 188] == 0x47.toByte() && buf[i + 376] == 0x47.toByte()
                i + 188 < buf.size -> buf[i + 188] == 0x47.toByte()
                else -> i == 0 && buf.size >= 4
            }
            if (matched) return i
        }
        return null
    }

    fun stripDisguisedTsPrefix(bytes: ByteArray): ByteArray {
        if (isFmp4Header(bytes)) return bytes
        if (bytes.isNotEmpty() &&
            bytes[0] != 0x47.toByte() &&
            bytes.size > 376 &&
            bytes[188] == 0x47.toByte() &&
            bytes[376] == 0x47.toByte()
        ) {
            val aligned = (bytes.size / 188) * 188
            val copy = bytes.copyOf(aligned)
            copy[0] = 0x47.toByte()
            return copy
        }
        val offset = findTsSyncOffset(bytes) ?: return bytes
        val rem = bytes.size - offset
        val aligned = if (rem >= 376) (rem / 188) * 188 else rem
        return if (offset > 0 || aligned != bytes.size) {
            bytes.copyOfRange(offset, offset + aligned)
        } else {
            bytes
        }
    }

    fun isSafeSingleSegmentName(name: String): Boolean {
        if (name.isBlank()) return false
        if (name.contains('/') || name.contains('\\') || name.contains("..")) return false
        return true
    }
}
