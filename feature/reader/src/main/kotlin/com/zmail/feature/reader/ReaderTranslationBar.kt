package com.zmail.feature.reader

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.zmail.core.designsystem.ZmailTheme
import com.zmail.core.model.TranslationDisplayMode
import com.zmail.core.model.TranslationEngine
import com.zmail.core.model.TranslationFailure
import com.zmail.core.model.TranslationLanguages
import com.zmail.core.model.TranslationResult

sealed interface ReaderTranslationPhase {
    data object Idle : ReaderTranslationPhase
    data class Translating(
        val label: String,
        val doneUnits: Int = 0,
        val totalUnits: Int = 0
    ) : ReaderTranslationPhase

    data class DownloadingPack(val languages: List<String>) : ReaderTranslationPhase
    data class Ready(val result: TranslationResult) : ReaderTranslationPhase
    data class Failed(val failure: TranslationFailure) : ReaderTranslationPhase
}

data class ReaderTranslationUiState(
    val messageId: Long = -1L,
    val contentHash: String = "",
    val showBar: Boolean = true,
    val displayMode: TranslationDisplayMode = TranslationDisplayMode.ORIGINAL,
    val preferredResultMode: TranslationDisplayMode = TranslationDisplayMode.BILINGUAL,
    val detectedSourceLanguage: String? = null,
    val sourceLanguageOverride: String = TranslationLanguages.AUTO_CODE,
    val targetLanguage: String = TranslationLanguages.DEFAULT_TARGET_CODE,
    val engine: TranslationEngine = TranslationEngine.MLKIT_OFFLINE,
    val translateSubject: Boolean = true,
    val isPartialBody: Boolean = false,
    val isEmptyContent: Boolean = false,
    val cloudBlockedForAccount: Boolean = false,
    val phase: ReaderTranslationPhase = ReaderTranslationPhase.Idle,
    val pendingConsent: TranslationFailure.AiConsentRequired? = null
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReaderTranslationBar(
    state: ReaderTranslationUiState,
    onSelectSource: (String) -> Unit,
    onSelectTarget: (String) -> Unit,
    onSelectEngine: (TranslationEngine) -> Unit,
    onSelectDisplayMode: (TranslationDisplayMode) -> Unit,
    onTranslate: () -> Unit,
    onCancel: () -> Unit,
    onDownloadPacks: (List<String>) -> Unit,
    onRequestAiConsent: (TranslationFailure.AiConsentRequired) -> Unit,
    showPrimaryAction: Boolean = true,
    showModeControls: Boolean = true,
    showStatusNotice: Boolean = true,
    modifier: Modifier = Modifier
) {
    val colors = ZmailTheme.colors
    var sourceMenu by remember { mutableStateOf(false) }
    var targetMenu by remember { mutableStateOf(false) }
    var engineMenu by remember { mutableStateOf(false) }

    val sourceLabel = if (state.sourceLanguageOverride == TranslationLanguages.AUTO_CODE) {
        val detected = state.detectedSourceLanguage
        if (!detected.isNullOrBlank()) "自动·${TranslationLanguages.displayName(detected)}" else "自动识别"
    } else {
        TranslationLanguages.displayName(state.sourceLanguageOverride)
    }
    val targetLabel = TranslationLanguages.displayName(state.targetLanguage)
    val isBusy = state.phase is ReaderTranslationPhase.Translating ||
        state.phase is ReaderTranslationPhase.DownloadingPack
    val hasResult = state.phase is ReaderTranslationPhase.Ready

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = colors.card,
        border = BorderStroke(1.dp, colors.cardBorder)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
                itemVerticalAlignment = Alignment.CenterVertically
            ) {
                // Engine selector chip
                Box {
                    CompactChip(
                        label = state.engine.shortName,
                        leadingIcon = if (state.engine == TranslationEngine.AI_HTTPS) Icons.Rounded.AutoAwesome else Icons.Rounded.Translate,
                        trailingDropdown = true,
                        highlighted = state.engine == TranslationEngine.AI_HTTPS,
                        onClick = { engineMenu = true }
                    )
                    DropdownMenu(
                        expanded = engineMenu,
                        onDismissRequest = { engineMenu = false },
                        containerColor = colors.card
                    ) {
                        TranslationEngine.entries.forEach { engine ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        engine.displayName,
                                        fontWeight = if (engine == state.engine) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (engine == state.engine) colors.primary else colors.inkPrimary
                                    )
                                },
                                onClick = {
                                    engineMenu = false
                                    onSelectEngine(engine)
                                }
                            )
                        }
                    }
                }

                // Source language chip
                Box {
                    CompactChip(
                        label = sourceLabel,
                        trailingDropdown = true,
                        onClick = { sourceMenu = true }
                    )
                    DropdownMenu(
                        expanded = sourceMenu,
                        onDismissRequest = { sourceMenu = false },
                        containerColor = colors.card
                    ) {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    "自动识别",
                                    fontWeight = if (state.sourceLanguageOverride == TranslationLanguages.AUTO_CODE) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (state.sourceLanguageOverride == TranslationLanguages.AUTO_CODE) colors.primary else colors.inkPrimary
                                )
                            },
                            onClick = {
                                sourceMenu = false
                                onSelectSource(TranslationLanguages.AUTO_CODE)
                            }
                        )
                        TranslationLanguages.SUPPORTED.forEach { lang ->
                            val selected = state.sourceLanguageOverride == lang.code
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        lang.displayName,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (selected) colors.primary else colors.inkPrimary
                                    )
                                },
                                onClick = {
                                    sourceMenu = false
                                    onSelectSource(lang.code)
                                }
                            )
                        }
                    }
                }

                Text("→", style = MaterialTheme.typography.labelSmall, color = colors.inkMuted)

                // Target language chip
                Box {
                    CompactChip(
                        label = targetLabel,
                        trailingDropdown = true,
                        onClick = { targetMenu = true }
                    )
                    DropdownMenu(
                        expanded = targetMenu,
                        onDismissRequest = { targetMenu = false },
                        containerColor = colors.card
                    ) {
                        TranslationLanguages.SUPPORTED.forEach { lang ->
                            val selected = state.targetLanguage == lang.code
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        lang.displayName,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (selected) colors.primary else colors.inkPrimary
                                    )
                                },
                                onClick = {
                                    targetMenu = false
                                    onSelectTarget(lang.code)
                                }
                            )
                        }
                    }
                }

                if (showPrimaryAction) {
                    if (isBusy) {
                        CompactActionPill(
                            label = "取消",
                            icon = Icons.Rounded.Close,
                            containerColor = colors.roseSoft,
                            contentColor = colors.rose,
                            onClick = onCancel
                        )
                    } else if (!hasResult) {
                        CompactActionPill(
                            label = "翻译",
                            icon = Icons.Rounded.Translate,
                            containerColor = colors.primary,
                            contentColor = colors.onPrimary,
                            enabled = !state.isEmptyContent,
                            onClick = onTranslate
                        )
                    }
                }
            }

            // Balanced second row when a translation result is ready
            if (hasResult && showModeControls) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    itemVerticalAlignment = Alignment.CenterVertically
                ) {
                    TranslationModeSegmentedControl(
                        displayMode = state.displayMode,
                        onSelectDisplayMode = onSelectDisplayMode
                    )
                    CompactActionPill(
                        label = "重新翻译",
                        icon = Icons.Rounded.Refresh,
                        containerColor = colors.surfaceSoft,
                        contentColor = colors.primary,
                        onClick = onTranslate
                    )
                }
            }

            // Status / progress / failure line
            if (showStatusNotice) {
                TranslationStatusNotice(
                    state = state,
                    includeTranslatingProgress = true,
                    onRetry = onTranslate,
                    onDownloadPacks = onDownloadPacks,
                    onRequestAiConsent = onRequestAiConsent
                )
            }
        }
    }
}

