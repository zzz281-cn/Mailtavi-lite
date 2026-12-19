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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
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
import com.zmail.core.designsystem.ZmailTheme

@Composable
fun ComposerScreen(
    onClose: () -> Unit,
    viewModel: ComposerViewModel = hiltViewModel()
) {
    val colors = ZmailTheme.colors
    val accounts by viewModel.activeAccounts.collectAsStateWithLifecycle()
    val selectedAccountId by viewModel.selectedAccountId.collectAsStateWithLifecycle()
    val toInput by viewModel.toInput.collectAsStateWithLifecycle()
    val ccInput by viewModel.ccInput.collectAsStateWithLifecycle()
    val subject by viewModel.subject.collectAsStateWithLifecycle()
    val body by viewModel.body.collectAsStateWithLifecycle()
    val attachments by viewModel.attachments.collectAsStateWithLifecycle()
    val sending by viewModel.sending.collectAsStateWithLifecycle()
    val statusMessage by viewModel.statusMessage.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    var accountMenuExpanded by remember { mutableStateOf(false) }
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
                    icon = Icons.Default.Save,
                    contentDescription = "保存草稿",
                    onClick = { viewModel.saveDraft() },
                    enabled = !sending,
                    containerColor = colors.card
                )
                ZmailCircleIconButton(
                    icon = Icons.Default.AttachFile,
                    contentDescription = "添加附件",
                    onClick = { attachPicker.launch(arrayOf("*/*")) },
                    enabled = !sending,
                    containerColor = colors.card
                )
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (sending) colors.primary.copy(alpha = 0.6f) else colors.primary,
                    onClick = { if (!sending) viewModel.send(onQueued = onClose) }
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

            if (sending) {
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
                                        text = if (selectedAccount.protocol == "OUTLOOK_GRAPH") "Graph" else "SMTP",
                                        containerColor = colors.primarySoft,
                                        contentColor = colors.primary
                                    )
                                    Spacer(Modifier.width(4.dp))
                                }
                                Icon(Icons.Default.KeyboardArrowDown, contentDescription = null, tint = colors.inkMuted, modifier = Modifier.size(18.dp))
                            }
                            DropdownMenu(
                                expanded = accountMenuExpanded,
                                onDismissRequest = { accountMenuExpanded = false }
                            ) {
                                accounts.forEach { acc ->
                                    DropdownMenuItem(
                                        text = { Text("${acc.email} (${acc.syncTier.take(2)})") },
                                        onClick = {
                                            viewModel.selectAccount(acc.id)
                                            accountMenuExpanded = false
                                        }
                                    )
                                }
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
