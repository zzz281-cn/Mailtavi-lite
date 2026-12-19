package com.zmail.feature.maintenance

import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zmail.core.graph.OutlookOAuthClient
import com.zmail.core.model.OutboxState
import com.zmail.core.storage.AccountEntity
import com.zmail.core.storage.OutboxItemView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MaintenanceScreen(
    pendingOAuthCallbackUrl: String? = null,
    onConsumeOAuthCallback: () -> Unit = {},
    viewModel: MaintenanceViewModel = hiltViewModel()
) {
    val outlookAccounts by viewModel.outlookAccounts.collectAsStateWithLifecycle()
    val outboxItems by viewModel.outboxItems.collectAsStateWithLifecycle()
    val pendingWritebacks by viewModel.pendingWritebacks.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    var selectedTab by remember { mutableIntStateOf(0) }
    var showOAuthDialog by remember { mutableStateOf(false) }

    LaunchedEffect(pendingOAuthCallbackUrl) {
        if (!pendingOAuthCallbackUrl.isNullOrBlank()) {
            viewModel.completeOAuthFromCallbackUrl(pendingOAuthCallbackUrl)
            onConsumeOAuthCallback()
        }
    }

    LaunchedEffect(message) {
        val msg = message ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.consumeMessage()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("维护与队列") },
                actions = {
                    IconButton(onClick = { showOAuthDialog = true }) {
                        Icon(Icons.Default.Key, contentDescription = "Outlook OAuth 授权")
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            PrimaryTabRow(selectedTabIndex = selectedTab) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    text = { Text("Token 健康 (${outlookAccounts.size})") }
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    text = { Text("发件与写回 (${outboxItems.size})") }
                )
            }

            if (selectedTab == 0) {
                TokenHealthTab(
                    accounts = outlookAccounts,
                    onStartBatchRefresh = { viewModel.startExpiringRefreshService(context) },
                    onStartOAuth = { showOAuthDialog = true },
                    onRefreshSingle = { viewModel.refreshSingleToken(it) }
                )
            } else {
                OutboxAndWritebackTab(
                    outboxItems = outboxItems,
                    pendingWritebacks = pendingWritebacks,
                    onDrainOutbox = { viewModel.drainOutboxNow() },
                    onDrainWritebacks = { viewModel.drainWritebacksNow() },
                    onRetry = { viewModel.retryOutboxItem(it) },
                    onResolve = { viewModel.resolveOutboxItem(it) }
                )
            }
        }
    }

    if (showOAuthDialog) {
        var emailHint by remember { mutableStateOf("") }
        var clientId by remember { mutableStateOf(OutlookOAuthClient.DEFAULT_CLIENT_ID) }
        var imapMode by remember { mutableStateOf(false) }
        var callbackPaste by remember { mutableStateOf("") }

        AlertDialog(
            onDismissRequest = { showOAuthDialog = false },
            title = { Text("Outlook OAuth 授权 (PKCE)") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "使用系统 Chrome Custom Tabs 安全登录，绝不在内嵌 WebView 中输入密码。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = emailHint,
                        onValueChange = { emailHint = it },
                        label = { Text("Outlook/Hotmail 邮箱") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = clientId,
                        onValueChange = { clientId = it },
                        label = { Text("Client ID") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = imapMode, onCheckedChange = { imapMode = it })
                        Text("仅申请 IMAP/SMTP 权限（默认 Graph API）", style = MaterialTheme.typography.bodySmall)
                    }
                    Button(
                        onClick = {
                            val url = viewModel.prepareOAuthAuthorizeUrl(emailHint, clientId, imapMode)
                            runCatching {
                                CustomTabsIntent.Builder().build().launchUrl(context, Uri.parse(url))
                            }
                        },
                        enabled = '@' in emailHint,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("打开浏览器完成授权")
                    }
                    HorizontalDivider()
                    OutlinedTextField(
                        value = callbackPaste,
                        onValueChange = { callbackPaste = it },
                        label = { Text("如未自动跳回，粘贴回调 URL") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (callbackPaste.isNotBlank()) {
                            viewModel.completeOAuthFromCallbackUrl(callbackPaste)
                        }
                        showOAuthDialog = false
                    }
                ) { Text("完成") }
            },
            dismissButton = {
                TextButton(onClick = { showOAuthDialog = false }) { Text("关闭") }
            }
        )
    }
}

