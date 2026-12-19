package com.zweb.browser.browser

import com.zweb.browser.model.UserScriptItem
import java.net.URI
import java.util.Locale
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Parses Greasemonkey/Tampermonkey metadata headers, evaluates URL @match/@include/@exclude
 * rules, enforces @connect host allowlists with Anti-SSRF checks, and builds isolated per-stage
 * execution payloads with GM_* / GM.* API shims and @require dependencies.
 */
object UserScriptEngine {
    const val MAX_REQUIRE_URLS_PER_SCRIPT = 8
    const val MAX_REQUIRE_BYTES = 512 * 1024

    private val json = Json
    private val IPV4_RE = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""")
    private val MULTI_LABEL_PUBLIC_SUFFIXES = setOf(
        "com.cn", "net.cn", "org.cn", "gov.cn", "edu.cn", "ac.cn",
        "co.uk", "org.uk", "ac.uk", "gov.uk",
        "co.jp", "ne.jp", "or.jp", "ac.jp", "go.jp",
        "com.tw", "org.tw", "net.tw", "edu.tw",
        "com.hk", "org.hk", "net.hk", "edu.hk",
        "com.au", "net.au", "org.au",
    )
    private val FORBIDDEN_XHR_HEADERS = setOf(
        "host",
        "content-length",
        "transfer-encoding",
        "connection",
        "upgrade",
        "te",
        "trailer",
        "keep-alive",
    )

    data class ParsedUserScriptMeta(
        val name: String,
        val version: String,
        val description: String,
        val matches: List<String>,
        val excludes: List<String>,
        val runAt: String,
        val downloadUrl: String = "",
        val updateUrl: String = "",
        val grants: List<String> = emptyList(),
        val connects: List<String> = emptyList(),
        val requires: List<String> = emptyList(),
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
        val grants = mutableListOf<String>()
        val connects = mutableListOf<String>()
        val requires = mutableListOf<String>()

        block.lineSequence().forEach { line ->
            val m = META_LINE_RE.matchEntire(line) ?: return@forEach
            val key = m.groupValues[1].lowercase(Locale.US)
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
                "grant" -> if (value !in grants) grants.add(value)
                "connect" -> {
                    val norm = value.lowercase(Locale.US)
                    if (norm !in connects) connects.add(norm)
                }
                "require" -> if (isHttpUrl(value) && value !in requires && requires.size < MAX_REQUIRE_URLS_PER_SCRIPT) {
                    requires.add(value)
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
            grants = grants,
            connects = connects,
            requires = requires,
        )
    }

    private fun isHttpUrl(raw: String): Boolean =
        raw.startsWith("http://", ignoreCase = true) || raw.startsWith("https://", ignoreCase = true)

    fun extractHost(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return ""
        val host = runCatching {
            val candidate = if (trimmed.contains("://")) trimmed else "http://$trimmed"
            URI(candidate).host.orEmpty()
        }.getOrDefault("").ifBlank {
            trimmed
                .substringAfter("://", trimmed)
                .substringBefore('/')
                .substringBefore('?')
                .substringBefore('#')
                .substringBeforeLast(':')
        }
        return host.trim().trim('[', ']').trimEnd('.').lowercase(Locale.US)
    }

    fun isPrivateOrLoopbackHost(host: String): Boolean {
        val h = host.trim().trim('[', ']').trimEnd('.').lowercase(Locale.US)
        if (h.isEmpty()) return true
        if (h == "localhost" || h.endsWith(".localhost") || h == "::1" || h == "::" || h == "0:0:0:0:0:0:0:1") {
            return true
        }
        if (h.startsWith("fc") || h.startsWith("fd") || h.startsWith("fe80:")) {
            return true
        }
        val mapped = if (h.startsWith("::ffff:")) h.removePrefix("::ffff:") else h
        val m = IPV4_RE.matchEntire(mapped) ?: return false
        val a = m.groupValues[1].toIntOrNull() ?: return true
        val b = m.groupValues[2].toIntOrNull() ?: return true
        val c = m.groupValues[3].toIntOrNull() ?: return true
        val d = m.groupValues[4].toIntOrNull() ?: return true
        if (a > 255 || b > 255 || c > 255 || d > 255) return true
        return a == 127 ||
            a == 10 ||
            a == 0 ||
            (a == 192 && b == 168) ||
            (a == 172 && b in 16..31) ||
            (a == 169 && b == 254)
    }

    fun isPublicHttpUrl(url: String): Boolean {
        val clean = url.trim()
        if (!isHttpUrl(clean)) return false
        val host = extractHost(clean)
        return host.isNotEmpty() && !isPrivateOrLoopbackHost(host)
    }

    private fun registrableDomain(host: String): String {
        val clean = host.trim().trimEnd('.').lowercase(Locale.US)
        val labels = clean.split('.').filter { it.isNotEmpty() }
        if (labels.size <= 2) return clean
        val lastTwo = "${labels[labels.size - 2]}.${labels[labels.size - 1]}"
        return if (lastTwo in MULTI_LABEL_PUBLIC_SUFFIXES && labels.size >= 3) {
            "${labels[labels.size - 3]}.$lastTwo"
        } else {
            lastTwo
        }
    }

    private fun hostMatchesRule(ruleHost: String, targetHost: String): Boolean {
        val r = ruleHost.trim().trimEnd('.').lowercase(Locale.US)
        val t = targetHost.trim().trimEnd('.').lowercase(Locale.US)
        if (r.isEmpty() || t.isEmpty()) return false
        if (r == "*") return true
        val cleaned = if (r.startsWith("*.")) r.removePrefix("*.") else r
        return t == cleaned || t.endsWith(".$cleaned")
    }

    fun isConnectAllowed(
        script: UserScriptItem,
        pageUrl: String,
        targetUrl: String,
    ): Pair<Boolean, String> {
        val target = targetUrl.trim()
        if (!isHttpUrl(target)) {
            return false to "仅支持 http:// 或 https:// 请求"
        }
        val targetHost = extractHost(target)
        if (targetHost.isEmpty()) {
            return false to "目标地址域名无效"
        }
        if (isPrivateOrLoopbackHost(targetHost)) {
            return false to "出于安全考虑，禁止访问内网或本地地址：$targetHost"
        }
        val pageHost = extractHost(pageUrl)
        val effectiveConnects = script.connects.ifEmpty { parseMetadata(script.code).connects }
        if (effectiveConnects.isEmpty()) {
            val sameSite = pageHost.isNotEmpty() && (
                targetHost == pageHost ||
                    targetHost.endsWith(".$pageHost") ||
                    registrableDomain(targetHost) == registrableDomain(pageHost)
                )
            return if (sameSite) {
                true to ""
            } else {
                false to "目标域名 $targetHost 未在脚本 @connect 白名单中"
            }
        }
        for (raw in effectiveConnects) {
            val token = raw.trim().lowercase(Locale.US)
            if (token.isEmpty()) continue
            if (token == "*") return true to ""
            if (token == "self") {
                if (pageHost.isNotEmpty() && hostMatchesRule(pageHost, targetHost)) {
                    return true to ""
                }
                continue
            }
            if (hostMatchesRule(token, targetHost)) {
                return true to ""
            }
        }
        return false to "目标域名 $targetHost 未在脚本 @connect 白名单中"
    }

    fun sanitizeXhrHeaders(rawHeaders: Map<String, String>): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for ((k, v) in rawHeaders) {
            val key = k.trim()
            val value = v.trim()
            if (key.isEmpty() || key.startsWith(':')) continue
            if (key.contains('\r') || key.contains('\n') || value.contains('\r') || value.contains('\n')) continue
            val lower = key.lowercase(Locale.US)
            if (lower in FORBIDDEN_XHR_HEADERS || lower.startsWith("proxy-")) continue
            out[key] = value
        }
        return out
    }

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

    fun normalizeRunAt(raw: String): String = when (raw.trim().lowercase(Locale.US)) {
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
        val schemeSep = p.indexOf("://")
        val uSchemeSep = u.indexOf("://")
        if (schemeSep > 0 && uSchemeSep > 0) {
            val pScheme = p.substring(0, schemeSep).lowercase(Locale.US)
            val uScheme = u.substring(0, uSchemeSep).lowercase(Locale.US)
            if (pScheme != "*" && pScheme != uScheme) return false
            if (pScheme == "*" && uScheme != "http" && uScheme != "https") return false

            val pRest = p.substring(schemeSep + 3)
            val uRest = u.substring(uSchemeSep + 3)
            val pSlash = pRest.indexOf('/')
            val uSlash = uRest.indexOf('/')
            val pHost = (if (pSlash >= 0) pRest.substring(0, pSlash) else pRest).lowercase(Locale.US)
            val pPath = if (pSlash >= 0) pRest.substring(pSlash) else "/*"
            val uHostPort = (if (uSlash >= 0) uRest.substring(0, uSlash) else uRest).lowercase(Locale.US)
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
        if (!isHttpUrl(url)) return false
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
        requireSources: Map<String, String> = emptyMap(),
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
            append("var __zbB=window[").append(qBridge).append("];")
            append("var __zbT=").append(qToken).append(";")
            append("window.__zbUsRan=window.__zbUsRan||{};")
            append("window.__zbUsXhrMap=window.__zbUsXhrMap||{};")
            append("window.__zbUsXhrSeq=window.__zbUsXhrSeq||0;")
            append("window.__zbUsMenuMap=window.__zbUsMenuMap||{};")
            append("window.__zbUsMenuSeq=window.__zbUsMenuSeq||0;")
            append("window.__zbUsValListeners=window.__zbUsValListeners||{};")
            append("if(!window.__zbUsXhrDeliver){")
            append("window.__zbUsXhrDeliver=function(reqId,payload,tok){")
            append("if(tok!==__zbT)return;")
            append("var entry=window.__zbUsXhrMap[reqId];if(!entry)return;")
            append("delete window.__zbUsXhrMap[reqId];")
            append("var d=entry.details||{};var rt=String(d.responseType||'').toLowerCase();")
            append("var respText=typeof payload.responseText==='string'?payload.responseText:'';")
            append("var respVal=respText;")
            append("if((rt==='arraybuffer'||rt==='blob')&&payload.bodyBase64){")
            append("try{var bin=atob(payload.bodyBase64);var bytes=new Uint8Array(bin.length);for(var bi=0;bi<bin.length;bi++)bytes[bi]=bin.charCodeAt(bi);respVal=rt==='blob'?new Blob([bytes],{type:payload.contentType||'application/octet-stream'}):bytes.buffer;}catch(_){respVal=null;}")
            append("}else if(rt==='json'&&respText){try{respVal=JSON.parse(respText);}catch(_){respVal=null;}}")
            append("var respObj={readyState:4,status:payload.status||0,statusText:payload.statusText||'',finalUrl:payload.finalUrl||entry.url||'',responseHeaders:payload.responseHeaders||'',responseText:respText,response:respVal,responseXML:null,context:d.context,error:payload.error||''};")
            append("try{if(typeof d.onreadystatechange==='function')d.onreadystatechange(respObj);}catch(_){}")
            append("var evt=payload.event||'load';")
            append("try{if(evt==='abort'&&typeof d.onabort==='function')d.onabort(respObj);else if(evt==='timeout'&&typeof d.ontimeout==='function')d.ontimeout(respObj);else if(evt==='error'&&typeof d.onerror==='function')d.onerror(respObj);else if(typeof d.onload==='function')d.onload(respObj);}catch(_){}")
            append("try{if(typeof d.onloadend==='function')d.onloadend(respObj);}catch(_){}")
            append("};}")
            append("if(!window.__zbUsMenuInvoke){")
            append("window.__zbUsMenuInvoke=function(scriptId,cmdId,tok){")
            append("if(tok!==__zbT)return;")
            append("var fn=window.__zbUsMenuMap[scriptId+':'+cmdId];")
            append("if(typeof fn==='function'){try{fn();}catch(e){try{if(__zbB&&typeof __zbB.gmReportLog==='function')__zbB.gmReportLog(scriptId,'ERROR',String((e&&e.stack)||e),String((window.location&&window.location.href)||''),__zbT);}catch(_){}}}")
            append("};}")

            matching.forEach { script ->
                val meta = parseMetadata(script.code, script.name)
                val effGrants = script.grants.ifEmpty { meta.grants }
                val effConnects = script.connects.ifEmpty { meta.connects }
                val effRequires = script.requires.ifEmpty { meta.requires }
                val qId = json.encodeToString(script.id)
                val qInfo = buildString {
                    append("{script:{")
                    append("name:").append(json.encodeToString(script.name)).append(',')
                    append("version:").append(json.encodeToString(script.version)).append(',')
                    append("description:").append(json.encodeToString(script.description)).append(',')
                    append("matches:").append(json.encodeToString(script.matches)).append(',')
                    append("excludes:").append(json.encodeToString(script.excludes)).append(',')
                    append("grants:").append(json.encodeToString(effGrants)).append(',')
                    append("connects:").append(json.encodeToString(effConnects)).append(',')
                    append("requires:").append(json.encodeToString(effRequires)).append(',')
                    append("runAt:").append(json.encodeToString(script.runAt))
                    append("},scriptHandler:'KinoBrowser',version:'2.0'}")
                }
                val bundledRequires = effRequires.mapNotNull { reqUrl ->
                    requireSources[reqUrl]?.takeIf { it.isNotBlank() }
                }

                append("if(!window.__zbUsRan[").append(qId).append("]){")
                append("window.__zbUsRan[").append(qId).append("]=1;")
                append("(function(__id){")
                append("function __zbLog(level,msg){try{if(__zbB&&typeof __zbB.gmReportLog==='function')__zbB.gmReportLog(__id,level,String(msg||''),String((window.location&&window.location.href)||''),__zbT);}catch(_){}}")
                append("var unsafeWindow=window;")
                append("var GM_info=").append(qInfo).append(";")
                append("function GM_addStyle(css){try{var s=document.createElement('style');s.textContent=String(css||'');(document.head||document.documentElement).appendChild(s);return s;}catch(_){return null;}}")
                append("function GM_addElement(a,b,c){try{var p=null,tag='',attrs={};if(typeof a==='string'){p=document.head||document.documentElement;tag=a;attrs=b||{};}else{p=a||document.head||document.documentElement;tag=String(b||'');attrs=c||{};}var el=document.createElement(tag);for(var k in attrs){if(!Object.prototype.hasOwnProperty.call(attrs,k))continue;if(k==='textContent')el.textContent=String(attrs[k]);else el.setAttribute(k,String(attrs[k]));}p.appendChild(el);return el;}catch(_){return null;}}")
                append("function GM_getValue(k,def){try{if(!__zbB||typeof __zbB.gmGetValue!=='function')return def;var r=__zbB.gmGetValue(__id,String(k||''),__zbT);return r?JSON.parse(r):def;}catch(_){return def;}}")
                append("function GM_setValue(k,v){var ks=String(k||'');var oldV=GM_getValue(ks,undefined);try{if(__zbB&&typeof __zbB.gmSetValue==='function'){__zbB.gmSetValue(__id,ks,JSON.stringify(v===undefined?null:v),__zbT);}}catch(_){}var ls=window.__zbUsValListeners[__id+':'+ks]||[];for(var i=0;i<ls.length;i++){try{ls[i].fn(ks,oldV,v,false);}catch(_){}}}")
                append("function GM_deleteValue(k){var ks=String(k||'');var oldV=GM_getValue(ks,undefined);try{if(__zbB&&typeof __zbB.gmDeleteValue==='function'){__zbB.gmDeleteValue(__id,ks,__zbT);}}catch(_){}var ls=window.__zbUsValListeners[__id+':'+ks]||[];for(var i=0;i<ls.length;i++){try{ls[i].fn(ks,oldV,undefined,false);}catch(_){}}}")
                append("function GM_listValues(){try{if(!__zbB||typeof __zbB.gmListValues!=='function')return [];var r=__zbB.gmListValues(__id,__zbT);return r?JSON.parse(r):[];}catch(_){return [];}}")
                append("var __zbLSeq=0;")
                append("function GM_addValueChangeListener(k,fn){var ks=String(k||'');var lid='vl_'+(++__zbLSeq);if(typeof fn==='function'){var key=__id+':'+ks;window.__zbUsValListeners[key]=window.__zbUsValListeners[key]||[];window.__zbUsValListeners[key].push({id:lid,fn:fn});}return lid;}")
                append("function GM_removeValueChangeListener(lid){var prefix=__id+':';for(var key in window.__zbUsValListeners){if(key.indexOf(prefix)!==0)continue;window.__zbUsValListeners[key]=(window.__zbUsValListeners[key]||[]).filter(function(x){return x.id!==lid;});}}")
                append("function GM_log(){try{var parts=[];for(var i=0;i<arguments.length;i++)parts.push(String(arguments[i]));__zbLog('INFO',parts.join(' '));}catch(_){}}")
                append("function GM_setClipboard(data){try{if(__zbB&&typeof __zbB.gmSetClipboard==='function')__zbB.gmSetClipboard(__id,String(data===undefined?'':data),__zbT);}catch(_){}}")
                append("function GM_openInTab(u,opt){try{var abs=new URL(String(u||''),window.location.href).toString();var active=typeof opt==='boolean'?opt:(opt&&opt.active!==undefined?Boolean(opt.active):true);if(__zbB&&typeof __zbB.gmOpenInTab==='function')__zbB.gmOpenInTab(__id,abs,active,__zbT);}catch(_){}return {closed:false,close:function(){}};}")
                append("function GM_notification(a,b){try{var title='',text='';if(a&&typeof a==='object'){title=String(a.title||'');text=String(a.text||'');}else{text=String(a||'');title=String(b||'');}if(__zbB&&typeof __zbB.gmNotify==='function')__zbB.gmNotify(__id,title,text,__zbT);}catch(_){}}")
                append("function GM_registerMenuCommand(caption,fn){var cid='cmd_'+(++window.__zbUsMenuSeq);window.__zbUsMenuMap[__id+':'+cid]=fn;try{if(__zbB&&typeof __zbB.gmRegisterMenuCommand==='function')__zbB.gmRegisterMenuCommand(__id,cid,String(caption||''),__zbT);}catch(_){}return cid;}")
                append("function GM_unregisterMenuCommand(cid){delete window.__zbUsMenuMap[__id+':'+cid];try{if(__zbB&&typeof __zbB.gmUnregisterMenuCommand==='function')__zbB.gmUnregisterMenuCommand(__id,String(cid||''),__zbT);}catch(_){}}")
                append("function GM_xmlhttpRequest(details){")
                append("var d=details||{};var reqId='xhr_'+(++window.__zbUsXhrSeq);var resolvedUrl='';")
                append("try{resolvedUrl=new URL(String(d.url||''),window.location.href).toString();}catch(_){resolvedUrl=String(d.url||'');}")
                append("var bodyData='';if(d.data!==undefined&&d.data!==null){bodyData=typeof d.data==='string'?d.data:String(d.data);}")
                append("var payload={method:String(d.method||'GET').toUpperCase(),url:resolvedUrl,headers:d.headers&&typeof d.headers==='object'?d.headers:{},data:bodyData,timeout:Number(d.timeout||15000),anonymous:Boolean(d.anonymous),responseType:String(d.responseType||'').toLowerCase()};")
                append("window.__zbUsXhrMap[reqId]={details:d,url:resolvedUrl};")
                append("try{if(typeof d.onloadstart==='function')d.onloadstart({readyState:1,finalUrl:resolvedUrl,context:d.context});}catch(_){}")
                append("if(!__zbB||typeof __zbB.gmXhrRequest!=='function'){window.__zbUsXhrDeliver(reqId,{event:'error',status:0,error:'GM_xmlhttpRequest bridge unavailable'},__zbT);return {abort:function(){}};}")
                append("try{__zbB.gmXhrRequest(__id,reqId,JSON.stringify(payload),__zbT);}catch(e){window.__zbUsXhrDeliver(reqId,{event:'error',status:0,error:String(e)},__zbT);}")
                append("return {abort:function(){try{if(__zbB&&typeof __zbB.gmXhrAbort==='function')__zbB.gmXhrAbort(reqId,__zbT);}catch(_){}}};")
                append("}")
                append("var GM={info:GM_info,addStyle:GM_addStyle,addElement:GM_addElement,getValue:function(k,d){return Promise.resolve(GM_getValue(k,d));},setValue:function(k,v){GM_setValue(k,v);return Promise.resolve();},deleteValue:function(k){GM_deleteValue(k);return Promise.resolve();},listValues:function(){return Promise.resolve(GM_listValues());},setClipboard:function(d){GM_setClipboard(d);return Promise.resolve();},openInTab:function(u,o){return Promise.resolve(GM_openInTab(u,o));},notification:function(a,b){GM_notification(a,b);return Promise.resolve();},registerMenuCommand:function(c,f){return Promise.resolve(GM_registerMenuCommand(c,f));},unregisterMenuCommand:function(id){GM_unregisterMenuCommand(id);return Promise.resolve();},xmlHttpRequest:function(d){var ctrl=null;var p=new Promise(function(res,rej){var opt={};for(var k in (d||{})){if(Object.prototype.hasOwnProperty.call(d,k))opt[k]=d[k];}var origLoad=opt.onload,origErr=opt.onerror,origTo=opt.ontimeout,origAb=opt.onabort;opt.onload=function(r){if(typeof origLoad==='function')origLoad(r);res(r);};opt.onerror=function(r){if(typeof origErr==='function')origErr(r);rej(r);};opt.ontimeout=function(r){if(typeof origTo==='function')origTo(r);rej(r);};opt.onabort=function(r){if(typeof origAb==='function')origAb(r);rej(r);};ctrl=GM_xmlhttpRequest(opt);});p.abort=function(){if(ctrl&&typeof ctrl.abort==='function')ctrl.abort();};return p;}};")
                append("try{\n")
                bundledRequires.forEach { reqCode ->
                    append(reqCode).append("\n;\n")
                }
                append(script.code)
                append("\n}catch(__zbErr){__zbLog('ERROR',(__zbErr&&(__zbErr.stack||__zbErr.message))||String(__zbErr));}")
                append("})(").append(qId).append(");}")
            }
            append("})();")
        }
    }
}
