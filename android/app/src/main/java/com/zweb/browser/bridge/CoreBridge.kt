package com.zweb.browser.bridge

import uniffi.zbrowser_core.AdBlockDecision
import uniffi.zbrowser_core.BookmarkRecord
import uniffi.zbrowser_core.CosmeticPageResources
import uniffi.zbrowser_core.DownloadEngine
import uniffi.zbrowser_core.DownloadTaskSnapshot
import uniffi.zbrowser_core.EnqueueMediaRequest
import uniffi.zbrowser_core.FilterListSubscription
import uniffi.zbrowser_core.ParsedDashManifest
import uniffi.zbrowser_core.ParsedPlaylist
import uniffi.zbrowser_core.addAdFilterRules
import uniffi.zbrowser_core.addAdblockSubscription
import uniffi.zbrowser_core.checkAdRequest
import uniffi.zbrowser_core.cleanTrackingUrl
import uniffi.zbrowser_core.coreVersion
import uniffi.zbrowser_core.decryptAes128Segment
import uniffi.zbrowser_core.exportBookmarksHtml
import uniffi.zbrowser_core.getAdblockBundleVersion
import uniffi.zbrowser_core.getCosmeticResourcesForUrl
import uniffi.zbrowser_core.getHiddenClassIdSelectors
import uniffi.zbrowser_core.getInjectedScriptForUrl
import uniffi.zbrowser_core.initAdblockStorage
import uniffi.zbrowser_core.listAdblockSubscriptions
import uniffi.zbrowser_core.parseBookmarksHtml
import uniffi.zbrowser_core.parseM3u8
import uniffi.zbrowser_core.parseMpd
import uniffi.zbrowser_core.patchTokenUrl
import uniffi.zbrowser_core.refreshAdblockSubscriptions
import uniffi.zbrowser_core.removeAdblockSubscription
import uniffi.zbrowser_core.setAdblockSubscriptionEnabled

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

    fun installAdRules(rules: List<String>) {
        addAdFilterRules(rules)
    }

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

    fun checkAdRequest(url: String, pageUrl: String, requestType: String): AdBlockDecision =
        uniffi.zbrowser_core.checkAdRequest(url, pageUrl, requestType)

    fun getCosmeticResourcesForUrl(pageUrl: String): CosmeticPageResources =
        uniffi.zbrowser_core.getCosmeticResourcesForUrl(pageUrl)

    fun getInjectedScriptForUrl(pageUrl: String): String =
        uniffi.zbrowser_core.getInjectedScriptForUrl(pageUrl)

    fun getHiddenClassIdSelectors(
        pageUrl: String,
        classes: List<String>,
        ids: List<String>,
    ): List<String> = uniffi.zbrowser_core.getHiddenClassIdSelectors(pageUrl, classes, ids)

    fun cleanTrackingUrl(url: String): String =
        uniffi.zbrowser_core.cleanTrackingUrl(url)
}
