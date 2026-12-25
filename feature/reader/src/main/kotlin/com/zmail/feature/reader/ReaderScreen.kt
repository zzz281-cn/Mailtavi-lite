package com.zmail.feature.reader

import android.annotation.SuppressLint
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.IconButton
import androidx.compose.foundation.layout.widthIn
import kotlinx.coroutines.CancellationException
import android.content.ClipboardManager
import android.content.ClipData
import android.content.Intent
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.automirrored.filled.Forward
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.automirrored.filled.ReplyAll
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MarkEmailUnread
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import com.zmail.core.designsystem.LocalMailLayout
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zmail.core.designsystem.SenderAvatar
import com.zmail.core.designsystem.ZmailCardShape
import com.zmail.core.designsystem.ZmailCircleIconButton
import com.zmail.core.designsystem.ZmailOtpCapsule
import com.zmail.core.designsystem.ZmailPillBadge
import com.zmail.core.designsystem.ZmailSnackbarHost
import com.zmail.core.designsystem.ZmailTheme
import com.zmail.core.designsystem.ZmailTopBar
import com.zmail.core.model.ComposeMode
import com.zmail.core.security.BodyTokenStore
import com.zmail.core.security.HtmlSanitizer
import java.io.ByteArrayInputStream
import java.time.format.DateTimeFormatter
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.launch
import org.json.JSONArray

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
    val threadMessages by viewModel.threadMessages.collectAsStateWithLifecycle()
    val textZoom by viewModel.readerTextZoom.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()
    val context = LocalContext.current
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
        snackbarHost = { ZmailSnackbarHost(snackbarHostState) }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = padding.calculateBottomPadding())
        ) {
            val readerLayout = LocalMailLayout.current
            val wrapReaderActions = readerLayout.fontScale >= 1.5f
            val loadedTopMsg = (uiState as? ReaderUiState.Loaded)?.payload?.message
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
            ZmailTopBar("邮件详情", Modifier.statusBarsPadding(), onBack = onBack, compact = true) {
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
                    val senderLabel = msg.fromName.ifBlank { msg.fromAddr.ifBlank { "未知发件人" } }
                    var recipientsExpanded by remember(msg.id) { mutableStateOf(false) }

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        // Thread switcher strip when multiple messages share the conversation
                        if (threadMessages.size > 1) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                ZmailPillBadge(
                                    text = "同会话 ${threadMessages.size} 封",
                                    containerColor = colors.primarySoft,
                                    contentColor = colors.primary
                                )
                                threadMessages.forEachIndexed { idx, tMsg ->
                                    val selected = tMsg.id == msg.id
                                    val shortFrom = tMsg.fromName.ifBlank { tMsg.fromAddr.substringBefore('@') }.ifBlank { "邮件" }
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = if (selected) colors.primary else colors.card,
                                        border = if (selected) null else BorderStroke(1.dp, colors.cardBorder),
                                        onClick = { onOpenThreadMessage(tMsg.id) }
                                    ) {
                                        Text(
                                            text = "#${idx + 1} · $shortFrom",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                            color = if (selected) colors.onPrimary else colors.inkSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                        )
                                    }
                                }
                            }
                        }

                        // Header Card
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = ZmailCardShape,
                            color = colors.card
                        ) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Text(
                                    text = msg.subject.ifBlank { "(无主题)" },
                                    style = MaterialTheme.typography.titleLarge,
                                    color = colors.inkPrimary
                                )
                                Spacer(Modifier.height(12.dp))
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable(enabled = msg.fromAddr.isNotBlank()) {
                                            val cm = context.getSystemService(ClipboardManager::class.java)
                                            cm?.setPrimaryClip(ClipData.newPlainText("发件人邮箱", msg.fromAddr))
                                            coroutineScope.launch {
                                                snackbarHostState.currentSnackbarData?.dismiss()
                                                snackbarHostState.showSnackbar("已复制发件人：${msg.fromAddr}")
                                            }
                                        }
                                        .padding(vertical = 2.dp)
                                ) {
                                    SenderAvatar(
                                        label = senderLabel,
                                        seed = msg.fromAddr.ifBlank { senderLabel },
                                        size = 40.dp
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        if (senderLabel != msg.fromAddr) {
                                            Text(
                                                text = senderLabel,
                                                style = MaterialTheme.typography.titleSmall,
                                                color = colors.inkPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        if (msg.fromAddr.isNotBlank()) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                val addressOnly = senderLabel == msg.fromAddr
                                                Text(
                                                    text = msg.fromAddr,
                                                    style = if (addressOnly) MaterialTheme.typography.titleSmall else MaterialTheme.typography.labelSmall,
                                                    color = if (addressOnly) colors.inkPrimary else colors.inkSecondary,
                                                    maxLines = if (addressOnly) 2 else 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f, fill = false)
                                                )
                                                Icon(Icons.Default.ContentCopy, "复制发件人邮箱",
                                                    tint = colors.inkMuted, modifier = Modifier.size(14.dp))
                                            }
                                        }
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = READER_DATE_FMT.format(Instant.ofEpochMilli(msg.dateUtc).atZone(ZoneId.systemDefault())),
                                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                        color = colors.inkMuted
                                    )
                                }
                                val toSummary = remember(msg.id, msg.toJson) { formatRecipientSummary(msg.toJson) }
                                val ccSummary = remember(msg.id, msg.ccJson) { formatRecipientSummary(msg.ccJson) }
                                val hasDetails = toSummary.isNotEmpty() || ccSummary.isNotEmpty()
                                Spacer(Modifier.height(10.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    ZmailPillBadge(
                                        text = "收件：${payload.accountEmail}",
                                        containerColor = colors.surfaceSoft,
                                        contentColor = colors.inkSecondary,
                                        modifier = Modifier.weight(1f, fill = false),
                                        maxLines = 2
                                    )
                                    if (hasDetails) {
                                        Row(
                                            modifier = Modifier
                                                .padding(start = 8.dp)
                                                .clip(RoundedCornerShape(999.dp))
                                                .clickable { recipientsExpanded = !recipientsExpanded }
                                                .padding(horizontal = 8.dp, vertical = 3.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                                        ) {
                                            Text(
                                                text = if (recipientsExpanded) "收起" else "详情",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = colors.primary
                                            )
                                            Icon(
                                                imageVector = if (recipientsExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                                                contentDescription = null,
                                                tint = colors.primary,
                                                modifier = Modifier.size(15.dp)
                                            )
                                        }
                                    }
                                }
                                AnimatedVisibility(visible = recipientsExpanded && hasDetails) {
                                    Column(modifier = Modifier.padding(top = 6.dp)) {
                                        if (toSummary.isNotEmpty()) {
                                            Text(
                                                text = "发给：$toSummary",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = colors.inkSecondary
                                            )
                                        }
                                        if (ccSummary.isNotEmpty()) {
                                            Spacer(Modifier.height(2.dp))
                                            Text(
                                                text = "抄送：$ccSummary",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = colors.inkMuted
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // Prominent OTP Banner
                        if (!msg.extractedOtp.isNullOrBlank()) {
                            ZmailOtpCapsule(
                                code = msg.extractedOtp!!,
                                prominent = true,
                                onClick = {
                                    com.zmail.core.sync.SensitiveClipboard.copy(context, "验证码", msg.extractedOtp!!)
                                    coroutineScope.launch {
                                        snackbarHostState.showSnackbar("已复制验证码: ${msg.extractedOtp}")
                                    }
                                }
                            )
                        }

                        // Privacy Shield Bar
                        if (payload.hasBlockedRemoteImages) {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp),
                                color = colors.amberSoft,
                                border = BorderStroke(1.dp, colors.amber.copy(alpha = 0.25f))
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Icons.Default.Shield, contentDescription = null, tint = colors.amber, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            "已拦截外部追踪图片",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = colors.inkPrimary,
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Surface(
                                            shape = RoundedCornerShape(999.dp),
                                            color = colors.card,
                                            onClick = { viewModel.load(forceAllowRemoteImages = true) }
                                        ) {
                                            Text(
                                                "允许加载",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = colors.amber,
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                            )
                                        }
                                        if (msg.fromAddr.isNotBlank()) {
                                            Surface(
                                                shape = RoundedCornerShape(999.dp),
                                                color = colors.card,
                                                onClick = {
                                                    viewModel.trustSenderForImages(domainLevel = false) { tip ->
                                                        coroutineScope.launch { snackbarHostState.showSnackbar(tip) }
                                                    }
                                                }
                                            ) {
                                                Text(
                                                    "信任发件人",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = colors.primary,
                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                                )
                                            }
                                        }
                                        if (msg.fromAddr.contains('@')) {
                                            Surface(
                                                shape = RoundedCornerShape(999.dp),
                                                color = colors.card,
                                                onClick = {
                                                    viewModel.trustSenderForImages(domainLevel = true) { tip ->
                                                        coroutineScope.launch { snackbarHostState.showSnackbar(tip) }
                                                    }
                                                }
                                            ) {
                                                Text(
                                                    "信任域名",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = colors.emerald,
                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // Isolated Paper WebView Card
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            shape = ZmailCardShape,
                            color = colors.card
                        ) {
                            IsolatedMailWebView(
                                token = payload.bodyToken,
                                tokenStore = viewModel.bodyTokenStore,
                                isDark = colors.isDark,
                                textZoom = textZoom,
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

                        // Attachments strip
                        if (payload.attachments.isNotEmpty()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                payload.attachments.forEach { att ->
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = colors.card,
                                        onClick = {
                                            coroutineScope.launch {
                                                val file = try {
                                                    viewModel.exportAttachmentToCache(context.cacheDir, att)
                                                } catch (e: java.io.IOException) {
                                                    null
                                                }
                                                if (file != null) {
                                                    val uri = FileProvider.getUriForFile(
                                                        context,
                                                        "${context.packageName}.fileprovider",
                                                        file
                                                    )
                                                    val intent = Intent(Intent.ACTION_VIEW).apply {
                                                        setDataAndType(uri, att.mimeType.ifBlank { "*/*" })
                                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                                    }
                                                    runCatching { context.startActivity(intent) }
                                                        .onFailure {
                                                            snackbarHostState.showSnackbar("无法打开附件，可点下载图标另存")
                                                        }
                                                } else snackbarHostState.showSnackbar("附件不可用，请重新加载邮件")
                                            }
                                        }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(start = 12.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Icon(Icons.Default.AttachFile, contentDescription = null, modifier = Modifier.size(15.dp), tint = colors.primary)
                                            Text(
                                                "${att.filename} · ${formatSize(att.sizeBytes)}",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = colors.inkPrimary,
                                                modifier = Modifier.widthIn(max = 188.dp),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            IconButton(onClick = {
                                                val key = att.blobKey
                                                if (key == null) {
                                                    coroutineScope.launch { snackbarHostState.showSnackbar("请重新加载邮件后保存") }
                                                } else {
                                                    pendingBlob = key
                                                    try {
                                                        saveFile.launch(attachmentName(att.filename, att.id))
                                                    } catch (_: android.content.ActivityNotFoundException) {
                                                        pendingBlob = null
                                                        coroutineScope.launch { snackbarHostState.showSnackbar("未找到系统文件选择器") }
                                                    }
                                                }
                                            }) {
                                                Icon(Icons.Default.Download, "保存附件 ${att.filename}",
                                                    tint = colors.primary, modifier = Modifier.size(20.dp))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Reply / Forward bottom bar
                    Spacer(Modifier.height(10.dp))
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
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
                                onClick = { onReply(msg.id, ComposeMode.REPLY) }
                            )
                            ReaderActionPill(
                                icon = Icons.AutoMirrored.Filled.ReplyAll,
                                label = "全部回复",
                                modifier = Modifier.weight(1.35f),
                                onClick = { onReply(msg.id, ComposeMode.REPLY_ALL) }
                            )
                            ReaderActionPill(
                                icon = Icons.AutoMirrored.Filled.Forward,
                                label = "转发",
                                modifier = Modifier.weight(1f),
                                onClick = { onReply(msg.id, ComposeMode.FORWARD) }
                            )
                        }
                    }
                }
            }
        }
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
            Icon(
                icon,
                contentDescription = null,
                tint = if (primary) colors.onPrimary else colors.inkPrimary,
                modifier = Modifier.size(17.dp)
            )
            Spacer(Modifier.width(4.dp))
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

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun IsolatedMailWebView(
    token: String,
    tokenStore: BodyTokenStore,
    isDark: Boolean,
    textZoom: Int,
    onFetchRemoteImage: (String) -> Pair<String, ByteArray>?,
    modifier: Modifier = Modifier,
    onOpenExternalLink: (String) -> Unit
) {
    val currentIsDark by rememberUpdatedState(isDark)
    val currentFetchRemote by rememberUpdatedState(onFetchRemoteImage)
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var lastLoadedUrl by remember { mutableStateOf<String?>(null) }
    val targetUrl = "${HtmlSanitizer.BODY_ORIGIN}/doc/$token?theme=${if (isDark) "dark" else "light"}"

    DisposableEffect(Unit) {
        onDispose {
            webViewRef?.let { wv ->
                wv.stopLoading()
                wv.destroy()
            }
            webViewRef = null
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            WebView(ctx).apply {
                webViewRef = this
                setBackgroundColor(android.graphics.Color.TRANSPARENT)
                CookieManager.getInstance().setAcceptCookie(false)
                CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
                settings.apply {
                    javaScriptEnabled = false
                    domStorageEnabled = false
                    allowFileAccess = false
                    allowContentAccess = false
                    javaScriptCanOpenWindowsAutomatically = false
                    cacheMode = WebSettings.LOAD_NO_CACHE
                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    setSupportZoom(true)
                    builtInZoomControls = true
                    displayZoomControls = false
                    useWideViewPort = true
                    loadWithOverviewMode = true
                    this.textZoom = textZoom
                }
                webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(
                        view: WebView,
                        request: WebResourceRequest
                    ): WebResourceResponse? {
                        val reqUri = request.url
                        if (reqUri.scheme != "https" || reqUri.host != "zmail-body.internal") {
                            return WebResourceResponse("text/plain", "UTF-8", 403, "Forbidden", emptyMap(), ByteArrayInputStream(ByteArray(0)))
                        }
                        val path = reqUri.path.orEmpty()
                        val parts = path.split('/').filter { it.isNotEmpty() }
                        return when {
                            parts.size == 2 && parts[0] == "doc" -> {
                                val binding = tokenStore.get(parts[1]) ?: return notFoundResponse()
                                val bytes = if (currentIsDark) {
                                    val html = String(binding.htmlBytes, Charsets.UTF_8)
                                    val darkCss = """
                                        <style>
                                          html, body { color: #E2E8F0 !important; background: transparent !important; }
                                          a { color: #60A5FA !important; }
                                          img[data-zmail-remote-src] { border-color: #334155 !important; background: #1E293B !important; color: #94A3B8 !important; }
                                          blockquote { border-left-color: #334155 !important; color: #94A3B8 !important; }
                                          details.zmail-quote { border-top-color: #1F2937 !important; }
                                          details.zmail-quote summary { color: #94A3B8 !important; background: #1B2433 !important; }
                                        </style>
                                    """.trimIndent()
                                    val patched = if (html.contains("</head>", ignoreCase = true)) {
                                        html.replaceFirst(Regex("</head>", RegexOption.IGNORE_CASE), Regex.escapeReplacement("$darkCss</head>"))
                                    } else {
                                        darkCss + html
                                    }
                                    patched.toByteArray(Charsets.UTF_8)
                                } else {
                                    binding.htmlBytes
                                }
                                WebResourceResponse(
                                    "text/html",
                                    "UTF-8",
                                    200,
                                    "OK",
                                    SECURITY_HEADERS,
                                    ByteArrayInputStream(bytes)
                                )
                            }
                            parts.size >= 3 && parts[0] == "cid" -> {
                                val binding = tokenStore.get(parts[1]) ?: return notFoundResponse()
                                val cid = parts.drop(2).joinToString("/")
                                val res = binding.cidResources[cid.lowercase()] ?: binding.cidResources[cid] ?: return notFoundResponse()
                                WebResourceResponse(
                                    res.first,
                                    null,
                                    200,
                                    "OK",
                                    SECURITY_HEADERS,
                                    ByteArrayInputStream(res.second)
                                )
                            }
                            parts.size == 3 && parts[0] == "remote" -> {
                                val binding = tokenStore.get(parts[1]) ?: return notFoundResponse()
                                val idx = parts[2].toIntOrNull() ?: return notFoundResponse()
                                val remoteUrl = binding.remoteImageUrls.getOrNull(idx) ?: return notFoundResponse()
                                val fetched = currentFetchRemote(remoteUrl) ?: return notFoundResponse()
                                WebResourceResponse(
                                    fetched.first,
                                    null,
                                    200,
                                    "OK",
                                    SECURITY_HEADERS,
                                    ByteArrayInputStream(fetched.second)
                                )
                            }
                            else -> notFoundResponse()
                        }
                    }

                    override fun shouldOverrideUrlLoading(
                        view: WebView,
                        request: WebResourceRequest
                    ): Boolean {
                        val uri = request.url
                        val url = uri.toString()
                        if (url.startsWith("${HtmlSanitizer.BODY_ORIGIN}/link/")) {
                            val parts = uri.path.orEmpty().split('/').filter { it.isNotEmpty() }
                            if (parts.size == 3) {
                                val reqToken = parts[1]
                                val idx = parts[2].toIntOrNull()
                                val resolved = idx?.let { tokenStore.resolveLink(reqToken, it) }
                                if (resolved != null && (resolved.startsWith("http://") || resolved.startsWith("https://") || resolved.startsWith("mailto:"))) {
                                    onOpenExternalLink(resolved)
                                }
                            }
                        }
                        return true
                    }
                }
                lastLoadedUrl = targetUrl
                loadUrl(targetUrl)
            }
        },
        update = { webView ->
            if (webView.settings.textZoom != textZoom) {
                webView.settings.textZoom = textZoom
            }
            if (lastLoadedUrl != targetUrl) {
                lastLoadedUrl = targetUrl
                webView.loadUrl(targetUrl)
            }
        }
    )
}

private val SECURITY_HEADERS = mapOf(
    "Content-Security-Policy" to "default-src 'none'; script-src 'none'; style-src 'unsafe-inline'; img-src data: ${HtmlSanitizer.BODY_ORIGIN}; font-src data:; form-action 'none'; base-uri 'none'",
    "X-Content-Type-Options" to "nosniff",
    "Referrer-Policy" to "no-referrer",
    "Cache-Control" to "no-store"
)

private fun notFoundResponse(): WebResourceResponse =
    WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", SECURITY_HEADERS, ByteArrayInputStream(ByteArray(0)))

private val READER_DATE_FMT = DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.ROOT)

private fun formatRecipientSummary(rawJson: String): String {
    if (rawJson.isBlank() || rawJson == "[]") return ""
    return runCatching {
        val arr = JSONArray(rawJson)
        buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i)
                val label = if (obj != null) {
                    obj.optString("name").ifBlank { obj.optString("address") }
                } else {
                    arr.optString(i)
                }
                if (label.isNotBlank()) add(label)
            }
        }.joinToString(", ")
    }.getOrDefault("")
}

private fun formatSize(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024 -> String.format(Locale.ROOT, "%.0f KB", bytes / 1024.0)
    else -> "$bytes B"
}
