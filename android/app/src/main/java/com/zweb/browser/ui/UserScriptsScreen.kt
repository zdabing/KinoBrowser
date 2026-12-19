package com.zweb.browser.ui

import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zweb.browser.browser.AdBlockFilter
import com.zweb.browser.browser.UserScriptEngine
import com.zweb.browser.model.UserScriptItem
import com.zweb.browser.model.UserScriptLogEntry
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.zweb.browser.ui.components.KinoBadgePill
import com.zweb.browser.ui.components.KinoCard
import com.zweb.browser.ui.components.KinoDivider
import com.zweb.browser.ui.components.KinoEmptyStateCard
import com.zweb.browser.ui.components.KinoIcons
import com.zweb.browser.ui.components.KinoLinearProgressBar
import com.zweb.browser.ui.components.KinoModalBottomSheet
import com.zweb.browser.ui.components.KinoPrimaryPillButton
import com.zweb.browser.ui.components.KinoSwitch
import com.zweb.browser.ui.components.KinoTextField
import com.zweb.browser.ui.components.KinoTopBar
import com.zweb.browser.ui.components.KinoTopBarActionPill
import com.zweb.browser.ui.theme.KinoTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val MAX_USER_SCRIPT_IMPORT_BYTES = 1024 * 1024

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun UserScriptsScreen(
    viewModel: BrowserViewModel,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val colors = KinoTheme.colors
    val scope = rememberCoroutineScope()
    val scripts by viewModel.userScripts.collectAsState()
    val scriptLogs by viewModel.userScriptLogs.collectAsState()
    val menuCommands by viewModel.activeUserScriptMenuCommands.collectAsState()
    val cachedRequires by viewModel.cachedRequireUrls.collectAsState()

    var editingScript by remember { mutableStateOf<UserScriptItem?>(null) }
    var editorOpen by remember { mutableStateOf(false) }
    var codeDraft by remember { mutableStateOf("") }
    var urlInstallOpen by remember { mutableStateOf(false) }
    var urlDraft by remember { mutableStateOf("") }
    var urlInstalling by remember { mutableStateOf(false) }
    var updatingAll by remember { mutableStateOf(false) }
    var updatingScriptIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var logSheetOpen by remember { mutableStateOf(false) }
    var logFilterScriptId by remember { mutableStateOf<String?>(null) }

    val errorLogCount = remember(scriptLogs) { scriptLogs.count { it.level == "ERROR" } }
    val errorCountByScript = remember(scriptLogs) {
        scriptLogs.filter { it.level == "ERROR" }.groupingBy { it.scriptId }.eachCount()
    }

    fun readClipboardText(): String {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return ""
        val clip = cm.primaryClip ?: return ""
        if (clip.itemCount <= 0) return ""
        return clip.getItemAt(0).coerceToText(context)?.toString().orEmpty()
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val readRes = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        val out = java.io.ByteArrayOutputStream()
                        val buf = ByteArray(16 * 1024)
                        var total = 0
                        while (true) {
                            val n = stream.read(buf)
                            if (n <= 0) break
                            total += n
                            if (total > MAX_USER_SCRIPT_IMPORT_BYTES) {
                                error("脚本文件超过 1 MB 上限")
                            }
                            out.write(buf, 0, n)
                        }
                        out.toByteArray().toString(Charsets.UTF_8)
                    } ?: error("无法读取脚本文件")
                }
            }
            val raw = readRes.getOrElse { err ->
                Toast.makeText(context, "导入失败：${err.message ?: "读取失败"}", Toast.LENGTH_SHORT).show()
                return@launch
            }
            if (raw.isBlank()) {
                Toast.makeText(context, "读取脚本文件失败或内容为空", Toast.LENGTH_SHORT).show()
                return@launch
            }
            viewModel.saveUserScript(raw)
                .onSuccess { saved ->
                    Toast.makeText(context, "已导入脚本：${saved.name}", Toast.LENGTH_SHORT).show()
                }
                .onFailure { err ->
                    Toast.makeText(context, "导入失败：${err.message ?: "格式异常"}", Toast.LENGTH_SHORT).show()
                }
        }
    }

    val updatableCount = remember(scripts) {
        scripts.count { item ->
            UserScriptEngine.resolveDownloadSourceUrl(
                item.sourceUrl,
                UserScriptEngine.parseMetadata(item.code),
            ).isNotBlank()
        }
    }

    Scaffold(
        containerColor = colors.background,
        topBar = {
            KinoTopBar(
                title = "用户脚本",
                onBack = onBack,
                actions = {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        KinoTopBarActionPill(
                            text = "URL",
                            containerColor = colors.surfaceSubtle,
                            contentColor = colors.textPrimary,
                            onClick = {
                                urlDraft = ""
                                urlInstallOpen = true
                            },
                        )
                        KinoTopBarActionPill(
                            text = "导入",
                            containerColor = colors.surfaceSubtle,
                            contentColor = colors.textPrimary,
                            onClick = { importLauncher.launch(arrayOf("text/*", "application/javascript", "*/*")) },
                        )
                        KinoTopBarActionPill(
                            text = "新建",
                            leadingIcon = KinoIcons.Plus,
                            containerColor = colors.primarySoft,
                            contentColor = colors.primaryDeep,
                            onClick = {
                                editingScript = null
                                codeDraft = ""
                                editorOpen = true
                            },
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (menuCommands.isNotEmpty()) {
                item(key = "active_menu_commands") {
                    KinoCard(
                        modifier = Modifier.fillMaxWidth(),
                        contentPadding = PaddingValues(14.dp),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "当前页面脚本命令",
                                color = colors.textPrimary,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                menuCommands.forEach { cmd ->
                                    Surface(
                                        onClick = {
                                            viewModel.invokeUserScriptMenuCommand(cmd.scriptId, cmd.commandId)
                                        },
                                        shape = CircleShape,
                                        color = colors.primarySoft,
                                    ) {
                                        Text(
                                            text = cmd.caption,
                                            color = colors.primaryDeep,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (scripts.isEmpty()) {
                item {
                    KinoEmptyStateCard(
                        icon = KinoIcons.Code,
                        title = "暂无用户脚本",
                        description = "支持 GM_xmlhttpRequest、@connect 白名单、@require 依赖缓存与异常日志",
                        actionLabel = "从 URL 安装",
                        onAction = {
                            urlDraft = ""
                            urlInstallOpen = true
                        },
                    )
                }
            } else {
                item(key = "scripts_summary_bar") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (updatableCount > 0) {
                                "共 ${scripts.size} 个脚本（$updatableCount 个可更新）"
                            } else {
                                "共 ${scripts.size} 个脚本"
                            },
                            color = colors.textMuted,
                            fontSize = 12.sp,
                            modifier = Modifier.weight(1f),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Surface(
                                onClick = {
                                    logFilterScriptId = null
                                    logSheetOpen = true
                                },
                                shape = CircleShape,
                                color = if (errorLogCount > 0) colors.errorSoft else colors.surfaceSubtle,
                            ) {
                                Text(
                                    text = if (errorLogCount > 0) "日志 ($errorLogCount)" else "日志",
                                    color = if (errorLogCount > 0) colors.error else colors.textPrimary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                )
                            }
                            if (updatableCount > 0) {
                                Surface(
                                    onClick = {
                                        if (!updatingAll) {
                                            updatingAll = true
                                            scope.launch {
                                                val (updated, latest, failed) = viewModel.updateAllUserScripts()
                                                updatingAll = false
                                                val msg = when {
                                                    updated > 0 && failed == 0 -> "已更新 $updated 个脚本，$latest 个已是最新"
                                                    updated > 0 -> "已更新 $updated 个，$latest 个最新，$failed 个失败"
                                                    failed > 0 -> "$failed 个脚本检查更新失败"
                                                    else -> "全部 $latest 个远程脚本均已是最新版本"
                                                }
                                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                    },
                                    enabled = !updatingAll,
                                    shape = CircleShape,
                                    color = colors.primarySoft,
                                ) {
                                    Text(
                                        text = if (updatingAll) "正在更新…" else "全部更新",
                                        color = colors.primaryDeep,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    )
                                }
                            }
                        }
                    }
                }
                items(scripts, key = { it.id }) { item ->
                    KinoCard(
                        modifier = Modifier.fillMaxWidth(),
                        contentPadding = PaddingValues(16.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = item.name,
                                        color = colors.textPrimary,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false),
                                    )
                                    KinoBadgePill(
                                        text = "v${item.version}",
                                        containerColor = colors.surfaceSubtle,
                                        contentColor = colors.textMuted,
                                    )
                                }
                                if (item.description.isNotBlank()) {
                                    Text(
                                        text = item.description,
                                        color = colors.textSecondary,
                                        fontSize = 12.sp,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            KinoSwitch(
                                checked = item.enabled,
                                onCheckedChange = { on -> viewModel.toggleUserScript(item.id, on) },
                            )
                        }

                        val parsedMeta = remember(item.code, item.name) {
                            UserScriptEngine.parseMetadata(item.code, item.name)
                        }
                        val remoteUrl = remember(item.sourceUrl, parsedMeta) {
                            UserScriptEngine.resolveDownloadSourceUrl(item.sourceUrl, parsedMeta)
                        }
                        val sourceHost = remember(remoteUrl) {
                            if (remoteUrl.isNotBlank()) AdBlockFilter.extractHost(remoteUrl) else ""
                        }
                        val effConnects = remember(item.connects, parsedMeta) {
                            item.connects.ifEmpty { parsedMeta.connects }
                        }
                        val effRequires = remember(item.requires, parsedMeta) {
                            item.requires.ifEmpty { parsedMeta.requires }
                        }
                        val cachedReqCount = remember(effRequires, cachedRequires) {
                            effRequires.count { it in cachedRequires }
                        }
                        val scriptErrorCount = errorCountByScript[item.id] ?: 0

                        Spacer(modifier = Modifier.height(10.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            KinoBadgePill(
                                text = item.runAt,
                                containerColor = colors.primarySoft,
                                contentColor = colors.primary,
                            )
                            if (sourceHost.isNotBlank()) {
                                KinoBadgePill(
                                    text = sourceHost,
                                    containerColor = colors.shieldSoft,
                                    contentColor = colors.shield,
                                )
                            }
                            if (effConnects.isNotEmpty()) {
                                val connectLabel = if (effConnects.size <= 2) {
                                    "跨域: ${effConnects.joinToString(", ")}"
                                } else {
                                    "跨域: ${effConnects.first()} +${effConnects.size - 1}"
                                }
                                KinoBadgePill(
                                    text = connectLabel,
                                    containerColor = colors.warningSoft,
                                    contentColor = colors.warning,
                                )
                            }
                            if (effRequires.isNotEmpty()) {
                                val reqOk = cachedReqCount >= effRequires.size
                                KinoBadgePill(
                                    text = "依赖: $cachedReqCount/${effRequires.size}",
                                    containerColor = if (reqOk) colors.shieldSoft else colors.surfaceSubtle,
                                    contentColor = if (reqOk) colors.shield else colors.textMuted,
                                )
                            }
                            if (scriptErrorCount > 0) {
                                Surface(
                                    onClick = {
                                        logFilterScriptId = item.id
                                        logSheetOpen = true
                                    },
                                    shape = CircleShape,
                                    color = colors.errorSoft,
                                ) {
                                    Text(
                                        text = "$scriptErrorCount 条异常",
                                        color = colors.error,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    )
                                }
                            }
                            item.matches.take(3).forEach { m ->
                                KinoBadgePill(
                                    text = m,
                                    containerColor = colors.surfaceTrack,
                                    contentColor = colors.textSecondary,
                                )
                            }
                            if (item.matches.size > 3) {
                                KinoBadgePill(
                                    text = "+${item.matches.size - 3}",
                                    containerColor = colors.surfaceTrack,
                                    contentColor = colors.textMuted,
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        KinoDivider(horizontalInset = 0.dp)
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val isUpdatingThis = item.id in updatingScriptIds
                            if (remoteUrl.isNotBlank()) {
                                Surface(
                                    onClick = {
                                        if (!isUpdatingThis && !updatingAll) {
                                            updatingScriptIds = updatingScriptIds + item.id
                                            scope.launch {
                                                viewModel.updateUserScriptFromUrl(item.id)
                                                    .onSuccess { (updatedItem, changed) ->
                                                        val msg = if (changed) {
                                                            "已更新：${updatedItem.name} v${updatedItem.version}"
                                                        } else {
                                                            "${updatedItem.name} 已是最新版本"
                                                        }
                                                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                                    }
                                                    .onFailure { err ->
                                                        Toast.makeText(
                                                            context,
                                                            "更新失败：${err.message ?: "请检查网络"}",
                                                            Toast.LENGTH_SHORT,
                                                        ).show()
                                                    }
                                                updatingScriptIds = updatingScriptIds - item.id
                                            }
                                        }
                                    },
                                    enabled = !isUpdatingThis && !updatingAll,
                                    shape = CircleShape,
                                    color = colors.shieldSoft,
                                ) {
                                    Text(
                                        text = if (isUpdatingThis) "更新中…" else "检查更新",
                                        color = colors.shield,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                    )
                                }
                                Spacer(modifier = Modifier.size(8.dp))
                            }
                            Surface(
                                onClick = {
                                    viewModel.deleteUserScript(item.id)
                                    Toast.makeText(context, "已删除脚本", Toast.LENGTH_SHORT).show()
                                },
                                shape = CircleShape,
                                color = colors.errorSoft,
                            ) {
                                Text(
                                    text = "删除",
                                    color = colors.error,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                )
                            }
                            Spacer(modifier = Modifier.size(8.dp))
                            Surface(
                                onClick = {
                                    editingScript = item
                                    codeDraft = item.code
                                    editorOpen = true
                                },
                                shape = CircleShape,
                                color = colors.primarySoft,
                            ) {
                                Text(
                                    text = "编辑源码",
                                    color = colors.primary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (urlInstallOpen) {
        KinoModalBottomSheet(onDismiss = { if (!urlInstalling) urlInstallOpen = false }) { hide ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "从 URL 安装脚本",
                        color = colors.textPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Surface(
                        onClick = {
                            val clip = readClipboardText().trim()
                            if (clip.isNotBlank()) {
                                urlDraft = clip
                            } else {
                                Toast.makeText(context, "剪贴板为空", Toast.LENGTH_SHORT).show()
                            }
                        },
                        shape = CircleShape,
                        color = colors.surfaceSubtle,
                        border = BorderStroke(0.6.dp, colors.borderHairline),
                    ) {
                        Text(
                            text = "粘贴",
                            color = colors.textSecondary,
                            fontSize = 11.5.sp,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        )
                    }
                }

                KinoTextField(
                    value = urlDraft,
                    onValueChange = { urlDraft = it },
                    placeholder = "输入 .user.js 直链（GreasyFork / GitHub Raw 等）",
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                if (urlInstalling) {
                    KinoLinearProgressBar(
                        progress = null,
                        color = colors.primary,
                        trackColor = colors.surfaceTrack,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Surface(
                        onClick = { if (!urlInstalling) hide() },
                        shape = RoundedCornerShape(14.dp),
                        color = colors.surfaceSubtle,
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text("取消", color = colors.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                    KinoPrimaryPillButton(
                        text = if (urlInstalling) "拉取中…" else "拉取并安装",
                        enabled = !urlInstalling && urlDraft.isNotBlank(),
                        height = 44.dp,
                        onClick = {
                            if (!urlInstalling) {
                                urlInstalling = true
                                scope.launch {
                                    viewModel.installUserScriptFromUrl(urlDraft)
                                        .onSuccess { saved ->
                                            Toast.makeText(
                                                context,
                                                "已安装：${saved.name} v${saved.version}",
                                                Toast.LENGTH_SHORT,
                                            ).show()
                                            urlInstalling = false
                                            hide()
                                        }
                                        .onFailure { err ->
                                            urlInstalling = false
                                            Toast.makeText(
                                                context,
                                                err.message ?: "拉取脚本失败",
                                                Toast.LENGTH_SHORT,
                                            ).show()
                                        }
                                }
                            }
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }

    if (editorOpen) {
        KinoModalBottomSheet(onDismiss = { editorOpen = false }) { hide ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = if (editingScript != null) "编辑用户脚本" else "新建用户脚本",
                        color = colors.textPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Surface(
                            onClick = {
                                val clip = readClipboardText()
                                if (clip.isNotBlank()) {
                                    codeDraft = clip
                                } else {
                                    Toast.makeText(context, "剪贴板为空", Toast.LENGTH_SHORT).show()
                                }
                            },
                            shape = CircleShape,
                            color = colors.primarySoft,
                        ) {
                            Text(
                                text = "粘贴",
                                color = colors.primaryDeep,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }
                        Surface(
                            onClick = { codeDraft = UserScriptEngine.SAMPLE_SCRIPT },
                            shape = CircleShape,
                            color = colors.surfaceSubtle,
                            border = BorderStroke(0.6.dp, colors.borderHairline),
                        ) {
                            Text(
                                text = "示例模板",
                                color = colors.textSecondary,
                                fontSize = 11.5.sp,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }
                    }
                }

                KinoTextField(
                    value = codeDraft,
                    onValueChange = { codeDraft = it },
                    placeholder = "粘贴 // ==UserScript== 代码…",
                    singleLine = false,
                    minLines = 8,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 200.dp, max = 320.dp),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Surface(
                        onClick = { hide() },
                        shape = RoundedCornerShape(14.dp),
                        color = colors.surfaceSubtle,
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text("取消", color = colors.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                    KinoPrimaryPillButton(
                        text = "保存脚本",
                        onClick = {
                            viewModel.saveUserScript(codeDraft, editingScript?.id)
                                .onSuccess { saved ->
                                    Toast.makeText(context, "已保存：${saved.name}", Toast.LENGTH_SHORT).show()
                                    hide()
                                }
                                .onFailure { err ->
                                    Toast.makeText(context, err.message ?: "保存失败", Toast.LENGTH_SHORT).show()
                                }
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }

    if (logSheetOpen) {
        UserScriptLogsSheet(
            logs = if (logFilterScriptId == null) scriptLogs else scriptLogs.filter { it.scriptId == logFilterScriptId },
            filteredScriptName = logFilterScriptId?.let { id -> scripts.firstOrNull { it.id == id }?.name },
            onShowAll = { logFilterScriptId = null },
            onRefreshRequires = {
                viewModel.refreshUserScriptRequires()
                Toast.makeText(context, "正在刷新 @require 依赖缓存…", Toast.LENGTH_SHORT).show()
            },
            onClearLogs = { viewModel.clearUserScriptLogs() },
            onDismiss = { logSheetOpen = false },
        )
    }
}

@Composable
private fun UserScriptLogsSheet(
    logs: List<UserScriptLogEntry>,
    filteredScriptName: String?,
    onShowAll: () -> Unit,
    onRefreshRequires: () -> Unit,
    onClearLogs: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = KinoTheme.colors
    val timeFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }

    KinoModalBottomSheet(
        onDismiss = onDismiss,
        title = if (filteredScriptName.isNullOrBlank()) "脚本运行日志" else "日志 · $filteredScriptName",
        subtitle = "记录 GM_log、@require 加载与脚本运行时异常（最多保留 100 条）",
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 460.dp)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (!filteredScriptName.isNullOrBlank()) {
                        Surface(
                            onClick = onShowAll,
                            shape = CircleShape,
                            color = colors.surfaceSubtle,
                        ) {
                            Text(
                                text = "显示全部",
                                color = colors.textPrimary,
                                fontSize = 12.sp,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }
                    }
                    Surface(
                        onClick = onRefreshRequires,
                        shape = CircleShape,
                        color = colors.primarySoft,
                    ) {
                        Text(
                            text = "刷新依赖",
                            color = colors.primaryDeep,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        )
                    }
                }
                if (logs.isNotEmpty()) {
                    Surface(
                        onClick = onClearLogs,
                        shape = CircleShape,
                        color = colors.errorSoft,
                    ) {
                        Text(
                            text = "清空日志",
                            color = colors.error,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        )
                    }
                }
            }
            if (logs.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 28.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "暂无运行日志或异常记录",
                        color = colors.textMuted,
                        fontSize = 13.sp,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false),
                    contentPadding = PaddingValues(vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(logs, key = { it.id }) { entry ->
                        val (badgeBg, badgeFg) = when (entry.level) {
                            "ERROR" -> colors.errorSoft to colors.error
                            "WARN" -> colors.warningSoft to colors.warning
                            else -> colors.primarySoft to colors.primaryDeep
                        }
                        KinoCard(
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(12.dp),
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        KinoBadgePill(
                                            text = entry.level,
                                            containerColor = badgeBg,
                                            contentColor = badgeFg,
                                        )
                                        Text(
                                            text = entry.scriptName,
                                            color = colors.textPrimary,
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    Text(
                                        text = timeFmt.format(Date(entry.timestampMs)),
                                        color = colors.textMuted,
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace,
                                    )
                                }
                                Text(
                                    text = entry.message,
                                    color = colors.textSecondary,
                                    fontSize = 11.5.sp,
                                    fontFamily = FontFamily.Monospace,
                                    maxLines = 6,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (entry.pageUrl.isNotBlank()) {
                                    Text(
                                        text = entry.pageUrl,
                                        color = colors.textMuted,
                                        fontSize = 10.5.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}
