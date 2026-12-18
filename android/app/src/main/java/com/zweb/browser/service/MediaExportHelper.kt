package com.zweb.browser.service

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import com.zweb.browser.network.CronetHttpClient
import java.io.File

object MediaExportHelper {
    private const val MAX_IMAGE_BYTES = 25 * 1024 * 1024

    fun resolveVideoMimeType(file: File): String {
        val ext = file.extension.lowercase()
        return when (ext) {
            "mp4", "m4v" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "webm" -> "video/webm"
            "ts", "m2ts" -> "video/mp2t"
            "mov" -> "video/quicktime"
            else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "video/*"
        }
    }

    fun exportVideoToGallery(
        context: Context,
        sourceFile: File,
        displayName: String,
    ): Result<String> = runCatching {
        if (!sourceFile.exists() || !sourceFile.isFile) {
            error("本地视频文件不存在")
        }
        val ext = sourceFile.extension.ifBlank { "mp4" }
        val baseTitle = sanitizeFileName(displayName.ifBlank { sourceFile.nameWithoutExtension })
        val finalName = if (baseTitle.endsWith(".$ext", ignoreCase = true)) baseTitle else "$baseTitle.$ext"
        val mime = resolveVideoMimeType(sourceFile)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, finalName)
                put(MediaStore.Video.Media.MIME_TYPE, mime)
                put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/KinoBrowser")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                ?: error("无法写入系统媒体库")
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    sourceFile.inputStream().use { input -> input.copyTo(out, 64 * 1024) }
                } ?: error("无法打开相册输出流")
                values.clear()
                values.put(MediaStore.Video.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            } catch (e: Throwable) {
                runCatching { resolver.delete(uri, null, null) }
                throw e
            }
            "Movies/KinoBrowser/$finalName"
        } else {
            @Suppress("DEPRECATION")
            val moviesDir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES),
                "KinoBrowser",
            )
            if (!moviesDir.exists()) moviesDir.mkdirs()
            val target = uniqueFile(moviesDir, finalName)
            sourceFile.inputStream().use { input ->
                target.outputStream().use { output -> input.copyTo(output, 64 * 1024) }
            }
            target.absolutePath
        }
    }

    fun shareLocalMedia(
        context: Context,
        sourceFile: File,
        title: String,
    ): Result<Unit> = runCatching {
        if (!sourceFile.exists() || !sourceFile.isFile) error("本地文件不存在")
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", sourceFile)
        val mime = resolveVideoMimeType(sourceFile)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, title.ifBlank { sourceFile.nameWithoutExtension })
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(intent, "分享视频").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }

    fun openWithExternalPlayer(
        context: Context,
        sourceFile: File,
    ): Result<Unit> = runCatching {
        if (!sourceFile.exists() || !sourceFile.isFile) error("本地文件不存在")
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", sourceFile)
        val mime = resolveVideoMimeType(sourceFile)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val chooser = Intent.createChooser(intent, "用其他播放器打开").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }

    fun saveImageToGallery(
        context: Context,
        imageUrl: String,
        referer: String,
        userAgent: String,
        cookie: String,
    ): Result<String> = runCatching {
        val trimmed = imageUrl.trim()
        val bytes: ByteArray
        val mime: String
        val ext: String
        when {
            trimmed.startsWith("data:image/", ignoreCase = true) -> {
                val comma = trimmed.indexOf(',')
                if (comma < 0) error("无效的 data 图片")
                val meta = trimmed.substring(5, comma)
                val mimeRaw = meta.substringBefore(';').lowercase().ifBlank { "image/png" }
                val payload = trimmed.substring(comma + 1)
                bytes = if (meta.contains(";base64", ignoreCase = true)) {
                    Base64.decode(payload, Base64.DEFAULT)
                } else {
                    Uri.decode(payload).toByteArray()
                }
                if (bytes.size > MAX_IMAGE_BYTES) error("图片超过 25 MB 限制")
                mime = mimeRaw
                ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mimeRaw) ?: "png"
            }
            trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true) -> {
                val (fetched, ct) = CronetHttpClient.fetchBytesWithRedirects(
                    startUrl = trimmed,
                    referer = referer,
                    origin = "",
                    userAgent = userAgent,
                    cookie = cookie,
                    timeoutMs = 15_000,
                    maxBytes = MAX_IMAGE_BYTES,
                )
                bytes = fetched
                val ctClean = ct.substringBefore(';').trim().lowercase()
                mime = if (ctClean.startsWith("image/")) ctClean else "image/jpeg"
                ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)
                    ?: Uri.parse(trimmed).lastPathSegment?.substringAfterLast('.', "")
                        ?.lowercase()?.takeIf { it in setOf("jpg", "jpeg", "png", "webp", "gif") }
                    ?: "jpg"
            }
            else -> error("仅支持保存 http(s) 或 data 图片")
        }

        val fileName = "kino_img_${System.currentTimeMillis()}.$ext"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, mime)
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/KinoBrowser")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: error("无法写入系统相册")
            try {
                resolver.openOutputStream(uri)?.use { it.write(bytes) } ?: error("无法写入图片流")
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            } catch (e: Throwable) {
                runCatching { resolver.delete(uri, null, null) }
                throw e
            }
        } else {
            @Suppress("DEPRECATION")
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                "KinoBrowser",
            )
            if (!dir.exists()) dir.mkdirs()
            uniqueFile(dir, fileName).writeBytes(bytes)
        }
        fileName
    }

    fun resolveGenericMimeType(file: File, explicitMime: String = ""): String {
        val ext = file.extension.lowercase()
        if (ext == "apk") return "application/vnd.android.package-archive"
        val cleanExplicit = explicitMime.substringBefore(';').trim()
        if (cleanExplicit.isNotBlank() && !cleanExplicit.equals("application/octet-stream", ignoreCase = true)) {
            return cleanExplicit
        }
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*"
    }

    fun exportFileToPublicDownloads(
        context: Context,
        sourceFile: File,
        displayName: String,
        mimeType: String,
    ): Result<String> = runCatching {
        if (!sourceFile.exists() || !sourceFile.isFile) {
            error("本地文件不存在")
        }
        val finalName = sanitizeFileName(displayName.ifBlank { sourceFile.name })
        val resolvedMime = resolveGenericMimeType(sourceFile, mimeType)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, finalName)
                put(MediaStore.Downloads.MIME_TYPE, resolvedMime)
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/KinoBrowser")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: error("无法写入系统下载目录")
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    sourceFile.inputStream().use { input -> input.copyTo(out, 64 * 1024) }
                } ?: error("无法打开下载输出流")
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            } catch (e: Throwable) {
                runCatching { resolver.delete(uri, null, null) }
                throw e
            }
            "Download/KinoBrowser/$finalName"
        } else {
            @Suppress("DEPRECATION")
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "KinoBrowser",
            )
            if (!dir.exists()) dir.mkdirs()
            val target = uniqueFile(dir, finalName)
            sourceFile.inputStream().use { input ->
                target.outputStream().use { output -> input.copyTo(output, 64 * 1024) }
            }
            target.absolutePath
        }
    }

    fun openGenericFile(
        context: Context,
        file: File,
        explicitMime: String = "",
    ): Result<Unit> = runCatching {
        if (!file.exists() || !file.isFile) error("本地文件不存在")
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val mime = resolveGenericMimeType(file, explicitMime)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val chooser = Intent.createChooser(intent, "打开文件").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }

    fun shareGenericFile(
        context: Context,
        file: File,
        explicitMime: String = "",
    ): Result<Unit> = runCatching {
        if (!file.exists() || !file.isFile) error("本地文件不存在")
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val mime = resolveGenericMimeType(file, explicitMime)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, file.name)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(intent, "分享文件").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }

    fun saveBitmapToGallery(
        context: Context,
        bitmap: Bitmap,
        fileName: String,
    ): Result<String> = runCatching {
        val cleanName = sanitizeFileName(fileName.removeSuffix(".png")) + ".png"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, cleanName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/KinoBrowser")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: error("无法创建相册图片")
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                        error("图片编码失败")
                    }
                } ?: error("无法写入相册输出流")
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            } catch (e: Throwable) {
                runCatching { resolver.delete(uri, null, null) }
                throw e
            }
            "Pictures/KinoBrowser/$cleanName"
        } else {
            @Suppress("DEPRECATION")
            val picturesDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
            val fallbackDir = File(context.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: context.filesDir, "screenshots")
            val dir = File(picturesDir, "KinoBrowser")
            val targetDir = if ((dir.exists() || dir.mkdirs()) && dir.canWrite()) dir else fallbackDir.apply { mkdirs() }
            val outFile = uniqueFile(targetDir, cleanName)
            outFile.outputStream().use { out ->
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                    error("图片编码失败")
                }
            }
            outFile.absolutePath
        }
    }

    private fun sanitizeFileName(raw: String): String {
        val cleaned = raw.trim().replace(Regex("""[\\/:*?"<>|\r\n]+"""), "_").trim('.')
        return cleaned.take(120).ifBlank { "kino_${System.currentTimeMillis()}" }
    }

    private fun uniqueFile(dir: File, fileName: String): File {
        var candidate = File(dir, fileName)
        if (!candidate.exists()) return candidate
        val stem = candidate.nameWithoutExtension
        val ext = candidate.extension
        var idx = 1
        while (candidate.exists() && idx < 999) {
            val next = if (ext.isNotBlank()) "$stem ($idx).$ext" else "$stem ($idx)"
            candidate = File(dir, next)
            idx++
        }
        return candidate
    }
}
