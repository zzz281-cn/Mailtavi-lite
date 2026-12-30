package com.zmail.feature.reader

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.zmail.core.designsystem.ZmailTheme
import com.zmail.core.model.TranslationDisplayMode
import com.zmail.core.model.TranslationLanguages
import com.zmail.core.model.formatMailSize
import com.zmail.core.storage.AttachmentEntity

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun ReaderTools(
    code: String?,
    blockedImages: Boolean,
    sender: String,
    copyCode: (String) -> Unit,
    allowOnce: () -> Unit,
    trustSender: (Boolean) -> Unit,
    otpCopied: Boolean = false,
    otpCopyFailed: Boolean = false,
    translationState: ReaderTranslationUiState? = null,
    translationExpanded: Boolean = false,
    onToggleTranslationExpanded: () -> Unit = {},
    onQuickTranslate: () -> Unit = {},
    onCancelTranslation: () -> Unit = {},
    onSelectDisplayMode: (TranslationDisplayMode) -> Unit = {}
) {
    val colors = ZmailTheme.colors
    FlowRow(
        Modifier.fillMaxWidth().padding(horizontal = 2.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        itemVerticalAlignment = Alignment.CenterVertically
    ) {
        if (!code.isNullOrBlank()) {
            val otpBg by animateColorAsState(
                when {
                    otpCopyFailed -> colors.roseSoft
                    otpCopied -> colors.emeraldSoft
                    else -> colors.primarySoft
                },
                label = "readerOtpBg"
            )
            val otpAccent by animateColorAsState(
                when {
                    otpCopyFailed -> colors.rose
                    otpCopied -> colors.emerald
                    else -> colors.primary
                },
                label = "readerOtpAccent"
            )
            val otpBorder by animateColorAsState(
                when {
                    otpCopyFailed -> colors.rose.copy(alpha = 0.38f)
                    otpCopied -> colors.emerald.copy(alpha = 0.42f)
                    else -> colors.primary.copy(alpha = 0.22f)
                },
                label = "readerOtpBorder"
            )
            val otpIcon = when {
                otpCopyFailed -> Icons.Default.ErrorOutline
                otpCopied -> Icons.Default.Check
                else -> Icons.Default.ContentCopy
            }
            Surface(
                modifier = Modifier
                    .heightIn(min = 34.dp)
                    .semantics {
                        contentDescription = when {
                            otpCopyFailed -> "验证码复制失败，点击重试"
                            otpCopied -> "已复制验证码 $code"
                            else -> "复制验证码 $code"
                        }
                    },
                shape = RoundedCornerShape(999.dp),
                color = otpBg,
                border = BorderStroke(1.dp, otpBorder),
                onClick = { copyCode(code) }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(otpIcon, null, tint = otpAccent, modifier = Modifier.size(14.dp))
                    Text(
                        text = when {
                            otpCopyFailed -> "重试复制"
                            otpCopied -> "已复制"
                            else -> code
                        },
                        style = MaterialTheme.typography.labelMedium.merge(
                            TextStyle(fontFeatureSettings = "tnum")
                        ),
                        fontWeight = FontWeight.SemiBold,
                        color = otpAccent,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
        if (blockedImages) {
            var expanded by remember { mutableStateOf(false) }
            Box(Modifier.align(Alignment.CenterVertically)) {
                Surface(
                    modifier = Modifier
                        .heightIn(min = 34.dp)
                        .semantics {
                            contentDescription = "已拦截外部图片，点击选择加载或信任发件人"
                        },
                    shape = RoundedCornerShape(999.dp),
                    color = colors.amberSoft,
                    border = BorderStroke(1.dp, colors.amber.copy(alpha = 0.28f)),
                    onClick = { expanded = true }
                ) {
                    Row(
                        Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.Shield, null, Modifier.size(14.dp), tint = colors.amber)
                        Text(
                            "已拦外图",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                            color = colors.inkPrimary,
                            maxLines = 1,
                            softWrap = false
                        )
                        Icon(Icons.Default.KeyboardArrowDown, null, Modifier.size(14.dp), tint = colors.amber)
                    }
                }
                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }, containerColor = colors.card) {
                    DropdownMenuItem(text = { Text("仅本次加载") }, onClick = { expanded = false; allowOnce() })
                    if (sender.isNotBlank()) {
                        DropdownMenuItem(text = { Text("信任发件人") }, onClick = { expanded = false; trustSender(false) })
                    }
                    val domain = sender.substringAfter('@', "")
                    if (domain.isNotBlank()) {
                        DropdownMenuItem(text = { Text("信任域名 @$domain") }, onClick = { expanded = false; trustSender(true) })
                    }
                }
            }
        }
        if (translationState != null) {
            val isBusy = translationState.phase is ReaderTranslationPhase.Translating ||
                translationState.phase is ReaderTranslationPhase.DownloadingPack
            val hasResult = translationState.phase is ReaderTranslationPhase.Ready
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                when {
                    isBusy -> {
                        Surface(
                            modifier = Modifier
                                .heightIn(min = 34.dp)
                                .semantics { contentDescription = "取消翻译" },
                            shape = RoundedCornerShape(999.dp),
                            color = colors.roseSoft,
                            onClick = onCancelTranslation
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 1.8.dp, color = colors.rose)
                                Text("取消", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = colors.rose, maxLines = 1, softWrap = false)
                                Icon(Icons.Default.Close, null, tint = colors.rose, modifier = Modifier.size(13.dp))
                            }
                        }
                    }
                    hasResult -> {
                        TranslationModeSegmentedControl(
                            displayMode = translationState.displayMode,
                            onSelectDisplayMode = onSelectDisplayMode
                        )
                        Surface(
                            modifier = Modifier
                                .size(34.dp)
                                .semantics { contentDescription = "重新翻译" },
                            shape = RoundedCornerShape(999.dp),
                            color = colors.card,
                            border = BorderStroke(1.dp, colors.cardBorder),
                            onClick = onQuickTranslate
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Rounded.Refresh,
                                    contentDescription = null,
                                    tint = colors.primary,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                        }
                    }
                    else -> {
                        val targetName = TranslationLanguages.displayName(translationState.targetLanguage)
                        Surface(
                            modifier = Modifier
                                .heightIn(min = 34.dp)
                                .semantics {
                                    contentDescription = "按当前设置翻译为${targetName}（${translationState.engine.shortName}）"
                                },
                            shape = RoundedCornerShape(999.dp),
                            color = if (translationState.isEmptyContent) colors.surfaceSoft else colors.primary,
                            enabled = !translationState.isEmptyContent,
                            onClick = onQuickTranslate
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.Translate,
                                    null,
                                    tint = if (translationState.isEmptyContent) colors.inkMuted else colors.onPrimary,
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    "翻译",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (translationState.isEmptyContent) colors.inkMuted else colors.onPrimary,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }
                }
                Surface(
                    modifier = Modifier
                        .size(34.dp)
                        .semantics {
                            contentDescription = if (translationExpanded) "收起翻译设置" else "展开翻译设置"
                        },
                    shape = RoundedCornerShape(999.dp),
                    color = if (translationExpanded) colors.primarySoft else colors.card,
                    border = BorderStroke(
                        1.dp,
                        if (translationExpanded) colors.primary.copy(alpha = 0.35f) else colors.cardBorder
                    ),
                    onClick = onToggleTranslationExpanded
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            if (translationExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                            contentDescription = null,
                            tint = if (translationExpanded) colors.primary else colors.inkSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun AttachmentStrip(
    attachments: List<AttachmentEntity>,
    partial: Boolean,
    retrying: Boolean,
    onRetry: () -> Unit,
    onOpen: (AttachmentEntity) -> Unit,
    onSave: (AttachmentEntity) -> Unit
) {
    val colors = ZmailTheme.colors
    LazyRow(
        Modifier.fillMaxWidth().heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (partial) {
            item("retry") {
                TextButton(onClick = onRetry, enabled = !retrying) {
                    val title = when {
                        retrying -> "正在重试附件…"
                        attachments.isNotEmpty() -> "重试附件"
                        else -> "部分附件未载入，点此重试"
                    }
                    Text(title, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
        items(attachments, key = { it.id }) { part ->
            Surface(shape = RoundedCornerShape(14.dp), color = colors.card, onClick = { onOpen(part) }) {
                Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Default.AttachFile, null, Modifier.size(15.dp), tint = colors.primary)
                    Text("${part.filename} · ${formatMailSize(part.sizeBytes)}",
                        style = MaterialTheme.typography.labelMedium, color = colors.inkPrimary,
                        modifier = Modifier.widthIn(max = 188.dp), maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                    IconButton(onClick = { onSave(part) }) {
                        Icon(Icons.Default.Download, "保存附件 ${part.filename}", tint = colors.primary, modifier = Modifier.size(20.dp))
                    }
                }
            }
        }
    }
}
