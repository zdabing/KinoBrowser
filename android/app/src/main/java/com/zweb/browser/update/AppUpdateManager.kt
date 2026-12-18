package com.zweb.browser.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.zweb.browser.BuildConfig
import com.zweb.browser.model.ApkInspectionResult
import com.zweb.browser.model.AppUpdateInfo
import com.zweb.browser.model.AppUpdateManifest
import com.zweb.browser.model.GitHubReleaseDto
import com.zweb.browser.network.CronetHttpClient
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.net.URI
import java.security.MessageDigest
import java.util.Locale
import kotlinx.serialization.json.Json

object AppUpdateManager {
    const val GITHUB_REPO = "zdabing/KinoBrowser"
    const val LATEST_UPDATE_JSON_URL = "https://github.com/$GITHUB_REPO/releases/latest/download/update.json"
    const val LATEST_RELEASE_API_URL = "https://api.github.com/repos/$GITHUB_REPO/releases/latest"
    const val AUTO_CHECK_INTERVAL_MS = 24L * 60L * 60L * 1000L

    private val json = Json {
        ignoreUnknownKeys = true
    }

    private val allowedDownloadHosts = setOf(
        "github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com",
        "github-releases.githubusercontent.com",
    )

    private val sha256HexRegex = Regex("^[0-9a-fA-F]{64}$")
    private val releaseNotesShaRegex = Regex("""(?i)SHA-?256[^\r\n`]*`?([0-9a-f]{64})""")

    sealed interface CheckResult {
        data class UpdateAvailable(val info: AppUpdateInfo) : CheckResult
        data object UpToDate : CheckResult
    }

    fun compareVersions(remote: String, current: String): Int {
        val (rCore, rSuffix) = splitVersion(remote)
        val (cCore, cSuffix) = splitVersion(current)
        val maxLen = maxOf(rCore.size, cCore.size)
        for (i in 0 until maxLen) {
            val rv = rCore.getOrElse(i) { 0 }
            val cv = cCore.getOrElse(i) { 0 }
            if (rv != cv) return rv.compareTo(cv)
        }
        if (rSuffix.isEmpty() && cSuffix.isNotEmpty()) return 1
        if (rSuffix.isNotEmpty() && cSuffix.isEmpty()) return -1
        return 0
    }

    private fun splitVersion(raw: String): Pair<List<Int>, String> {
        val cleaned = raw.trim().removePrefix("v").removePrefix("V")
        val dashIdx = cleaned.indexOf('-')
        val coreStr = if (dashIdx >= 0) cleaned.substring(0, dashIdx) else cleaned
        val suffix = if (dashIdx >= 0) cleaned.substring(dashIdx + 1).trim() else ""
        val parts = coreStr.split('.')
            .map { part ->
                val digits = part.takeWhile { it.isDigit() }
                digits.toIntOrNull() ?: 0
            }
            .ifEmpty { listOf(0) }
        return parts to suffix
    }

    fun isAllowedDownloadUrl(url: String): Boolean {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return false
        return runCatching {
            val uri = URI(trimmed)
            val scheme = uri.scheme?.lowercase(Locale.US).orEmpty()
            val host = uri.host?.lowercase(Locale.US).orEmpty()
            scheme == "https" && (host in allowedDownloadHosts || host.endsWith(".githubusercontent.com"))
        }.getOrDefault(false)
    }

    fun extractSha256FromReleaseNotes(notes: String): String {
        if (notes.isBlank()) return ""
        return releaseNotesShaRegex.find(notes)
            ?.groupValues
            ?.getOrNull(1)
            ?.lowercase(Locale.US)
            .orEmpty()
    }

    fun parseUpdateManifestJson(rawJson: String): AppUpdateInfo? {
        val manifest = runCatching { json.decodeFromString<AppUpdateManifest>(rawJson) }.getOrNull() ?: return null
        val version = manifest.versionName.trim().removePrefix("v").removePrefix("V")
        if (version.isEmpty() || !isAllowedDownloadUrl(manifest.apkUrl)) return null
        val sha = manifest.sha256.trim().takeIf { sha256HexRegex.matches(it) }?.lowercase(Locale.US).orEmpty()
        val tag = manifest.tag.trim().ifBlank { "v$version" }
        val apkName = manifest.apkName.trim().ifBlank { "KinoBrowser-v$version-${manifest.abi.ifBlank { "arm64-v8a" }}.apk" }
        val releaseUrl = manifest.releaseUrl.trim().takeIf { isAllowedDownloadUrl(it) }
            ?: "https://github.com/$GITHUB_REPO/releases/tag/$tag"
        return AppUpdateInfo(
            versionName = version,
            versionCode = manifest.versionCode,
            tag = tag,
            apkName = apkName,
            apkUrl = manifest.apkUrl.trim(),
            releaseUrl = releaseUrl,
            sha256 = sha,
            sizeBytes = manifest.sizeBytes.coerceAtLeast(0L),
            signingMode = manifest.signingMode.trim().lowercase(Locale.US),
            publishedAt = manifest.publishedAt.trim(),
            changelog = manifest.changelog.trim(),
        )
    }

