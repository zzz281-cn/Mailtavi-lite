package com.zmail.feature.reader

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.zmail.core.designsystem.LocalMailLayout
import com.zmail.core.designsystem.SenderAvatar
import com.zmail.core.designsystem.ZmailCardShape
import com.zmail.core.designsystem.ZmailPillBadge
import com.zmail.core.designsystem.ZmailTheme
import com.zmail.core.storage.ConversationItem
import com.zmail.core.sync.LoadedReaderPayload
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val shortDate = DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.ROOT)
private val fullDate = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss z", Locale.ROOT)

@Composable
internal fun ReaderContent(
    payload: LoadedReaderPayload,
    thread: List<ConversationItem>,
    onOpenThread: (Long) -> Unit,
    onCopySender: () -> Unit,
    toolbarSummary: Boolean,
    details: Boolean,
    setDetails: (Boolean) -> Unit,
    tools: (@Composable () -> Unit)?,
    translationStatus: (@Composable () -> Unit)? = null,
    translationBar: (@Composable () -> Unit)? = null,
    attachments: (@Composable () -> Unit)?,
    bodyTopOverlay: (@Composable BoxScope.() -> Unit)? = null,
    modifier: Modifier = Modifier,
    body: @Composable () -> Unit
) {
    val colors = ZmailTheme.colors
    val message = payload.message
    BoxWithConstraints(modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        val layout = ReaderLayout(maxHeight.value.toInt(), LocalMailLayout.current.fontScale,
            thread.size > 1, tools != null, attachments != null, toolbarSummary)
        val showToolsInDetails = toolsInDetailsSlot(toolbarSummary, layout)
        val switcher: @Composable () -> Unit = {
            if (thread.size > 1) {
                ThreadStrip(thread, message.id) { id ->
                    if (id != message.id) {
                        setDetails(false)
                        onOpenThread(id)
                    }
                }
            }
        }
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(layout.spacing.dp)) {
            if (!toolbarSummary) Column(
                Modifier.fillMaxWidth().heightIn(max = layout.headerLimit.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (!layout.threadInDetails) switcher()
                ReaderHeader(payload, layout, onDetails = { setDetails(true) })
                if (!showToolsInDetails) tools?.invoke()
            }
            if (!showToolsInDetails) {
                translationStatus?.invoke()
                translationBar?.invoke()
            }
            Surface(Modifier.weight(1f).fillMaxWidth(), shape = ZmailCardShape, color = colors.card) {
                Box(Modifier.fillMaxSize()) {
                    body()
                    bodyTopOverlay?.invoke(this)
                }
            }
            if (!layout.attachmentsInDetails) attachments?.invoke()
        }
        if (details) {
            ReaderDetails(payload, onCopySender = onCopySender, onClose = { setDetails(false) }) {
                if (layout.threadInDetails) switcher()
                if (showToolsInDetails) {
                    tools?.invoke()
                    translationStatus?.invoke()
                    translationBar?.invoke()
                }
                if (layout.attachmentsInDetails) attachments?.invoke()
            }
        }
    }
}

/** Keeps quick tools, status notice, and expandable translation settings in the exact same slot. */
internal fun toolsInDetailsSlot(toolbarSummary: Boolean, layout: ReaderLayout): Boolean =
    toolbarSummary || layout.toolsInDetails

