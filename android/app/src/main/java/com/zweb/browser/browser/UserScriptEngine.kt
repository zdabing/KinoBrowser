package com.zweb.browser.browser

import com.zweb.browser.model.UserScriptItem
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Parses Greasemonkey/Tampermonkey metadata headers, evaluates URL @match/@include/@exclude
 * rules, and builds isolated per-stage execution payloads with GM_* API shims.
 */
object UserScriptEngine {
    private val json = Json

    data class ParsedUserScriptMeta(
        val name: String,
        val version: String,
        val description: String,
        val matches: List<String>,
        val excludes: List<String>,
        val runAt: String,
        val downloadUrl: String = "",
        val updateUrl: String = "",
    )

    val SAMPLE_SCRIPT: String = """
        // ==UserScript==
        // @name         示例：强制启用网页文字选中
        // @version      1.0
        // @description  解除部分网站禁止复制与文字选中的 CSS 限制
        // @match        *://*/*
        // @run-at       document-end
        // ==/UserScript==

        (function() {
            'use strict';
            GM_addStyle('*, *::before, *::after { -webkit-user-select: text !important; user-select: text !important; }');
        })();
    """.trimIndent()

    private val META_BLOCK_RE = Regex("""//\s*==UserScript==([\s\S]*?)//\s*==/UserScript==""")
    private val META_LINE_RE = Regex("""^\s*//\s*@([A-Za-z0-9_-]+)\s+(.*)$""")

    fun parseMetadata(code: String, fallbackName: String = "未命名脚本"): ParsedUserScriptMeta {
        val block = META_BLOCK_RE.find(code)?.groupValues?.getOrNull(1).orEmpty()
        var name = ""
        var version = "1.0"
        var description = ""
        var runAt = "document-end"
        var downloadUrl = ""
        var updateUrl = ""
        val matches = mutableListOf<String>()
        val excludes = mutableListOf<String>()

        block.lineSequence().forEach { line ->
            val m = META_LINE_RE.matchEntire(line) ?: return@forEach
            val key = m.groupValues[1].lowercase()
            val value = m.groupValues[2].trim()
            if (value.isEmpty()) return@forEach
            when (key) {
                "name" -> if (name.isEmpty()) name = value
                "version" -> version = value
                "description" -> if (description.isEmpty()) description = value
                "match", "include" -> if (value !in matches) matches.add(value)
                "exclude", "exclude-match" -> if (value !in excludes) excludes.add(value)
                "run-at" -> runAt = normalizeRunAt(value)
                "downloadurl" -> if (downloadUrl.isEmpty() && !value.equals("none", ignoreCase = true) && isHttpUrl(value)) {
                    downloadUrl = value
                }
                "updateurl" -> if (updateUrl.isEmpty() && !value.equals("none", ignoreCase = true) && isHttpUrl(value)) {
                    updateUrl = value
                }
            }
        }

        if (matches.isEmpty()) {
            matches.add("*://*/*")
        }
        return ParsedUserScriptMeta(
            name = name.ifBlank { fallbackName },
            version = version.ifBlank { "1.0" },
            description = description,
            matches = matches,
            excludes = excludes,
            runAt = normalizeRunAt(runAt),
            downloadUrl = downloadUrl,
            updateUrl = updateUrl,
        )
    }

    private fun isHttpUrl(raw: String): Boolean =
        raw.startsWith("http://", ignoreCase = true) || raw.startsWith("https://", ignoreCase = true)

    fun isMetaOnlyUrl(url: String): Boolean {
        val clean = url.trim()
        if (!isHttpUrl(clean)) return false
        val pathOnly = clean.substringBefore('#').substringBefore('?')
        return pathOnly.endsWith(".meta.js", ignoreCase = true)
    }

    fun resolveDownloadSourceUrl(sourceUrl: String, meta: ParsedUserScriptMeta): String {
        for (raw in listOf(sourceUrl, meta.downloadUrl, meta.updateUrl)) {
            val clean = raw.trim()
            if (isHttpUrl(clean) && !isMetaOnlyUrl(clean)) {
                return clean
            }
        }
        return ""
    }

    fun hasExecutableBody(code: String): Boolean {
        val stripped = META_BLOCK_RE.replace(code, "")
        return stripped.lineSequence().any { line ->
            val trimmed = line.trim()
            trimmed.isNotEmpty() && !trimmed.startsWith("//")
        }
    }

    fun isUserScriptUrl(url: String): Boolean {
        val clean = url.trim()
        if (!isHttpUrl(clean)) return false
        val pathOnly = clean.substringBefore('#').substringBefore('?')
        return pathOnly.endsWith(".user.js", ignoreCase = true)
    }

    fun normalizeRunAt(raw: String): String = when (raw.trim().lowercase()) {
        "document-start" -> "document-start"
        "document-idle" -> "document-idle"
        else -> "document-end"
    }

