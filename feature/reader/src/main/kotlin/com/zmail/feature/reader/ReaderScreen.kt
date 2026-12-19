package com.zmail.feature.reader

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Forward
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.automirrored.filled.ReplyAll
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zmail.core.model.ComposeMode
import com.zmail.core.security.BodyTokenStore
import com.zmail.core.security.HtmlSanitizer
import kotlinx.coroutines.launch
import java.io.ByteArrayInputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderScreen(
    onBack: () -> Unit,
    onReply: (Long, ComposeMode) -> Unit = { _, _ -> },
    viewModel: ReaderViewModel = hiltViewModel()
) {
    val uiState by viewModel.state.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()
    val context = LocalContext.current

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("阅读邮件", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    val loaded = (uiState as? ReaderUiState.Loaded)?.payload?.message
                    if (loaded != null) {
                        IconButton(onClick = { viewModel.toggleStar() }) {
                            Icon(
                                imageVector = if (loaded.isStarred) Icons.Default.Star else Icons.Default.StarBorder,
                                contentDescription = "星标",
                                tint = if (loaded.isStarred) Color(0xFFF59E0B) else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        when (val s = uiState) {
            ReaderUiState.Loading -> {
                Box(modifier = Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator()
                        Spacer(Modifier.height(12.dp))
                        Text("正在安全加载邮件正文…", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }

            is ReaderUiState.Error -> {
                Box(modifier = Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
                        Text("加载失败", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.error)
                        Spacer(Modifier.height(8.dp))
                        Text(s.message, style = MaterialTheme.typography.bodyMedium)
                        Spacer(Modifier.height(16.dp))
                        Button(onClick = { viewModel.load(forceAllowRemoteImages = false) }) {
                            Text("重试")
                        }
                    }
                }
            }

            is ReaderUiState.Loaded -> {
                val payload = s.payload
                val msg = payload.message
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding)
                ) {
                    // Header Card
                    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                        Text(
                            text = msg.subject.ifBlank { "(无主题)" },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(6.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = msg.fromName.ifBlank { msg.fromAddr },
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(msg.dateUtc)),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            text = "收件账号：${payload.accountEmail}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    // Prominent OTP banner
                    if (!msg.extractedOtp.isNullOrBlank()) {
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp)
                                .clickable {
                                    val cm = context.getSystemService(ClipboardManager::class.java)
                                    cm?.setPrimaryClip(ClipData.newPlainText("验证码", msg.extractedOtp!!))
                                    coroutineScope.launch {
                                        snackbarHostState.showSnackbar("已复制验证码: ${msg.extractedOtp}")
                                    }
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "识别到验证码：${msg.extractedOtp}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.weight(1f)
                                )
                                Icon(
                                    Icons.Default.ContentCopy,
                                    contentDescription = "复制",
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text("复制", color = MaterialTheme.colorScheme.onPrimaryContainer)
                            }
                        }
                    }

                    if (payload.hasBlockedRemoteImages) {
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.Image, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    "已阻止外部追踪图片",
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(onClick = { viewModel.load(forceAllowRemoteImages = true) }) {
                                    Text("允许加载")
                                }
                            }
                        }
                    }

                    HorizontalDivider(modifier = Modifier.padding(top = 6.dp))

                    // Isolated sandboxed WebView
                    IsolatedMailWebView(
                        token = payload.bodyToken,
                        tokenStore = viewModel.bodyTokenStore,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        onOpenExternalLink = { url ->
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                            }.onFailure {
                                coroutineScope.launch { snackbarHostState.showSnackbar("无法打开链接") }
                            }
                        }
                    )

                    // Attachments strip
                    if (payload.attachments.isNotEmpty()) {
                        HorizontalDivider()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            payload.attachments.forEach { att ->
                                AssistChip(
                                    onClick = {
                                        coroutineScope.launch {
                                            val file = viewModel.exportAttachmentToCache(context.cacheDir, att)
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
                                                        snackbarHostState.showSnackbar("未找到可打开 ${att.filename} 的应用")
                                                    }
                                            }
                                        }
                                    },
                                    label = { Text("${att.filename} (${formatSize(att.sizeBytes)})", maxLines = 1) },
                                    leadingIcon = { Icon(Icons.Default.AttachFile, contentDescription = null, modifier = Modifier.size(16.dp)) }
                                )
                            }
                        }
                    }
                    // Reply / Forward action bar
                    HorizontalDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        TextButton(onClick = { onReply(msg.id, ComposeMode.REPLY) }) {
                            Icon(Icons.AutoMirrored.Filled.Reply, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("回复")
                        }
                        TextButton(onClick = { onReply(msg.id, ComposeMode.REPLY_ALL) }) {
                            Icon(Icons.AutoMirrored.Filled.ReplyAll, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("全部回复")
                        }
                        TextButton(onClick = { onReply(msg.id, ComposeMode.FORWARD) }) {
                            Icon(Icons.AutoMirrored.Filled.Forward, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("转发")
                        }
                    }
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun IsolatedMailWebView(
    token: String,
    tokenStore: BodyTokenStore,
    modifier: Modifier = Modifier,
    onOpenExternalLink: (String) -> Unit
) {
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            WebView(ctx).apply {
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
                }
                webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(
                        view: WebView,
                        request: WebResourceRequest
                    ): WebResourceResponse? {
                        val url = request.url.toString()
                        if (!url.startsWith(HtmlSanitizer.BODY_ORIGIN)) {
                            return WebResourceResponse("text/plain", "UTF-8", 403, "Forbidden", emptyMap(), ByteArrayInputStream(ByteArray(0)))
                        }
                        val path = request.url.path.orEmpty()
                        val parts = path.split('/').filter { it.isNotEmpty() }
                        return when {
                            parts.size == 2 && parts[0] == "doc" -> {
                                val binding = tokenStore.get(parts[1]) ?: return notFoundResponse()
                                WebResourceResponse(
                                    "text/html",
                                    "UTF-8",
                                    200,
                                    "OK",
                                    SECURITY_HEADERS,
                                    ByteArrayInputStream(binding.htmlBytes)
                                )
                            }
                            parts.size >= 3 && parts[0] == "cid" -> {
                                val binding = tokenStore.get(parts[1]) ?: return notFoundResponse()
                                val cid = parts.drop(2).joinToString("/")
                                val res = binding.cidResources[cid] ?: return notFoundResponse()
                                WebResourceResponse(
                                    res.first,
                                    null,
                                    200,
                                    "OK",
                                    SECURITY_HEADERS,
                                    ByteArrayInputStream(res.second)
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
                loadUrl("${HtmlSanitizer.BODY_ORIGIN}/doc/$token")
            }
        },
        update = { webView ->
            val targetUrl = "${HtmlSanitizer.BODY_ORIGIN}/doc/$token"
            if (webView.url != targetUrl) {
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

private fun formatSize(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
    bytes >= 1024 -> "%.0f KB".format(bytes / 1024.0)
    else -> "$bytes B"
}
