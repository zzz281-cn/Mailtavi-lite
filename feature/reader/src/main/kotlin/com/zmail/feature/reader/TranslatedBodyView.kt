package com.zmail.feature.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import com.zmail.core.designsystem.LocalMailLayout
import com.zmail.core.designsystem.ZmailTheme
import com.zmail.core.designsystem.mailBodyTextSize
import com.zmail.core.model.TranslationDisplayMode
import com.zmail.core.model.TranslationLanguages
import com.zmail.core.model.TranslationResult

/**
 * Pure Compose safe text renderer for translated and bilingual email views.
 * Never renders HTML, never executes model output, zero JS bridge, zero remote requests.
 */
@Composable
internal fun TranslatedMailBody(
    result: TranslationResult,
    displayMode: TranslationDisplayMode,
    textZoom: Int,
    modifier: Modifier = Modifier
) {
    val colors = ZmailTheme.colors
    val fontScale = LocalMailLayout.current.fontScale
    val bodyFontSize = mailBodyTextSize(textZoom)

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val sideBySide = displayMode == TranslationDisplayMode.BILINGUAL &&
            maxWidth >= 600.dp &&
            fontScale < 1.8f

        SelectionContainer {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Translated Subject block (when available)
                val translatedSubj = result.translatedSubject
                if (!translatedSubj.isNullOrBlank()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(colors.primarySoft.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = if (displayMode == TranslationDisplayMode.BILINGUAL) {
                                "主题对照 · ${TranslationLanguages.displayName(result.sourceLanguage)} → ${TranslationLanguages.displayName(result.targetLanguage)}"
                            } else {
                                "译文主题 · ${TranslationLanguages.displayName(result.targetLanguage)}"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.primary
                        )
                        if (sideBySide) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(16.dp)
                            ) {
                                Text(
                                    text = result.originalSubject,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = colors.inkSecondary,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = translatedSubj,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.inkPrimary,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        } else {
                            if (displayMode == TranslationDisplayMode.BILINGUAL && result.originalSubject.isNotBlank()) {
                                Text(
                                    text = result.originalSubject,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.inkSecondary
                                )
                            }
                            Text(
                                text = translatedSubj,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.inkPrimary
                            )
                        }
                    }
                }

                // Body paragraphs
                if (sideBySide) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Text(
                            "原文 · ${TranslationLanguages.displayName(result.sourceLanguage)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.inkMuted,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            "译文 · ${TranslationLanguages.displayName(result.targetLanguage)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.primary,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    HorizontalDivider(color = colors.cardBorder)
                }

                result.paragraphs.forEachIndexed { index, para ->
                    if (displayMode == TranslationDisplayMode.TRANSLATED) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (para.placeholderWarning) {
                                PlaceholderWarningChip()
                            }
                            Text(
                                text = para.translated,
                                fontSize = bodyFontSize,
                                lineHeight = 1.65.em,
                                color = colors.inkPrimary
                            )
                        }
                    } else if (sideBySide) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (para.placeholderWarning) {
                                PlaceholderWarningChip()
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(16.dp),
                                verticalAlignment = Alignment.Top
                            ) {
                                Text(
                                    text = para.original,
                                    fontSize = bodyFontSize,
                                    lineHeight = 1.6.em,
                                    color = colors.inkSecondary,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = para.translated,
                                    fontSize = bodyFontSize,
                                    lineHeight = 1.6.em,
                                    color = colors.inkPrimary,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                        if (index < result.paragraphs.lastIndex) {
                            HorizontalDivider(color = colors.cardBorder.copy(alpha = 0.6f))
                        }
                    } else {
                        // Stacked paragraph-by-paragraph bilingual view (ideal for phones & large font)
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Text(
                                text = para.original,
                                fontSize = bodyFontSize,
                                lineHeight = 1.55.em,
                                color = colors.inkSecondary,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(colors.surfaceSoft.copy(alpha = 0.65f), RoundedCornerShape(8.dp))
                                    .padding(horizontal = 10.dp, vertical = 7.dp)
                            )
                            if (para.placeholderWarning) {
                                PlaceholderWarningChip()
                            }
                            Text(
                                text = para.translated,
                                fontSize = bodyFontSize,
                                lineHeight = 1.65.em,
                                color = colors.inkPrimary,
                                modifier = Modifier.padding(horizontal = 4.dp)
                            )
                        }
                        if (index < result.paragraphs.lastIndex) {
                            HorizontalDivider(color = colors.cardBorder.copy(alpha = 0.5f))
                        }
                    }
                }

                Spacer(Modifier.height(6.dp))
                Text(
                    text = result.attribution,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.inkMuted
                )
            }
        }
    }
}

@Composable
private fun PlaceholderWarningChip() {
    val colors = ZmailTheme.colors
    Row(
        modifier = Modifier
            .background(colors.amberSoft, RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            Icons.Rounded.WarningAmber,
            contentDescription = null,
            tint = colors.amber,
            modifier = Modifier.size(14.dp)
        )
        Spacer(Modifier.width(4.dp))
        Text(
            "检测到受保护字段异常，已保留本段原文",
            style = MaterialTheme.typography.labelSmall,
            color = colors.inkPrimary
        )
    }
}