@Composable
private fun TokenHealthTab(
    accounts: List<AccountEntity>,
    onStartBatchRefresh: () -> Unit,
    onStartOAuth: () -> Unit,
    onRefreshSingle: (Long) -> Unit
) {
    val now = System.currentTimeMillis()
    val weekAhead = now + 7L * 24 * 60 * 60 * 1000L
    val expiring = accounts.count { it.rtExpiresAt != null && it.rtExpiresAt!! <= weekAhead }
    val unknownAnchor = accounts.count { it.rtExpiresAt == null }
    val broken = accounts.count { it.status == "AUTH_EXPIRED" || it.status == "ERROR" }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatCard("临期≤7天", "$expiring", Color(0xFFD97706), Modifier.weight(1f))
                StatCard("未知锚点", "$unknownAnchor", Color(0xFF6366F1), Modifier.weight(1f))
                StatCard("失效/异常", "$broken", Color(0xFFDC2626), Modifier.weight(1f))
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onStartBatchRefresh, modifier = Modifier.weight(1f)) {
                    Text("一键续期临期账号")
                }
                OutlinedButton(onClick = onStartOAuth) {
                    Text("OAuth 授权")
                }
            }
        }

        if (accounts.isEmpty()) {
            item {
                Box(modifier = Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                    Text("暂无 Outlook OAuth 账号", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        } else {
            items(accounts, key = { it.id }) { acc ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(acc.email, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                text = "通道: ${acc.preferredChannel} · 状态: ${acc.status}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "预计到期: ${acc.rtExpiresAt?.let { formatDate(it) } ?: "未知"} · 最近轮换: ${acc.lastRotatedAt?.let { formatDate(it) } ?: "无"}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (!acc.lastSyncError.isNullOrBlank()) {
                                Text(acc.lastSyncError!!, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error, maxLines = 1)
                            }
                        }
                        IconButton(onClick = { onRefreshSingle(acc.id) }) {
                            Icon(Icons.Default.Refresh, contentDescription = "刷新 Token")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OutboxAndWritebackTab(
    outboxItems: List<OutboxItemView>,
    pendingWritebacks: Int,
    onDrainOutbox: () -> Unit,
    onDrainWritebacks: () -> Unit,
    onRetry: (Long) -> Unit,
    onResolve: (Long) -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("待同步写回操作：$pendingWritebacks 条", fontWeight = FontWeight.SemiBold)
                        Text("包含已读、星标、移入回收站（5 秒撤销窗口后生效）", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    OutlinedButton(onClick = onDrainWritebacks) { Text("立即写回") }
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("发件箱队列", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                TextButton(onClick = onDrainOutbox) { Text("处理待发队列") }
            }
        }

        if (outboxItems.isEmpty()) {
            item {
                Box(modifier = Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                    Text("发件箱为空", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        } else {
            items(outboxItems, key = { it.id }) { item ->
                val state = runCatching { OutboxState.valueOf(item.state) }.getOrDefault(OutboxState.QUEUED)
                val isUnknown = state == OutboxState.UNKNOWN
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = if (isUnknown) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
                    else CardDefaults.cardColors()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (isUnknown) {
                                Icon(Icons.Default.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                            }
                            Text(
                                text = item.subject.ifBlank { "(无主题)" },
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).padding(start = if (isUnknown) 6.dp else 0.dp)
                            )
                            Surface(shape = RoundedCornerShape(6.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                                Text(
                                    text = "${state.displayName} · ${item.channel}",
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                        Text("发自 ${item.accountEmail} → ${item.toSummary}", style = MaterialTheme.typography.labelSmall)
                        if (!item.lastError.isNullOrBlank()) {
                            Text(item.lastError!!, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        }
                        if (isUnknown || state == OutboxState.FAILED) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { onRetry(item.id) }) { Text("确认重发") }
                                TextButton(onClick = { onResolve(item.id) }) { Text("已确认送达/移除") }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatCard(label: String, value: String, color: Color, modifier: Modifier = Modifier) {
    Card(modifier = modifier) {
        Column(modifier = Modifier.padding(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = color)
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun formatDate(epochMs: Long): String =
    SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(epochMs))
