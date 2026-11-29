package com.zweb.browser.data

import android.content.Context
import com.zweb.browser.bridge.CoreBridge
import com.zweb.browser.model.BookmarkItem
import com.zweb.browser.model.HistoryEntry
import com.zweb.browser.model.OmniboxSuggestion
import com.zweb.browser.model.PrivacyShieldConfig
import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import uniffi.zbrowser_core.BookmarkRecord

@Serializable
data class ZBackupBundle(
    val version: Int = 1,
    val bookmarks: List<BookmarkItem> = emptyList(),
    val privacy: PrivacyShieldConfig = PrivacyShieldConfig(),
    val customSearchEngines: List<Pair<String, String>> = emptyList(),
)

class BrowserRepository(context: Context) {
    private val appContext = context.applicationContext
    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = false
    }

    private val bookmarksFile = File(appContext.filesDir, "bookmarks.json")
    private val historyFile = File(appContext.filesDir, "history.json")
    private val privacyFile = File(appContext.filesDir, "privacy_config.json")

    private val _bookmarks = MutableStateFlow<List<BookmarkItem>>(emptyList())
    val bookmarks: StateFlow<List<BookmarkItem>> = _bookmarks.asStateFlow()

    private val _history = MutableStateFlow<List<HistoryEntry>>(emptyList())
    val history: StateFlow<List<HistoryEntry>> = _history.asStateFlow()

    private val _privacyConfig = MutableStateFlow(PrivacyShieldConfig())
    val privacyConfig: StateFlow<PrivacyShieldConfig> = _privacyConfig.asStateFlow()

    init {
        loadAll()
    }

    private fun loadAll() {
        _bookmarks.value = if (bookmarksFile.exists()) {
            runCatching { json.decodeFromString<List<BookmarkItem>>(bookmarksFile.readText()) }.getOrNull()
        } else {
            null
        } ?: defaultBookmarks().also { saveBookmarks(it) }

        _history.value = if (historyFile.exists()) {
            runCatching { json.decodeFromString<List<HistoryEntry>>(historyFile.readText()) }.getOrDefault(emptyList())
        } else {
            emptyList()
        }

        _privacyConfig.value = if (privacyFile.exists()) {
            runCatching { json.decodeFromString<PrivacyShieldConfig>(privacyFile.readText()) }.getOrDefault(PrivacyShieldConfig())
        } else {
            PrivacyShieldConfig()
        }
    }

    private fun defaultBookmarks(): List<BookmarkItem> = listOf(
        BookmarkItem("bm_yt", "YouTube", "https://m.youtube.com", "视频", pinnedToHome = true),
        BookmarkItem("bm_bili", "Bilibili", "https://m.bilibili.com", "视频", pinnedToHome = true),
        BookmarkItem("bm_gh", "GitHub", "https://github.com", "开发", pinnedToHome = true),
        BookmarkItem("bm_amo", "Firefox 扩展商店", "https://addons.mozilla.org/zh-CN/android/", "扩展", pinnedToHome = true),
    )

    @Synchronized
    private fun saveBookmarks(list: List<BookmarkItem>) {
        _bookmarks.value = list
        runCatching { bookmarksFile.writeText(json.encodeToString(list)) }
    }

    @Synchronized
    private fun saveHistory(list: List<HistoryEntry>) {
        _history.value = list
        runCatching { historyFile.writeText(json.encodeToString(list)) }
    }

    @Synchronized
    private fun savePrivacy(cfg: PrivacyShieldConfig) {
        _privacyConfig.value = cfg
        runCatching { privacyFile.writeText(json.encodeToString(cfg)) }
    }

    fun isBookmarked(url: String): Boolean =
        url.isNotBlank() && url != "about:blank" && _bookmarks.value.any { it.url == url }

    fun toggleBookmark(title: String, url: String, folder: String = "默认书签"): Boolean {
        if (url.isBlank() || url == "about:blank") return false
        val existing = _bookmarks.value.firstOrNull { it.url == url }
        return if (existing != null) {
            saveBookmarks(_bookmarks.value.filterNot { it.id == existing.id })
            false
        } else {
            val item = BookmarkItem(
                id = UUID.randomUUID().toString(),
                title = title.ifBlank { url },
                url = url,
                folder = folder,
            )
            saveBookmarks(listOf(item) + _bookmarks.value)
            true
        }
    }

    fun togglePinBookmark(id: String) {
        saveBookmarks(_bookmarks.value.map { if (it.id == id) it.copy(pinnedToHome = !it.pinnedToHome) else it })
    }

    fun deleteBookmark(id: String) {
        saveBookmarks(_bookmarks.value.filterNot { it.id == id })
    }

    fun addCustomShortcut(title: String, rawUrl: String) {
        val trimmedUrl = rawUrl.trim()
        if (trimmedUrl.isEmpty()) return
        val normalized = if (trimmedUrl.startsWith("http://") || trimmedUrl.startsWith("https://")) trimmedUrl else "https://$trimmedUrl"
        val hostTitle = runCatching { android.net.Uri.parse(normalized).host.orEmpty().removePrefix("www.") }.getOrDefault("")
        val item = BookmarkItem(
            id = UUID.randomUUID().toString(),
            title = title.trim().ifBlank { hostTitle.ifBlank { normalized } },
            url = normalized,
            folder = "主页捷径",
            pinnedToHome = true,
        )
        saveBookmarks(listOf(item) + _bookmarks.value)
    }

    fun importNetscapeHtml(html: String): Int {
        val parsed = CoreBridge.parseBookmarksHtml(html)
        if (parsed.isEmpty()) return 0
        val existingUrls = _bookmarks.value.map { it.url }.toHashSet()
        val added = parsed.filterNot { existingUrls.contains(it.url) }.map { rec ->
            BookmarkItem(
                id = UUID.randomUUID().toString(),
                title = rec.title,
                url = rec.url,
                folder = rec.folder.ifBlank { "导入书签" },
                createdAtMs = if (rec.createdAtMs > 0) rec.createdAtMs else System.currentTimeMillis(),
            )
        }
        if (added.isNotEmpty()) {
            saveBookmarks(added + _bookmarks.value)
        }
        return added.size
    }

    fun exportNetscapeHtml(): String {
        val records = _bookmarks.value.map { bm ->
            BookmarkRecord(
                id = bm.id,
                title = bm.title,
                url = bm.url,
                folder = bm.folder,
                createdAtMs = bm.createdAtMs,
            )
        }
        return CoreBridge.exportBookmarksHtml(records)
    }

    fun recordHistory(title: String, url: String, isIncognito: Boolean) {
        if (isIncognito || url.isBlank() || url == "about:blank" || url.startsWith("moz-extension:")) return
        val now = System.currentTimeMillis()
        val current = _history.value
        val latest = current.firstOrNull()
        if (latest != null && latest.url == url && (now - latest.visitedAtMs) < 60_000L) {
            if (title.isNotBlank() && title != latest.title) {
                saveHistory(listOf(latest.copy(title = title)) + current.drop(1))
            }
            return
        }
        val entry = HistoryEntry(
            id = UUID.randomUUID().toString(),
            title = title.ifBlank { url },
            url = url,
            visitedAtMs = now,
        )
        saveHistory((listOf(entry) + current).take(2000))
    }

    fun deleteHistoryEntry(id: String) {
        saveHistory(_history.value.filterNot { it.id == id })
    }

    fun clearHistory() {
        saveHistory(emptyList())
    }

    fun updatePrivacy(transform: (PrivacyShieldConfig) -> PrivacyShieldConfig): PrivacyShieldConfig {
        val next = transform(_privacyConfig.value)
        savePrivacy(next)
        return next
    }

    fun incrementBlockedAd() {
        val cur = _privacyConfig.value
        savePrivacy(cur.copy(blockedAdsCount = cur.blockedAdsCount + 1))
    }

    fun incrementBlockedPopup() {
        val cur = _privacyConfig.value
        savePrivacy(cur.copy(blockedPopupsCount = cur.blockedPopupsCount + 1))
    }

    fun suggestOmnibox(query: String): List<OmniboxSuggestion> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return emptyList()
        val bmHits = _bookmarks.value
            .filter { it.title.lowercase().contains(q) || it.url.lowercase().contains(q) }
            .take(4)
            .map { OmniboxSuggestion(it.title, it.url, isBookmark = true) }
        val bmUrls = bmHits.map { it.url }.toHashSet()
        val histHits = _history.value
            .filter { !bmUrls.contains(it.url) && (it.title.lowercase().contains(q) || it.url.lowercase().contains(q)) }
            .distinctBy { it.url }
            .take(5)
            .map { OmniboxSuggestion(it.title, it.url, isBookmark = false) }
        return bmHits + histHits
    }

    fun exportEncryptedBackup(passphrase: String): ByteArray {
        val bundle = ZBackupBundle(
            bookmarks = _bookmarks.value,
            privacy = _privacyConfig.value,
        )
        val rawJson = json.encodeToString(bundle)
        return CoreBridge.encryptBackup(rawJson, passphrase)
    }

    fun restoreEncryptedBackup(encryptedBytes: ByteArray, passphrase: String): Int {
        val rawJson = CoreBridge.decryptBackup(encryptedBytes, passphrase)
        val bundle = json.decodeFromString<ZBackupBundle>(rawJson)
        val existingUrls = _bookmarks.value.map { it.url }.toHashSet()
        val merged = _bookmarks.value + bundle.bookmarks.filterNot { existingUrls.contains(it.url) }
        saveBookmarks(merged)
        savePrivacy(bundle.privacy)
        return bundle.bookmarks.size
    }
}
