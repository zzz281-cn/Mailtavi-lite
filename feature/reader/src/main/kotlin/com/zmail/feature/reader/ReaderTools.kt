package com.zmail.feature.reader

import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Shield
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.zmail.core.designsystem.ZmailOtpCapsule
import com.zmail.core.designsystem.ZmailTheme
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
    trustSender: (Boolean) -> Unit
) {
    val colors = ZmailTheme.colors
    FlowRow(
        Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (!code.isNullOrBlank()) ZmailOtpCapsule(
            code = code, modifier = Modifier.align(Alignment.CenterVertically), onClick = { copyCode(code) }
        )
        if (blockedImages) {
            var expanded by remember { mutableStateOf(false) }
            Box(Modifier.align(Alignment.CenterVertically)) {
                Surface(shape = RoundedCornerShape(999.dp), color = colors.amberSoft, onClick = { expanded = true }) {
                    Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Shield, null, Modifier.size(15.dp), tint = colors.amber)
                        Text("已拦截外部图片", style = MaterialTheme.typography.labelSmall, color = colors.inkPrimary)
                        Icon(Icons.Default.KeyboardArrowDown, "图片设置", Modifier.size(14.dp), tint = colors.amber)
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
