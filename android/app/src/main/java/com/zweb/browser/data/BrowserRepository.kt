package com.zweb.browser.data

import android.content.Context
import com.zweb.browser.bridge.CoreBridge
import com.zweb.browser.browser.BookshelfHelper
import com.zweb.browser.browser.ReaderRuleEngine
import com.zweb.browser.browser.UserScriptEngine
import com.zweb.browser.model.BookSourceType
import com.zweb.browser.model.BookshelfItem
import com.zweb.browser.model.BookmarkItem
import com.zweb.browser.model.BrowserTab
import com.zweb.browser.model.HistoryEntry
import com.zweb.browser.model.LocalTxtProgress
import com.zweb.browser.model.OmniboxSuggestion
import com.zweb.browser.model.PrivacyShieldConfig
import com.zweb.browser.model.ReaderReplaceRule
import com.zweb.browser.model.ReaderSiteRule
import com.zweb.browser.model.RecentlyClosedTab
import com.zweb.browser.model.UserScriptItem
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import uniffi.zbrowser_core.BookmarkRecord

@Serializable
data class PersistedTab(
    val id: String,
    val url: String,
    val title: String,
)

@Serializable
data class PersistedTabSession(
    val tabs: List<PersistedTab> = emptyList(),
    val activeIndex: Int = 0,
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
    private val tabsSessionFile = File(appContext.filesDir, "tabs_session.json")
    private val recentlyClosedFile = File(appContext.filesDir, "recently_closed_tabs.json")
    private val userScriptsFile = File(appContext.filesDir, "userscripts.json")
    private val userScriptKvFile = File(appContext.filesDir, "userscript_kv.json")
    private val userScriptRequiresDir = File(appContext.filesDir, "userscript_requires")
    private val requireCodeCache = ConcurrentHashMap<String, String>()
    private val txtProgressFile = File(appContext.filesDir, "txt_reader_progress.json")
    private val readerSiteRulesFile = File(appContext.filesDir, "reader_site_rules.json")
    private val readerReplaceRulesFile = File(appContext.filesDir, "reader_replace_rules.json")
    private val bookshelfFile = File(appContext.filesDir, "bookshelf.json")
    private val bookshelfDir = File(appContext.filesDir, "bookshelf")

    private val _bookmarks = MutableStateFlow<List<BookmarkItem>>(emptyList())
    val bookmarks: StateFlow<List<BookmarkItem>> = _bookmarks.asStateFlow()

    private val _history = MutableStateFlow<List<HistoryEntry>>(emptyList())
    val history: StateFlow<List<HistoryEntry>> = _history.asStateFlow()

    private val _privacyConfig = MutableStateFlow(PrivacyShieldConfig())
    val privacyConfig: StateFlow<PrivacyShieldConfig> = _privacyConfig.asStateFlow()

    private val _recentlyClosedTabs = MutableStateFlow<List<RecentlyClosedTab>>(emptyList())
    val recentlyClosedTabs: StateFlow<List<RecentlyClosedTab>> = _recentlyClosedTabs.asStateFlow()

    private val _userScripts = MutableStateFlow<List<UserScriptItem>>(emptyList())
    val userScripts: StateFlow<List<UserScriptItem>> = _userScripts.asStateFlow()

    private val _readerSiteRules = MutableStateFlow<List<ReaderSiteRule>>(emptyList())
    val readerSiteRules: StateFlow<List<ReaderSiteRule>> = _readerSiteRules.asStateFlow()

    private val _readerReplaceRules = MutableStateFlow<List<ReaderReplaceRule>>(
        ReaderRuleEngine.defaultBuiltInReplaceRules(),
    )
    val readerReplaceRules: StateFlow<List<ReaderReplaceRule>> = _readerReplaceRules.asStateFlow()

    private val _bookshelf = MutableStateFlow<List<BookshelfItem>>(emptyList())
    val bookshelf: StateFlow<List<BookshelfItem>> = _bookshelf.asStateFlow()

    private val userScriptKvLock = Any()
    private val userScriptKv = HashMap<String, MutableMap<String, String>>()
    private val txtProgressLock = Any()
    private val txtProgressMap = HashMap<String, LocalTxtProgress>()

    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val criticalLoadDeferred = CompletableDeferred<Unit>()
    private val initialLoadDeferred = CompletableDeferred<Unit>()
    private val pendingBlockedAds = AtomicInteger(0)
    private val pendingBlockedPopups = AtomicInteger(0)
    private val pendingBlockedTrackers = AtomicInteger(0)
    @Volatile
    private var counterBatchJob: Job? = null
    @Volatile
    private var privacyFlushJob: Job? = null
    @Volatile
    private var historyFlushJob: Job? = null
    @Volatile
    private var bookmarksFlushJob: Job? = null
    @Volatile
    private var tabsFlushJob: Job? = null
    @Volatile
    private var recentlyClosedFlushJob: Job? = null
    @Volatile
    private var userScriptsFlushJob: Job? = null
    @Volatile
    private var userScriptKvFlushJob: Job? = null
    @Volatile
    private var txtProgressFlushJob: Job? = null
    @Volatile
    private var readerSiteRulesFlushJob: Job? = null
    @Volatile
    private var readerReplaceRulesFlushJob: Job? = null
    @Volatile
    private var bookshelfFlushJob: Job? = null

    @Volatile
    private var bookmarksDirty = false
    @Volatile
    private var historyDirty = false
    @Volatile
    private var privacyDirty = false
    @Volatile
    private var recentlyClosedDirty = false
    @Volatile
    private var userScriptsDirty = false
    @Volatile
    private var userScriptKvDirty = false
    @Volatile
    private var txtProgressDirty = false
    @Volatile
    private var readerSiteRulesDirty = false
    @Volatile
    private var readerReplaceRulesDirty = false
    @Volatile
    private var bookshelfDirty = false
    @Volatile
    private var pendingTabSession: PersistedTabSession? = null
    @Volatile
    var restoredTabSession: PersistedTabSession? = null
        private set
    private val fileWriteLock = Any()

    init {
        ioScope.launch {
            try {
                loadCritical()
            } finally {
                criticalLoadDeferred.complete(Unit)
            }
            try {
                loadSecondary()
            } finally {
                initialLoadDeferred.complete(Unit)
            }
        }
    }

    suspend fun awaitCriticalLoad() {
        criticalLoadDeferred.await()
    }

    suspend fun awaitInitialLoad() {
        initialLoadDeferred.await()
    }

    private fun writeFileAtomic(target: File, content: String) {
        synchronized(fileWriteLock) {
            val tmp = File(target.parentFile, "${target.name}.${System.nanoTime()}.tmp")
            tmp.writeText(content)
            if (!tmp.renameTo(target)) {
                target.writeText(content)
                tmp.delete()
            }
        }
    }

    fun flushNow() {
        flushCounterIncrements()
        bookmarksFlushJob?.cancel()
        historyFlushJob?.cancel()
        privacyFlushJob?.cancel()
        tabsFlushJob?.cancel()
        recentlyClosedFlushJob?.cancel()
        userScriptsFlushJob?.cancel()
        userScriptKvFlushJob?.cancel()
        txtProgressFlushJob?.cancel()
        readerSiteRulesFlushJob?.cancel()
        readerReplaceRulesFlushJob?.cancel()
        bookshelfFlushJob?.cancel()
        val flushBookmarks = bookmarksDirty
        val flushHistory = historyDirty
        val flushPrivacy = privacyDirty
        val flushTabs = pendingTabSession
        val flushRecentlyClosed = recentlyClosedDirty
        val flushUserScripts = userScriptsDirty
        val flushUserScriptKv = userScriptKvDirty
        val flushTxtProgress = txtProgressDirty
        val flushReaderSiteRules = readerSiteRulesDirty
        val flushReaderReplaceRules = readerReplaceRulesDirty
        val flushBookshelf = bookshelfDirty
        if (!flushBookmarks && !flushHistory && !flushPrivacy && flushTabs == null &&
            !flushRecentlyClosed && !flushUserScripts && !flushUserScriptKv && !flushTxtProgress &&
            !flushReaderSiteRules && !flushReaderReplaceRules && !flushBookshelf
        ) return
        bookmarksDirty = false
        historyDirty = false
        privacyDirty = false
        pendingTabSession = null
        recentlyClosedDirty = false
        userScriptsDirty = false
        userScriptKvDirty = false
        txtProgressDirty = false
        readerSiteRulesDirty = false
        readerReplaceRulesDirty = false
        bookshelfDirty = false
        val kvSnapshot = if (flushUserScriptKv) {
            synchronized(userScriptKvLock) {
                userScriptKv.mapValues { (_, m) -> m.toMap() }
            }
        } else null
        val txtSnapshot = if (flushTxtProgress) {
            synchronized(txtProgressLock) {
                txtProgressMap.values.sortedByDescending { it.updatedAtMs }.take(80)
            }
        } else null
        ioScope.launch {
            if (flushBookmarks) runCatching { writeFileAtomic(bookmarksFile, json.encodeToString(_bookmarks.value)) }
            if (flushHistory) runCatching { writeFileAtomic(historyFile, json.encodeToString(_history.value)) }
            if (flushPrivacy) runCatching { writeFileAtomic(privacyFile, json.encodeToString(_privacyConfig.value)) }
            if (flushTabs != null) runCatching { writeFileAtomic(tabsSessionFile, json.encodeToString(flushTabs)) }
            if (flushRecentlyClosed) runCatching { writeFileAtomic(recentlyClosedFile, json.encodeToString(_recentlyClosedTabs.value)) }
            if (flushUserScripts) runCatching { writeFileAtomic(userScriptsFile, json.encodeToString(_userScripts.value)) }
            if (kvSnapshot != null) runCatching { writeFileAtomic(userScriptKvFile, json.encodeToString(kvSnapshot)) }
            if (txtSnapshot != null) runCatching { writeFileAtomic(txtProgressFile, json.encodeToString(txtSnapshot)) }
            if (flushReaderSiteRules) runCatching { writeFileAtomic(readerSiteRulesFile, json.encodeToString(_readerSiteRules.value)) }
            if (flushReaderReplaceRules) runCatching { writeFileAtomic(readerReplaceRulesFile, json.encodeToString(_readerReplaceRules.value)) }
            if (flushBookshelf) runCatching { writeFileAtomic(bookshelfFile, json.encodeToString(_bookshelf.value)) }
        }
    }

    private fun loadCritical() {
        _privacyConfig.value = if (privacyFile.exists()) {
            runCatching { json.decodeFromString<PrivacyShieldConfig>(privacyFile.readText()) }.getOrDefault(PrivacyShieldConfig())
        } else {
            PrivacyShieldConfig()
        }

        restoredTabSession = if (tabsSessionFile.exists()) {
            runCatching { json.decodeFromString<PersistedTabSession>(tabsSessionFile.readText()) }.getOrNull()
        } else {
            null
        }

        _userScripts.value = if (userScriptsFile.exists()) {
            runCatching { json.decodeFromString<List<UserScriptItem>>(userScriptsFile.readText()) }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
    }

    private fun loadSecondary() {
        val loadedBookmarks = if (bookmarksFile.exists()) {
            runCatching { json.decodeFromString<List<BookmarkItem>>(bookmarksFile.readText()) }.getOrNull()
        } else {
            null
        }
        _bookmarks.value = loadedBookmarks ?: emptyList()

        val rawHistory = if (historyFile.exists()) {
            runCatching { json.decodeFromString<List<HistoryEntry>>(historyFile.readText()) }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        var historyChanged = false
        val cleanedHistory = rawHistory.mapNotNull { entry ->
            val u = entry.url.trim()
            if (u.isEmpty() || u.equals("about:blank", ignoreCase = true)) {
                historyChanged = true
                return@mapNotNull null
            }
            if (isPlaceholderTitle(entry.title)) {
                historyChanged = true
                entry.copy(url = u, title = fallbackTitleForUrl(u))
            } else {
                entry
            }
        }
        _history.value = cleanedHistory
        if (historyChanged) {
            saveHistory(cleanedHistory)
        }

        val rawRecent = if (recentlyClosedFile.exists()) {
            runCatching { json.decodeFromString<List<RecentlyClosedTab>>(recentlyClosedFile.readText()) }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        var recentChanged = false
        val cleanedRecent = rawRecent.mapNotNull { item ->
            val u = item.url.trim()
            if (u.isEmpty() || u.equals("about:blank", ignoreCase = true)) {
                recentChanged = true
                return@mapNotNull null
            }
            if (isPlaceholderTitle(item.title)) {
                recentChanged = true
                item.copy(url = u, title = fallbackTitleForUrl(u))
            } else {
                item
            }
        }
        _recentlyClosedTabs.value = cleanedRecent
        if (recentChanged) {
            saveRecentlyClosed(cleanedRecent)
        }

        if (userScriptKvFile.exists()) {
            val loadedKv = runCatching {
                json.decodeFromString<Map<String, Map<String, String>>>(userScriptKvFile.readText())
            }.getOrDefault(emptyMap())
            synchronized(userScriptKvLock) {
                loadedKv.forEach { (scriptId, map) ->
                    userScriptKv[scriptId] = map.toMutableMap()
                }
            }
        }

        if (txtProgressFile.exists()) {
            val loadedTxt = runCatching {
                json.decodeFromString<List<LocalTxtProgress>>(txtProgressFile.readText())
            }.getOrDefault(emptyList())
            synchronized(txtProgressLock) {
                loadedTxt.forEach { item ->
                    if (item.bookKey.isNotBlank()) txtProgressMap[item.bookKey] = item
                }
            }
        }

        _readerSiteRules.value = if (readerSiteRulesFile.exists()) {
            runCatching {
                json.decodeFromString<List<ReaderSiteRule>>(readerSiteRulesFile.readText())
            }.getOrDefault(emptyList())
        } else {
            emptyList()
        }

        val loadedReplaceRules = if (readerReplaceRulesFile.exists()) {
            runCatching {
                json.decodeFromString<List<ReaderReplaceRule>>(readerReplaceRulesFile.readText())
            }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        _readerReplaceRules.value = ReaderRuleEngine.mergeBuiltInReplaceRules(loadedReplaceRules)

        val loadedBookshelf = if (bookshelfFile.exists()) {
            runCatching {
                json.decodeFromString<List<BookshelfItem>>(bookshelfFile.readText())
            }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        _bookshelf.value = BookshelfHelper.sortBookshelf(loadedBookshelf)
    }

    fun saveTabSession(tabs: List<BrowserTab>, activeIndex: Int) {
        val activeId = tabs.getOrNull(activeIndex)?.id
        val normalTabs = tabs.filter { !it.isIncognito }.map { tab ->
            PersistedTab(
                id = tab.id,
                url = tab.url,
                title = tab.title,
            )
        }
        val mappedActiveIdx = if (normalTabs.isEmpty()) {
            0
        } else {
            normalTabs.indexOfFirst { it.id == activeId }.let { idx ->
                if (idx >= 0) idx else activeIndex.coerceIn(0, normalTabs.lastIndex)
            }
        }
        val snapshot = PersistedTabSession(tabs = normalTabs, activeIndex = mappedActiveIdx)
        pendingTabSession = snapshot
        tabsFlushJob?.cancel()
        tabsFlushJob = ioScope.launch {
            delay(350L)
            val toWrite = pendingTabSession ?: return@launch
            pendingTabSession = null
            runCatching { writeFileAtomic(tabsSessionFile, json.encodeToString(toWrite)) }
        }
    }

    private fun saveBookmarks(list: List<BookmarkItem>) {
        _bookmarks.value = list
        bookmarksDirty = true
        bookmarksFlushJob?.cancel()
        bookmarksFlushJob = ioScope.launch {
            delay(250L)
            bookmarksDirty = false
            runCatching { writeFileAtomic(bookmarksFile, json.encodeToString(_bookmarks.value)) }
        }
    }

    private fun saveHistory(list: List<HistoryEntry>) {
        _history.value = list
        historyDirty = true
        historyFlushJob?.cancel()
        historyFlushJob = ioScope.launch {
            delay(500L)
            historyDirty = false
            runCatching { writeFileAtomic(historyFile, json.encodeToString(_history.value)) }
        }
    }

    private fun savePrivacy(cfg: PrivacyShieldConfig) {
        _privacyConfig.value = cfg
        privacyDirty = true
        schedulePrivacyFlush()
    }

    private fun schedulePrivacyFlush() {
        privacyDirty = true
        if (privacyFlushJob?.isActive == true) return
        privacyFlushJob = ioScope.launch {
            delay(600L)
            privacyDirty = false
            runCatching { writeFileAtomic(privacyFile, json.encodeToString(_privacyConfig.value)) }
        }
    }

    fun isBookmarked(url: String): Boolean =
        isUrlBookmarked(url, _bookmarks.value)

    fun toggleBookmark(title: String, url: String, folder: String = "默认书签"): Boolean {
        val key = normalizeBookmarkUrl(url)
        if (key.isEmpty()) return false
        val existing = _bookmarks.value.firstOrNull { normalizeBookmarkUrl(it.url) == key }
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

    fun updateBookmarkFolder(id: String, folder: String) {
        val clean = folder.trim().ifBlank { "默认书签" }
        saveBookmarks(_bookmarks.value.map { if (it.id == id) it.copy(folder = clean) else it })
    }

    fun deleteBookmark(id: String) {
        saveBookmarks(_bookmarks.value.filterNot { it.id == id })
    }

    fun addCustomShortcut(title: String, rawUrl: String) {
        val trimmedUrl = rawUrl.trim()
        if (trimmedUrl.isEmpty()) return
        val normalized = com.zweb.browser.browser.MediaSniffRules.normalizeShortcutUrl(trimmedUrl)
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
        val existingUrls = _bookmarks.value.map { normalizeBookmarkUrl(it.url) }.toHashSet()
        val added = parsed.filterNot { normalizeBookmarkUrl(it.url) in existingUrls }.map { rec ->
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
        val cleanUrl = url.trim()
        if (isIncognito || cleanUrl.isEmpty() || cleanUrl.equals("about:blank", ignoreCase = true)) return
        val now = System.currentTimeMillis()
        val incomingReal = !isPlaceholderTitle(title)
        val safeTitle = sanitizeDisplayTitle(title, cleanUrl)
        val fallbackTitle = fallbackTitleForUrl(cleanUrl)
        val current = _history.value
        val latest = current.firstOrNull()
        if (latest != null && latest.url == cleanUrl && (now - latest.visitedAtMs) < 60_000L) {
            if (incomingReal && safeTitle != latest.title) {
                saveHistory(listOf(latest.copy(title = safeTitle)) + current.drop(1))
            }
            return
        }
        val recentIdx = current.take(5).indexOfFirst {
            it.url == cleanUrl &&
                (now - it.visitedAtMs) < 300_000L &&
                (isPlaceholderTitle(it.title) || it.title == fallbackTitle || it.title == cleanUrl)
        }
        if (recentIdx >= 0) {
            if (incomingReal && safeTitle != current[recentIdx].title) {
                val updated = current.toMutableList()
                updated[recentIdx] = updated[recentIdx].copy(title = safeTitle)
                saveHistory(updated)
            }
            return
        }
        val entry = HistoryEntry(
            id = UUID.randomUUID().toString(),
            title = safeTitle,
            url = cleanUrl,
            visitedAtMs = now,
        )
        saveHistory((listOf(entry) + current).take(2000))
    }

    fun deleteHistoryEntry(id: String) {
        saveHistory(_history.value.filterNot { it.id == id })
    }

    fun deleteHistoryEntries(ids: Set<String>) {
        if (ids.isEmpty()) return
        saveHistory(_history.value.filterNot { it.id in ids })
    }

    fun clearHistory() {
        saveHistory(emptyList())
    }

    private fun saveRecentlyClosed(list: List<RecentlyClosedTab>) {
        _recentlyClosedTabs.value = list
        recentlyClosedDirty = true
        recentlyClosedFlushJob?.cancel()
        recentlyClosedFlushJob = ioScope.launch {
            delay(250L)
            recentlyClosedDirty = false
            runCatching { writeFileAtomic(recentlyClosedFile, json.encodeToString(_recentlyClosedTabs.value)) }
        }
    }

    fun recordRecentlyClosed(title: String, url: String) {
        val cleanUrl = url.trim()
        if (cleanUrl.isEmpty() || cleanUrl.equals("about:blank", ignoreCase = true) ||
            cleanUrl.startsWith("chrome-error://", ignoreCase = true)
        ) {
            return
        }
        val key = normalizeBookmarkUrl(cleanUrl)
        val entry = RecentlyClosedTab(
            id = UUID.randomUUID().toString(),
            title = sanitizeDisplayTitle(title, cleanUrl),
            url = cleanUrl,
            closedAtMs = System.currentTimeMillis(),
        )
        val filtered = _recentlyClosedTabs.value.filterNot {
            val k = normalizeBookmarkUrl(it.url)
            (key.isNotEmpty() && k == key) || it.url == cleanUrl
        }
        saveRecentlyClosed((listOf(entry) + filtered).take(15))
    }

    fun removeRecentlyClosed(id: String) {
        saveRecentlyClosed(_recentlyClosedTabs.value.filterNot { it.id == id })
    }

    fun clearRecentlyClosed() {
        saveRecentlyClosed(emptyList())
    }

    private fun saveUserScriptsList(list: List<UserScriptItem>) {
        _userScripts.value = list
        userScriptsDirty = true
        userScriptsFlushJob?.cancel()
        userScriptsFlushJob = ioScope.launch {
            delay(250L)
            userScriptsDirty = false
            runCatching { writeFileAtomic(userScriptsFile, json.encodeToString(_userScripts.value)) }
        }
    }

    fun saveUserScript(item: UserScriptItem) {
        val cur = _userScripts.value
        val next = if (cur.any { it.id == item.id }) {
            cur.map { if (it.id == item.id) item else it }
        } else {
            listOf(item) + cur
        }
        saveUserScriptsList(next)
    }

    fun toggleUserScript(id: String, enabled: Boolean) {
        saveUserScriptsList(_userScripts.value.map { if (it.id == id) it.copy(enabled = enabled) else it })
    }

    fun deleteUserScript(id: String) {
        saveUserScriptsList(_userScripts.value.filterNot { it.id == id })
        synchronized(userScriptKvLock) {
            userScriptKv.remove(id)
        }
        scheduleUserScriptKvFlush()
    }

    fun getUserScriptValue(scriptId: String, key: String): String? =
        synchronized(userScriptKvLock) { userScriptKv[scriptId]?.get(key) }

    fun setUserScriptValue(scriptId: String, key: String, valueJson: String) {
        synchronized(userScriptKvLock) {
            val bucket = userScriptKv.getOrPut(scriptId) { HashMap() }
            if (bucket.size >= 256 && key !in bucket) return
            bucket[key] = valueJson.take(32_768)
        }
        scheduleUserScriptKvFlush()
    }

    fun deleteUserScriptValue(scriptId: String, key: String) {
        var removed = false
        synchronized(userScriptKvLock) {
            removed = userScriptKv[scriptId]?.remove(key) != null
        }
        if (removed) scheduleUserScriptKvFlush()
    }

    fun listUserScriptKeys(scriptId: String): List<String> =
        synchronized(userScriptKvLock) { userScriptKv[scriptId]?.keys?.toList().orEmpty() }

    private fun requireCacheFile(url: String): File {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(url.trim().toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return File(userScriptRequiresDir, "$digest.js")
    }

    fun getCachedRequireCode(url: String): String? {
        val clean = url.trim()
        if (clean.isEmpty()) return null
        requireCodeCache[clean]?.let { return it }
        val file = requireCacheFile(clean)
        if (!file.isFile) return null
        return runCatching {
            val txt = file.readText(Charsets.UTF_8)
            if (txt.isNotEmpty() && txt.toByteArray(Charsets.UTF_8).size <= UserScriptEngine.MAX_REQUIRE_BYTES) {
                requireCodeCache[clean] = txt
                txt
            } else {
                null
            }
        }.getOrNull()
    }

    fun putCachedRequireCode(url: String, code: String) {
        val clean = url.trim()
        if (clean.isEmpty() || code.isBlank()) return
        if (code.toByteArray(Charsets.UTF_8).size > UserScriptEngine.MAX_REQUIRE_BYTES) return
        requireCodeCache[clean] = code
        ioScope.launch {
            runCatching {
                userScriptRequiresDir.mkdirs()
                writeFileAtomic(requireCacheFile(clean), code)
            }
        }
    }

    fun getRequireCodeSnapshot(urls: Collection<String>): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (raw in urls) {
            val clean = raw.trim()
            if (clean.isEmpty()) continue
            getCachedRequireCode(clean)?.let { out[clean] = it }
        }
        return out
    }

    private fun scheduleUserScriptKvFlush() {
        userScriptKvDirty = true
        userScriptKvFlushJob?.cancel()
        userScriptKvFlushJob = ioScope.launch {
            delay(400L)
            userScriptKvDirty = false
            val snapshot = synchronized(userScriptKvLock) {
                userScriptKv.mapValues { (_, m) -> m.toMap() }
            }
            runCatching { writeFileAtomic(userScriptKvFile, json.encodeToString(snapshot)) }
        }
    }

    fun updatePrivacy(transform: (PrivacyShieldConfig) -> PrivacyShieldConfig): PrivacyShieldConfig {
        flushCounterIncrements()
        val next = _privacyConfig.updateAndGet(transform)
        schedulePrivacyFlush()
        return next
    }

    fun incrementBlockedAd() {
        pendingBlockedAds.incrementAndGet()
        scheduleCounterBatchFlush()
    }

    fun incrementBlockedPopup() {
        pendingBlockedPopups.incrementAndGet()
        scheduleCounterBatchFlush()
    }

    fun incrementBlockedTracker() {
        pendingBlockedTrackers.incrementAndGet()
        scheduleCounterBatchFlush()
    }

    private fun scheduleCounterBatchFlush() {
        if (counterBatchJob?.isActive == true) return
        counterBatchJob = ioScope.launch {
            delay(350L)
            flushCounterIncrements()
        }
    }

    private fun flushCounterIncrements() {
        val ads = pendingBlockedAds.getAndSet(0)
        val popups = pendingBlockedPopups.getAndSet(0)
        val trackers = pendingBlockedTrackers.getAndSet(0)
        if (ads == 0 && popups == 0 && trackers == 0) return
        _privacyConfig.update { cur ->
            cur.copy(
                blockedAdsCount = cur.blockedAdsCount + ads,
                blockedPopupsCount = cur.blockedPopupsCount + popups,
                blockedTrackersCount = cur.blockedTrackersCount + trackers,
            )
        }
        schedulePrivacyFlush()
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
            .map { OmniboxSuggestion(sanitizeDisplayTitle(it.title, it.url), it.url, isBookmark = false) }
        return bmHits + histHits
    }

    fun getTxtProgress(bookKey: String): LocalTxtProgress? =
        synchronized(txtProgressLock) { txtProgressMap[bookKey] }

    fun saveTxtProgress(bookKey: String, chapterIndex: Int, firstVisibleItemIndex: Int) {
        if (bookKey.isBlank()) return
        synchronized(txtProgressLock) {
            txtProgressMap[bookKey] = LocalTxtProgress(
                bookKey = bookKey,
                chapterIndex = chapterIndex.coerceAtLeast(0),
                firstVisibleItemIndex = firstVisibleItemIndex.coerceAtLeast(0),
                updatedAtMs = System.currentTimeMillis(),
            )
            if (txtProgressMap.size > 100) {
                val keep = txtProgressMap.values.sortedByDescending { it.updatedAtMs }.take(80)
                txtProgressMap.clear()
                keep.forEach { txtProgressMap[it.bookKey] = it }
            }
        }
        txtProgressDirty = true
        txtProgressFlushJob?.cancel()
        txtProgressFlushJob = ioScope.launch {
            delay(500L)
            txtProgressDirty = false
            val snapshot = synchronized(txtProgressLock) {
                txtProgressMap.values.sortedByDescending { it.updatedAtMs }.take(80)
            }
            runCatching { writeFileAtomic(txtProgressFile, json.encodeToString(snapshot)) }
        }
    }

    private fun saveReaderSiteRules(list: List<ReaderSiteRule>) {
        _readerSiteRules.value = list
        readerSiteRulesDirty = true
        readerSiteRulesFlushJob?.cancel()
        readerSiteRulesFlushJob = ioScope.launch {
            delay(250L)
            readerSiteRulesDirty = false
            runCatching { writeFileAtomic(readerSiteRulesFile, json.encodeToString(_readerSiteRules.value)) }
        }
    }

    fun upsertReaderSiteRule(rule: ReaderSiteRule) {
        val cleanId = rule.id.ifBlank { UUID.randomUUID().toString() }
        val normalized = rule.copy(id = cleanId, updatedAtMs = System.currentTimeMillis())
        val cur = _readerSiteRules.value
        val idx = cur.indexOfFirst { it.id == cleanId }
        val next = if (idx >= 0) {
            cur.toMutableList().apply { this[idx] = normalized }
        } else {
            listOf(normalized) + cur
        }
        saveReaderSiteRules(next)
    }

    fun toggleReaderSiteRule(id: String, enabled: Boolean) {
        val next = _readerSiteRules.value.map {
            if (it.id == id) it.copy(enabled = enabled, updatedAtMs = System.currentTimeMillis()) else it
        }
        saveReaderSiteRules(next)
    }

    fun deleteReaderSiteRule(id: String) {
        saveReaderSiteRules(_readerSiteRules.value.filterNot { it.id == id })
    }

    private fun saveReaderReplaceRules(list: List<ReaderReplaceRule>) {
        _readerReplaceRules.value = list
        readerReplaceRulesDirty = true
        readerReplaceRulesFlushJob?.cancel()
        readerReplaceRulesFlushJob = ioScope.launch {
            delay(250L)
            readerReplaceRulesDirty = false
            runCatching { writeFileAtomic(readerReplaceRulesFile, json.encodeToString(_readerReplaceRules.value)) }
        }
    }

    fun upsertReaderReplaceRule(rule: ReaderReplaceRule) {
        val cleanId = rule.id.ifBlank { UUID.randomUUID().toString() }
        val normalized = rule.copy(id = cleanId, updatedAtMs = System.currentTimeMillis())
        val cur = _readerReplaceRules.value
        val idx = cur.indexOfFirst { it.id == cleanId }
        val next = if (idx >= 0) {
            cur.toMutableList().apply { this[idx] = normalized }
        } else {
            listOf(normalized) + cur
        }
        saveReaderReplaceRules(next)
    }

    fun toggleReaderReplaceRule(id: String, enabled: Boolean) {
        val next = _readerReplaceRules.value.map {
            if (it.id == id) it.copy(enabled = enabled, updatedAtMs = System.currentTimeMillis()) else it
        }
        saveReaderReplaceRules(next)
    }

    fun deleteReaderReplaceRule(id: String) {
        saveReaderReplaceRules(_readerReplaceRules.value.filterNot { it.id == id })
    }

    fun resetBuiltInReplaceRules() {
        val customOnly = _readerReplaceRules.value.filterNot { it.isBuiltIn }
        saveReaderReplaceRules(ReaderRuleEngine.defaultBuiltInReplaceRules() + customOnly)
    }

    private fun saveBookshelf(list: List<BookshelfItem>) {
        _bookshelf.value = BookshelfHelper.sortBookshelf(list)
        bookshelfDirty = true
        bookshelfFlushJob?.cancel()
        bookshelfFlushJob = ioScope.launch {
            delay(300L)
            bookshelfDirty = false
            runCatching { writeFileAtomic(bookshelfFile, json.encodeToString(_bookshelf.value)) }
        }
    }

    fun writeBookshelfTxtFile(bookId: String, bytes: ByteArray): String {
        val safeId = bookId.replace(Regex("[^A-Za-z0-9_-]"), "_").ifBlank { UUID.randomUUID().toString() }
        bookshelfDir.mkdirs()
        val target = File(bookshelfDir, "$safeId.txt")
        val tmp = File(bookshelfDir, "$safeId.${System.nanoTime()}.tmp")
        synchronized(fileWriteLock) {
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(target)) {
                target.writeBytes(bytes)
                tmp.delete()
            }
        }
        return target.absolutePath
    }

    fun upsertBookshelfItem(item: BookshelfItem) {
        saveBookshelf(BookshelfHelper.upsertAndSort(_bookshelf.value, item))
    }

    fun updateBookshelfProgress(
        bookKey: String,
        chapterIndex: Int,
        chapterTitle: String,
        blockIndex: Int,
        totalChapters: Int = 0,
        webChapterUrl: String = "",
        webTocUrl: String = "",
    ) {
        if (bookKey.isBlank()) return
        val cur = _bookshelf.value
        val idx = cur.indexOfFirst { it.bookKey == bookKey }
        if (idx < 0) return
        val prev = cur[idx]
        val updated = prev.copy(
            currentChapterIndex = chapterIndex.coerceAtLeast(0),
            currentChapterTitle = chapterTitle.ifBlank { prev.currentChapterTitle },
            currentBlockIndex = blockIndex.coerceAtLeast(0),
            totalChapters = if (totalChapters > 0) totalChapters else prev.totalChapters,
            webChapterUrl = webChapterUrl.ifBlank { prev.webChapterUrl },
            webTocUrl = webTocUrl.ifBlank { prev.webTocUrl },
            lastReadAtMs = System.currentTimeMillis(),
        )
        val next = cur.toMutableList().apply { this[idx] = updated }
        saveBookshelf(next)
    }

    fun toggleBookshelfPin(id: String) {
        saveBookshelf(_bookshelf.value.map { if (it.id == id) it.copy(pinned = !it.pinned) else it })
    }

    fun renameBookshelfItem(id: String, newTitle: String) {
        val clean = newTitle.trim()
        if (clean.isEmpty()) return
        saveBookshelf(_bookshelf.value.map { if (it.id == id) it.copy(title = clean.take(120)) else it })
    }

    fun deleteBookshelfItem(id: String) {
        val target = _bookshelf.value.firstOrNull { it.id == id }
        saveBookshelf(_bookshelf.value.filterNot { it.id == id })
        if (target != null && target.sourceType == BookSourceType.LOCAL_TXT && target.localFilePath.isNotBlank()) {
            ioScope.launch {
                runCatching {
                    val f = File(target.localFilePath).canonicalFile
                    val dir = bookshelfDir.canonicalFile
                    if (f.path.startsWith(dir.path + File.separator) && f.exists()) {
                        f.delete()
                    }
                }
            }
        }
    }

    companion object {
        fun isPlaceholderTitle(rawTitle: String): Boolean {
            val clean = rawTitle.trim()
            if (clean.isEmpty()) return true
            return clean.equals("about:blank", ignoreCase = true) ||
                clean.equals("新标签页", ignoreCase = true) ||
                clean.equals("无痕标签页", ignoreCase = true) ||
                clean.startsWith("about:", ignoreCase = true) ||
                clean.startsWith("chrome-error://", ignoreCase = true)
        }

        fun fallbackTitleForUrl(url: String): String {
            val trimmed = url.trim()
            if (trimmed.isEmpty()) return ""
            return runCatching {
                val uri = java.net.URI(trimmed)
                val host = uri.host?.lowercase()?.removePrefix("www.").orEmpty()
                if (host.isEmpty()) {
                    trimmed.take(80)
                } else {
                    val path = uri.path.orEmpty().trimEnd('/')
                    val combined = if (path.isNotEmpty() && path != "/") "$host$path" else host
                    combined.take(80)
                }
            }.getOrElse {
                trimmed.take(80)
            }
        }

        fun sanitizeDisplayTitle(rawTitle: String, url: String): String {
            val clean = rawTitle.trim()
            return if (isPlaceholderTitle(clean)) fallbackTitleForUrl(url) else clean
        }

        fun normalizeBookmarkUrl(raw: String): String {
            val trimmed = raw.trim().substringBefore('#')
            if (trimmed.isEmpty() || trimmed.equals("about:blank", ignoreCase = true)) return ""
            return runCatching {
                val uri = java.net.URI(trimmed)
                val scheme = uri.scheme?.lowercase().orEmpty()
                val host = uri.host?.lowercase().orEmpty()
                if (scheme.isEmpty() || host.isEmpty()) {
                    trimmed.lowercase().trimEnd('/')
                } else {
                    val portPart = when {
                        uri.port <= 0 -> ""
                        scheme == "http" && uri.port == 80 -> ""
                        scheme == "https" && uri.port == 443 -> ""
                        else -> ":${uri.port}"
                    }
                    val path = uri.rawPath.orEmpty().trimEnd('/')
                    val query = uri.rawQuery?.takeIf { it.isNotEmpty() }?.let { "?$it" }.orEmpty()
                    "$scheme://$host$portPart$path$query"
                }
            }.getOrElse {
                trimmed.lowercase().trimEnd('/')
            }
        }

        fun isUrlBookmarked(url: String, list: List<BookmarkItem>): Boolean {
            val key = normalizeBookmarkUrl(url)
            return key.isNotEmpty() && list.any { normalizeBookmarkUrl(it.url) == key }
        }
    }
}
