package com.zweb.browser.service

import com.zweb.browser.model.FileDownloadStatus
import com.zweb.browser.model.GenericFileDownloadTask
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GenericFileDownloadManagerTest {

    @Test
    fun sanitizeFileName_stripsUnsafeCharactersAndCapsLength() {
        val sanitized = GenericFileDownloadManager.sanitizeFileName("../bad:name*?\"<>|\n.apk")
        assertFalse(sanitized.contains('/'))
        assertFalse(sanitized.contains(':'))
        assertFalse(sanitized.contains('\n'))
        assertTrue(sanitized.endsWith(".apk"))

        val longName = "a".repeat(160) + ".apk"
        assertEquals(120, GenericFileDownloadManager.sanitizeFileName(longName).length)
    }

    @Test
    fun resolveUniqueFileName_appendsSuffixOnCollision() {
        val existing = setOf("app.apk", "app (1).apk", "archive.zip")
        assertEquals("fresh.apk", GenericFileDownloadManager.resolveUniqueFileName(existing, "fresh.apk"))
        assertEquals("app (2).apk", GenericFileDownloadManager.resolveUniqueFileName(existing, "app.apk"))
        assertEquals("archive (1).zip", GenericFileDownloadManager.resolveUniqueFileName(existing, "archive.zip"))
    }

    @Test
    fun isApkFileName_detectsExtensionOrMimeType() {
        assertTrue(GenericFileDownloadManager.isApkFileName("KinoBrowser.apk", "application/octet-stream"))
        assertTrue(GenericFileDownloadManager.isApkFileName("download.bin", "application/vnd.android.package-archive; charset=utf-8"))
        assertFalse(GenericFileDownloadManager.isApkFileName("notes.pdf", "application/pdf"))
    }

    @Test
    fun genericFileDownloadTask_roundTripsThroughKotlinxJson() {
        val original = GenericFileDownloadTask(
            id = "file_1",
            fileName = "KinoBrowser-v0.3.0.apk",
            url = "https://example.com/app.apk",
            pageUrl = "https://example.com/",
            mimeType = "application/vnd.android.package-archive",
            isApk = true,
            localPath = "/storage/emulated/0/Android/data/com.zweb.browser/files/downloads/files/KinoBrowser-v0.3.0.apk",
            publicPath = "Download/KinoBrowser/KinoBrowser-v0.3.0.apk",
            downloadedBytes = 1024L,
            totalBytes = 2048L,
            speedBytesPerSec = 512L,
            status = FileDownloadStatus.DOWNLOADING,
            errorMessage = null,
            createdAtMs = 1700000000000L,
        )
        val encoded = Json.encodeToString(listOf(original))
        val decoded = Json.decodeFromString<List<GenericFileDownloadTask>>(encoded)
        assertEquals(listOf(original), decoded)
    }
}
