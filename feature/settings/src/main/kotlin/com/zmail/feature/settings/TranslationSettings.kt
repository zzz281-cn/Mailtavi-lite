package com.zmail.feature.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zmail.core.designsystem.ZmailCleanTextField
import com.zmail.core.designsystem.ZmailFilterPill
import com.zmail.core.designsystem.ZmailSectionCard
import com.zmail.core.designsystem.ZmailSegmentedTabs
import com.zmail.core.designsystem.ZmailTheme
import com.zmail.core.designsystem.zmailSwitchColors
import com.zmail.core.model.TranslationDisplayMode
import com.zmail.core.model.TranslationEngine
import com.zmail.core.model.TranslationLanguages
import com.zmail.core.model.TranslationResult
import com.zmail.core.storage.ZmailSettingsSnapshot
import com.zmail.core.sync.translation.AiEndpointPolicy

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TranslationSettingsSection(
    settings: ZmailSettingsSnapshot,
    viewModel: SettingsViewModel
) {
    val colors = ZmailTheme.colors
    val downloadedPacks by viewModel.downloadedLanguagePacks.collectAsStateWithLifecycle()
    val busyPacks by viewModel.busyLanguagePacks.collectAsStateWithLifecycle()
    val packsLoading by viewModel.packsLoading.collectAsStateWithLifecycle()
    val cacheStats by viewModel.translationCacheStats.collectAsStateWithLifecycle()
    val aiTestState by viewModel.aiTestState.collectAsStateWithLifecycle()
    val accounts by viewModel.allAccountsSummary.collectAsStateWithLifecycle()

    var showAllPacks by remember { mutableStateOf(false) }
    var showAiConsentDialog by remember { mutableStateOf(false) }
    var pendingConsentEndpoint by remember { mutableStateOf("") }
    var pendingConsentHost by remember { mutableStateOf("") }

    var baseUrlDraft by remember(settings.translationAiBaseUrl) { mutableStateOf(settings.translationAiBaseUrl) }
    var modelDraft by remember(settings.translationAiModel) { mutableStateOf(settings.translationAiModel) }
    var apiKeyDraftState by remember { mutableStateOf(AiDraftKeyState()) }

    LaunchedEffect(Unit) {
        viewModel.refreshTranslationStatus()
    }

    // 1. General Preferences
    ZmailSectionCard(
        title = "翻译偏好",
        subtitle = "默认使用本机离线 ML Kit 翻译，离线失败绝不自动切换云端。"
    ) {
        Text("默认翻译引擎", style = MaterialTheme.typography.bodyMedium, color = colors.inkPrimary)
        val engines = TranslationEngine.entries
        ZmailSegmentedTabs(
            tabs = engines.map { it.displayName },
            selectedIndex = engines.indexOf(settings.translationEngine).coerceAtLeast(0),
            onSelect = { idx ->
                val target = engines[idx]
                viewModel.setTranslationEngine(target)
            }
        )

        HorizontalDivider(color = colors.cardBorder)
        Text("默认显示模式", style = MaterialTheme.typography.bodyMedium, color = colors.inkPrimary)
        val modes = TranslationDisplayMode.entries
        ZmailSegmentedTabs(
            tabs = modes.map { it.displayName },
            selectedIndex = modes.indexOf(settings.translationDisplayMode).coerceAtLeast(0),
            onSelect = { idx -> viewModel.setTranslationDisplayMode(modes[idx]) }
        )

        HorizontalDivider(color = colors.cardBorder)
        Text("目标语言", style = MaterialTheme.typography.bodyMedium, color = colors.inkPrimary)
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            TranslationLanguages.SUPPORTED.forEach { lang ->
                LangChip(
                    label = lang.displayName,
                    selected = settings.translationTargetLanguage == lang.code,
                    onClick = { viewModel.setTranslationTargetLanguage(lang.code) }
                )
            }
        }

        HorizontalDivider(color = colors.cardBorder)
        ToggleRow(
            title = "在阅读页显示翻译栏",
            subtitle = "自动本机识别源语言并提供手动翻译入口",
            checked = settings.translationShowBar,
            onCheckedChange = viewModel::setTranslationShowBar
        )
        ToggleRow(
            title = "同时翻译邮件主题",
            subtitle = "开启后在译文/双语视图中对照展示主题",
            checked = settings.translationTranslateSubject,
            onCheckedChange = viewModel::setTranslationTranslateSubject
        )
        ToggleRow(
            title = "离线自动翻译（默认关闭）",
            subtitle = "仅当默认引擎为本机离线且语言包已下载时自动执行；绝不自动上传云端",
            checked = settings.translationAutoOffline,
            onCheckedChange = viewModel::setTranslationAutoOffline
        )
    }

    // 2. Ignored languages
    ZmailSectionCard(
        title = "自动翻译忽略语言",
        subtitle = "开启离线自动翻译时，跳过以下语言的邮件（手动点击翻译仍可执行）。"
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val common = TranslationLanguages.SUPPORTED.take(12)
            common.forEach { lang ->
                val selected = lang.code in settings.translationIgnoredLanguages
                LangChip(
                    label = lang.displayName,
                    selected = selected,
                    onClick = { viewModel.toggleIgnoredLanguage(lang.code) }
                )
            }
        }
    }

    // 3. Offline ML Kit Language Packs
    ZmailSectionCard(
        title = "离线语言包（ML Kit）",
        subtitle = "${TranslationResult.MLKIT_ATTRIBUTION}。下载语言包时会连接 Google 服务拉取模型，SDK 可能发送诊断与使用指标；下载完成后可完全断网离线翻译。"
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                "已下载 ${downloadedPacks.size} 个语言包",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.inkPrimary
            )
            TextButton(onClick = { viewModel.refreshTranslationStatus() }, enabled = !packsLoading) {
                Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("刷新")
            }
        }
        val featuredCodes = setOf("zh", "en", "ja", "ko", "fr", "de", "es", "ru", "pt", "it", "ar")
        val displayedLangs = if (showAllPacks) {
            TranslationLanguages.SUPPORTED
        } else {
            TranslationLanguages.SUPPORTED.filter { it.code in featuredCodes || it.code in downloadedPacks }
        }
        displayedLangs.forEachIndexed { idx, lang ->
            if (idx > 0) HorizontalDivider(color = colors.cardBorder.copy(alpha = 0.6f))
            val isDownloaded = lang.code in downloadedPacks
            val isBusy = lang.code in busyPacks
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "${lang.displayName} (${lang.code})",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.inkPrimary
                    )
                    Text(
                        if (isDownloaded) "已下载，可离线复用" else "未下载（需用户手动下载）",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isDownloaded) colors.emerald else colors.inkMuted
                    )
                }
                if (isBusy) {
                    CircularProgressIndicator(
                        modifier = Modifier
                            .padding(end = 10.dp)
                            .size(18.dp),
                        strokeWidth = 2.dp,
                        color = colors.primary
                    )
                } else if (isDownloaded) {
                    IconButton(onClick = { viewModel.deleteLanguagePack(lang.code) }) {
                        Icon(
                            Icons.Rounded.DeleteOutline,
                            contentDescription = "删除 ${lang.displayName} 语言包",
                            tint = colors.rose
                        )
                    }
                } else {
                    OutlinedButton(
                        onClick = { viewModel.downloadLanguagePack(lang.code) },
                        shape = RoundedCornerShape(999.dp),
                        border = BorderStroke(1.dp, colors.cardBorder)
                    ) {
                        Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("下载", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
        TextButton(onClick = { showAllPacks = !showAllPacks }) {
            Text(if (showAllPacks) "收起更多语言" else "展开全部 ${TranslationLanguages.SUPPORTED.size} 种语言")
        }
    }

    // 4. Optional OpenAI-compatible HTTPS AI engine
    ZmailSectionCard(
        title = "可选 AI 在线翻译（HTTPS）",
        subtitle = "OpenAI 兼容 Chat Completions 接口。仅在主动选择且明确确认接收域名和发送范围后请求；遵循全局代理，禁用明文 HTTP 和重定向泄漏。"
    ) {
        ZmailCleanTextField(
            value = baseUrlDraft,
            onValueChange = { updated ->
                baseUrlDraft = updated
                apiKeyDraftState = apiKeyDraftState.onBaseUrlChanged(updated)
            },
            label = "Base URL（仅限 HTTPS）",
            placeholder = "https://api.example.com/v1"
        )
        ZmailCleanTextField(
            value = modelDraft,
            onValueChange = { modelDraft = it },
            label = "模型名称",
            placeholder = "例如 gpt-4o-mini"
        )
        val draftEndpoint = remember(baseUrlDraft) {
            AiDraftKeyState.normalizeEndpoint(baseUrlDraft)
        }
        val keyBoundMatchesDraft = settings.translationAiKeyBoundEndpoint.isNotBlank() &&
            settings.translationAiKeyBoundEndpoint == draftEndpoint
        val endpointChangedFromSavedKey = settings.translationAiApiKeyCipherBase64.isNotBlank() &&
            draftEndpoint != settings.translationAiKeyBoundEndpoint
        ZmailCleanTextField(
            value = apiKeyDraftState.value,
            onValueChange = { updatedKey ->
                apiKeyDraftState = apiKeyDraftState.onKeyChanged(updatedKey, baseUrlDraft)
            },
            label = if (keyBoundMatchesDraft) {
                "API Key（已绑定当前地址：${settings.translationAiApiKeyHint}，留空保留）"
            } else if (endpointChangedFromSavedKey || apiKeyDraftState.clearedForEndpointChange) {
                "API Key（地址已变更，请重填新密钥）"
            } else {
                "API Key（使用 Tink AES256-GCM 按地址加密绑定）"
            },
            placeholder = "输入新密钥以保存或覆盖",
            visualTransformation = PasswordVisualTransformation()
        )
        if (apiKeyDraftState.clearedForEndpointChange) {
            Text(
                "接口地址已变更，已清除刚才输入的未保存 API Key，请为新地址重新填写。",
                style = MaterialTheme.typography.labelSmall,
                color = colors.amber
            )
        } else if (endpointChangedFromSavedKey) {
            Text(
                "检测到接口地址变更（域名/端口/路径），保存或测试连接时不会复用旧 API Key。",
                style = MaterialTheme.typography.labelSmall,
                color = colors.amber
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = {
                    val matched = apiKeyDraftState.matchedFor(baseUrlDraft)
                    viewModel.saveAiTranslationConfig(
                        baseUrl = baseUrlDraft,
                        model = modelDraft,
                        newApiKey = matched?.first.orEmpty(),
                        expectedKeyEndpoint = matched?.second.orEmpty(),
                        hadUnmatchedDraftKey = apiKeyDraftState.value.isNotBlank() && matched == null
                    )
                    apiKeyDraftState = apiKeyDraftState.cleared()
                },
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(containerColor = colors.primary, contentColor = colors.onPrimary)
            ) {
                Text("保存配置")
            }
            OutlinedButton(
                onClick = {
                    val matched = apiKeyDraftState.matchedFor(baseUrlDraft)
                    viewModel.testAiTranslationConnection(
                        baseUrl = baseUrlDraft,
                        model = modelDraft,
                        unsavedApiKey = matched?.first.orEmpty(),
                        expectedKeyEndpoint = matched?.second.orEmpty(),
                        hadUnmatchedDraftKey = apiKeyDraftState.value.isNotBlank() && matched == null
                    )
                },
                enabled = !aiTestState.testing,
                border = BorderStroke(1.dp, colors.cardBorder)
            ) {
                Text(if (aiTestState.testing) "测试中…" else "测试连接")
            }
        }
        if (settings.translationAiApiKeyCipherBase64.isNotBlank()) {
            TextButton(onClick = viewModel::clearAiTranslationApiKey) {
                Text("清除已保存的 API Key", color = colors.rose)
            }
        }
        if (aiTestState.detail.isNotBlank()) {
            val statusColor = when (aiTestState.success) {
                true -> colors.emerald
                false -> colors.rose
                null -> colors.inkSecondary
            }
            Text(
                aiTestState.detail,
                style = MaterialTheme.typography.bodySmall,
                color = statusColor
            )
        }
        Text(
            "连接测试仅发送固定示例文本「Hello」，不会发送任何真实邮件内容。",
            style = MaterialTheme.typography.labelSmall,
            color = colors.inkMuted
        )

        HorizontalDivider(color = colors.cardBorder)
        val parsedEndpoint = remember(settings.translationAiBaseUrl) {
            AiEndpointPolicy.validateAndNormalize(settings.translationAiBaseUrl).getOrNull()
        }
        val parsedHost = parsedEndpoint?.host.orEmpty()
        val parsedEndpointUrl = parsedEndpoint?.chatCompletionsUrl.orEmpty()
        val transConfig = remember(settings) { settings.toTranslationConfig() }
        val confirmed = parsedEndpointUrl.isNotEmpty() &&
            transConfig.isAiAuthorizedFor(parsedEndpointUrl, settings.translationTranslateSubject)
        val bodyOnlyConfirmedNeedsUpgrade = parsedEndpointUrl.isNotEmpty() &&
            settings.translationTranslateSubject &&
            transConfig.isAiAuthorizedFor(parsedEndpointUrl, includeSubject = false) &&
            !confirmed
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                if (confirmed) Icons.Rounded.CheckCircle else Icons.Rounded.Security,
                contentDescription = null,
                tint = if (confirmed) colors.emerald else colors.amber,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = when {
                    parsedEndpointUrl.isEmpty() -> "未配置有效的 HTTPS 接收接口"
                    confirmed -> "已持久授权：$parsedHost（${if (settings.translationAiConfirmedIncludeSubject) "主题+正文" else "仅正文"}）"
                    bodyOnlyConfirmedNeedsUpgrade -> "当前仅授权正文，已开启翻译主题需重新确认后才可上传"
                    else -> "尚未确认授权接口：$parsedHost（确认前零请求）"
                },
                style = MaterialTheme.typography.bodySmall,
                color = colors.inkPrimary,
                modifier = Modifier.weight(1f)
            )
        }
        if (parsedEndpointUrl.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!confirmed) {
                    OutlinedButton(
                        onClick = {
                            pendingConsentEndpoint = parsedEndpointUrl
                            pendingConsentHost = parsedHost
                            showAiConsentDialog = true
                        },
                        border = BorderStroke(1.dp, colors.primary)
                    ) { Text(if (bodyOnlyConfirmedNeedsUpgrade) "重新确认范围" else "确认发送范围") }
                }
                if (settings.translationAiConfirmedEndpoint.isNotEmpty()) {
                    TextButton(onClick = viewModel::revokeAiTranslationConsent) {
                        Text("撤回授权", color = colors.rose)
                    }
                }
            }
        }
    }

    // 5. Per-account cloud block list
    ZmailSectionCard(
        title = "账号云端翻译权限",
        subtitle = "可为指定账号禁止使用云端 AI 翻译（仍允许本机离线翻译）。"
    ) {
        if (accounts.isEmpty()) {
            Text("暂无已添加账号", style = MaterialTheme.typography.bodySmall, color = colors.inkMuted)
        } else {
            accounts.forEachIndexed { idx, acc ->
                if (idx > 0) HorizontalDivider(color = colors.cardBorder.copy(alpha = 0.6f))
                val blocked = acc.id in settings.translationCloudBlockedAccountIds
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            acc.email,
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.inkPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.MiddleEllipsis
                        )
                        Text(
                            if (blocked) "已禁止云端 AI 翻译（仅本机离线）" else "允许在确认后使用 AI 翻译",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (blocked) colors.amber else colors.inkMuted
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Switch(
                        checked = blocked,
                        onCheckedChange = { viewModel.setAccountCloudTranslationBlocked(acc.id, it) },
                        colors = zmailSwitchColors()
                    )
                }
            }
        }
    }

    // 6. Bounded in-memory translation cache
    ZmailSectionCard(
        title = "翻译内存缓存",
        subtitle = "译文仅保存在限量内存中（不落盘），并按邮件、内容、语言、引擎与配置隔离。"
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                "当前缓存：${cacheStats.entryCount} 条（约 ${cacheStats.totalChars} 字符）",
                style = MaterialTheme.typography.bodySmall,
                color = colors.inkSecondary
            )
            OutlinedButton(
                onClick = viewModel::clearTranslationCache,
                border = BorderStroke(1.dp, colors.cardBorder)
            ) {
                Text("清空缓存")
            }
        }
    }

    if (showAiConsentDialog && pendingConsentEndpoint.isNotEmpty()) {
        val includeSubject = settings.translationTranslateSubject
        val scope = AiEndpointPolicy.buildScopeSummary(includeSubject)
        AlertDialog(
            onDismissRequest = { showAiConsentDialog = false },
            containerColor = colors.card,
            title = { Text("确认云端 AI 翻译持久授权", color = colors.inkPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "接收服务域名：$pendingConsentHost",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.primary
                    )
                    Text(
                        "接口地址：$pendingConsentEndpoint",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.inkSecondary
                    )
                    Text(
                        "授权范围：${if (includeSubject) "可见主题 + 正文纯文本" else "仅可见正文纯文本（不含主题）"}",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = colors.inkPrimary
                    )
                    Text(scope, style = MaterialTheme.typography.bodySmall, color = colors.inkSecondary)
                    Text(
                        "确认后将持久记住此接口与范围的授权。切换域名/端口/路径或从仅正文扩大到主题时必须重新确认；随时可在此撤回授权或在单账号中禁止云端翻译。",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.inkMuted
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.confirmAiTranslationAuthorization(
                            normalizedEndpoint = pendingConsentEndpoint,
                            host = pendingConsentHost,
                            includeSubject = includeSubject,
                            scope = scope
                        )
                        showAiConsentDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = colors.primary, contentColor = colors.onPrimary)
                ) { Text("确认并记住") }
            },
            dismissButton = {
                TextButton(onClick = { showAiConsentDialog = false }) { Text("取消") }
            }
        )
    }
    Spacer(Modifier.height(4.dp))
}

@Composable
private fun LangChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val colors = ZmailTheme.colors
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = if (selected) colors.primary else colors.surfaceSoft,
        onClick = onClick
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) colors.onPrimary else colors.inkPrimary,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
        )
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val colors = ZmailTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = colors.inkPrimary)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = colors.inkSecondary)
        }
        Spacer(Modifier.width(8.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = zmailSwitchColors()
        )
    }
}