    fun parseGitHubReleaseJson(
        rawJson: String,
        preferredAbis: List<String> = listOf("arm64-v8a"),
    ): AppUpdateInfo? {
        val release = runCatching { json.decodeFromString<GitHubReleaseDto>(rawJson) }.getOrNull() ?: return null
        if (release.draft || release.prerelease) return null
        val apkAssets = release.assets.filter {
            it.name.endsWith(".apk", ignoreCase = true) && isAllowedDownloadUrl(it.browserDownloadUrl)
        }
        if (apkAssets.isEmpty()) return null
        val matchedAsset = preferredAbis.firstNotNullOfOrNull { abi ->
            apkAssets.firstOrNull { it.name.contains(abi, ignoreCase = true) }
        } ?: apkAssets.first()
        val tag = release.tagName.trim()
        val version = tag.removePrefix("v").removePrefix("V").ifBlank { return null }
        val releaseUrl = release.htmlUrl.trim().takeIf { isAllowedDownloadUrl(it) }
            ?: "https://github.com/$GITHUB_REPO/releases/tag/$tag"
        return AppUpdateInfo(
            versionName = version,
            versionCode = 0L,
            tag = tag,
            apkName = matchedAsset.name,
            apkUrl = matchedAsset.browserDownloadUrl.trim(),
            releaseUrl = releaseUrl,
            sha256 = extractSha256FromReleaseNotes(release.body),
            sizeBytes = matchedAsset.size.coerceAtLeast(0L),
            signingMode = if (release.body.contains("Debug fallback signing", ignoreCase = true)) "debug" else "",
            publishedAt = release.publishedAt.trim(),
            changelog = release.body.trim(),
        )
    }

    fun computeFileSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        FileInputStream(file).use { input ->
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                digest.update(buf, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun formatFileSize(bytes: Long): String {
        if (bytes <= 0L) return "未知大小"
        val kb = bytes / 1024.0
        val mb = kb / 1024.0
        return when {
            mb >= 1.0 -> String.format(Locale.US, "%.1f MB", mb)
            kb >= 1.0 -> String.format(Locale.US, "%.0f KB", kb)
            else -> "$bytes B"
        }
    }

    fun fetchLatestUpdate(
        currentVersionName: String,
        preferredAbis: List<String> = Build.SUPPORTED_ABIS.toList(),
    ): CheckResult {
        val ua = "KinoBrowser/$currentVersionName (Android)"
        var lastError: Throwable? = null

        val manifestInfo = runCatching {
            val (raw, _) = CronetHttpClient.fetchTextWithRedirects(
                startUrl = LATEST_UPDATE_JSON_URL,
                referer = "",
                userAgent = ua,
                cookie = "",
                timeoutMs = 10_000,
                maxBytes = 2 * 1024 * 1024,
            )
            parseUpdateManifestJson(raw)
        }.onFailure {
            lastError = it
        }.getOrNull()

        val info = manifestInfo ?: runCatching {
            val (raw, _) = CronetHttpClient.fetchTextWithRedirects(
                startUrl = LATEST_RELEASE_API_URL,
                referer = "",
                userAgent = ua,
                cookie = "",
                timeoutMs = 10_000,
                maxBytes = 2 * 1024 * 1024,
                extraHeaders = mapOf("Accept" to "application/vnd.github+json"),
            )
            parseGitHubReleaseJson(raw, preferredAbis)
        }.onFailure {
            lastError = it
        }.getOrNull()

        if (info == null) {
            val detail = lastError?.message?.takeIf { it.isNotBlank() } ?: "无法连接 GitHub Releases"
            throw IOException("检查更新失败：$detail", lastError)
        }

        return if (compareVersions(info.versionName, currentVersionName) > 0) {
            CheckResult.UpdateAvailable(info)
        } else {
            CheckResult.UpToDate
        }
    }

    fun downloadAndVerifyApk(
        context: Context,
        info: AppUpdateInfo,
        shouldCancel: () -> Boolean,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
        onVerifying: () -> Unit,
    ): Pair<File, ApkInspectionResult> {
        if (!isAllowedDownloadUrl(info.apkUrl)) {
            throw IOException("更新包下载地址不受信任")
        }
        val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
        val safeVer = info.versionName.replace(Regex("[^0-9A-Za-z._-]"), "_")
        val targetFile = File(updatesDir, "KinoBrowser-v$safeVer.apk")

        val alreadyCached = targetFile.isFile && targetFile.length() > 0L && when {
            info.sha256.isNotBlank() -> runCatching {
                computeFileSha256(targetFile).equals(info.sha256, ignoreCase = true)
            }.getOrDefault(false)
            info.sizeBytes > 0L -> targetFile.length() == info.sizeBytes
            else -> false
        }

        if (!alreadyCached) {
            val tmpFile = File(updatesDir, "${targetFile.name}.tmp")
            tmpFile.delete()
            try {
                val ua = "KinoBrowser/${BuildConfig.VERSION_NAME} (Android)"
                val downloaded = CronetHttpClient.downloadFileWithRedirects(
                    startUrl = info.apkUrl,
                    destFile = tmpFile,
                    userAgent = ua,
                    idleTimeoutMs = 30_000,
                    shouldCancel = shouldCancel,
                    onProgress = onProgress,
                )
                if (downloaded <= 0L || !tmpFile.isFile || tmpFile.length() <= 0L) {
                    throw IOException("下载的安装包为空")
                }
                onVerifying()
                if (info.sizeBytes > 0L && tmpFile.length() != info.sizeBytes) {
                    throw IOException("安装包大小校验失败（期望 ${formatFileSize(info.sizeBytes)}，实际 ${formatFileSize(tmpFile.length())}）")
                }
                if (info.sha256.isNotBlank()) {
                    val actualSha = computeFileSha256(tmpFile)
                    if (!actualSha.equals(info.sha256, ignoreCase = true)) {
                        throw IOException("安装包 SHA-256 校验不匹配")
                    }
                }
                if (targetFile.exists()) targetFile.delete()
                if (!tmpFile.renameTo(targetFile)) {
                    tmpFile.copyTo(targetFile, overwrite = true)
                    tmpFile.delete()
                }
            } catch (t: Throwable) {
                tmpFile.delete()
                throw t
            }
        } else {
            onVerifying()
        }

        val inspection = inspectDownloadedApk(context, targetFile)
        if (!inspection.valid) {
            targetFile.delete()
            throw IOException(inspection.errorMessage ?: "安装包解析失败")
        }
        return targetFile to inspection
    }

    fun inspectDownloadedApk(context: Context, apkFile: File): ApkInspectionResult {
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            @Suppress("DEPRECATION")
            PackageManager.GET_SIGNATURES
        }

        val archiveInfo: PackageInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.PackageInfoFlags.of(flags.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageArchiveInfo(apkFile.absolutePath, flags)
        } ?: return ApkInspectionResult(valid = false, errorMessage = "安装包已损坏或无法解析")

        if (archiveInfo.packageName != context.packageName) {
            return ApkInspectionResult(
                valid = false,
                errorMessage = "安装包包名不匹配 (${archiveInfo.packageName})",
            )
        }

        val installedInfo: PackageInfo? = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(context.packageName, flags)
            }
        }.getOrNull()

