package com.zmail.feature.reader

import android.content.Intent
import android.webkit.WebView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Forward
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.automirrored.filled.ReplyAll
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.MarkEmailUnread
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zmail.core.designsystem.LocalMailLayout
import com.zmail.core.designsystem.mailBodyWebZoom
import com.zmail.core.designsystem.ZmailCardShape
import com.zmail.core.designsystem.ZmailCircleIconButton
import com.zmail.core.designsystem.ZmailMessageEffect
import com.zmail.core.designsystem.ZmailSnackbarHost
import com.zmail.core.designsystem.ZmailTheme
import com.zmail.core.designsystem.ZmailTopBar
import com.zmail.core.model.BodyState
import com.zmail.core.model.ComposeMode
import com.zmail.core.storage.MailAttachmentProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderScreen(
    onBack: () -> Unit,
    onOpenThreadMessage: (Long) -> Unit,
    onDelete: (Long, Long) -> Unit,
    focusReading: Boolean,
    onToggleFocus: () -> Unit,
    onReply: (Long, ComposeMode) -> Unit = { _, _ -> },
    viewModel: ReaderViewModel = hiltViewModel()
) {
    val colors = ZmailTheme.colors
    val uiState by viewModel.state.collectAsStateWithLifecycle()
    val translationState by viewModel.translationState.collectAsStateWithLifecycle()
    val threadMessages by viewModel.threadMessages.collectAsStateWithLifecycle()
    val textZoom by viewModel.readerTextZoom.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val notice by viewModel.notice.collectAsStateWithLifecycle()
    ZmailMessageEffect(notice, snackbarHostState, viewModel::consumeNotice)
    val coroutineScope = rememberCoroutineScope()
    val context = LocalContext.current
    val view = LocalView.current
    val haptics = LocalHapticFeedback.current
    var otpCopyJob by remember { mutableStateOf<Job?>(null) }
    var otpCopiedKey by remember { mutableStateOf<Pair<Long, String>?>(null) }
    var otpFailedKey by remember { mutableStateOf<Pair<Long, String>?>(null) }
    val activeLoadedId = (uiState as? ReaderUiState.Loaded)?.payload?.message?.id
    LaunchedEffect(activeLoadedId) {
        otpCopyJob?.cancel()
        otpCopiedKey = null
        otpFailedKey = null
    }
    var pendingBlob by rememberSaveable { mutableStateOf<String?>(null) }
    val saveFile = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { destination ->
        val key = pendingBlob
        pendingBlob = null
        if (destination != null && key != null) coroutineScope.launch {
            val result = try {
                val saved = viewModel.saveAttachment(key) {
                    context.contentResolver.openOutputStream(destination, "wt")
                }
                if (saved) "附件已保存" else "附件不可用，请重新加载邮件"
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                "无法保存附件，请检查存储空间或更换位置"
            }
            snackbarHostState.showSnackbar(result)
        }
    }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    Scaffold(
        containerColor = colors.canvas,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { ZmailSnackbarHost(snackbarHostState) },
        bottomBar = {
            (uiState as? ReaderUiState.Loaded)?.let { loaded ->
                ReaderActionBar(loaded.payload.message.id, onReply)
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = padding.calculateBottomPadding())
        ) {
            val readerLayout = LocalMailLayout.current
            val readerWidth = if (readerLayout.split && !focusReading) {
                readerLayout.content - readerLayout.folders - readerLayout.list
            } else readerLayout.content
            val wrapReaderActions = readerLayout.fontScale >= 1.5f && readerWidth < 450 && readerLayout.height >= 540
            val title = readerTitle(readerWidth, readerLayout.fontScale, readerLayout.split, wrapReaderActions)
            val loaded = (uiState as? ReaderUiState.Loaded)?.payload
            val loadedTopMsg = loaded?.message
            val toolbarSummary = readerLayout.height < 500 && readerWidth >= 480
            var details by rememberSaveable(loadedTopMsg?.id) { mutableStateOf(false) }
            var translationSettingsExpanded by rememberSaveable(loadedTopMsg?.id) { mutableStateOf(false) }
            val readerActions: @Composable () -> Unit = {
                if (loadedTopMsg != null) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(if (wrapReaderActions) 8.dp else 5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            modifier = Modifier.heightIn(min = 36.dp),
                            shape = RoundedCornerShape(999.dp),
                            color = colors.card,
                            onClick = {
                                val next = viewModel.cycleTextZoom()
                                coroutineScope.launch {
                                    snackbarHostState.currentSnackbarData?.dismiss()
                                    snackbarHostState.showSnackbar("正文字号：${next}%")
                                }
                            }
                        ) {
                            Box(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "${textZoom}%",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (textZoom != 100) colors.primary else colors.inkPrimary
                                )
                            }
                        }
                        ZmailCircleIconButton(
                            icon = Icons.Default.MarkEmailUnread,
                            contentDescription = "标为未读",
                            onClick = { viewModel.markUnread(onBack) },
                            containerColor = colors.card
                        )
                        ZmailCircleIconButton(
                            icon = Icons.Default.DeleteOutline,
                            contentDescription = "删除邮件",
                            onClick = { showDeleteConfirm = true },
                            containerColor = colors.card,
                            tint = colors.rose
                        )
                        ZmailCircleIconButton(
                            icon = if (loadedTopMsg.isStarred) Icons.Default.Star else Icons.Default.StarBorder,
                            contentDescription = "星标",
                            onClick = { viewModel.toggleStar() },
                            containerColor = if (loadedTopMsg.isStarred) colors.amberSoft else colors.card,
                            tint = if (loadedTopMsg.isStarred) colors.amber else colors.inkPrimary
                        )
                    }
                }
            }
            ZmailTopBar(
                title, Modifier.statusBarsPadding(), onBack = onBack, compact = true,
                titleContent = if (toolbarSummary && loaded != null) {
                    { ReaderSubject(loaded, compact = true, showClip = true, modifier = Modifier.weight(1f)) { details = true } }
                } else null
            ) {
                if (readerLayout.split) {
                    ZmailCircleIconButton(
                        if (focusReading) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen,
                        if (focusReading) "恢复分栏" else "专注阅读",
                        onToggleFocus, containerColor = colors.card
                    )
                }
                if (!wrapReaderActions) {
                    readerActions()
                }
            }
            if (wrapReaderActions && loadedTopMsg != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    readerActions()
                }
                Spacer(Modifier.height(4.dp))
            }

            when (val s = uiState) {
                ReaderUiState.Loading -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(color = colors.primary, strokeWidth = 3.dp)
                            Spacer(Modifier.height(14.dp))
                            Text("正在加载正文…", style = MaterialTheme.typography.bodySmall, color = colors.inkSecondary)
                        }
                    }
                }

                is ReaderUiState.Error -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Surface(
                            modifier = Modifier.padding(24.dp),
                            shape = ZmailCardShape,
                            color = colors.card
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.padding(24.dp)
                            ) {
                                Text("加载失败", style = MaterialTheme.typography.titleMedium, color = colors.rose)
                                Spacer(Modifier.height(8.dp))
                                Text(s.message, style = MaterialTheme.typography.bodySmall, color = colors.inkSecondary)
                                Spacer(Modifier.height(16.dp))
                                Button(
                                    onClick = { viewModel.load(forceAllowRemoteImages = false) },
                                    shape = RoundedCornerShape(999.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = colors.primary)
                                ) { Text("重试") }
                            }
                        }
                    }
                }

                is ReaderUiState.Loaded -> {
                    val payload = s.payload
                    val msg = payload.message
                    val partial = msg.bodyState == BodyState.PARTIAL.name
                    fun notifyReader(text: String) {
                        details = false
                        coroutineScope.launch {
                            snackbarHostState.currentSnackbarData?.dismiss()
                            snackbarHostState.showSnackbar(text)
                        }
                    }
                    val showTranslation = translationState.showBar && translationState.messageId == msg.id
                    val tools: (@Composable () -> Unit)? = if (msg.extractedOtp.isNullOrBlank() && !payload.hasBlockedRemoteImages && !showTranslation) null else {
                        {
                            val otpKey = msg.extractedOtp?.let { msg.id to it }
                            ReaderTools(
                                code = msg.extractedOtp,
                                blockedImages = payload.hasBlockedRemoteImages,
                                sender = msg.fromAddr,
                                otpCopied = otpKey != null && otpCopiedKey == otpKey,
                                otpCopyFailed = otpKey != null && otpFailedKey == otpKey,
                                copyCode = { code ->
                                    val copied = com.zmail.core.sync.SensitiveClipboard.copy(context, "验证码", code)
                                    val key = msg.id to code
                                    otpCopyJob?.cancel()
                                    if (copied) {
                                        otpFailedKey = null
                                        otpCopiedKey = key
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    } else {
                                        otpCopiedKey = null
                                        otpFailedKey = key
                                    }
                                    @Suppress("DEPRECATION")
                                    view.announceForAccessibility(if (copied) "已复制验证码" else "复制失败，请重试")
                                    otpCopyJob = coroutineScope.launch {
                                        delay(if (copied) 2200L else 2400L)
                                        if (otpCopiedKey == key) otpCopiedKey = null
                                        if (otpFailedKey == key) otpFailedKey = null
                                    }
                                },
                                allowOnce = { viewModel.load(forceAllowRemoteImages = true) },
                                trustSender = { domain -> viewModel.trustSenderForImages(domain, ::notifyReader) },
                                translationState = translationState.takeIf { showTranslation },
                                translationExpanded = translationSettingsExpanded,
                                onToggleTranslationExpanded = { translationSettingsExpanded = !translationSettingsExpanded },
                                onQuickTranslate = { viewModel.startTranslation(autoTriggered = false) },
                                onCancelTranslation = viewModel::cancelTranslation,
                                onSelectDisplayMode = viewModel::selectTranslationDisplayMode
                            )
                        }
                    }
                    val attachments: (@Composable () -> Unit)? = if (payload.attachments.isEmpty() && !partial) null else {
                        {
                            AttachmentStrip(
                                attachments = payload.attachments,
                                partial = partial,
                                retrying = s.retryingAttachments,
                                onRetry = {
                                    details = false
                                    viewModel.load(forceAllowRemoteImages = false, retryAttachments = true)
                                },
                                onOpen = { att ->
                                    coroutineScope.launch {
                                        val intent = withContext(Dispatchers.IO) {
                                            MailAttachmentProvider.viewIntent(
                                                context, att.blobKey, attachmentName(att.filename, att.id), att.mimeType
                                            )
                                        }
                                        if (intent == null) {
                                            notifyReader("附件不可用，请重新加载邮件")
                                        } else {
                                            runCatching { context.startActivity(intent) }
                                                .onFailure { notifyReader("无法打开附件，可点下载图标另存") }
                                        }
                                    }
                                },
                                onSave = { att ->
                                    if (att.blobKey == null) {
                                        notifyReader("请重新加载邮件后保存")
                                    } else {
                                        pendingBlob = att.blobKey
                                        try {
                                            saveFile.launch(attachmentName(att.filename, att.id))
                                        } catch (_: android.content.ActivityNotFoundException) {
                                            pendingBlob = null
                                            notifyReader("未找到系统文件选择器")
                                        }
                                    }
                                }
                            )
                        }
                    }
                    val translationStatus: (@Composable () -> Unit)? =
                        if (showTranslation && translationState.needsStatusNotice()) {
                            {
                                TranslationStatusNotice(
                                    state = translationState,
                                    includeTranslatingProgress = false,
                                    onRetry = { viewModel.startTranslation(autoTriggered = false) },
                                    onDownloadPacks = viewModel::downloadMissingLanguagePacks,
                                    onRequestAiConsent = viewModel::requestAiConsentDialog
                                )
                            }
                        } else null
                    val needsTranslationPanel = readerTranslationPanelVisible(
                        showTranslation = showTranslation,
                        translationSettingsExpanded = translationSettingsExpanded
                    )
                    val translationBar: (@Composable () -> Unit)? = if (needsTranslationPanel) {
                        {
                            ReaderTranslationBar(
                                state = translationState,
                                onSelectSource = viewModel::selectTranslationSource,
                                onSelectTarget = viewModel::selectTranslationTarget,
                                onSelectEngine = viewModel::selectTranslationEngine,
                                onSelectDisplayMode = viewModel::selectTranslationDisplayMode,
                                onTranslate = { viewModel.startTranslation(autoTriggered = false) },
                                onCancel = viewModel::cancelTranslation,
                                onDownloadPacks = viewModel::downloadMissingLanguagePacks,
                                onRequestAiConsent = viewModel::requestAiConsentDialog,
                                showPrimaryAction = false,
                                showModeControls = false,
                                showStatusNotice = translationState.phase is ReaderTranslationPhase.Idle
                            )
                        }
                    } else null
                    val bodyTopOverlay = readerTranslatingOverlay(
                        showTranslation = showTranslation,
                        phase = translationState.phase
                    )
                    val readyTranslation = (translationState.phase as? ReaderTranslationPhase.Ready)
                        ?.result
                        ?.takeIf {
                            it.messageId == msg.id &&
                                it.contentHash == payload.translationSource.contentHash &&
                                translationState.displayMode != com.zmail.core.model.TranslationDisplayMode.ORIGINAL
                        }
                    ReaderContent(
                        payload = payload,
                        thread = threadMessages,
                        onOpenThread = onOpenThreadMessage,
                        onCopySender = {
                            val copied = com.zmail.core.sync.SensitiveClipboard.copy(context, "发件人邮箱", msg.fromAddr)
                            notifyReader(if (copied) "已复制发件人邮箱" else "无法访问剪贴板")
                        },
                        toolbarSummary = toolbarSummary,
                        details = details, setDetails = { details = it },
                        tools = tools, translationStatus = translationStatus,
                        translationBar = translationBar, attachments = attachments,
                        bodyTopOverlay = bodyTopOverlay, modifier = Modifier.weight(1f)
                    ) {
                        if (readyTranslation != null) {
                            TranslatedMailBody(
                                result = readyTranslation,
                                displayMode = translationState.displayMode,
                                textZoom = textZoom,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(ZmailCardShape)
                            )
                        } else {
                            IsolatedMailWebView(
                                token = payload.bodyToken,
                                tokenStore = viewModel.bodyTokenStore,
                                preview = msg.previewText,
                                onReload = { viewModel.load(forceAllowRemoteImages = false) },
                                isDark = colors.isDark,
                                textZoom = LocalDensity.current.mailBodyWebZoom(textZoom),
                                onFetchRemoteImage = { remoteUrl ->
                                    viewModel.fetchRemoteImageBlocking(msg.accountId, remoteUrl)
                                },
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(ZmailCardShape),
                                onOpenExternalLink = { url ->
                                    runCatching {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
                                    }.onFailure {
                                        coroutineScope.launch { snackbarHostState.showSnackbar("无法打开链接") }
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    translationState.pendingConsent?.let { consent ->
        AiTranslationConsentDialog(
            consent = consent,
            onConfirmOnce = { viewModel.confirmAiConsentAndTranslate(rememberForEndpoint = false) },
            onConfirmRemember = { viewModel.confirmAiConsentAndTranslate(rememberForEndpoint = true) },
            onDismiss = viewModel::dismissAiConsentDialog
        )
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            containerColor = colors.card,
            title = { Text("删除邮件", color = colors.inkPrimary) },
            text = { Text("确认将这封邮件移出收件箱？", color = colors.inkSecondary) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteConfirm = false
                        val message = (uiState as? ReaderUiState.Loaded)?.payload?.message
                        if (message != null) onDelete(message.accountId, message.id)
                    }
                ) {
                    Text("删除", color = colors.rose, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text("取消", color = colors.inkSecondary)
                }
            }
        )
    }
}

@Composable
private fun ReaderActionBar(messageId: Long, onReply: (Long, ComposeMode) -> Unit) {
    val colors = ZmailTheme.colors
    Surface(
        modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
        color = colors.card,
        border = BorderStroke(1.dp, colors.cardBorder)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ReaderActionPill(
                icon = Icons.AutoMirrored.Filled.Reply,
                label = "回复",
                primary = true,
                modifier = Modifier.weight(1f),
                onClick = { onReply(messageId, ComposeMode.REPLY) }
            )
            ReaderActionPill(
                icon = Icons.AutoMirrored.Filled.ReplyAll,
                label = "全部回复",
                modifier = Modifier.weight(1.35f),
                onClick = { onReply(messageId, ComposeMode.REPLY_ALL) }
            )
            ReaderActionPill(
                icon = Icons.AutoMirrored.Filled.Forward,
                label = "转发",
                modifier = Modifier.weight(1f),
                onClick = { onReply(messageId, ComposeMode.FORWARD) }
            )
        }
    }
}

@Composable
private fun ReaderActionPill(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false
) {
    val colors = ZmailTheme.colors
    Surface(
        modifier = modifier.heightIn(min = 42.dp),
        shape = RoundedCornerShape(999.dp),
        color = if (primary) colors.primary else colors.surfaceSoft,
        onClick = onClick
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            val layout = LocalMailLayout.current
            if (layout.content >= 235 * layout.fontScale) {
                Icon(
                    icon,
                    contentDescription = null,
                    tint = if (primary) colors.onPrimary else colors.inkPrimary,
                    modifier = Modifier.size(17.dp)
                )
                Spacer(Modifier.width(4.dp))
            }
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (primary) colors.onPrimary else colors.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/** Settings panel visibility is driven solely by explicit user expansion. */
internal fun readerTranslationPanelVisible(
    showTranslation: Boolean,
    translationSettingsExpanded: Boolean
): Boolean = showTranslation && translationSettingsExpanded

/** Captures the immutable Translating snapshot before returning the deferred Box overlay lambda. */
internal fun readerTranslatingOverlay(
    showTranslation: Boolean,
    phase: ReaderTranslationPhase
): (@Composable androidx.compose.foundation.layout.BoxScope.() -> Unit)? {
    if (!showTranslation) return null
    val snapshot = phase as? ReaderTranslationPhase.Translating ?: return null
    return {
        val barColor = ZmailTheme.colors.primary
        if (snapshot.totalUnits > 0) {
            LinearProgressIndicator(
                progress = { (snapshot.doneUnits.toFloat() / snapshot.totalUnits.toFloat()).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(2.dp).align(Alignment.TopCenter),
                color = barColor
            )
        } else {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().height(2.dp).align(Alignment.TopCenter),
                color = barColor
            )
        }
    }
}