    fun matchesPattern(pattern: String, url: String): Boolean {
        val p = pattern.trim()
        val u = url.trim()
        if (p.isEmpty() || u.isEmpty()) return false
        if (p == "*" || p == "<all_urls>" || p == "*://*/*") {
            return u.startsWith("http://", ignoreCase = true) || u.startsWith("https://", ignoreCase = true)
        }
        if (p.length >= 2 && p.startsWith('/') && p.endsWith('/')) {
            return runCatching {
                Regex(p.substring(1, p.length - 1), RegexOption.IGNORE_CASE).containsMatchIn(u)
            }.getOrDefault(false)
        }
        // Standard match pattern syntax: <scheme>://<host>/<path>
        val schemeSep = p.indexOf("://")
        val uSchemeSep = u.indexOf("://")
        if (schemeSep > 0 && uSchemeSep > 0) {
            val pScheme = p.substring(0, schemeSep).lowercase()
            val uScheme = u.substring(0, uSchemeSep).lowercase()
            if (pScheme != "*" && pScheme != uScheme) return false
            if (pScheme == "*" && uScheme != "http" && uScheme != "https") return false

            val pRest = p.substring(schemeSep + 3)
            val uRest = u.substring(uSchemeSep + 3)
            val pSlash = pRest.indexOf('/')
            val uSlash = uRest.indexOf('/')
            val pHost = (if (pSlash >= 0) pRest.substring(0, pSlash) else pRest).lowercase()
            val pPath = if (pSlash >= 0) pRest.substring(pSlash) else "/*"
            val uHostPort = (if (uSlash >= 0) uRest.substring(0, uSlash) else uRest).lowercase()
            val uHost = uHostPort.substringBefore(':')
            val uPath = if (uSlash >= 0) uRest.substring(uSlash) else "/"

            if (!matchHost(pHost, uHost)) return false
            return wildcardToRegex(pPath).matches(uPath)
        }
        return wildcardToRegex(p).matches(u)
    }

    private fun matchHost(patternHost: String, targetHost: String): Boolean {
        if (patternHost == "*") return targetHost.isNotEmpty()
        if (patternHost.startsWith("*.")) {
            val base = patternHost.removePrefix("*.")
            return targetHost == base || targetHost.endsWith(".$base")
        }
        return wildcardToRegex(patternHost).matches(targetHost)
    }

    private fun wildcardToRegex(glob: String): Regex {
        val sb = StringBuilder("^")
        for (ch in glob) {
            when (ch) {
                '*' -> sb.append(".*")
                '?' -> sb.append('.')
                '.', '+', '(', ')', '[', ']', '{', '}', '^', '$', '|', '\\' -> {
                    sb.append('\\').append(ch)
                }
                else -> sb.append(ch)
            }
        }
        sb.append('$')
        return Regex(sb.toString(), RegexOption.IGNORE_CASE)
    }

    fun matchesUrl(script: UserScriptItem, url: String): Boolean {
        if (!script.enabled || script.code.isBlank()) return false
        if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) {
            return false
        }
        val included = script.matches.any { matchesPattern(it, url) }
        if (!included) return false
        return script.excludes.none { matchesPattern(it, url) }
    }

    fun buildStagePayload(
        scripts: List<UserScriptItem>,
        url: String,
        stage: String,
        bridgeName: String,
        token: String,
    ): String {
        val normalizedStage = normalizeRunAt(stage)
        val matching = scripts.filter {
            normalizeRunAt(it.runAt) == normalizedStage && matchesUrl(it, url)
        }
        if (matching.isEmpty()) return ""
        val qBridge = json.encodeToString(bridgeName)
        val qToken = json.encodeToString(token)
        return buildString {
            append("(function(){")
            append("window.__zbUsRan=window.__zbUsRan||{};")
            matching.forEach { script ->
                val qId = json.encodeToString(script.id)
                val qName = json.encodeToString(script.name)
                val qVer = json.encodeToString(script.version)
                append("if(!window.__zbUsRan[").append(qId).append("]){")
                append("window.__zbUsRan[").append(qId).append("]=1;")
                append("(function(unsafeWindow,GM_info,GM_addStyle,GM_getValue,GM_setValue,GM_deleteValue){")
                append("try{\n").append(script.code).append("\n}catch(_){}")
                append("})(window,")
                append("{script:{name:").append(qName).append(",version:").append(qVer).append("}},")
                append("function(css){try{var s=document.createElement('style');s.textContent=String(css||'');(document.head||document.documentElement).appendChild(s);return s;}catch(_){return null;}},")
                append("function(k,def){try{var b=window[").append(qBridge).append("];if(!b||typeof b.gmGetValue!=='function')return def;var r=b.gmGetValue(").append(qId).append(",String(k||''),").append(qToken).append(");return r?JSON.parse(r):def;}catch(_){return def;}},")
                append("function(k,v){try{var b=window[").append(qBridge).append("];if(b&&typeof b.gmSetValue==='function'){b.gmSetValue(").append(qId).append(",String(k||''),JSON.stringify(v===undefined?null:v),").append(qToken).append(");}}catch(_){}},")
                append("function(k){try{var b=window[").append(qBridge).append("];if(b&&typeof b.gmDeleteValue==='function'){b.gmDeleteValue(").append(qId).append(",String(k||''),").append(qToken).append(");}}catch(_){}}")
                append(");}")
            }
            append("})();")
        }
    }
}