@Composable
private fun ThreadStrip(thread: List<ConversationItem>, currentId: Long, open: (Long) -> Unit) {
    val colors = ZmailTheme.colors
    val index = remember(thread, currentId) { thread.indexOfFirst { it.id == currentId }.coerceAtLeast(0) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        ZmailPillBadge("同会话 ${thread.size} 封", colors.primarySoft, colors.primary)
        BoxWithConstraints(Modifier.weight(1f)) {
            val layout = ThreadStripLayout(maxWidth.value.toInt(), LocalMailLayout.current.fontScale, thread.size)
            key(currentId, layout.slots) {
                val state = rememberLazyListState(initialFirstVisibleItemIndex =
                    (index - layout.slots / 2).coerceIn(0, thread.size - layout.slots))
                LazyRow(
                    state = state,
                    flingBehavior = rememberSnapFlingBehavior(state),
                    horizontalArrangement = Arrangement.spacedBy(layout.gap.dp)
                ) {
                    itemsIndexed(thread, key = { _, item -> item.id }) { position, item ->
                        val selected = item.id == currentId
                        val sender = item.fromName.ifBlank { item.fromAddr.substringBefore('@') }.ifBlank { "邮件" }
                        Surface(
                            modifier = Modifier.width(layout.chipWidth.dp).semantics {
                                contentDescription = "第 ${position + 1} 封，$sender"
                            },
                            shape = RoundedCornerShape(999.dp),
                            color = if (selected) colors.primary else colors.card,
                            border = if (selected) null else BorderStroke(1.dp, colors.cardBorder),
                            onClick = { open(item.id) }
                        ) {
                            Text(
                                if (layout.numbersOnly) "#${position + 1}" else "#${position + 1} · $sender",
                                style = MaterialTheme.typography.labelSmall,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (selected) colors.onPrimary else colors.inkSecondary,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ReaderSubject(
    payload: LoadedReaderPayload,
    compact: Boolean,
    showClip: Boolean,
    modifier: Modifier = Modifier,
    onDetails: () -> Unit
) {
    val colors = ZmailTheme.colors
    val msg = payload.message
    Row(
        modifier.heightIn(min = 32.dp).clickable(onClick = onDetails),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            msg.subject.ifBlank { "(无主题)" },
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = if (compact) 1 else 2, overflow = TextOverflow.Ellipsis,
            color = colors.inkPrimary, modifier = Modifier.weight(1f)
        )
        if (showClip && (msg.hasAttachments || payload.attachments.isNotEmpty())) {
            Icon(Icons.Default.AttachFile, "附件", Modifier.size(16.dp), tint = colors.primary)
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(1.dp)
        ) {
            Text("详情", style = MaterialTheme.typography.labelMedium, color = colors.primary)
            Icon(Icons.Default.KeyboardArrowDown, null, Modifier.size(16.dp), tint = colors.primary)
        }
    }
}

@Composable
private fun ReaderHeader(
    payload: LoadedReaderPayload,
    layout: ReaderLayout,
    onDetails: () -> Unit
) {
    val msg = payload.message
    val colors = ZmailTheme.colors
    val senderName = msg.fromName.ifBlank { msg.fromAddr.substringBefore('@').ifBlank { "未知发件人" } }
    val date = remember(msg.dateUtc) { shortDate.format(Instant.ofEpochMilli(msg.dateUtc).atZone(ZoneId.systemDefault())) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onDetails)
            .semantics {
                contentDescription = "${msg.subject.ifBlank { "无主题" }}，发件人 $senderName，时间 $date，点击查看完整邮件详情"
            }
            .padding(horizontal = 4.dp, vertical = 2.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        ReaderSubject(
            payload = payload,
            compact = true,
            showClip = layout.attachmentsInDetails,
            modifier = Modifier.fillMaxWidth(),
            onDetails = onDetails
        )
        if (!layout.summaryOnly) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = senderName,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = colors.inkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = date,
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    maxLines = 1,
                    color = colors.inkMuted
                )
            }
        }
        HorizontalDivider(
            modifier = Modifier.padding(top = 4.dp),
            thickness = 1.dp,
            color = colors.cardBorder.copy(alpha = 0.75f)
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReaderDetails(
    payload: LoadedReaderPayload,
    onCopySender: () -> Unit,
    onClose: () -> Unit,
    actions: @Composable () -> Unit
) {
    val colors = ZmailTheme.colors
    val msg = payload.message
    val sender = msg.fromName.ifBlank { msg.fromAddr.ifBlank { "未知发件人" } }
    val to = remember(msg.toJson) { recipients(msg.toJson) }
    val cc = remember(msg.ccJson) { recipients(msg.ccJson) }
    val date = remember(msg.dateUtc) { fullDate.format(Instant.ofEpochMilli(msg.dateUtc).atZone(ZoneId.systemDefault())) }
    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.card
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("邮件信息", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, color = colors.inkPrimary)
                TextButton(onClick = onClose) { Text("完成", color = colors.primary) }
            }
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { actions() } }
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        SenderAvatar(label = sender, seed = msg.fromAddr.ifBlank { sender }, size = 40.dp)
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = msg.fromName.ifBlank { "发件人" },
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.inkPrimary
                            )
                            if (msg.fromAddr.isNotBlank()) {
                                SelectionContainer {
                                    Text(
                                        text = msg.fromAddr,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.inkSecondary
                                    )
                                }
                            }
                        }
                        if (msg.fromAddr.isNotBlank()) {
                            TextButton(
                                onClick = onCopySender,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier.heightIn(min = 36.dp)
                            ) {
                                Icon(Icons.Default.ContentCopy, null, Modifier.size(15.dp), tint = colors.primary)
                                Text(" 复制", style = MaterialTheme.typography.labelMedium, color = colors.primary)
                            }
                        }
                    }
                }
                item { DetailsValue("主题", msg.subject.ifBlank { "(无主题)" }) }
                item { DetailsValue("时间", date) }
                item { DetailsValue("收件邮箱", payload.accountEmail) }
                if (to.isNotEmpty()) {
                    item { DetailsLabel("收件人 · ${to.size}") }
                    items(to) { DetailsText(it) }
                }
                if (cc.isNotEmpty()) {
                    item { DetailsLabel("抄送 · ${cc.size}") }
                    items(cc) { DetailsText(it) }
                }
                item { HorizontalDivider(Modifier.padding(vertical = 12.dp), color = colors.cardBorder) }
            }
        }
    }
}

@Composable
private fun DetailsValue(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        DetailsLabel(label)
        DetailsText(value)
    }
}

@Composable
private fun DetailsLabel(label: String) {
    Text(label, style = MaterialTheme.typography.labelMedium, color = ZmailTheme.colors.inkSecondary)
}

@Composable
private fun DetailsText(text: String) {
    SelectionContainer { Text(text, style = MaterialTheme.typography.bodyMedium, color = ZmailTheme.colors.inkPrimary) }
}

private fun recipients(json: String): List<String> {
    if (json.isBlank() || json == "[]") return emptyList()
    val rows = try { JSONArray(json) } catch (_: org.json.JSONException) { return emptyList() }
    return buildList {
        for (index in 0 until rows.length()) {
            val label = when (val row = rows.opt(index)) {
                is JSONObject -> addressLabel(row.opt("name") as? String ?: "", row.opt("address") as? String ?: "")
                is String -> row.trim()
                else -> ""
            }
            if (label.isNotEmpty()) add(label)
        }
    }
}
