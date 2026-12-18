package com.zweb.browser.update

import java.io.File
import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateManagerTest {

    @Test
    fun compareVersionsHandlesSemverCiAndLocalSuffixes() {
        assertTrue(AppUpdateManager.compareVersions("0.2.3", "0.2.2") > 0)
        assertTrue(AppUpdateManager.compareVersions("v0.2.3", "0.2.2") > 0)
        assertTrue(AppUpdateManager.compareVersions("0.2.2.15", "0.2.2") > 0)
        assertTrue(AppUpdateManager.compareVersions("0.2.3", "0.2.2.99") > 0)
        assertTrue(AppUpdateManager.compareVersions("1.0.0", "0.99.99") > 0)
        assertTrue(AppUpdateManager.compareVersions("0.2.2", "0.2.2-261217.1304") > 0)

        assertEquals(0, AppUpdateManager.compareVersions("v0.2.2", "0.2.2"))
        assertEquals(0, AppUpdateManager.compareVersions("0.2.2.0", "0.2.2"))
        assertTrue(AppUpdateManager.compareVersions("0.2.1", "0.2.2") < 0)
        assertTrue(AppUpdateManager.compareVersions("0.2.2-261217.1304", "0.2.2") < 0)
    }

    @Test
    fun isAllowedDownloadUrlRestrictsToHttpsGitHubHosts() {
        assertTrue(
            AppUpdateManager.isAllowedDownloadUrl(
                "https://github.com/zdabing/KinoBrowser/releases/download/v0.2.3/KinoBrowser-v0.2.3-arm64-v8a.apk",
            ),
        )
        assertTrue(
            AppUpdateManager.isAllowedDownloadUrl(
                "https://objects.githubusercontent.com/github-production-release-asset-2e65be/abc",
            ),
        )
        assertFalse(
            AppUpdateManager.isAllowedDownloadUrl(
                "http://github.com/zdabing/KinoBrowser/releases/download/v0.2.3/app.apk",
            ),
        )
        assertFalse(
            AppUpdateManager.isAllowedDownloadUrl(
                "https://evil.example.com/KinoBrowser-v0.2.3-arm64-v8a.apk",
            ),
        )
    }

    @Test
    fun parseUpdateManifestJsonValidatesAndNormalizesFields() {
        val shaUpper = "A".repeat(64)
        val raw = """
            {
              "versionName": "v0.2.3",
              "versionCode": 176600000,
              "tag": "v0.2.3",
              "abi": "arm64-v8a",
              "apkName": "KinoBrowser-v0.2.3-arm64-v8a.apk",
              "apkUrl": "https://github.com/zdabing/KinoBrowser/releases/download/v0.2.3/KinoBrowser-v0.2.3-arm64-v8a.apk",
              "releaseUrl": "https://github.com/zdabing/KinoBrowser/releases/tag/v0.2.3",
              "sha256": "$shaUpper",
              "sizeBytes": 48123456,
              "signingMode": "RELEASE",
              "publishedAt": "2026-12-18T02:00:00Z",
              "changelog": "- Fix player seek\n- Add auto update"
            }
        """.trimIndent()

        val parsed = AppUpdateManager.parseUpdateManifestJson(raw)
        assertNotNull(parsed)
        assertEquals("0.2.3", parsed?.versionName)
        assertEquals(176600000L, parsed?.versionCode)
        assertEquals("a".repeat(64), parsed?.sha256)
        assertEquals("release", parsed?.signingMode)
        assertEquals(48123456L, parsed?.sizeBytes)

        val untrusted = raw.replace("https://github.com", "https://attacker.invalid")
        assertNull(AppUpdateManager.parseUpdateManifestJson(untrusted))

        val httpOnly = raw.replace("https://github.com", "http://github.com")
        assertNull(AppUpdateManager.parseUpdateManifestJson(httpOnly))
    }

    @Test
    fun parseGitHubReleaseJsonSelectsAbiAssetAndExtractsSha256() {
        val sha = "0123456789abcdef".repeat(4)
        val raw = """
            {
              "tag_name": "v0.2.3",
              "name": "KinoBrowser v0.2.3",
              "html_url": "https://github.com/zdabing/KinoBrowser/releases/tag/v0.2.3",
              "published_at": "2026-12-18T02:00:00Z",
              "draft": false,
              "prerelease": false,
              "body": "- **ABI**: `arm64-v8a`\n- **APK SHA-256**: `${sha.uppercase()}`",
              "assets": [
                {
                  "name": "KinoBrowser-v0.2.3-armeabi-v7a.apk",
                  "browser_download_url": "https://github.com/zdabing/KinoBrowser/releases/download/v0.2.3/KinoBrowser-v0.2.3-armeabi-v7a.apk",
                  "size": 40000000
                },
                {
                  "name": "KinoBrowser-v0.2.3-arm64-v8a.apk",
                  "browser_download_url": "https://github.com/zdabing/KinoBrowser/releases/download/v0.2.3/KinoBrowser-v0.2.3-arm64-v8a.apk",
                  "size": 48123456
                }
              ]
            }
        """.trimIndent()

        val parsed = AppUpdateManager.parseGitHubReleaseJson(raw, listOf("arm64-v8a"))
        assertNotNull(parsed)
        assertEquals("0.2.3", parsed?.versionName)
        assertEquals("KinoBrowser-v0.2.3-arm64-v8a.apk", parsed?.apkName)
        assertEquals(sha, parsed?.sha256)
        assertEquals(48123456L, parsed?.sizeBytes)

        assertNull(AppUpdateManager.parseGitHubReleaseJson(raw.replace("\"draft\": false", "\"draft\": true")))
        assertNull(AppUpdateManager.parseGitHubReleaseJson(raw.replace("\"prerelease\": false", "\"prerelease\": true")))
    }

    @Test
    fun extractSha256AndComputeFileSha256WorkCorrectly() {
        val sampleSha = "fedcba9876543210".repeat(4)
        assertEquals(
            sampleSha,
            AppUpdateManager.extractSha256FromReleaseNotes("- **APK SHA-256**: `${sampleSha.uppercase()}`"),
        )
        assertEquals("", AppUpdateManager.extractSha256FromReleaseNotes("no checksum here"))

        val tmp = File.createTempFile("kino-update-sha", ".bin")
        try {
            val content = "KinoBrowser update payload".toByteArray(Charsets.UTF_8)
            tmp.writeBytes(content)
            val expected = MessageDigest.getInstance("SHA-256")
                .digest(content)
                .joinToString("") { "%02x".format(it) }
            assertEquals(expected, AppUpdateManager.computeFileSha256(tmp))
        } finally {
            tmp.delete()
        }
    }
}
