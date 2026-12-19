package com.zweb.browser.browser

import com.zweb.browser.model.UserScriptItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UserScriptEngineTest {

    @Test
    fun `parseMetadata extracts name, version, description, matches, excludes, and run-at`() {
        val src = """
            // ==UserScript==
            // @name         测试脚本
            // @version      2.1.0
            // @description  清理页面多余元素
            // @match        *://*.example.com/*
            // @include      https://news.ycombinator.com/*
            // @exclude      *://*.example.com/login*
            // @run-at       document-start
            // @downloadURL  https://greasyfork.org/scripts/123/demo.user.js
            // @updateURL    https://greasyfork.org/scripts/123/demo.meta.js
            // ==/UserScript==
            console.log('hi');
        """.trimIndent()

        val meta = UserScriptEngine.parseMetadata(src)
        assertEquals("测试脚本", meta.name)
        assertEquals("2.1.0", meta.version)
        assertEquals("清理页面多余元素", meta.description)
        assertEquals(listOf("*://*.example.com/*", "https://news.ycombinator.com/*"), meta.matches)
        assertEquals(listOf("*://*.example.com/login*"), meta.excludes)
        assertEquals("document-start", meta.runAt)
        assertEquals("https://greasyfork.org/scripts/123/demo.user.js", meta.downloadUrl)
        assertEquals("https://greasyfork.org/scripts/123/demo.meta.js", meta.updateUrl)
        assertTrue(UserScriptEngine.isUserScriptUrl("https://greasyfork.org/scripts/123/demo.user.js?v=1"))
        assertFalse(UserScriptEngine.isUserScriptUrl("https://example.com/app.js"))
    }

    @Test
    fun `matchesUrl honors wildcards, subdomains, all_urls, and exclusions`() {
        val script = UserScriptItem(
            id = "s1",
            name = "Demo",
            matches = listOf("*://*.example.com/articles/*"),
            excludes = listOf("*://*.example.com/articles/private*"),
            runAt = "document-end",
            enabled = true,
            code = "console.log(1);",
        )

        assertTrue(UserScriptEngine.matchesUrl(script, "https://example.com/articles/123"))
        assertTrue(UserScriptEngine.matchesUrl(script, "http://sub.example.com/articles/abc"))
        assertFalse(UserScriptEngine.matchesUrl(script, "https://sub.example.com/articles/private-note"))
        assertFalse(UserScriptEngine.matchesUrl(script, "https://other.org/articles/123"))
        assertFalse(UserScriptEngine.matchesUrl(script.copy(enabled = false), "https://example.com/articles/123"))
        assertTrue(UserScriptEngine.matchesPattern("<all_urls>", "https://anything.test/page"))
        assertFalse(UserScriptEngine.matchesPattern("<all_urls>", "about:blank"))
    }

    @Test
    fun `buildStagePayload filters by runAt and wraps GM shims cleanly`() {
        val startScript = UserScriptItem(
            id = "start1",
            name = "Start",
            matches = listOf("*://*/*"),
            runAt = "document-start",
            enabled = true,
            code = "window.__startRan = 1;",
        )
        val endScript = UserScriptItem(
            id = "end1",
            name = "End",
            matches = listOf("*://*/*"),
            runAt = "document-end",
            enabled = true,
            code = "GM_addStyle('body{color:red}');",
        )

        val payloadStart = UserScriptEngine.buildStagePayload(
            scripts = listOf(startScript, endScript),
            url = "https://example.com/post",
            stage = "document-start",
            bridgeName = "__zbHostBridge",
            token = "tok123",
        )
        assertTrue(payloadStart.contains("window.__startRan = 1;"))
        assertFalse(payloadStart.contains("GM_addStyle('body{color:red}')"))
        assertTrue(payloadStart.contains("""window["__zbHostBridge"]"""))
        assertTrue(payloadStart.contains(""""tok123""""))
        assertTrue(payloadStart.contains(""""start1""""))
        assertTrue(payloadStart.contains("gmGetValue"))
        assertTrue(payloadStart.contains("gmSetValue"))
    }

    @Test
    fun `resolveDownloadSourceUrl ignores meta-only urls and detects missing executable body`() {
        val metaOnlyCode = """
            // ==UserScript==
            // @name         Header Only
            // @version      1.2.3
            // @updateURL    https://greasyfork.org/scripts/99/header.meta.js
            // ==/UserScript==
        """.trimIndent()
        val metaOnly = UserScriptEngine.parseMetadata(metaOnlyCode)
        assertTrue(UserScriptEngine.isMetaOnlyUrl("https://greasyfork.org/scripts/99/header.meta.js?v=2"))
        assertFalse(UserScriptEngine.isMetaOnlyUrl("https://greasyfork.org/scripts/99/header.user.js"))
        assertFalse(UserScriptEngine.hasExecutableBody(metaOnlyCode))
        assertEquals("", UserScriptEngine.resolveDownloadSourceUrl("", metaOnly))
        assertEquals(
            "https://greasyfork.org/scripts/99/header.user.js",
            UserScriptEngine.resolveDownloadSourceUrl("https://greasyfork.org/scripts/99/header.user.js", metaOnly),
        )

        val fullCode = metaOnlyCode + "\nconsole.log('ready');"
        assertTrue(UserScriptEngine.hasExecutableBody(fullCode))
    }

    @Test
    fun `parseMetadata extracts grant, connect, and http-only capped require headers`() {
        val src = buildString {
            appendLine("// ==UserScript==")
            appendLine("// @name         Full Runtime Demo")
            appendLine("// @grant        GM_xmlhttpRequest")
            appendLine("// @grant        GM.setValue")
            appendLine("// @connect      api.example.com")
            appendLine("// @connect      SELF")
            appendLine("// @require      file:///etc/passwd")
            for (i in 1..10) {
                appendLine("// @require      https://cdn.example.com/lib$i.js")
            }
            appendLine("// ==/UserScript==")
            appendLine("GM_log('ok');")
        }
        val meta = UserScriptEngine.parseMetadata(src)
        assertEquals(listOf("GM_xmlhttpRequest", "GM.setValue"), meta.grants)
        assertEquals(listOf("api.example.com", "self"), meta.connects)
        assertEquals(UserScriptEngine.MAX_REQUIRE_URLS_PER_SCRIPT, meta.requires.size)
        assertFalse(meta.requires.any { it.startsWith("file://") })
        assertEquals("https://cdn.example.com/lib1.js", meta.requires.first())
    }

    @Test
    fun `isConnectAllowed enforces allowlist and blocks private SSRF targets even with wildcard`() {
        val wildScript = UserScriptItem(
            id = "w1",
            name = "Wild",
            connects = listOf("*"),
            code = "console.log(1);",
        )
        assertTrue(UserScriptEngine.isConnectAllowed(wildScript, "https://site.org/", "https://api.other.net/v1").first)
        assertFalse(UserScriptEngine.isConnectAllowed(wildScript, "https://site.org/", "http://127.0.0.1:8080/secret").first)
        assertFalse(UserScriptEngine.isConnectAllowed(wildScript, "https://site.org/", "http://localhost/admin").first)
        assertFalse(UserScriptEngine.isConnectAllowed(wildScript, "https://site.org/", "http://192.168.1.1/").first)
        assertFalse(UserScriptEngine.isConnectAllowed(wildScript, "https://site.org/", "http://10.0.0.5/").first)
        assertFalse(UserScriptEngine.isConnectAllowed(wildScript, "https://site.org/", "http://169.254.169.254/latest").first)
        assertFalse(UserScriptEngine.isConnectAllowed(wildScript, "https://site.org/", "http://[::1]/").first)
        assertFalse(UserScriptEngine.isConnectAllowed(wildScript, "https://site.org/", "file:///data/local/tmp").first)

        val scopedScript = UserScriptItem(
            id = "s2",
            name = "Scoped",
            connects = listOf("self", "api.example.com"),
            code = "console.log(1);",
        )
        assertTrue(UserScriptEngine.isConnectAllowed(scopedScript, "https://www.site.org/p", "https://sub.www.site.org/x").first)
        assertTrue(UserScriptEngine.isConnectAllowed(scopedScript, "https://site.org/p", "https://v2.api.example.com/x").first)
        assertFalse(UserScriptEngine.isConnectAllowed(scopedScript, "https://site.org/p", "https://evil.example.org/x").first)

        val implicitScript = UserScriptItem(
            id = "s3",
            name = "Implicit",
            code = "console.log(1);",
        )
        assertTrue(UserScriptEngine.isConnectAllowed(implicitScript, "https://www.site.org/p", "https://api.site.org/v1").first)
        assertFalse(UserScriptEngine.isConnectAllowed(implicitScript, "https://www.site.org/p", "https://tracker.other.com/").first)
    }

    @Test
    fun `sanitizeXhrHeaders strips CRLF and hop-by-hop headers while preserving custom auth headers`() {
        val cleaned = UserScriptEngine.sanitizeXhrHeaders(
            mapOf(
                "Authorization" to "Bearer abc",
                "X-Custom-Token" to "12345",
                "Host" to "evil.com",
                "Content-Length" to "999",
                "Transfer-Encoding" to "chunked",
                "Connection" to "keep-alive",
                "Proxy-Authorization" to "Basic x",
                ":method" to "POST",
                "X-Bad\r\nInjected" to "value",
                "X-Bad-Val" to "a\nb",
            ),
        )
        assertEquals(mapOf("Authorization" to "Bearer abc", "X-Custom-Token" to "12345"), cleaned)
    }

    @Test
    fun `buildStagePayload injects extended GM APIs, require sources, and error reporting`() {
        val reqUrl = "https://cdn.example.com/helper.js"
        val script = UserScriptItem(
            id = "ext1",
            name = "Extended",
            matches = listOf("*://*/*"),
            runAt = "document-end",
            enabled = true,
            requires = listOf(reqUrl),
            code = "GM_xmlhttpRequest({ url: 'https://api.example.com/data' });",
        )
        val payload = UserScriptEngine.buildStagePayload(
            scripts = listOf(script),
            url = "https://example.com/",
            stage = "document-end",
            bridgeName = "__zbHostBridge",
            token = "tokXYZ",
            requireSources = mapOf(reqUrl to "var __REQ_LOADED__=42;"),
        )
        assertTrue(payload.contains("GM_xmlhttpRequest"))
        assertTrue(payload.contains("xmlHttpRequest"))
        assertTrue(payload.contains("GM_listValues"))
        assertTrue(payload.contains("GM_setClipboard"))
        assertTrue(payload.contains("GM_openInTab"))
        assertTrue(payload.contains("GM_registerMenuCommand"))
        assertTrue(payload.contains("GM_addElement"))
        assertTrue(payload.contains("gmReportLog"))
        assertTrue(payload.contains("var __REQ_LOADED__=42;"))
        assertTrue(payload.indexOf("var __REQ_LOADED__=42;") < payload.indexOf("GM_xmlhttpRequest({ url:"))
    }
}