        val archiveDigests = extractSigningSha256Digests(archiveInfo)
        val installedDigests = installedInfo?.let(::extractSigningSha256Digests).orEmpty()
        val signatureMismatch = archiveDigests.isNotEmpty() &&
            installedDigests.isNotEmpty() &&
            archiveDigests.intersect(installedDigests).isEmpty()

        val warning = if (signatureMismatch) {
            "新版本签名与当前已安装版本不同，可能无法直接覆盖安装，需先卸载旧版。"
        } else {
            null
        }

        return ApkInspectionResult(valid = true, signatureWarning = warning)
    }

    private fun extractSigningSha256Digests(info: PackageInfo): Set<String> {
        val sigs: Array<Signature>? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.signingInfo?.let { s ->
                if (s.hasMultipleSigners()) s.apkContentsSigners else s.signingCertificateHistory
            }
        } else {
            @Suppress("DEPRECATION")
            info.signatures
        }
        if (sigs.isNullOrEmpty()) return emptySet()
        return sigs.mapNotNull { sig ->
            runCatching {
                MessageDigest.getInstance("SHA-256")
                    .digest(sig.toByteArray())
                    .joinToString("") { "%02x".format(it) }
            }.getOrNull()
        }.toSet()
    }

    fun cleanupOldUpdateApks(context: Context, currentVersionName: String) {
        val updatesDir = File(context.cacheDir, "updates")
        if (!updatesDir.isDirectory) return
        updatesDir.listFiles()?.forEach { file ->
            val name = file.name
            if (name.endsWith(".tmp", ignoreCase = true)) {
                file.delete()
                return@forEach
            }
            if (name.startsWith("KinoBrowser-v") && name.endsWith(".apk", ignoreCase = true)) {
                val ver = name.removePrefix("KinoBrowser-v").removeSuffix(".apk")
                if (compareVersions(ver, currentVersionName) <= 0) {
                    file.delete()
                }
            }
        }
    }

    fun canRequestPackageInstalls(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    fun buildUnknownSourcesSettingsIntent(context: Context): Intent {
        return Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}"),
        )
    }

    fun launchApkInstall(context: Context, apkFile: File) {
        val uri = FileProvider.getUriForFile(
            context,
            "${BuildConfig.APPLICATION_ID}.fileprovider",
            apkFile,
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}
