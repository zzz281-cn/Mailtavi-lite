package com.zmail.feature.maintenance

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.browser.customtabs.CustomTabsIntent
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Outbox
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zmail.core.designsystem.SenderAvatar
import com.zmail.core.designsystem.ZmailCircleIconButton
import com.zmail.core.designsystem.ZmailCleanTextField
import com.zmail.core.designsystem.ZmailEmptyState
import com.zmail.core.designsystem.ZmailPillBadge
import com.zmail.core.designsystem.ZmailSectionCard
import com.zmail.core.designsystem.ZmailSegmentedTabs
import com.zmail.core.designsystem.ZmailTheme
import com.zmail.core.graph.OutlookOAuthClient
import com.zmail.core.model.OutboxState
import com.zmail.core.storage.AccountEntity
import com.zmail.core.storage.OutboxItemView
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
fun MaintenanceScreen(
    pendingOAuthCallbackUrl: String? = null,
    onConsumeOAuthCallback: () -> Unit = {},
    onOpenTempMail: () -> Unit = {},
    onOpenRules: () -> Unit = {},
    viewModel: MaintenanceViewModel = hiltViewModel()
) {
    val colors = ZmailTheme.colors
    val outlookAccounts by viewModel.outlookAccounts.collectAsStateWithLifecycle()
    val outboxItems by viewModel.outboxItems.collectAsStateWithLifecycle()
    val pendingWritebacks by viewModel.pendingWritebacks.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()
    val context = LocalContext.current
    var selectedTab by remember { mutableIntStateOf(0) }
    var showOAuthDialog by remember { mutableStateOf(false) }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        viewModel.startExpiringRefreshService(context)
    }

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
        containerColor = colors.canvas,
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.canvas)
                .statusBarsPadding()
                .padding(bottom = padding.calculateBottomPadding())
        ) {
            // Custom Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "维护与队列",
                        style = MaterialTheme.typography.headlineSmall,
                        color = colors.inkPrimary
                    )
                    Text(
                        text = "Token 健康巡检 · 发件状态机 · 延迟写回",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.inkMuted
                    )
                }
                ZmailCircleIconButton(
                    icon = Icons.Default.Key,
                    contentDescription = "Outlook OAuth 授权",
                    onClick = { showOAuthDialog = true },
                    tint = colors.primary,
                    containerColor = colors.primarySoft
                )
            }

            // Quick tool shortcuts
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = colors.card,
                    border = BorderStroke(1.dp, colors.cardBorder),
                    onClick = onOpenTempMail,
                    modifier = Modifier.weight(1f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .background(colors.emeraldSoft, RoundedCornerShape(10.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.Schedule, contentDescription = null, tint = colors.emerald, modifier = Modifier.size(18.dp))
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text("临时邮箱", style = MaterialTheme.typography.labelLarge, color = colors.inkPrimary, maxLines = 1)
                            Text("一次性收验证码", style = MaterialTheme.typography.labelSmall, color = colors.inkSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = colors.card,
                    border = BorderStroke(1.dp, colors.cardBorder),
                    onClick = onOpenRules,
                    modifier = Modifier.weight(1f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .background(colors.amberSoft, RoundedCornerShape(10.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.NotificationsActive, contentDescription = null, tint = colors.amber, modifier = Modifier.size(18.dp))
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text("规则与转发", style = MaterialTheme.typography.labelLarge, color = colors.inkPrimary, maxLines = 1)
                            Text("TG · Webhook · 转发", style = MaterialTheme.typography.labelSmall, color = colors.inkSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }

            // Segmented Tabs
            ZmailSegmentedTabs(
                tabs = listOf(
                    "Token 健康 (${outlookAccounts.size})",
                    "发件与写回 (${outboxItems.size})"
                ),
                selectedIndex = selectedTab,
                onSelect = { selectedTab = it },
                modifier = Modifier.padding(horizontal = 16.dp)
            )
            Spacer(Modifier.height(6.dp))

            if (selectedTab == 0) {
                TokenHealthTab(
                    accounts = outlookAccounts,
                    onStartBatchRefresh = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                        ) {
                            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            viewModel.startExpiringRefreshService(context)
                        }
                    },
                    onStartOAuth = { showOAuthDialog = true },
                    onRefreshSingle = { viewModel.refreshSingleToken(it) }
                )
            } else {
                OutboxAndWritebackTab(
                    outboxItems = outboxItems,
                    pendingWritebacks = pendingWritebacks,
                    onDrainOutbox = { viewModel.drainOutboxNow() },
                    onClearAccepted = { viewModel.clearAcceptedOutbox() },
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
            containerColor = colors.card,
            shape = RoundedCornerShape(24.dp),
            title = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Security,
                        contentDescription = null,
                        tint = colors.primary,
                        modifier = Modifier.size(22.dp)
                    )
                    Text(
                        text = "Outlook OAuth 授权",
                        style = MaterialTheme.typography.titleLarge,
                        color = colors.inkPrimary
                    )
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = colors.primarySoft,
                        border = BorderStroke(1.dp, colors.primary.copy(alpha = 0.2f))
                    ) {
                        Text(
                            text = "使用系统 Chrome Custom Tabs + PKCE 安全登录，绝不在内嵌 WebView 中输入密码。",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.primary,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                    ZmailCleanTextField(
                        value = emailHint,
                        onValueChange = { emailHint = it },
                        label = "Outlook / Hotmail 邮箱",
                        placeholder = "name@outlook.com"
                    )
                    ZmailCleanTextField(
                        value = clientId,
                        onValueChange = { clientId = it },
                        label = "Client ID"
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = imapMode,
                            onCheckedChange = { imapMode = it },
                            colors = CheckboxDefaults.colors(checkedColor = colors.primary)
                        )
                        Text(
                            text = "仅申请 IMAP/SMTP 权限（默认 Graph API）",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.inkSecondary
                        )
                    }
                    Button(
                        onClick = {
                            val url = viewModel.prepareOAuthAuthorizeUrl(emailHint, clientId, imapMode)
                            runCatching {
                                CustomTabsIntent.Builder().build().launchUrl(context, url.toUri())
                            }.onFailure {
                                coroutineScope.launch {
                                    snackbarHostState.showSnackbar("无法打开浏览器，请手动复制授权链接")
                                }
                            }
                        },
                        enabled = '@' in emailHint,
                        shape = RoundedCornerShape(999.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.primary,
                            contentColor = colors.onPrimary
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp)
                    ) {
                        Icon(Icons.Default.Key, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("打开浏览器完成授权", style = MaterialTheme.typography.labelLarge)
                    }
                    HorizontalDivider(color = colors.cardBorder)
                    ZmailCleanTextField(
                        value = callbackPaste,
                        onValueChange = { callbackPaste = it },
                        label = "手动粘贴回调 URL（备用）",
                        placeholder = "如未自动跳回应用，粘贴完整 URL"
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (callbackPaste.isNotBlank()) {
                            viewModel.completeOAuthFromCallbackUrl(callbackPaste)
                        }
                        showOAuthDialog = false
                    },
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.primary,
                        contentColor = colors.onPrimary
                    )
                ) {
                    Text("完成")
                }
            },
            dismissButton = {
                TextButton(onClick = { showOAuthDialog = false }) {
                    Text("关闭", color = colors.inkSecondary)
                }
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
    val colors = ZmailTheme.colors
    val now = System.currentTimeMillis()
    val weekAhead = now + 7L * 24 * 60 * 60 * 1000L
    val expiring = accounts.count { it.rtExpiresAt != null && it.rtExpiresAt!! <= weekAhead }
    val unknownAnchor = accounts.count { it.rtExpiresAt == null }
    val broken = accounts.count { it.status == "AUTH_EXPIRED" || it.status == "ERROR" }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                BentoStatCard(
                    label = "临期≤7天",
                    value = "$expiring",
                    accentColor = colors.amber,
                    softColor = colors.amberSoft,
                    modifier = Modifier.weight(1f)
                )
                BentoStatCard(
                    label = "未知锚点",
                    value = "$unknownAnchor",
                    accentColor = colors.indigo,
                    softColor = colors.indigoSoft,
                    modifier = Modifier.weight(1f)
                )
                BentoStatCard(
                    label = "失效/异常",
                    value = "$broken",
                    accentColor = colors.rose,
                    softColor = colors.roseSoft,
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = onStartBatchRefresh,
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.primary,
                        contentColor = colors.onPrimary
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp)
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("一键续期临期账号", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = colors.primarySoft,
                    border = BorderStroke(1.dp, colors.primary.copy(alpha = 0.22f)),
                    onClick = onStartOAuth,
                    modifier = Modifier.height(44.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            Icons.Default.Key,
                            contentDescription = null,
                            tint = colors.primary,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "OAuth 授权",
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.primary
                        )
                    }
                }
            }
        }

        if (accounts.isEmpty()) {
            item {
                ZmailEmptyState(
                    icon = Icons.Default.Key,
                    title = "暂无 Outlook OAuth 账号",
                    subtitle = "添加 Outlook/Hotmail 账号或通过 PKCE 浏览器授权后，可在此跟踪 Refresh Token 到期与自动轮换状态。",
                    modifier = Modifier.padding(vertical = 48.dp)
                )
            }
        } else {
            items(accounts, key = { it.id }) { acc ->
                val isError = acc.status == "AUTH_EXPIRED" || acc.status == "ERROR"
                val isExpiring = acc.rtExpiresAt != null && acc.rtExpiresAt!! <= weekAhead
                val (statusBg, statusFg) = when {
                    isError -> colors.roseSoft to colors.rose
                    isExpiring -> colors.amberSoft to colors.amber
                    acc.rtExpiresAt == null -> colors.indigoSoft to colors.indigo
                    else -> colors.emeraldSoft to colors.emerald
                }
                val statusLabel = when {
                    acc.status == "AUTH_EXPIRED" -> "授权失效"
                    acc.status == "ERROR" -> "连接异常"
                    isExpiring -> "即将到期"
                    acc.rtExpiresAt == null -> "未知锚点"
                    else -> "健康"
                }

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = colors.card,
                    border = BorderStroke(1.dp, if (isError) colors.rose.copy(alpha = 0.45f) else colors.cardBorder)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SenderAvatar(
                            label = acc.email,
                            seed = acc.email,
                            size = 40.dp
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = acc.email,
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.inkPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                ZmailPillBadge(
                                    text = statusLabel,
                                    containerColor = statusBg,
                                    contentColor = statusFg
                                )
                                ZmailPillBadge(
                                    text = acc.preferredChannel,
                                    containerColor = colors.surfaceSoft,
                                    contentColor = colors.inkSecondary
                                )
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    Icons.Default.Schedule,
                                    contentDescription = null,
                                    tint = colors.inkMuted,
                                    modifier = Modifier.size(12.dp)
                                )
                                Text(
                                    text = "到期 ${acc.rtExpiresAt?.let { formatDate(it) } ?: "未知"} · 轮换 ${acc.lastRotatedAt?.let { formatDate(it) } ?: "无"}",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                    color = colors.inkSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (!acc.lastSyncError.isNullOrBlank()) {
                                Text(
                                    text = acc.lastSyncError!!,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.rose,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        ZmailCircleIconButton(
                            icon = Icons.Default.Refresh,
                            contentDescription = "刷新 Token",
                            onClick = { onRefreshSingle(acc.id) },
                            tint = colors.primary,
                            containerColor = colors.primarySoft
                        )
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
    onClearAccepted: () -> Unit,
    onDrainWritebacks: () -> Unit,
    onRetry: (Long) -> Unit,
    onResolve: (Long) -> Unit
) {
    val colors = ZmailTheme.colors
    val hasAccepted = remember(outboxItems) { outboxItems.any { it.state == OutboxState.ACCEPTED.name } }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            ZmailSectionCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .background(
                                if (pendingWritebacks > 0) colors.amberSoft else colors.emeraldSoft,
                                RoundedCornerShape(12.dp)
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (pendingWritebacks > 0) Icons.Default.Sync else Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = if (pendingWritebacks > 0) colors.amber else colors.emerald,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "待同步写回：$pendingWritebacks 条",
                            style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                            color = colors.inkPrimary
                        )
                        Text(
                            text = "已读 · 星标 · 回收站（5秒后写回）",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.inkSecondary
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = colors.primarySoft,
                        onClick = onDrainWritebacks
                    ) {
                        Text(
                            text = "立即写回",
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.primary,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                        )
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp)
            ) {
                Text(
                    text = "发件箱队列",
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.inkPrimary,
                    modifier = Modifier.weight(1f)
                )
                if (hasAccepted) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = colors.emeraldSoft,
                        onClick = onClearAccepted,
                        modifier = Modifier.padding(end = 8.dp)
                    ) {
                        Text(
                            text = "清空已送达",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.emerald,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = colors.surfaceSoft,
                    onClick = onDrainOutbox
                ) {
                    Text(
                        text = "处理待发队列",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.primary,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }
        }

        if (outboxItems.isEmpty()) {
            item {
                ZmailEmptyState(
                    icon = Icons.Default.Outbox,
                    title = "发件箱队列为空",
                    subtitle = "所有外发邮件均已投递完毕；若出现断网或不确定状态 (UNKNOWN)，将在此拦截防重发。",
                    modifier = Modifier.padding(vertical = 48.dp)
                )
            }
        } else {
            items(outboxItems, key = { it.id }) { item ->
                val state = runCatching { OutboxState.valueOf(item.state) }.getOrDefault(OutboxState.QUEUED)
                val isUnknown = state == OutboxState.UNKNOWN
                val isFailed = state == OutboxState.FAILED
                val (badgeBg, badgeFg) = when {
                    isUnknown || isFailed -> colors.roseSoft to colors.rose
                    state == OutboxState.ACCEPTED -> colors.emeraldSoft to colors.emerald
                    state == OutboxState.SENDING -> colors.amberSoft to colors.amber
                    else -> colors.primarySoft to colors.primary
                }

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = if (isUnknown) colors.roseSoft else colors.card,
                    border = BorderStroke(
                        width = if (isUnknown) 1.2.dp else 1.dp,
                        color = if (isUnknown) colors.rose.copy(alpha = 0.6f) else colors.cardBorder
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (isUnknown) {
                                Icon(
                                    Icons.Default.Warning,
                                    contentDescription = "状态未知",
                                    tint = colors.rose,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Text(
                                text = item.subject.ifBlank { "(无主题)" },
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.inkPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            ZmailPillBadge(
                                text = "${state.displayName} · ${item.channel}",
                                containerColor = badgeBg,
                                contentColor = badgeFg
                            )
                        }

                        Text(
                            text = "发自 ${item.accountEmail} → ${item.toSummary}",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.inkSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )

                        if (isUnknown) {
                            Text(
                                text = "已提交结束符后连接中断，系统已禁止自动重试以免重复投递。请先在已发送确认后再操作。",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.rose
                            )
                        }

                        if (!item.lastError.isNullOrBlank()) {
                            Text(
                                text = item.lastError!!,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.rose
                            )
                        }

                        if (isUnknown || isFailed) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.padding(top = 2.dp)
                            ) {
                                Button(
                                    onClick = { onRetry(item.id) },
                                    shape = RoundedCornerShape(999.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = colors.rose,
                                        contentColor = Color.White
                                    ),
                                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                                    modifier = Modifier.height(34.dp)
                                ) {
                                    Text("确认重发", style = MaterialTheme.typography.labelMedium)
                                }
                                OutlinedButton(
                                    onClick = { onResolve(item.id) },
                                    shape = RoundedCornerShape(999.dp),
                                    border = BorderStroke(1.dp, colors.cardBorder),
                                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                                    modifier = Modifier.height(34.dp)
                                ) {
                                    Text(
                                        text = "已确认送达",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = colors.inkPrimary
                                    )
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
private fun BentoStatCard(
    label: String,
    value: String,
    accentColor: Color,
    softColor: Color,
    modifier: Modifier = Modifier
) {
    val colors = ZmailTheme.colors
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        color = colors.card,
        border = BorderStroke(1.dp, colors.cardBorder)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .background(softColor, RoundedCornerShape(999.dp))
                    .padding(horizontal = 8.dp, vertical = 2.dp)
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = accentColor,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
            }
            Text(
                text = value,
                style = TextStyle(
                    fontSize = 26.sp,
                    lineHeight = 30.sp,
                    fontWeight = FontWeight.Bold,
                    color = accentColor,
                    fontFeatureSettings = "tnum"
                )
            )
        }
    }
}

private val MAINT_DATE_FMT = DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.ROOT)

private fun formatDate(epochMs: Long): String =
    MAINT_DATE_FMT.format(Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()))
