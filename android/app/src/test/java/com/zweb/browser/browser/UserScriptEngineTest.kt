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
}
