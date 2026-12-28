package com.zmail.feature.reader

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.zmail.core.designsystem.ZmailTheme
import com.zmail.core.security.BodyTokenStore
import com.zmail.core.security.HtmlSanitizer
import java.io.ByteArrayInputStream
import kotlinx.coroutines.delay

internal class BodyRenderState {
    enum class Phase { STARTING, LOADING, VISIBLE, FAILED }
    var phase by mutableStateOf(Phase.STARTING)
        private set

    fun showProgress() { if (phase == Phase.STARTING) phase = Phase.LOADING }
    fun visible() { if (phase != Phase.FAILED) phase = Phase.VISIBLE }
    fun fail() { phase = Phase.FAILED }
}

@Composable
internal fun IsolatedMailWebView(
    token: String,
    tokenStore: BodyTokenStore,
    preview: String,
    onReload: () -> Unit,
    isDark: Boolean,
    textZoom: Int,
    onFetchRemoteImage: (String) -> Pair<String, ByteArray>?,
    modifier: Modifier = Modifier,
    onOpenExternalLink: (String) -> Unit
) {
    val colors = ZmailTheme.colors
    val fetch by rememberUpdatedState(onFetchRemoteImage)
    val openLink by rememberUpdatedState(onOpenExternalLink)
    // A previous WebView can deliver a late callback. It owns only its own render state.
    key(token, isDark) {
        val state = remember { BodyRenderState() }
        LaunchedEffect(state.phase) {
            when (state.phase) {
                BodyRenderState.Phase.STARTING -> {
                    delay(160)
                    state.showProgress()
                }
                BodyRenderState.Phase.LOADING -> {
                    delay(20_000)
                    if (state.phase == BodyRenderState.Phase.LOADING) state.fail()
                }
                else -> Unit
            }
        }
        Box(modifier, contentAlignment = Alignment.Center) {
            if (state.phase == BodyRenderState.Phase.FAILED) {
                TextButton(onClick = onReload) { Text("正文未能显示，点此重新加载") }
            } else {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { context ->
                        createMailView(context, token, tokenStore, isDark, textZoom, state, { fetch(it) }, { openLink(it) })
                    },
                    update = { view -> if (view.settings.textZoom != textZoom) view.settings.textZoom = textZoom },
                    onRelease = { it.destroy() }
                )
                if (state.phase != BodyRenderState.Phase.VISIBLE) {
                    Column(
                        Modifier.fillMaxSize().background(colors.card).padding(horizontal = 22.dp, vertical = 18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (state.phase == BodyRenderState.Phase.LOADING) {
                            LinearProgressIndicator(Modifier.fillMaxWidth(), color = colors.primary)
                            Text("正在显示正文…", style = MaterialTheme.typography.labelMedium, color = colors.inkSecondary)
                        }
                        if (preview.isNotBlank()) Text(preview, maxLines = 3, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodyMedium, color = colors.inkSecondary)
                    }
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
internal fun createMailView(
    context: Context,
    token: String,
    tokenStore: BodyTokenStore,
    dark: Boolean,
    initialZoom: Int,
    state: BodyRenderState,
    fetchImage: (String) -> Pair<String, ByteArray>?,
    onOpenExternalLink: (String) -> Unit
): WebView = WebView(context).apply {
    val target = "${HtmlSanitizer.BODY_ORIGIN}/doc/$token?theme=${if (dark) "dark" else "light"}"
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
        this.textZoom = initialZoom
    }
    webViewClient = object : WebViewClient() {
        override fun onPageCommitVisible(view: WebView, url: String) {
            if (url == target) state.visible()
        }

        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
            if (request.isForMainFrame) state.fail()
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) state.fail()
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            state.fail()
            return true
        }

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
            if (parts.getOrNull(1) != token) return notFoundResponse()
            return when {
                parts.size == 2 && parts[0] == "doc" -> {
                    val binding = tokenStore.get(token) ?: run {
                        if (request.isForMainFrame) view.post { state.fail() }
                        return notFoundResponse()
                    }
                    val bytes = if (dark) {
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
                    val binding = tokenStore.get(token) ?: return notFoundResponse()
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
                    val binding = tokenStore.get(token) ?: return notFoundResponse()
                    val idx = parts[2].toIntOrNull() ?: return notFoundResponse()
                    val remoteUrl = binding.remoteImageUrls.getOrNull(idx) ?: return notFoundResponse()
                    val fetched = fetchImage(remoteUrl) ?: return notFoundResponse()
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
                if (parts.size == 3 && parts[1] == token) {
                    val idx = parts[2].toIntOrNull()
                    val resolved = idx?.let { tokenStore.resolveLink(token, it) }
                    if (resolved != null && (resolved.startsWith("http://") || resolved.startsWith("https://") || resolved.startsWith("mailto:"))) {
                        onOpenExternalLink(resolved)
                    }
                }
            }
            return true
        }
    }
    loadUrl(target)
}

private val SECURITY_HEADERS = mapOf(
    "Content-Security-Policy" to "default-src 'none'; script-src 'none'; style-src 'unsafe-inline'; img-src data: ${HtmlSanitizer.BODY_ORIGIN}; font-src data:; form-action 'none'; base-uri 'none'",
    "X-Content-Type-Options" to "nosniff",
    "Referrer-Policy" to "no-referrer",
    "Cache-Control" to "no-store"
)

private fun notFoundResponse(): WebResourceResponse =
    WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", SECURITY_HEADERS, ByteArrayInputStream(ByteArray(0)))
