package com.zmail.feature.composer

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import com.zmail.core.designsystem.LocalMailLayout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Drafts
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.Icons
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zmail.core.designsystem.ZmailCardShape
import com.zmail.core.designsystem.ZmailCircleIconButton
import com.zmail.core.designsystem.ZmailGroupTitle
import com.zmail.core.designsystem.ZmailMessageEffect
import com.zmail.core.designsystem.ZmailPillBadge
import com.zmail.core.designsystem.ZmailSearchPill
import com.zmail.core.designsystem.ZmailSnackbarHost
import com.zmail.core.designsystem.ZmailTheme
import com.zmail.core.designsystem.ZmailTopBar
import com.zmail.core.model.ComposeMode
import com.zmail.core.sync.AttachmentPolicy
import java.util.Locale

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
    val recentRecipients by viewModel.recentRecipients.collectAsStateWithLifecycle()
    val hasUnsavedChanges by viewModel.hasUnsavedChanges.collectAsStateWithLifecycle()
    val undoSendState by viewModel.undoSendState.collectAsStateWithLifecycle()
    val preparingUndoSend by viewModel.preparingUndoSend.collectAsStateWithLifecycle()
    val isLockedForUndo = undoSendState != null || preparingUndoSend
    val lifecycleOwner = LocalLifecycleOwner.current

    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    val hostActivity = remember(context) { context.findActivity() }
    DisposableEffect(lifecycleOwner, hostActivity) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && hostActivity?.isChangingConfigurations != true) {
                viewModel.cancelPendingForExit("离开应用已安全取消发送，草稿已保留")
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    var accountMenuExpanded by remember { mutableStateOf(false) }
    var showDraftsSheet by remember { mutableStateOf(false) }
    var warnings by remember(selectedAccountId, toInput, ccInput, subject, body, attachments) {
        mutableStateOf(emptyList<String>())
    }
    var showCc by remember { mutableStateOf(false) }
    var draftAction by remember { mutableStateOf<DraftAction?>(null) }
    var showDiscardDialog by remember { mutableStateOf(false) }
    var toFocused by remember { mutableStateOf(false) }

    val ccFocus = remember { FocusRequester() }
    val subjectFocus = remember { FocusRequester() }
    val bodyFocus = remember { FocusRequester() }

    val requestClose = {
        if (viewModel.cancelPendingForExit("已安全取消发送，草稿已保留")) {
            Unit
        } else if (!busy) {
            if (hasUnsavedChanges) showDiscardDialog = true else onClose()
        }
    }

    BackHandler(enabled = undoSendState != null || preparingUndoSend || hasUnsavedChanges || busy) {
        if (viewModel.cancelPendingForExit("返回已安全取消发送，草稿已保留")) {
            Unit
        } else if (!busy) {
            showDiscardDialog = true
        }
    }

    val headerTitle = when (viewModel.composeMode) {
        ComposeMode.NEW -> "写邮件"
        ComposeMode.REPLY -> "回复"
        ComposeMode.REPLY_ALL -> "全部回复"
        ComposeMode.FORWARD -> "转发"
    }

    val recipientSuggestions = remember(recentRecipients, toInput) {
        RecipientSuggestionHelper.filterSuggestions(recentRecipients, toInput)
    }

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

    ZmailMessageEffect(statusMessage, snackbarHostState, viewModel::consumeMessage)

    val selectedAccount = accounts.firstOrNull { it.id == selectedAccountId }

    Scaffold(
        containerColor = colors.canvas,
        snackbarHost = { ZmailSnackbarHost(snackbarHostState) }
    ) { padding ->
        val bottom = PaddingValues(bottom = padding.calculateBottomPadding())
        // Consume the navigation inset once, including when the keyboard covers it.
        val typing = WindowInsets.ime.getBottom(LocalDensity.current) > 0
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom)
                .consumeWindowInsets(bottom)
                .imePadding()
        ) {
            ZmailTopBar(
                title = headerTitle, modifier = Modifier.statusBarsPadding(), compact = true,
                leading = { ZmailCircleIconButton(Icons.Default.Close, "关闭", requestClose, containerColor = colors.card) }
            ) {
                Box {
                    ZmailCircleIconButton(
                        icon = Icons.Default.Drafts,
                        contentDescription = "草稿箱",
                        onClick = { showDraftsSheet = true },
                        enabled = !busy && !isLockedForUndo,
                        containerColor = if (drafts.isNotEmpty()) colors.primarySoft else colors.card,
                        tint = if (drafts.isNotEmpty()) colors.primary else colors.inkPrimary
                    )
                    if (drafts.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .background(colors.primary, RoundedCornerShape(999.dp))
                                .padding(horizontal = 4.5.dp, vertical = 1.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (drafts.size > 99) "99+" else "${drafts.size}",
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, lineHeight = 10.sp),
                                color = colors.onPrimary,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
                ZmailCircleIconButton(
                    icon = Icons.Default.Save,
                    contentDescription = "保存草稿",
                    onClick = { viewModel.saveDraft() },
                    enabled = !busy && !isLockedForUndo,
                    containerColor = colors.card
                )
                ZmailCircleIconButton(
                    icon = Icons.Default.AttachFile,
                    contentDescription = "添加附件",
                    onClick = { attachPicker.launch(arrayOf("*/*")) },
                    enabled = !busy && !isLockedForUndo,
                    containerColor = colors.card
                )
                val iconOnly = LocalConfiguration.current.screenWidthDp < 380
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (busy || isLockedForUndo) colors.primary.copy(alpha = 0.55f) else colors.primary,
                    enabled = !busy && !isLockedForUndo,
                    onClick = { viewModel.send(onQueued = onClose, review = { warnings = it }) }
                ) {
                    Row(
                        modifier = if (iconOnly) Modifier.size(38.dp) else Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = if (iconOnly) Arrangement.Center else Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.Send,
                            contentDescription = if (iconOnly) "发送" else null,
                            tint = colors.onPrimary,
                            modifier = Modifier.size(if (iconOnly) 18.dp else 16.dp)
                        )
                        if (!iconOnly) Text(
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

            val layout = LocalMailLayout.current
            undoSendState?.let { undo ->
                val progress = if (undo.totalSeconds > 0) {
                    (undo.remainingSeconds.toFloat() / undo.totalSeconds.toFloat()).coerceIn(0f, 1f)
                } else 0f
                val stackActions = layout.fontScale >= 1.5f
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    shape = ZmailCardShape,
                    color = colors.primarySoft,
                    border = BorderStroke(1.dp, colors.primary.copy(alpha = 0.4f))
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = if (undo.committing) "正在加入发件队列…" else "将在 ${undo.remainingSeconds} 秒后发送",
                            style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.Bold,
                            color = colors.primary
                        )
                        Text(
                            text = "收件人：${undo.toSummary} · ${undo.subject}${if (undo.hasAttachments) "（含附件）" else ""}",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.inkPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "倒计时内不会连接网络。返回、切后台或进程中止将安全取消并保留草稿。",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.inkSecondary
                        )
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(999.dp)),
                            color = colors.primary,
                            trackColor = colors.card
                        )
                        val undoButtons: @Composable () -> Unit = {
                            OutlinedButton(
                                onClick = { viewModel.undoPendingSend() },
                                enabled = !undo.committing,
                                shape = RoundedCornerShape(999.dp),
                                border = BorderStroke(1.dp, colors.primary.copy(alpha = 0.6f)),
                                modifier = if (stackActions) Modifier.fillMaxWidth().heightIn(min = 42.dp) else Modifier.heightIn(min = 40.dp)
                            ) {
                                Text("撤销发送", color = colors.primary, fontWeight = FontWeight.SemiBold, maxLines = 1)
                            }
                            Button(
                                onClick = { viewModel.sendPendingNow() },
                                enabled = !undo.committing,
                                shape = RoundedCornerShape(999.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = colors.primary, contentColor = colors.onPrimary),
                                modifier = if (stackActions) Modifier.fillMaxWidth().heightIn(min = 42.dp) else Modifier.heightIn(min = 40.dp)
                            ) {
                                Text("立即发送", fontWeight = FontWeight.SemiBold, maxLines = 1)
                            }
                        }
                        if (stackActions) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { undoButtons() }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)
                            ) { undoButtons() }
                        }
                    }
                }
            }

            val wideEditor = layout.dualEditor
            val tallEditor = layout.width >= 600 && layout.height >= 900
            val envelope: @Composable ColumnScope.() -> Unit = {
                if (!wideEditor || !typing) ZmailGroupTitle("邮件信息")
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = ZmailCardShape,
                    color = colors.card
                ) {
                    Column {
                        // From selector row
                        val largeFrom = layout.fontScale >= 1.5f
                        Box {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = !isLockedForUndo) { accountMenuExpanded = true }
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalArrangement = Arrangement.spacedBy(if (largeFrom && selectedAccount != null) 6.dp else 0.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("发件", style = MaterialTheme.typography.labelLarge, color = colors.inkSecondary, maxLines = 1, modifier = Modifier.widthIn(min = 48.dp).padding(end = 8.dp))
                                    Text(
                                        text = selectedAccount?.email ?: "请选择发件账号",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        color = if (selectedAccount != null) colors.inkPrimary else colors.inkMuted,
                                        maxLines = if (largeFrom) 2 else 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (!largeFrom && selectedAccount != null) {
                                        if (selectedAccount.status == "ERROR") {
                                            ZmailPillBadge(
                                                text = "收信异常",
                                                containerColor = colors.amberSoft,
                                                contentColor = colors.amber
                                            )
                                            Spacer(Modifier.width(4.dp))
                                        }
                                        ZmailPillBadge(
                                            text = if (selectedAccount.protocol == "OUTLOOK_GRAPH" && selectedAccount.preferredChannel != "IMAP") "Graph" else "SMTP",
                                            containerColor = colors.primarySoft,
                                            contentColor = colors.primary
                                        )
                                        Spacer(Modifier.width(4.dp))
                                    }
                                    Icon(Icons.Default.KeyboardArrowDown, contentDescription = null, tint = colors.inkMuted, modifier = Modifier.size(18.dp))
                                }
                                if (largeFrom && selectedAccount != null) {
                                    Row(
                                        modifier = Modifier.padding(start = 48.dp),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        if (selectedAccount.status == "ERROR") {
                                            ZmailPillBadge(
                                                text = "收信异常",
                                                containerColor = colors.amberSoft,
                                                contentColor = colors.amber
                                            )
                                        }
                                        ZmailPillBadge(
                                            text = if (selectedAccount.protocol == "OUTLOOK_GRAPH" && selectedAccount.preferredChannel != "IMAP") "Graph" else "SMTP",
                                            containerColor = colors.primarySoft,
                                            contentColor = colors.primary
                                        )
                                    }
                                }
                            }
                        }

                        HorizontalDivider(color = colors.cardBorder, thickness = 0.8.dp, modifier = Modifier.padding(horizontal = 16.dp))

                        EnvelopeFieldRow(
                            label = "收件",
                            value = toInput,
                            onValueChange = viewModel::updateTo,
                            placeholder = "多个邮箱用逗号分隔",
                            enabled = !isLockedForUndo,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Email,
                                imeAction = ImeAction.Next
                            ),
                            keyboardActions = KeyboardActions(
                                onNext = {
                                    if (showCc || ccInput.isNotBlank()) ccFocus.requestFocus()
                                    else subjectFocus.requestFocus()
                                }
                            ),
                            onFocusChanged = { toFocused = it },
                            trailing = if (!showCc && ccInput.isBlank()) {
                                {
                                    TextButton(onClick = { showCc = true }) {
                                        Text("抄送", color = colors.primary, style = MaterialTheme.typography.labelMedium)
                                    }
                                }
                            } else null
                        )

                        if (toFocused && recipientSuggestions.isNotEmpty()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState())
                                    .padding(start = 64.dp, end = 12.dp, bottom = 10.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                recipientSuggestions.forEach { email ->
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = colors.primarySoft,
                                        onClick = {
                                            viewModel.updateTo(RecipientSuggestionHelper.applySuggestion(toInput, email))
                                        }
                                    ) {
                                        Text(
                                            text = email,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.primary,
                                            maxLines = 1,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                        )
                                    }
                                }
                            }
                        }

                        if (showCc || ccInput.isNotBlank()) {
                            HorizontalDivider(color = colors.cardBorder, thickness = 0.8.dp, modifier = Modifier.padding(horizontal = 16.dp))
                            EnvelopeFieldRow(
                            label = "抄送",
                            value = ccInput,
                            onValueChange = viewModel::updateCc,
                            placeholder = "抄送邮箱地址",
                            enabled = !isLockedForUndo,
                            modifier = Modifier.focusRequester(ccFocus),
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Email,
                                imeAction = ImeAction.Next
                            ),
                            keyboardActions = KeyboardActions(
                                onNext = { subjectFocus.requestFocus() }
                            )
                        )
                        }

                        HorizontalDivider(color = colors.cardBorder, thickness = 0.8.dp, modifier = Modifier.padding(horizontal = 16.dp))

                        EnvelopeFieldRow(
                            label = "主题",
                            value = subject,
                            onValueChange = viewModel::updateSubject,
                            placeholder = "填写邮件主题",
                            enabled = !isLockedForUndo,
                            modifier = Modifier.focusRequester(subjectFocus),
                            boldValue = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                            keyboardActions = KeyboardActions(
                                onNext = { bodyFocus.requestFocus() }
                            )
                        )
                    }
                }

                // Attachments quota + pill strip
                if (attachments.isNotEmpty()) {
                    val policy = selectedAccount?.let { AttachmentPolicy.forAccount(it) } ?: AttachmentPolicy.SMTP
                    val totalBytes = attachments.sumOf { it.bytes.size.toLong() }
                    val ratio = totalBytes.toFloat() / policy.maxBytes.toFloat().coerceAtLeast(1f)
                    val channelLabel = if (policy == AttachmentPolicy.GRAPH) "Graph" else "SMTP"
                    Text(
                        text = "附件 ${attachments.size} 个 · 已用 ${formatBytes(totalBytes)} / ${policy.maxBytes / (1024 * 1024)} MB ($channelLabel)",
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = if (ratio > 0.8f) colors.amber else colors.inkSecondary,
                        modifier = Modifier.padding(horizontal = 6.dp)
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        attachments.forEachIndexed { idx, att ->
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = colors.card
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(Icons.Default.AttachFile, contentDescription = null, modifier = Modifier.size(14.dp), tint = colors.primary)
                                    Text("${att.filename} · ${formatBytes(att.bytes.size.toLong())}", style = MaterialTheme.typography.labelSmall, color = colors.inkPrimary)
                                    Icon(
                                        Icons.Default.Close,
                                        contentDescription = "移除",
                                        tint = colors.inkMuted,
                                        modifier = Modifier.size(15.dp).clickable(enabled = !isLockedForUndo) { viewModel.removeAttachment(idx) }
                                    )
                                }
                            }
                        }
                    }
                }

            }
            val editor: @Composable ColumnScope.() -> Unit = {
                if (!wideEditor || !typing) Row(verticalAlignment = Alignment.CenterVertically) {
                    ZmailGroupTitle("正文")
                    Spacer(Modifier.weight(1f))
                    if (wideEditor) Text("${body.length} 字符", style = MaterialTheme.typography.labelSmall, color = colors.inkSecondary)
                }
                Surface(
                    modifier = if (wideEditor) Modifier.fillMaxWidth().weight(1f) else Modifier.fillMaxWidth(),
                    shape = ZmailCardShape,
                    color = colors.card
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
                            enabled = !isLockedForUndo,
                            textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.inkPrimary),
                            cursorBrush = SolidColor(colors.primary),
                            minLines = when {
                                wideEditor -> 1
                                tallEditor -> ((layout.height - 530) / 22).coerceIn(14, 50)
                                else -> 12
                            },
                            modifier = (if (wideEditor) Modifier.fillMaxSize() else Modifier.fillMaxWidth())
                                .focusRequester(bodyFocus)
                        )
                    }
                }

                if (!wideEditor || !typing) Text(
                    "若投递结果未知，请先检查已发送邮件，再决定是否重发。",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.inkMuted,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)
                )
            }
            val spacing = Arrangement.spacedBy(10.dp)
            if (wideEditor) {
                Row(Modifier.weight(1f).fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 18.dp),
                    horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    Column(Modifier.weight(.39f).verticalScroll(rememberScrollState()),
                        verticalArrangement = spacing, content = envelope)
                    Column(Modifier.weight(.61f), verticalArrangement = spacing, content = editor)
                }
            } else {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 4.dp), verticalArrangement = spacing) {
                    envelope()
                    editor()
                }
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
                                if (acc.status == "ERROR") {
                                    ZmailPillBadge(
                                        text = "收信异常",
                                        containerColor = colors.amberSoft,
                                        contentColor = colors.amber
                                    )
                                    Spacer(Modifier.width(6.dp))
                                }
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

    if (warnings.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { warnings = emptyList() },
            containerColor = colors.card,
            title = { Text("发送前确认") },
            text = { Text(warnings.joinToString("\n\n")) },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    warnings = emptyList()
                    viewModel.send(onQueued = onClose)
                }) { Text("仍然发送") }
            },
            dismissButton = {
                TextButton(onClick = { warnings = emptyList() }) { Text("返回编辑") }
            }
        )
    }

    if (showDraftsSheet) {
        var query by remember { mutableStateOf("") }
        val matches = remember(drafts, query) { drafts.matchingDrafts(query) }
        val resultsState = androidx.compose.foundation.lazy.rememberLazyListState()
        LaunchedEffect(query) { resultsState.scrollToItem(0) }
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
                val count = if (query.isBlank()) "${drafts.size}" else "${matches.size} / ${drafts.size}"
                Text("本地草稿箱 ($count)", style = MaterialTheme.typography.titleMedium, color = colors.inkPrimary)
                if (drafts.isNotEmpty()) {
                    ZmailSearchPill(query, { query = it }, "搜索主题、收件人、抄送或正文")
                }
                if (drafts.isEmpty()) {
                    Box(modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp), contentAlignment = Alignment.Center) {
                        Text("暂无草稿", style = MaterialTheme.typography.bodyMedium, color = colors.inkMuted)
                    }
                } else {
                    LazyColumn(
                        state = resultsState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(300.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (matches.isEmpty()) item {
                            Box(Modifier.fillMaxWidth().padding(vertical = 24.dp), contentAlignment = Alignment.Center) {
                                Text("没有匹配的草稿", style = MaterialTheme.typography.bodyMedium, color = colors.inkMuted)
                            }
                        }
                        items(matches, key = { it.id }) { draft ->
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = colors.surfaceSoft,
                                onClick = {
                                    if (!busy) {
                                        if (hasUnsavedChanges) draftAction = DraftAction(draft, delete = false)
                                        else {
                                            showDraftsSheet = false
                                            viewModel.loadDraft(draft)
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = draft.previewTitle(),
                                            style = MaterialTheme.typography.titleSmall,
                                            color = colors.inkPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = draft.toJson.ifBlank { draft.ccJson.ifBlank { "未填写收件人" } },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.inkSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = java.time.Instant.ofEpochMilli(draft.updatedAt)
                                                .atZone(java.time.ZoneId.systemDefault()).format(draftTime) +
                                                if (draft.attachmentsJson != "[]") " · 含附件" else "",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.inkMuted
                                        )
                                    }
                                    IconButton(enabled = !busy, onClick = { draftAction = DraftAction(draft, delete = true) }) {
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

    draftAction?.let { action ->
        val name = action.draft.previewTitle().take(48)
        AlertDialog(
            onDismissRequest = { draftAction = null },
            containerColor = colors.card,
            title = { Text(if (action.delete) "删除这封草稿？" else "切换草稿？") },
            text = {
                Text(if (action.delete) "「$name」及其本地附件将被删除，无法撤销。"
                    else "打开「$name」会丢弃当前未保存的修改。需要保留时，请先返回编辑页保存。")
            },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    draftAction = null
                    if (action.delete) viewModel.deleteDraft(action.draft.id)
                    else {
                        showDraftsSheet = false
                        viewModel.loadDraft(action.draft)
                    }
                }) { Text(if (action.delete) "删除草稿" else "丢弃修改并打开", color = colors.rose) }
            },
            dismissButton = {
                TextButton(onClick = {
                    draftAction = null
                    if (!action.delete) showDraftsSheet = false
                }) { Text(if (action.delete) "取消" else "返回编辑") }
            }
        )
    }

    if (showDiscardDialog) {
        AlertDialog(
            onDismissRequest = { showDiscardDialog = false },
            containerColor = colors.card,
            title = { Text("保留未发送的内容？", color = colors.inkPrimary) },
            text = {
                Text(
                    "你可以将当前内容存入本地草稿箱，或直接放弃退出。",
                    color = colors.inkSecondary
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDiscardDialog = false
                        viewModel.saveDraft(onSaved = onClose)
                    }
                ) {
                    Text("保存草稿", color = colors.primary, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        onClick = {
                            showDiscardDialog = false
                            viewModel.cancelAutoSave()
                            onClose()
                        }
                    ) {
                        Text("放弃", color = colors.rose)
                    }
                    TextButton(onClick = { showDiscardDialog = false }) {
                        Text("继续编辑", color = colors.inkSecondary)
                    }
                }
            }
        )
    }
}

@Composable
private fun EnvelopeFieldRow(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    boldValue: Boolean = false,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    onFocusChanged: ((Boolean) -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null
) {
    val colors = ZmailTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = if (trailing != null) 4.dp else 16.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = colors.inkSecondary, maxLines = 1, modifier = Modifier.widthIn(min = 48.dp).padding(end = 8.dp))
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) {
                Text(placeholder, style = MaterialTheme.typography.bodyMedium, color = colors.inkMuted)
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                enabled = enabled,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(
                    color = colors.inkPrimary,
                    fontWeight = if (boldValue) FontWeight.SemiBold else FontWeight.Normal
                ),
                cursorBrush = SolidColor(colors.primary),
                keyboardOptions = keyboardOptions,
                keyboardActions = keyboardActions,
                modifier = modifier
                    .fillMaxWidth()
                    .then(
                        if (onFocusChanged != null) {
                            Modifier.onFocusChanged { onFocusChanged(it.isFocused) }
                        } else Modifier
                    )
            )
        }
        trailing?.invoke()
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024 -> String.format(Locale.ROOT, "%.0f KB", bytes / 1024.0)
    else -> "$bytes B"
}

private data class DraftAction(val draft: com.zmail.core.storage.DraftEntity, val delete: Boolean)

private val draftTime = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

internal fun com.zmail.core.storage.DraftEntity.previewTitle(): String =
    subject.ifBlank {
        bodyText.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.take(60)
            ?: if (attachmentsJson != "[]") "附件草稿" else "无主题草稿"
    }

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
