package com.zweb.browser.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.util.LruCache
import android.view.View
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.roundToInt

/**
 * In-memory scaled preview cache for open tabs so TabsOverlayScreen renders real page snapshots
 * without disk bloat or main-thread serialization overhead.
 */
object TabThumbnailStore {
    private const val MAX_CACHE_KB = 12 * 1024
    private const val TARGET_WIDTH_PX = 320

    private val cache = object : LruCache<String, Bitmap>(MAX_CACHE_KB) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
    }

    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version.asStateFlow()

    fun get(tabId: String): Bitmap? = cache.get(tabId)

    fun remove(tabId: String) {
        if (cache.remove(tabId) != null) {
            _version.value = _version.value + 1
        }
    }

    fun clear() {
        cache.evictAll()
        _version.value = _version.value + 1
    }

    fun capture(tabId: String, view: View) {
        val w = view.width
        val h = view.height
        if (w <= 0 || h <= 0) return
        val scaledW = TARGET_WIDTH_PX.coerceAtMost(w)
        val scaledH = ((h.toFloat() / w.toFloat()) * scaledW).roundToInt().coerceIn(80, 560)
        runCatching {
            val bmp = Bitmap.createBitmap(scaledW, scaledH, Bitmap.Config.RGB_565)
            val canvas = Canvas(bmp)
            val scale = scaledW.toFloat() / w.toFloat()
            canvas.scale(scale, scale)
            canvas.translate(-view.scrollX.toFloat(), -view.scrollY.toFloat())
            view.draw(canvas)
            cache.put(tabId, bmp)
            _version.value = _version.value + 1
        }
    }
}
