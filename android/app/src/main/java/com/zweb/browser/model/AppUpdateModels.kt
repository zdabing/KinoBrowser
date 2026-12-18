package com.zweb.browser.model

import java.io.File
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class AppUpdateManifest(
    val versionName: String = "",
    val versionCode: Long = 0L,
    val tag: String = "",
    val abi: String = "arm64-v8a",
    val apkName: String = "",
    val apkUrl: String = "",
    val releaseUrl: String = "",
    val sha256: String = "",
    val sizeBytes: Long = 0L,
    val signingMode: String = "",
    val publishedAt: String = "",
    val changelog: String = "",
)

@Serializable
data class GitHubAssetDto(
    val name: String = "",
    @SerialName("browser_download_url")
    val browserDownloadUrl: String = "",
    val size: Long = 0L,
)

@Serializable
data class GitHubReleaseDto(
    @SerialName("tag_name")
    val tagName: String = "",
    val name: String = "",
    val body: String = "",
    @SerialName("html_url")
    val htmlUrl: String = "",
    @SerialName("published_at")
    val publishedAt: String = "",
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    val assets: List<GitHubAssetDto> = emptyList(),
)

data class AppUpdateInfo(
    val versionName: String,
    val versionCode: Long,
    val tag: String,
    val apkName: String,
    val apkUrl: String,
    val releaseUrl: String,
    val sha256: String,
    val sizeBytes: Long,
    val signingMode: String,
    val publishedAt: String,
    val changelog: String,
)

data class ApkInspectionResult(
    val valid: Boolean,
    val errorMessage: String? = null,
    val signatureWarning: String? = null,
)

sealed interface AppUpdateUiState {
    val showSheet: Boolean get() = false

    data object Idle : AppUpdateUiState
    data object Checking : AppUpdateUiState

    data class UpToDate(
        val currentVersion: String,
        val checkedAtMs: Long,
    ) : AppUpdateUiState

    data class Available(
        val info: AppUpdateInfo,
        override val showSheet: Boolean,
    ) : AppUpdateUiState

    data class Downloading(
        val info: AppUpdateInfo,
        val downloadedBytes: Long,
        val totalBytes: Long,
        override val showSheet: Boolean,
    ) : AppUpdateUiState

    data class Verifying(
        val info: AppUpdateInfo,
        override val showSheet: Boolean,
    ) : AppUpdateUiState

    data class ReadyToInstall(
        val info: AppUpdateInfo,
        val apkFile: File,
        val signatureWarning: String? = null,
        override val showSheet: Boolean,
    ) : AppUpdateUiState

    data class Error(
        val message: String,
        val info: AppUpdateInfo? = null,
        override val showSheet: Boolean,
    ) : AppUpdateUiState
}