@Composable
internal fun TranslationModeSegmentedControl(
    displayMode: TranslationDisplayMode,
    onSelectDisplayMode: (TranslationDisplayMode) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = ZmailTheme.colors
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(999.dp),
        color = colors.surfaceSoft,
        border = BorderStroke(1.dp, colors.cardBorder)
    ) {
        Row(
            modifier = Modifier
                .selectableGroup()
                .padding(2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            TranslationDisplayMode.entries.forEach { mode ->
                val selected = displayMode == mode
                Surface(
                    modifier = Modifier
                        .heightIn(min = 30.dp)
                        .selectable(
                            selected = selected,
                            role = Role.Tab,
                            onClick = { onSelectDisplayMode(mode) }
                        )
                        .semantics {
                            contentDescription = if (selected) "当前显示${mode.displayName}" else "切换到${mode.displayName}"
                        },
                    shape = RoundedCornerShape(999.dp),
                    color = if (selected) colors.primary else androidx.compose.ui.graphics.Color.Transparent
                ) {
                    Box(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            mode.displayName,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = if (selected) colors.onPrimary else colors.inkSecondary,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
        }
    }
}

internal fun ReaderTranslationUiState.needsStatusNotice(): Boolean = when (val p = phase) {
    is ReaderTranslationPhase.DownloadingPack -> true
    is ReaderTranslationPhase.Failed -> true
    is ReaderTranslationPhase.Ready -> p.result.isPartialBody ||
        !p.result.warningMessage.isNullOrBlank() ||
        displayMode == TranslationDisplayMode.ORIGINAL ||
        p.result.fromCache
    ReaderTranslationPhase.Idle -> false
    is ReaderTranslationPhase.Translating -> false
}

@Composable
internal fun TranslationStatusNotice(
    state: ReaderTranslationUiState,
    includeTranslatingProgress: Boolean,
    onRetry: () -> Unit,
    onDownloadPacks: (List<String>) -> Unit,
    onRequestAiConsent: (TranslationFailure.AiConsentRequired) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = ZmailTheme.colors
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        when (val phase = state.phase) {
            is ReaderTranslationPhase.Translating -> if (includeTranslatingProgress) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (phase.totalUnits > 0) {
                        LinearProgressIndicator(
                            progress = { (phase.doneUnits.toFloat() / phase.totalUnits.toFloat()).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth(),
                            color = colors.primary
                        )
                    } else {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth(),
                            color = colors.primary
                        )
                    }
                    Text(
                        phase.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.inkSecondary
                    )
                }
            }

            is ReaderTranslationPhase.DownloadingPack -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.primarySoft, RoundedCornerShape(10.dp))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                        color = colors.primary
                    )
                    val names = phase.languages.joinToString("、") { TranslationLanguages.displayName(it) }
                    Text(
                        "正在下载离线语言包（$names）…",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.inkPrimary,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            is ReaderTranslationPhase.Failed -> {
                FailureNotice(
                    failure = phase.failure,
                    onRetry = onRetry,
                    onDownloadPacks = onDownloadPacks,
                    onRequestConsent = onRequestAiConsent
                )
            }

            is ReaderTranslationPhase.Ready -> {
                val result = phase.result
                if (result.isPartialBody || !result.warningMessage.isNullOrBlank()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(colors.amberSoft, RoundedCornerShape(10.dp))
                            .padding(horizontal = 8.dp, vertical = 5.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        if (result.isPartialBody) {
                            Text(
                                "当前仅翻译已载入的部分正文内容（不含未下载部分）",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.inkPrimary
                            )
                        }
                        result.warningMessage?.let { warn ->
                            Text(
                                warn,
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.inkPrimary
                            )
                        }
                    }
                }
                if (state.displayMode == TranslationDisplayMode.ORIGINAL) {
                    Text(
                        text = "当前显示原文 · 点「双语」或「译文」查看（${result.attribution}）",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.primary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                } else if (result.fromCache) {
                    Text(
                        text = "${result.attribution} · 内存缓存",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.inkMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            ReaderTranslationPhase.Idle -> if (includeTranslatingProgress) {
                when {
                    state.isEmptyContent -> Text(
                        "暂无可翻译的可见文本内容",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.inkMuted
                    )
                    state.isPartialBody -> Text(
                        "仅部分正文已载入，翻译将基于当前可见内容",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.inkSecondary
                    )
                    state.engine == TranslationEngine.AI_HTTPS && state.cloudBlockedForAccount -> Text(
                        "此账号已禁止云端 AI 翻译，仅可使用本机离线翻译",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.amber
                    )
                }
            }
        }
    }
}

@Composable
private fun FailureNotice(
    failure: TranslationFailure,
    onRetry: () -> Unit,
    onDownloadPacks: (List<String>) -> Unit,
    onRequestConsent: (TranslationFailure.AiConsentRequired) -> Unit
) {
    val colors = ZmailTheme.colors
    val (message, isWarn) = when (failure) {
        TranslationFailure.EmptyContent -> "正文为空，没有可翻译的可见文本" to false
        is TranslationFailure.UnsupportedLanguage -> {
            val label = if (failure.languageCode == TranslationLanguages.UNDETERMINED_CODE) {
                "无法自动识别源语言，请手动选择源语言后重试"
            } else {
                "本机离线引擎暂不支持「${TranslationLanguages.displayName(failure.languageCode)}」"
            }
            label to true
        }
        is TranslationFailure.SameLanguage ->
            "当前源语言与目标语言均为「${TranslationLanguages.displayName(failure.languageCode)}」，无需翻译" to false
        is TranslationFailure.IgnoredLanguage ->
            "已按设置忽略「${TranslationLanguages.displayName(failure.languageCode)}」自动翻译" to false
        is TranslationFailure.MissingModelPack -> {
            val names = failure.missingLanguages.joinToString("、") { TranslationLanguages.displayName(it) }
            "缺少离线语言包：$names。离线失败不会自动转云端。" to true
        }
        is TranslationFailure.CloudBlockedForAccount ->
            "当前账号已禁止云端 AI 翻译，请切换回「本机离线」或调整账号设置" to true
        is TranslationFailure.AiConsentRequired ->
            "首次向 ${failure.host} 发送翻译文本前，需要你的明确确认" to true
        is TranslationFailure.AiConfigInvalid -> failure.reason to true
        is TranslationFailure.PlaceholderCorrupted -> failure.detail to true
        is TranslationFailure.NetworkOrServiceError -> failure.detail to true
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (isWarn) colors.amberSoft else colors.surfaceSoft, RoundedCornerShape(10.dp))
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (isWarn) {
            Icon(
                Icons.Rounded.WarningAmber,
                contentDescription = null,
                tint = colors.amber,
                modifier = Modifier.size(16.dp)
            )
        }
        Text(
            message,
            style = MaterialTheme.typography.labelSmall,
            color = colors.inkPrimary,
            modifier = Modifier.weight(1f)
        )
        when (failure) {
            is TranslationFailure.MissingModelPack -> {
                CompactActionPill(
                    label = "下载语言包",
                    icon = Icons.Rounded.Download,
                    containerColor = colors.primary,
                    contentColor = colors.onPrimary,
                    onClick = { onDownloadPacks(failure.missingLanguages) }
                )
            }
            is TranslationFailure.AiConsentRequired -> {
                CompactActionPill(
                    label = "去确认",
                    containerColor = colors.primary,
                    contentColor = colors.onPrimary,
                    onClick = { onRequestConsent(failure) }
                )
            }
            is TranslationFailure.NetworkOrServiceError -> {
                if (failure.canRetry) {
                    CompactActionPill(
                        label = "重试",
                        icon = Icons.Rounded.Refresh,
                        containerColor = colors.primarySoft,
                        contentColor = colors.primary,
                        onClick = onRetry
                    )
                }
            }
            else -> Unit
        }
    }
}

@Composable
private fun CompactChip(
    label: String,
    onClick: () -> Unit,
    leadingIcon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    trailingDropdown: Boolean = false,
    highlighted: Boolean = false
) {
    val colors = ZmailTheme.colors
    Surface(
        modifier = Modifier.heightIn(min = 34.dp),
        shape = RoundedCornerShape(999.dp),
        color = if (highlighted) colors.primarySoft else colors.surfaceSoft,
        border = BorderStroke(1.dp, if (highlighted) colors.primary.copy(alpha = 0.28f) else colors.cardBorder),
        onClick = onClick
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            if (leadingIcon != null) {
                Icon(
                    leadingIcon,
                    contentDescription = null,
                    modifier = Modifier.size(13.dp),
                    tint = if (highlighted) colors.primary else colors.inkSecondary
                )
            }
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = if (highlighted) colors.primary else colors.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (trailingDropdown) {
                Icon(
                    Icons.Rounded.KeyboardArrowDown,
                    contentDescription = null,
                    modifier = Modifier.size(13.dp),
                    tint = colors.inkMuted
                )
            }
        }
    }
}

@Composable
private fun CompactActionPill(
    label: String,
    onClick: () -> Unit,
    containerColor: androidx.compose.ui.graphics.Color,
    contentColor: androidx.compose.ui.graphics.Color,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    enabled: Boolean = true
) {
    Surface(
        modifier = Modifier.heightIn(min = 34.dp),
        shape = RoundedCornerShape(999.dp),
        color = if (enabled) containerColor else containerColor.copy(alpha = 0.5f),
        onClick = onClick,
        enabled = enabled
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(13.dp), tint = contentColor)
            }
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = contentColor,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
internal fun AiTranslationConsentDialog(
    consent: TranslationFailure.AiConsentRequired,
    onConfirmOnce: () -> Unit,
    onConfirmRemember: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = ZmailTheme.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.card,
        title = { Text("确认使用云端 AI 翻译", color = colors.inkPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "接收服务域名：${consent.host}",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.primary
                )
                Text(
                    "接口地址：${consent.normalizedEndpoint}",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.inkSecondary
                )
                Text(
                    "授权范围：${if (consent.includeSubject) "可见主题 + 正文纯文本" else "仅可见正文纯文本（不含主题）"}",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = colors.inkPrimary
                )
                Text(
                    consent.scopeSummary,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.inkSecondary
                )
                Text(
                    "选「仅本次」只对当前邮件生效且不持久化；选「记住并翻译」将持久授权该接口与范围（扩大到主题或变更地址/端口/路径均需重新确认）。随时可在设置 → 语言与翻译撤回或按账号禁止。",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.inkMuted
                )
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(onClick = onConfirmOnce) {
                    Text("仅本次", color = colors.primary, fontWeight = FontWeight.SemiBold)
                }
                Button(
                    onClick = onConfirmRemember,
                    colors = ButtonDefaults.buttonColors(containerColor = colors.primary, contentColor = colors.onPrimary)
                ) {
                    Text("记住并翻译")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = colors.inkSecondary)
            }
        }
    )
}
