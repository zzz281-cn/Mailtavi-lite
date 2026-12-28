package com.zmail.feature.settings

import com.zmail.core.model.formatMailSize
import kotlin.math.roundToInt
import android.content.ClipboardManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.VpnLock
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zmail.core.designsystem.ZmailCardShape
import com.zmail.core.designsystem.ZmailCleanTextField
import com.zmail.core.designsystem.ZmailFilterPill
import com.zmail.core.designsystem.ZmailPillBadge
import com.zmail.core.designsystem.ZmailSectionCard
import com.zmail.core.designsystem.ZmailSegmentedTabs
import com.zmail.core.designsystem.ZmailTheme
import com.zmail.core.designsystem.zmailSwitchColors
import com.zmail.core.model.ProxyType
import com.zmail.core.network.ProxyTemplateResolver
import com.zmail.core.storage.ZmailSettingsSnapshot

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun Network(settings: ZmailSettingsSnapshot, viewModel: SettingsViewModel) {
    val colors = ZmailTheme.colors
    val context = LocalContext.current
    val testState by viewModel.proxyTestState.collectAsStateWithLifecycle()

    val hasSavedProxy = settings.globalProxyUrl.isNotBlank()
    var modeTab by remember(hasSavedProxy) { mutableIntStateOf(if (hasSavedProxy) 1 else 0) }
    var form by remember(settings.globalProxyUrl) {
        mutableStateOf(ProxyFormCodec.parseToForm(settings.globalProxyUrl).getOrDefault(ProxyFormState()))
    }
    var revealPassword by remember { mutableStateOf(false) }
    var showRawPaste by remember { mutableStateOf(false) }
    var rawPasteDraft by remember { mutableStateOf("") }
    var formError by remember { mutableStateOf<String?>(null) }

    var globalConcurrency by remember(settings.maxGlobalConcurrency) { mutableIntStateOf(settings.maxGlobalConcurrency.coerceIn(1, 32)) }
    var perBucketConcurrency by remember(settings.maxPerBucketConcurrency) { mutableIntStateOf(settings.maxPerBucketConcurrency.coerceIn(1, 8)) }

    // Card 1: Connection Status & Fail-Closed Routing Overview
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = ZmailCardShape,
        color = colors.card,
        border = BorderStroke(1.dp, colors.cardBorder)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .background(
                            if (hasSavedProxy) colors.primarySoft else colors.emeraldSoft,
                            RoundedCornerShape(13.dp)
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (hasSavedProxy) Icons.Default.VpnLock else Icons.Default.Public,
                        contentDescription = null,
                        tint = if (hasSavedProxy) colors.primary else colors.emerald,
                        modifier = Modifier.size(22.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = if (hasSavedProxy) "全局代理已启用" else "默认直连模式",
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.inkPrimary
                    )
                    Text(
                        text = if (hasSavedProxy) {
                            ProxyFormCodec.maskedSummary(settings.globalProxyUrl)
                        } else {
                            "未配置全局代理，账号将直连邮局"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.inkSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                ZmailPillBadge(
                    text = if (hasSavedProxy) "Fail-Closed" else "直连",
                    containerColor = if (hasSavedProxy) colors.primarySoft else colors.emeraldSoft,
                    contentColor = if (hasSavedProxy) colors.primary else colors.emerald
                )
            }
            HorizontalDivider(color = colors.cardBorder)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    listOf("账号代理", "分组代理", "全局默认").forEachIndexed { idx, step ->
                        if (idx > 0) {
                            Icon(
                                imageVector = Icons.Rounded.ChevronRight,
                                contentDescription = null,
                                tint = colors.inkMuted,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (idx == 2 && hasSavedProxy) colors.primarySoft else colors.surfaceSoft
                        ) {
                            Text(
                                text = step,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (idx == 2 && hasSavedProxy) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (idx == 2 && hasSavedProxy) colors.primary else colors.inkSecondary,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
                Text(
                    text = "按以上优先级匹配出口；代理失败时强制阻断连接，绝不静默回退直连。",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.inkMuted
                )
            }
        }
    }

    // Card 2: Global Proxy Configuration
    ZmailSectionCard(title = "全局代理配置") {
        ZmailSegmentedTabs(
            tabs = listOf("默认直连", "全局代理"),
            selectedIndex = modeTab,
            onSelect = { idx ->
                modeTab = idx
                formError = null
                viewModel.clearProxyTestState()
            }
        )

        if (modeTab == 0) {
            Text(
                text = "当前未启用全局默认代理。已单独设置「账号代理」或「分组代理」的邮箱仍会按各自配置走代理出口。",
                style = MaterialTheme.typography.bodySmall,
                color = colors.inkSecondary
            )
            if (hasSavedProxy) {
                Button(
                    onClick = { viewModel.saveGlobalProxy("") },
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.primary,
                        contentColor = colors.onPrimary
                    ),
                    modifier = Modifier.fillMaxWidth().height(42.dp)
                ) {
                    Text("切换为默认直连", style = MaterialTheme.typography.labelLarge)
                }
            }
        } else {
            // Protocol selector pills
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val protocols = listOf(
                        ProxyType.SOCKS5H to "SOCKS5H (推荐)",
                        ProxyType.SOCKS5 to "SOCKS5",
                        ProxyType.HTTP to "HTTP",
                        ProxyType.HTTPS to "HTTPS"
                    )
                    protocols.forEach { (type, label) ->
                        ZmailFilterPill(
                            label = label,
                            selected = form.protocol == type,
                            onClick = {
                                val oldDefault = form.protocol.defaultPort.toString()
                                val newDefault = type.defaultPort.toString()
                                val nextPort = if (form.port.isBlank() || form.port == oldDefault) newDefault else form.port
                                form = form.copy(protocol = type, port = nextPort)
                                formError = null
                                viewModel.clearProxyTestState()
                            }
                        )
                    }
                }
                Text(
                    text = when (form.protocol) {
                        ProxyType.SOCKS5H -> "由代理端远程解析域名，避免本地 DNS 泄漏。"
                        ProxyType.SOCKS5 -> "标准 SOCKS5 代理，本地解析目标域名后建连。"
                        ProxyType.HTTP -> "通过 HTTP CONNECT 隧道转发 IMAP / SMTP / Graph 流量。"
                        ProxyType.HTTPS -> "先校验代理证书，再通过加密连接建立 CONNECT 隧道。"
                        ProxyType.DIRECT -> ""
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.inkMuted
                )
            }

            // Host & Port
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                ZmailCleanTextField(
                    value = form.host,
                    onValueChange = {
                        form = form.copy(host = it)
                        formError = null
                        viewModel.clearProxyTestState()
                    },
                    label = "主机地址",
                    placeholder = "127.0.0.1",
                    modifier = Modifier.weight(1.7f)
                )
                ZmailCleanTextField(
                    value = form.port,
                    onValueChange = { input ->
                        if (input.length <= 5 && input.all(Char::isDigit)) {
                            form = form.copy(port = input)
                            formError = null
                            viewModel.clearProxyTestState()
                        }
                    },
                    label = "端口",
                    placeholder = form.protocol.defaultPort.toString(),
                    modifier = Modifier.weight(1f)
                )
            }

            // Auth fields
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                ZmailCleanTextField(
                    value = form.username,
                    onValueChange = {
                        form = form.copy(username = it)
                        formError = null
                    },
                    label = "用户名（可选）",
                    placeholder = "支持 {mail}",
                    modifier = Modifier.weight(1f)
                )
                ZmailCleanTextField(
                    value = form.password,
                    onValueChange = {
                        form = form.copy(password = it)
                        formError = null
                    },
                    label = "密码（可选）",
                    visualTransformation = if (revealPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { revealPassword = !revealPassword }) {
                            Icon(
                                imageVector = if (revealPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = if (revealPassword) "隐藏密码" else "显示密码",
                                tint = colors.inkSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    },
                    modifier = Modifier.weight(1f)
                )
            }

            // Helper pills
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = colors.surfaceSoft,
                    onClick = {
                        if ("{mail}" !in form.username) {
                            val sep = if (form.username.isBlank() || form.username.endsWith('.') || form.username.endsWith('-')) "" else "."
                            form = form.copy(username = "${form.username}${sep}{mail}")
                        }
                    }
                ) {
                    Text(
                        text = "+ 插入 {mail}",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.primary,
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp)
                    )
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = colors.surfaceSoft,
                    onClick = {
                        val cm = context.getSystemService(ClipboardManager::class.java)
                        val clip = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty().trim()
                        if (clip.isEmpty()) {
                            formError = "剪贴板为空"
                        } else {
                            ProxyFormCodec.parseToForm(clip)
                                .onSuccess { parsed ->
                                    form = parsed
                                    formError = null
                                    viewModel.clearProxyTestState()
                                }
                                .onFailure { err ->
                                    formError = "剪贴板内容无法识别为代理地址：${err.message}"
                                }
                        }
                    }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(Icons.Default.ContentPaste, contentDescription = null, tint = colors.inkSecondary, modifier = Modifier.size(13.dp))
                        Text("从剪贴板解析", style = MaterialTheme.typography.labelMedium, color = colors.inkPrimary)
                    }
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (showRawPaste) colors.primarySoft else colors.surfaceSoft,
                    onClick = { showRawPaste = !showRawPaste }
                ) {
                    Text(
                        text = if (showRawPaste) "收起链接框" else "粘贴链接",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (showRawPaste) colors.primary else colors.inkPrimary,
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp)
                    )
                }
            }

            AnimatedVisibility(visible = showRawPaste) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ZmailCleanTextField(
                        value = rawPasteDraft,
                        onValueChange = { rawPasteDraft = it },
                        label = "完整代理链接",
                        placeholder = "socks5h://user.{mail}:pass@host:port",
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = {
                            ProxyFormCodec.parseToForm(rawPasteDraft)
                                .onSuccess { parsed ->
                                    form = parsed
                                    formError = null
                                    showRawPaste = false
                                    rawPasteDraft = ""
                                    viewModel.clearProxyTestState()
                                }
                                .onFailure { err ->
                                    formError = err.message ?: "代理链接格式无效"
                                }
                        },
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = colors.primary),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)
                    ) {
                        Text("填入", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }

            // Dynamic {mail} preview
            if ("{mail}" in form.username) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = colors.surfaceSoft
                ) {
                    Text(
                        text = "动态会话示例：lin@qq.com → ${ProxyTemplateResolver.expandMailPlaceholder(form.username, "lin@qq.com")}",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.inkSecondary,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
            }

            // Inline error or live test result banner
            val inlineErr = formError
            if (inlineErr != null) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = colors.roseSoft
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(Icons.Default.ErrorOutline, contentDescription = null, tint = colors.rose, modifier = Modifier.size(16.dp))
                        Text(inlineErr, style = MaterialTheme.typography.bodySmall, color = colors.rose)
                    }
                }
            } else if (testState.testing || testState.success != null) {
                val bg = when {
                    testState.testing -> colors.primarySoft
                    testState.success == true -> colors.emeraldSoft
                    else -> colors.roseSoft
                }
                val fg = when {
                    testState.testing -> colors.primary
                    testState.success == true -> colors.emerald
                    else -> colors.rose
                }
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = bg
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (testState.testing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(15.dp),
                                strokeWidth = 2.dp,
                                color = fg
                            )
                        } else {
                            Icon(
                                imageVector = if (testState.success == true) Icons.Default.CheckCircle else Icons.Default.ErrorOutline,
                                contentDescription = null,
                                tint = fg,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        Text(testState.detail, style = MaterialTheme.typography.bodySmall, color = fg)
                    }
                }
            }

            // Action row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        ProxyFormCodec.formatToUrl(form)
                            .onSuccess { url ->
                                formError = null
                                viewModel.testGlobalProxy(url)
                            }
                            .onFailure { err ->
                                formError = err.message ?: "请检查代理配置"
                            }
                    },
                    enabled = !testState.testing,
                    shape = RoundedCornerShape(999.dp),
                    border = BorderStroke(1.dp, colors.cardBorder),
                    modifier = Modifier.weight(1f).height(42.dp)
                ) {
                    Icon(Icons.Default.Speed, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("测试连接", style = MaterialTheme.typography.labelLarge)
                }
                Button(
                    onClick = {
                        ProxyFormCodec.formatToUrl(form)
                            .onSuccess { url ->
                                formError = null
                                revealPassword = false
                                viewModel.saveGlobalProxy(url)
                            }
                            .onFailure { err ->
                                formError = err.message ?: "请检查代理配置"
                            }
                    },
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.primary,
                        contentColor = colors.onPrimary
                    ),
                    modifier = Modifier.weight(1f).height(42.dp)
                ) {
                    Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("保存代理", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }

    // Card 3: Concurrency & Rate Limits (Presets + Steppers + Dot-free Sliders)
    ZmailSectionCard(title = "并发连接与限流") {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(
                Triple("轻量 5/2", 5, 2),
                Triple("均衡 10/3", 10, 3),
                Triple("高速 20/5", 20, 5)
            ).forEach { (label, g, b) ->
                ZmailFilterPill(
                    label = label,
                    selected = globalConcurrency == g && perBucketConcurrency == b,
                    onClick = {
                        globalConcurrency = g
                        perBucketConcurrency = b
                        viewModel.saveConcurrency(g, b)
                    }
                )
            }
        }

        ConcurrencyControlRow(
            title = "全局最大并发",
            subtitle = "同时收发同步的账号总数上限",
            value = globalConcurrency,
            range = 1..32,
            onValueChange = { globalConcurrency = it },
            onValueCommit = { viewModel.saveConcurrency(it, perBucketConcurrency) }
        )

        HorizontalDivider(color = colors.cardBorder)

        ConcurrencyControlRow(
            title = "单出口 / 单邮局并发",
            subtitle = "同一代理节点或同一邮局上限，防触发风控",
            value = perBucketConcurrency,
            range = 1..8,
            onValueChange = { perBucketConcurrency = it },
            onValueCommit = { viewModel.saveConcurrency(globalConcurrency, it) }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConcurrencyControlRow(
    title: String,
    subtitle: String,
    value: Int,
    range: IntRange,
    onValueChange: (Int) -> Unit,
    onValueCommit: (Int) -> Unit
) {
    val colors = ZmailTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = colors.inkPrimary
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.inkMuted
                )
            }
            // Porcelain stepper pill: - value +
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = colors.surfaceSoft,
                border = BorderStroke(1.dp, colors.cardBorder)
            ) {
                Row(
                    modifier = Modifier.height(34.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val canDec = value > range.first
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .clickable(enabled = canDec) {
                                val next = (value - 1).coerceIn(range)
                                onValueChange(next)
                                onValueCommit(next)
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Remove,
                            contentDescription = "减少",
                            tint = if (canDec) colors.inkPrimary else colors.inkMuted,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    Text(
                        text = "$value",
                        style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                        color = colors.primary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.width(28.dp)
                    )
                    val canInc = value < range.last
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .clickable(enabled = canInc) {
                                val next = (value + 1).coerceIn(range)
                                onValueChange(next)
                                onValueCommit(next)
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = "增加",
                            tint = if (canInc) colors.inkPrimary else colors.inkMuted,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
        Slider(
            value = value.toFloat(),
            onValueChange = { onValueChange(it.toInt().coerceIn(range)) },
            onValueChangeFinished = { onValueCommit(value) },
            valueRange = range.first.toFloat()..range.last.toFloat(),
            steps = 0,
            thumb = {
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .shadow(2.dp, CircleShape)
                        .background(colors.card, CircleShape)
                        .border(2.5.dp, colors.primary, CircleShape)
                )
            },
            track = { sliderState ->
                SliderDefaults.Track(
                    sliderState = sliderState,
                    modifier = Modifier.height(6.dp),
                    colors = SliderDefaults.colors(
                        activeTrackColor = colors.primary,
                        inactiveTrackColor = colors.surfaceSoft
                    ),
                    drawStopIndicator = null,
                    drawTick = { _, _ -> }
                )
            }
        )
    }
}

@Composable
internal fun CacheSettings(settings: ZmailSettingsSnapshot, viewModel: SettingsViewModel) {
    val colors = ZmailTheme.colors
    val cacheBytes by viewModel.cacheBytes.collectAsStateWithLifecycle()
    val cacheBusy by viewModel.cacheBusy.collectAsStateWithLifecycle()
    var quotaMbDraft by remember(settings.blobCacheQuotaMb) { mutableFloatStateOf(settings.blobCacheQuotaMb.toFloat()) }
    val cacheMb = cacheBytes / (1024.0 * 1024.0)
    val quotaMb = settings.blobCacheQuotaMb.coerceAtLeast(1)
    val cacheRatio = (cacheMb / quotaMb.toDouble()).toFloat().coerceIn(0f, 1f)
    var confirm by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { viewModel.refreshCacheSize() }
    ZmailSectionCard(title = "存储与缓存配额") {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "已用缓存",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.inkPrimary,
                modifier = Modifier.weight(1f)
            )
            ZmailPillBadge(
                text = "${formatMailSize(cacheBytes)} / $quotaMb MB",
                containerColor = if (cacheRatio > 0.85f) colors.amberSoft else colors.emeraldSoft,
                contentColor = if (cacheRatio > 0.85f) colors.amber else colors.emerald
            )
        }
        LinearProgressIndicator(
            progress = { cacheRatio },
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(999.dp)),
            color = if (cacheRatio > 0.85f) colors.amber else colors.primary,
            trackColor = colors.surfaceSoft
        )
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "缓存上限",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.inkSecondary,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "${quotaMbDraft.roundToInt()} MB",
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    color = colors.inkPrimary,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Slider(
                value = quotaMbDraft,
                enabled = !cacheBusy,
                onValueChange = { quotaMbDraft = it },
                onValueChangeFinished = {
                    viewModel.saveQuotaMb(quotaMbDraft.roundToInt())
                },
                valueRange = 100f..2000f,
                steps = 37, // 50 MB per step
                colors = SliderDefaults.colors(
                    activeTickColor = androidx.compose.ui.graphics.Color.Transparent,
                    inactiveTickColor = androidx.compose.ui.graphics.Color.Transparent,
                    thumbColor = colors.primary,
                    activeTrackColor = colors.primary,
                    inactiveTrackColor = colors.surfaceSoft
                )
            )
        }
        Surface(
            shape = RoundedCornerShape(999.dp),
            color = colors.surfaceSoft,
            enabled = !cacheBusy,
            onClick = { confirm = true }
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    Icons.Default.DeleteSweep,
                    contentDescription = null,
                    tint = colors.inkPrimary,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = if (cacheBusy) "正在整理缓存…" else "清理非主要邮箱缓存",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.inkPrimary
                )
            }
        }
        Text(
            text = if (cacheMb > quotaMb && !cacheBusy)
                "当前占用超过上限。主要邮箱、草稿和发件队列中的文件会保留。"
                else "上限适用于正文和附件，调整后立即生效。优先清理旧附件，保留主要邮箱、草稿和发件队列中的文件。",
            style = MaterialTheme.typography.bodySmall,
            color = if (cacheMb > quotaMb) colors.amber else colors.inkSecondary
        )
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("清理非主要邮箱缓存？") },
        text = { Text("P1 和 P2 邮箱的正文与附件需要重新下载。主题、发件人和摘要仍可搜索。") },
        confirmButton = { TextButton(onClick = { confirm = false; viewModel.clearNonP0Cache() }) {
            Text("清理", color = colors.rose)
        } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("取消") } }
    )
}

