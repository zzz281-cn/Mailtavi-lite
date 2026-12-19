package com.zmail.feature.composer

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Drafts
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zmail.core.designsystem.ZmailCircleIconButton
import com.zmail.core.designsystem.ZmailPillBadge
import com.zmail.core.designsystem.ZmailSearchPill
import com.zmail.core.designsystem.ZmailTheme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ComposerScreen(
    onClose: () -> Unit,
    viewModel: ComposerViewModel = hiltViewModel()
) {
    val colors = ZmailTheme.colors
    val accounts by viewModel.activeAccounts.collectAsStateWithLifecycle()
    val drafts by viewModel.drafts.collectAsStateWithLifecycle()
    val selectedAccountId by viewModel.selectedAccountId.collectAsStateWithLifecycle()
    val toInput by viewModel.toInput.collectAsStateWithLifecycle()
    val ccInput by viewModel.ccInput.collectAsStateWithLifecycle()
    val subject by viewModel.subject.collectAsStateWithLifecycle()
    val body by viewModel.body.collectAsStateWithLifecycle()
    val attachments by viewModel.attachments.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val statusMessage by viewModel.statusMessage.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    var accountMenuExpanded by remember { mutableStateOf(false) }
    var showDraftsSheet by remember { mutableStateOf(false) }
    var showCc by remember { mutableStateOf(false) }

    val attachPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.addAttachmentsFromUris(context.contentResolver, uris)
        }
    }

    LaunchedEffect(accounts, selectedAccountId) {
        if (selectedAccountId == null && accounts.isNotEmpty()) {
            viewModel.selectAccount(accounts.first().id)
        }
    }

    LaunchedEffect(statusMessage) {
        val msg = statusMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.consumeMessage()
    }

    val selectedAccount = accounts.firstOrNull { it.id == selectedAccountId }

    Scaffold(
        containerColor = colors.canvas,
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = padding.calculateBottomPadding())
                .imePadding()
        ) {
            // Top bar with solid cobalt Send pill
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ZmailCircleIconButton(
                    icon = Icons.Default.Close,
                    contentDescription = "关闭",
                    onClick = onClose,
                    containerColor = colors.card
                )
                Text(
                    text = "写邮件",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.inkPrimary,
                    modifier = Modifier.weight(1f).padding(start = 4.dp)
                )
                ZmailCircleIconButton(
                    icon = Icons.Default.Drafts,
                    contentDescription = "草稿箱",
                    onClick = { showDraftsSheet = true },
                    enabled = !busy,
                    containerColor = if (drafts.isNotEmpty()) colors.primarySoft else colors.card,
                    tint = if (drafts.isNotEmpty()) colors.primary else colors.inkPrimary
                )
                ZmailCircleIconButton(
                    icon = Icons.Default.Save,
                    contentDescription = "保存草稿",
                    onClick = { viewModel.saveDraft() },
                    enabled = !busy,
                    containerColor = colors.card
                )
                ZmailCircleIconButton(
                    icon = Icons.Default.AttachFile,
                    contentDescription = "添加附件",
                    onClick = { attachPicker.launch(arrayOf("*/*")) },
                    enabled = !busy,
                    containerColor = colors.card
                )
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (busy) colors.primary.copy(alpha = 0.6f) else colors.primary,
                    enabled = !busy,
                    onClick = { viewModel.send(onQueued = onClose) }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.Send,
                            contentDescription = "发送",
                            tint = colors.onPrimary,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            "发送",
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.onPrimary
                        )
                    }
                }
            }

            if (busy) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 2.dp)
                        .clip(RoundedCornerShape(999.dp)),
                    color = colors.primary,
                    trackColor = colors.primarySoft
                )
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Cohesive Envelope Card
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    color = colors.card,
                    border = BorderStroke(1.dp, colors.cardBorder)
                ) {
                    Column {
                        // From selector row
                        Box {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { accountMenuExpanded = true }
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("发件", style = MaterialTheme.typography.labelMedium, color = colors.inkMuted, modifier = Modifier.width(48.dp))
                                Text(
                                    text = selectedAccount?.email ?: "请选择发件账号",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = if (selectedAccount != null) colors.inkPrimary else colors.inkMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                if (selectedAccount != null) {
                                    ZmailPillBadge(
                                        text = if (selectedAccount.protocol == "OUTLOOK_GRAPH" && selectedAccount.preferredChannel != "IMAP") "Graph" else "SMTP",
                                        containerColor = colors.primarySoft,
                                        contentColor = colors.primary
                                    )
                                    Spacer(Modifier.width(4.dp))
                                }
                                Icon(Icons.Default.KeyboardArrowDown, contentDescription = null, tint = colors.inkMuted, modifier = Modifier.size(18.dp))
                            }
                        }

                        HorizontalDivider(color = colors.cardBorder, thickness = 0.8.dp, modifier = Modifier.padding(horizontal = 16.dp))

                        EnvelopeFieldRow(
                            label = "收件",
                            value = toInput,
                            onValueChange = viewModel::updateTo,
                            placeholder = "多个邮箱用逗号分隔",
                            trailing = if (!showCc && ccInput.isBlank()) {
                                {
                                    TextButton(onClick = { showCc = true }) {
                                        Text("抄送", color = colors.primary, style = MaterialTheme.typography.labelMedium)
                                    }
                                }
                            } else null
                        )

                        if (showCc || ccInput.isNotBlank()) {
                            HorizontalDivider(color = colors.cardBorder, thickness = 0.8.dp, modifier = Modifier.padding(horizontal = 16.dp))
                            EnvelopeFieldRow(
                                label = "抄送",
                                value = ccInput,
                                onValueChange = viewModel::updateCc,
                                placeholder = "抄送邮箱地址"
                            )
                        }

                        HorizontalDivider(color = colors.cardBorder, thickness = 0.8.dp, modifier = Modifier.padding(horizontal = 16.dp))

                        EnvelopeFieldRow(
                            label = "主题",
                            value = subject,
                            onValueChange = viewModel::updateSubject,
                            placeholder = "填写邮件主题",
                            boldValue = true
                        )
                    }
                }

                // Attachments pill strip
                if (attachments.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        attachments.forEachIndexed { idx, att ->
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = colors.card,
                                border = BorderStroke(1.dp, colors.cardBorder)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(Icons.Default.AttachFile, contentDescription = null, modifier = Modifier.size(14.dp), tint = colors.primary)
                                    Text("${att.filename} · ${att.bytes.size / 1024}KB", style = MaterialTheme.typography.labelSmall, color = colors.inkPrimary)
                                    Icon(
                                        Icons.Default.Close,
                                        contentDescription = "移除",
                                        tint = colors.inkMuted,
                                        modifier = Modifier.size(15.dp).clickable { viewModel.removeAttachment(idx) }
                                    )
                                }
                            }
                        }
                    }
                }

                // Body Card
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    color = colors.card,
                    border = BorderStroke(1.dp, colors.cardBorder)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp)
                    ) {
                        if (body.isEmpty()) {
                            Text(
                                "在此输入邮件正文…",
                                style = MaterialTheme.typography.bodyLarge,
                                color = colors.inkMuted
                            )
                        }
                        BasicTextField(
                            value = body,
                            onValueChange = viewModel::updateBody,
                            textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.inkPrimary),
                            cursorBrush = SolidColor(colors.primary),
                            minLines = 12,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                Text(
                    "发信通过本地发件队列执行；若投递确认前网络中断，将标记为「状态未知 UNKNOWN」且绝不自动重发。",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.inkMuted,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)
                )
            }
        }
    }

    if (accountMenuExpanded) {
        var accountSearch by remember { mutableStateOf("") }
        val filteredAccounts = remember(accounts, accountSearch) {
            val q = accountSearch.trim().lowercase()
            if (q.isEmpty()) accounts else accounts.filter {
                it.email.lowercase().contains(q) || it.displayName.lowercase().contains(q)
            }
        }
        ModalBottomSheet(
            onDismissRequest = { accountMenuExpanded = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = colors.card
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("选择发件账号 (${accounts.size})", style = MaterialTheme.typography.titleMedium, color = colors.inkPrimary)
                ZmailSearchPill(
                    value = accountSearch,
                    onValueChange = { accountSearch = it },
                    placeholder = "搜索邮箱地址或名称…"
                )
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(340.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(filteredAccounts, key = { it.id }) { acc ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (acc.id == selectedAccountId) colors.primarySoft else colors.surfaceSoft,
                            onClick = {
                                viewModel.selectAccount(acc.id)
                                accountMenuExpanded = false
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = acc.email,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (acc.id == selectedAccountId) colors.primary else colors.inkPrimary,
                                    fontWeight = if (acc.id == selectedAccountId) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                ZmailPillBadge(
                                    text = acc.syncTier.take(2),
                                    containerColor = colors.card,
                                    contentColor = colors.inkSecondary
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showDraftsSheet) {
        ModalBottomSheet(
            onDismissRequest = { showDraftsSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = colors.card
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("本地草稿箱 (${drafts.size})", style = MaterialTheme.typography.titleMedium, color = colors.inkPrimary)
                if (drafts.isEmpty()) {
                    Box(modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp), contentAlignment = Alignment.Center) {
                        Text("暂无草稿", style = MaterialTheme.typography.bodyMedium, color = colors.inkMuted)
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(300.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(drafts, key = { it.id }) { draft ->
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = colors.surfaceSoft,
                                onClick = {
                                    viewModel.loadDraft(draft)
                                    showDraftsSheet = false
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = draft.subject.ifBlank { "(无主题草稿)" },
                                            style = MaterialTheme.typography.titleSmall,
                                            color = colors.inkPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = draft.toJson.ifBlank { "未填写收件人" },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.inkSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    IconButton(onClick = { viewModel.deleteDraft(draft.id) }) {
                                        Icon(Icons.Default.DeleteOutline, contentDescription = "删除草稿", tint = colors.rose)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EnvelopeFieldRow(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    boldValue: Boolean = false,
    trailing: (@Composable () -> Unit)? = null
) {
    val colors = ZmailTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = if (trailing != null) 4.dp else 16.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = colors.inkMuted, modifier = Modifier.width(48.dp))
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) {
                Text(placeholder, style = MaterialTheme.typography.bodyMedium, color = colors.inkMuted)
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(
                    color = colors.inkPrimary,
                    fontWeight = if (boldValue) FontWeight.SemiBold else FontWeight.Normal
                ),
                cursorBrush = SolidColor(colors.primary),
                modifier = Modifier.fillMaxWidth()
            )
        }
        trailing?.invoke()
    }
}
