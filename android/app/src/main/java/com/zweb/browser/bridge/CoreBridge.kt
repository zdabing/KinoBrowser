package com.zweb.browser.bridge

import uniffi.zbrowser_core.BookmarkRecord
import uniffi.zbrowser_core.ConvertedExtensionInfo
import uniffi.zbrowser_core.DownloadEngine
import uniffi.zbrowser_core.DownloadTaskSnapshot
import uniffi.zbrowser_core.EnqueueMediaRequest
import uniffi.zbrowser_core.FilterListSubscription
import uniffi.zbrowser_core.ParsedDashManifest
import uniffi.zbrowser_core.ParsedPlaylist
import uniffi.zbrowser_core.addAdFilterRules
import uniffi.zbrowser_core.addAdblockSubscription
import uniffi.zbrowser_core.convertExtensionPackage
import uniffi.zbrowser_core.coreVersion
import uniffi.zbrowser_core.decryptAes128Segment
import uniffi.zbrowser_core.decryptBackupPayload
import uniffi.zbrowser_core.encryptBackupPayload
import uniffi.zbrowser_core.exportAdblockBundleJson
import uniffi.zbrowser_core.exportBookmarksHtml
import uniffi.zbrowser_core.getAdblockBundleVersion
import uniffi.zbrowser_core.getCosmeticSelectorsForHost
import uniffi.zbrowser_core.initAdblockStorage
import uniffi.zbrowser_core.listAdblockSubscriptions
import uniffi.zbrowser_core.parseBookmarksHtml
import uniffi.zbrowser_core.parseM3u8
import uniffi.zbrowser_core.parseMpd
import uniffi.zbrowser_core.patchTokenUrl
import uniffi.zbrowser_core.refreshAdblockSubscriptions
import uniffi.zbrowser_core.removeAdblockSubscription
import uniffi.zbrowser_core.resolveChromeCrxDownloadUrl
import uniffi.zbrowser_core.setAdblockSubscriptionEnabled
import uniffi.zbrowser_core.shouldBlockAd

/**
 * Kotlin facade over UniFFI bindings for `core/zbrowser-core`.
 */
object CoreBridge {
    val engine: DownloadEngine by lazy { DownloadEngine() }

    fun version(): String = coreVersion()

    fun parsePlaylist(baseUrl: String, content: String): ParsedPlaylist =
        parseM3u8(baseUrl, content)

    fun parseDash(baseUrl: String, content: String): ParsedDashManifest =
        parseMpd(baseUrl, content)

    fun patchToken(freshUrl: String, targetUrl: String): String =
        patchTokenUrl(freshUrl, targetUrl)

    fun decryptAes128(
        ciphertext: ByteArray,
        key: ByteArray,
        ivHex: String?,
        mediaSequence: Long,
    ): ByteArray = decryptAes128Segment(ciphertext, key, ivHex, mediaSequence)

    fun isAdBlocked(url: String, pageHost: String): Boolean =
        shouldBlockAd(url, pageHost)

    fun installAdRules(rules: List<String>) {
        addAdFilterRules(rules)
    }

    fun convertExtensionArchive(
        archiveBytes: ByteArray,
        destRootDir: String,
        hintId: String? = null,
    ): ConvertedExtensionInfo = convertExtensionPackage(archiveBytes, destRootDir, hintId)

    fun resolveChromeCrxUrl(storeUrlOrId: String): String =
        resolveChromeCrxDownloadUrl(storeUrlOrId)

    fun encryptBackup(plaintextJson: String, passphrase: String): ByteArray =
        encryptBackupPayload(plaintextJson, passphrase)

    fun decryptBackup(encryptedBytes: ByteArray, passphrase: String): String =
        decryptBackupPayload(encryptedBytes, passphrase)

    fun parseBookmarksHtml(html: String): List<BookmarkRecord> =
        uniffi.zbrowser_core.parseBookmarksHtml(html)

    fun exportBookmarksHtml(bookmarks: List<BookmarkRecord>): String =
        uniffi.zbrowser_core.exportBookmarksHtml(bookmarks)

    fun enqueueMediaDownload(
        taskId: String,
        title: String,
        pageUrl: String,
        streamUrl: String,
        audioUrl: String? = null,
        subtitleUrl: String? = null,
        playlistGroup: String,
        cacheDir: String,
        outputPath: String,
        referer: String,
        userAgent: String,
        cookie: String,
        concurrency: Int = 8,
        totalBytesEstimate: Long = 0L,
    ): DownloadTaskSnapshot = engine.enqueueMediaTask(
        EnqueueMediaRequest(
            taskId = taskId,
            title = title,
            pageUrl = pageUrl,
            streamUrl = streamUrl,
            audioUrl = audioUrl,
            subtitleUrl = subtitleUrl,
            playlistGroup = playlistGroup,
            cacheDir = cacheDir,
            outputPath = outputPath,
            referer = referer,
            userAgent = userAgent,
            cookie = cookie,
            concurrency = concurrency,
            totalBytesEstimate = totalBytesEstimate,
        )
    )

    fun initStorage(storageDir: String): List<DownloadTaskSnapshot> =
        engine.initStorage(storageDir)

    fun retryFailedSegments(taskId: String): DownloadTaskSnapshot =
        engine.retryFailedSegments(taskId)

    fun markFailed(taskId: String, reason: String): DownloadTaskSnapshot =
        engine.markFailed(taskId, reason)

    fun initAdblockStorage(storageDir: String): List<FilterListSubscription> =
        uniffi.zbrowser_core.initAdblockStorage(storageDir)

    fun listAdblockSubscriptions(): List<FilterListSubscription> =
        uniffi.zbrowser_core.listAdblockSubscriptions()

    fun setAdblockSubscriptionEnabled(id: String, enabled: Boolean): List<FilterListSubscription> =
        uniffi.zbrowser_core.setAdblockSubscriptionEnabled(id, enabled)

    fun addAdblockSubscription(name: String, url: String): List<FilterListSubscription> =
        uniffi.zbrowser_core.addAdblockSubscription(name, url)

    fun removeAdblockSubscription(id: String): List<FilterListSubscription> =
        uniffi.zbrowser_core.removeAdblockSubscription(id)

    fun refreshAdblockSubscriptions(force: Boolean): List<FilterListSubscription> =
        uniffi.zbrowser_core.refreshAdblockSubscriptions(force)

    fun getAdblockBundleVersion(): Long =
        uniffi.zbrowser_core.getAdblockBundleVersion().toLong()

    fun exportAdblockBundleJson(): String =
        uniffi.zbrowser_core.exportAdblockBundleJson()

    fun getCosmeticSelectorsForHost(host: String): List<String> =
        uniffi.zbrowser_core.getCosmeticSelectorsForHost(host)
}