@Composable
internal fun BackupSettings(settings: ZmailSettingsSnapshot, viewModel: SettingsViewModel) {
    val colors = ZmailTheme.colors
    val context = LocalContext.current
    var backupPassphrase by remember { mutableStateOf("") }
    var includeSecrets by remember { mutableStateOf(false) }
    var webDavUrl by remember(settings.webDavUrl) { mutableStateOf(settings.webDavUrl) }
    var webDavUser by remember(settings.webDavUsername) { mutableStateOf(settings.webDavUsername) }
    var webDavPass by remember { mutableStateOf("") }
    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        if (uri != null) {
            viewModel.exportBackupToUri(context, uri, backupPassphrase, includeSecrets)
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.restoreBackupFromUri(context, uri, backupPassphrase)
        }
    }
    ZmailSectionCard(
        title = "加密备份（.zmailbak）",
        subtitle = "包含分组、标签、账号配置、别名、可信图片发件人、规则与纯文本草稿；不含邮件正文、附件（含草稿附件）、发件/回写队列及临时邮箱。请保管好备份口令。"
    ) {
        ZmailCleanTextField(
            value = backupPassphrase,
            onValueChange = { backupPassphrase = it },
            label = "备份加密口令（至少 6 位）",
            visualTransformation = PasswordVisualTransformation()
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                Icons.Default.Lock,
                contentDescription = null,
                tint = colors.primary,
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = "包含密码、Refresh Token 与规则密钥",
                style = MaterialTheme.typography.bodySmall,
                color = colors.inkSecondary,
                modifier = Modifier.weight(1f)
            )
            Switch(
                checked = includeSecrets,
                onCheckedChange = { includeSecrets = it },
                colors = zmailSwitchColors()
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = { exportLauncher.launch("Mailtavi_lite_backup.zmailbak") },
                enabled = backupPassphrase.length >= 6,
                shape = RoundedCornerShape(999.dp),
                border = BorderStroke(1.dp, colors.cardBorder),
                modifier = Modifier
                    .weight(1f)
                    .height(40.dp)
            ) {
                Text("导出 .zmailbak", style = MaterialTheme.typography.labelLarge, maxLines = 1)
            }
            OutlinedButton(
                onClick = { importLauncher.launch(arrayOf("*/*")) },
                enabled = backupPassphrase.length >= 6,
                shape = RoundedCornerShape(999.dp),
                border = BorderStroke(1.dp, colors.cardBorder),
                modifier = Modifier
                    .weight(1f)
                    .height(40.dp)
            ) {
                Text("导入恢复", style = MaterialTheme.typography.labelLarge, maxLines = 1)
            }
        }

    }
    ZmailSectionCard(title = "WebDAV 云端备份", subtitle = "上传与恢复使用上方的备份口令。") {

        ZmailCleanTextField(
            value = webDavUrl,
            onValueChange = { webDavUrl = it },
            label = "WebDAV 目录 URL",
            placeholder = "https://dav.jianguoyun.com/dav/MailtaviBackup"
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ZmailCleanTextField(
                value = webDavUser,
                onValueChange = { webDavUser = it },
                label = "用户名",
                modifier = Modifier.weight(1f)
            )
            ZmailCleanTextField(
                value = webDavPass,
                onValueChange = { webDavPass = it },
                label = if (settings.webDavPasswordCipherBase64.isNotBlank()) "密码（留空保留）" else "密码 / 应用密码",
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.weight(1f)
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = colors.surfaceSoft,
                onClick = { viewModel.saveWebDavConfig(webDavUrl, webDavUser, webDavPass) }
            ) {
                Text(
                    text = "保存",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.inkPrimary,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 9.dp)
                )
            }
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = colors.surfaceSoft,
                onClick = { viewModel.testWebDav(webDavUrl, webDavUser, webDavPass) }
            ) {
                Text(
                    text = "测试连接",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.primary,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 9.dp)
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = { viewModel.uploadWebDavBackup(backupPassphrase, includeSecrets) },
                enabled = backupPassphrase.length >= 6 && settings.webDavUrl.isNotBlank(),
                shape = RoundedCornerShape(999.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.primary,
                    contentColor = colors.onPrimary
                ),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(42.dp)
            ) {
                Icon(Icons.Default.CloudUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(5.dp))
                Text("上传备份", style = MaterialTheme.typography.labelLarge, maxLines = 1)
            }
            OutlinedButton(
                onClick = { viewModel.restoreLatestFromWebDav(backupPassphrase) },
                enabled = backupPassphrase.length >= 6 && settings.webDavUrl.isNotBlank(),
                shape = RoundedCornerShape(999.dp),
                border = BorderStroke(1.dp, colors.cardBorder),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(42.dp)
            ) {
                Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(5.dp))
                Text("恢复最新", style = MaterialTheme.typography.labelLarge, maxLines = 1)
            }
        }
    }
}
