package com.zweb.browser.data

import android.content.Context
import com.zweb.browser.bridge.CoreBridge
import com.zweb.browser.model.BookmarkItem
import com.zweb.browser.model.BrowserTab
import com.zweb.browser.model.HistoryEntry
import com.zweb.browser.model.LocalTxtProgress
import com.zweb.browser.model.OmniboxSuggestion
import com.zweb.browser.model.PrivacyShieldConfig
import com.zweb.browser.model.RecentlyClosedTab
import com.zweb.browser.model.UserScriptItem
import java.io.File
import java.util.UUID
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
    private val txtProgressFile = File(appContext.filesDir, "txt_reader_progress.json")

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
        val flushBookmarks = bookmarksDirty
        val flushHistory = historyDirty
        val flushPrivacy = privacyDirty
        val flushTabs = pendingTabSession
        val flushRecentlyClosed = recentlyClosedDirty
        val flushUserScripts = userScriptsDirty
        val flushUserScriptKv = userScriptKvDirty
        val flushTxtProgress = txtProgressDirty
        if (!flushBookmarks && !flushHistory && !flushPrivacy && flushTabs == null &&
            !flushRecentlyClosed && !flushUserScripts && !flushUserScriptKv && !flushTxtProgress
        ) return
        bookmarksDirty = false
        historyDirty = false
        privacyDirty = false
        pendingTabSession = null
        recentlyClosedDirty = false
        userScriptsDirty = false
        userScriptKvDirty = false
        txtProgressDirty = false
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

        _history.value = if (historyFile.exists()) {
            runCatching { json.decodeFromString<List<HistoryEntry>>(historyFile.readText()) }.getOrDefault(emptyList())
        } else {
            emptyList()
        }

        _recentlyClosedTabs.value = if (recentlyClosedFile.exists()) {
            runCatching { json.decodeFromString<List<RecentlyClosedTab>>(recentlyClosedFile.readText()) }.getOrDefault(emptyList())
        } else {
            emptyList()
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
        if (isIncognito || url.isBlank() || url == "about:blank") return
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
            title = title.ifBlank { cleanUrl },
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
            .map { OmniboxSuggestion(it.title, it.url, isBookmark = false) }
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

    companion object {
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
