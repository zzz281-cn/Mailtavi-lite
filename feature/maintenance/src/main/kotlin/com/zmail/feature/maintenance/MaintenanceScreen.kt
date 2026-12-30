package com.zmail.feature.maintenance

import android.content.pm.PackageManager
import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.automirrored.rounded.AltRoute
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Outbox
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.VerticalDivider
import com.zmail.core.designsystem.LocalMailLayout
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zmail.core.designsystem.SenderAvatar
import com.zmail.core.designsystem.ZmailBanner
import com.zmail.core.designsystem.ZmailCardShape
import com.zmail.core.designsystem.ZmailCircleIconButton
import com.zmail.core.designsystem.ZmailCleanTextField
import com.zmail.core.designsystem.ZmailEmptyState
import com.zmail.core.designsystem.ZmailGroupTitle
import com.zmail.core.designsystem.ZmailIconTile
import com.zmail.core.designsystem.ZmailLinkGroup
import com.zmail.core.designsystem.ZmailLinkRow
import com.zmail.core.designsystem.ZmailMessageEffect
import com.zmail.core.designsystem.ZmailMetric
import com.zmail.core.designsystem.ZmailPillBadge
import com.zmail.core.designsystem.ZmailSectionCard
import com.zmail.core.designsystem.ZmailSegmentedTabs
import com.zmail.core.designsystem.ZmailSnackbarHost
import com.zmail.core.designsystem.ZmailTheme
import com.zmail.core.designsystem.ZmailTopBar
import com.zmail.core.graph.OutlookOAuthClient
import com.zmail.core.model.OutboxState
import com.zmail.core.model.OutlookGrant
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.zmail.core.storage.AccountEntity
import com.zmail.core.storage.OutboxItemView
import java.time.format.DateTimeFormatter
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.launch

@Composable
fun MaintenanceScreen(
    pendingOAuthCallbackUrl: String? = null,
    onConsumeOAuthCallback: () -> Unit = {},
    pendingOAuthEmailHint: String? = null,
    onConsumeOAuthEmailHint: () -> Unit = {},
    onOpenTempMail: () -> Unit = {},
    onOpenRules: () -> Unit = {},
    onOpenTokenManager: () -> Unit = {},
    viewModel: MaintenanceViewModel = hiltViewModel()
) {
    val colors = ZmailTheme.colors
    val outlookAccounts by viewModel.outlookAccounts.collectAsStateWithLifecycle()
    val outboxItems by viewModel.outboxItems.collectAsStateWithLifecycle()
    val busyOutboxIds by viewModel.busyOutboxIds.collectAsStateWithLifecycle()
    val pendingWritebacks by viewModel.pendingWritebacks.collectAsStateWithLifecycle()
    val failedWritebacks by viewModel.failedWritebacks.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()
    val context = LocalContext.current
    var selectedTab by androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(0) }
    var showOAuthDialog by remember { mutableStateOf(false) }
    var prefilledOAuthEmail by remember { mutableStateOf("") }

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

    LaunchedEffect(pendingOAuthEmailHint) {
        val hint = pendingOAuthEmailHint ?: return@LaunchedEffect
        selectedTab = 0
        prefilledOAuthEmail = hint
        showOAuthDialog = true
        onConsumeOAuthEmailHint()
    }

    ZmailMessageEffect(message, snackbarHostState, viewModel::consumeMessage)

    Scaffold(
        containerColor = colors.canvas,
        snackbarHost = { ZmailSnackbarHost(snackbarHostState) }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.canvas)
                .statusBarsPadding()
                .padding(bottom = padding.calculateBottomPadding())
        ) {
            ZmailTopBar("维护与队列") {
                ZmailCircleIconButton(
                    icon = Icons.Default.Key,
                    contentDescription = "Outlook OAuth 授权",
                    onClick = { prefilledOAuthEmail = ""; showOAuthDialog = true },
                    size = 42.dp,
                    containerColor = colors.card
                )
            }

            val dual = LocalMailLayout.current.dualMaintenance
            val health: @Composable () -> Unit = {
                TokenHealthTab(
                    accounts = outlookAccounts,
                    onOpenRules = onOpenRules,
                    onOpenTempMail = onOpenTempMail,
                    onOpenTokenManager = onOpenTokenManager,
                    onStartBatchRefresh = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                        ) {
                            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            viewModel.startExpiringRefreshService(context)
                        }
                    },
                    onStartOAuth = { prefilledOAuthEmail = it; showOAuthDialog = true },
                    onRefreshSingle = { viewModel.refreshSingleToken(it) }
                )
            }
            val queue: @Composable () -> Unit = {
                OutboxAndWritebackTab(
                    outboxItems = outboxItems,
                    busyOutboxIds = busyOutboxIds,
                    onOpenRules = onOpenRules,
                    onOpenTempMail = onOpenTempMail,
                    onOpenTokenManager = onOpenTokenManager,
                    pendingWritebacks = pendingWritebacks,
                    failedWritebacks = failedWritebacks,
                    onDrainOutbox = { viewModel.drainOutboxNow() },
                    onClearAccepted = { viewModel.clearAcceptedOutbox() },
                    onDrainWritebacks = { viewModel.drainWritebacksNow() },
                    onRetryFailedWritebacks = { viewModel.retryFailedWritebacks() },
                    onClearFailedWritebacks = { viewModel.clearFailedWritebacks() },
                    onRetry = { id, allowUnknown -> viewModel.retryOutboxItem(id, allowUnknown = allowUnknown) },
                    onResolve = { viewModel.resolveOutboxItem(it) }
                )
            }
            if (dual) {
                Row(Modifier.fillMaxSize()) {
                    Column(Modifier.weight(1f)) {
                        Text("授权状态 · ${outlookAccounts.size}", modifier = Modifier.padding(start = 20.dp),
                            style = MaterialTheme.typography.titleMedium, color = colors.inkPrimary)
                        health()
                    }
                    VerticalDivider(color = colors.cardBorder)
                    Column(Modifier.weight(1.15f)) {
                        Text("发件与写回 · ${outboxItems.size}", modifier = Modifier.padding(start = 20.dp),
                            style = MaterialTheme.typography.titleMedium, color = colors.inkPrimary)
                        queue()
                    }
                }
            } else {
                ZmailSegmentedTabs(
                    tabs = listOf(
                        "授权状态 (${outlookAccounts.size})",
                        "发件与写回 (${outboxItems.size})"
                    ),
                    selectedIndex = selectedTab,
                    onSelect = { selectedTab = it },
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
                Spacer(Modifier.height(6.dp))
                if (selectedTab == 0) health() else queue()
            }
        }
    }

    if (showOAuthDialog) {
        var emailHint by remember(prefilledOAuthEmail) { mutableStateOf(prefilledOAuthEmail) }
        val target = outlookAccounts.firstOrNull { it.email.equals(prefilledOAuthEmail, ignoreCase = true) }
        var clientId by remember(target?.id) {
            mutableStateOf(target?.clientId?.takeIf { it.isNotBlank() } ?: OutlookOAuthClient.DEFAULT_CLIENT_ID)
        }
        var imapMode by remember(target?.id) {
            mutableStateOf(target?.preferredChannel == "IMAP" ||
                (target?.preferredChannel == "AUTO" && target.tokenScopePref == "IMAP"))
        }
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
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = colors.primarySoft,
                        border = BorderStroke(1.dp, colors.primary.copy(alpha = 0.2f))
                    ) {
                        Text(
                            text = "请在微软页面登录与下方邮箱一致的账号，并确认授权范围。",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.primary,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                    ZmailCleanTextField(
                        value = emailHint,
                        onValueChange = { emailHint = it },
                        label = if (imapMode) "Outlook / Hotmail 邮箱" else "Outlook / Hotmail 邮箱（可选，授权后自动识别）",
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
                        enabled = !imapMode || '@' in emailHint,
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
    onOpenRules: () -> Unit,
    onOpenTempMail: () -> Unit,
    onOpenTokenManager: () -> Unit,
    onStartBatchRefresh: () -> Unit,
    onStartOAuth: (String) -> Unit,
    onRefreshSingle: (Long) -> Unit
) {
    val colors = ZmailTheme.colors
    val now = System.currentTimeMillis()
    val weekAhead = now + 7L * 24 * 60 * 60 * 1000L
    val expiring = accounts.count { it.status !in setOf("AUTH_EXPIRED", "ERROR") && it.rtExpiresAt != null && it.rtExpiresAt!! <= weekAhead }
    val unknownAnchor = accounts.count { it.rtExpiresAt == null && it.status !in setOf("AUTH_EXPIRED", "ERROR") }
    val broken = accounts.count { it.status == "AUTH_EXPIRED" || it.status == "ERROR" }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            ZmailBanner {
                ZmailMetric("7 天内到期", expiring)
                ZmailMetric("到期日未知", unknownAnchor)
                ZmailMetric("失效或异常", broken, alert = true)
            }
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = onStartBatchRefresh,
                    enabled = accounts.isNotEmpty(),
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
                    Text("批量续期", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = colors.primarySoft,
                    border = BorderStroke(1.dp, colors.primary.copy(alpha = 0.22f)),
                    onClick = { onStartOAuth("") },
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

        item { MaintenanceTools(onOpenTokenManager, onOpenTempMail, onOpenRules) }
        if (accounts.isEmpty()) {
            item {
                ZmailEmptyState(
                    icon = Icons.Default.Key,
                    title = "暂无 Outlook 授权",
                    subtitle = "添加 Outlook 或 Hotmail 账号后，可以在这里查看授权状态和续期。",
                    inset = 0.dp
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
                    acc.status == "AUTH_EXPIRED" -> "需授权"
                    acc.status == "ERROR" -> "连接异常"
                    isExpiring -> "即将到期"
                    acc.rtExpiresAt == null -> "到期日未知"
                    else -> "健康"
                }

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = ZmailCardShape,
                    color = colors.card,
                    border = if (isError) BorderStroke(1.dp, colors.rose.copy(alpha = .45f)) else null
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
                                text = acc.email.replace("@", "\u200B@"),
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.inkPrimary,
                                maxLines = 3,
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
                            if (!isError || acc.rtExpiresAt != null || acc.lastRotatedAt != null) Row(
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
                                    text = OutlookGrant.displayError(acc.lastSyncError!!),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.rose,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            if (acc.status == "AUTH_EXPIRED") ZmailCircleIconButton(
                                icon = Icons.Default.Key,
                                contentDescription = "重新授权",
                                onClick = { onStartOAuth(acc.email) },
                                tint = colors.primary, containerColor = colors.primarySoft
                            )
                            ZmailCircleIconButton(
                                icon = Icons.Default.Refresh,
                                contentDescription = "刷新 Token",
                                onClick = { onRefreshSingle(acc.id) },
                                tint = colors.inkSecondary,
                                containerColor = colors.surfaceSoft
                            )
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
    busyOutboxIds: Set<Long>,
    onOpenRules: () -> Unit,
    onOpenTempMail: () -> Unit,
    onOpenTokenManager: () -> Unit,
    pendingWritebacks: Int,
    failedWritebacks: Int,
    onDrainOutbox: () -> Unit,
    onClearAccepted: () -> Unit,
    onDrainWritebacks: () -> Unit,
    onRetryFailedWritebacks: () -> Unit,
    onClearFailedWritebacks: () -> Unit,
    onRetry: (Long, Boolean) -> Unit,
    onResolve: (Long) -> Unit
) {
    val colors = ZmailTheme.colors
    val largeFont = LocalDensity.current.fontScale >= 1.5f
    val hasAccepted = remember(outboxItems) { outboxItems.any { it.state == OutboxState.ACCEPTED.name } }
    var confirmUnknownRetry by remember { mutableStateOf<OutboxItemView?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            ZmailBanner {
                ZmailMetric("待发", outboxItems.count { it.state == OutboxState.QUEUED.name || it.state == OutboxState.SENDING.name })
                ZmailMetric("需确认", outboxItems.count { it.state == OutboxState.UNKNOWN.name || it.state == OutboxState.FAILED.name }, alert = true)
                ZmailMetric("待写回", pendingWritebacks)
            }
            Spacer(Modifier.height(12.dp))
            ZmailSectionCard {
                if (largeFont) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            ZmailIconTile(
                                if (pendingWritebacks > 0) Icons.Default.Sync else Icons.Default.CheckCircle,
                                if (pendingWritebacks > 0) colors.amber else colors.emerald
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "同步邮件操作",
                                    style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                                    color = colors.inkPrimary
                                )
                                Text(
                                    text = "已读与星标即时同步，删除可撤销",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.inkSecondary
                                )
                            }
                        }
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = colors.primarySoft,
                            onClick = onDrainWritebacks,
                            modifier = Modifier.align(Alignment.End)
                        ) {
                            Text(
                                text = "立即写回",
                                style = MaterialTheme.typography.labelLarge,
                                color = colors.primary,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                            )
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ZmailIconTile(if (pendingWritebacks > 0) Icons.Default.Sync else Icons.Default.CheckCircle,
                            if (pendingWritebacks > 0) colors.amber else colors.emerald)
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "同步邮件操作",
                                style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                                color = colors.inkPrimary
                            )
                            Text(
                                text = "已读与星标即时同步，删除可撤销",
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
                if (failedWritebacks > 0) {
                    Spacer(Modifier.height(10.dp))
                    HorizontalDivider(color = colors.cardBorder)
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "有 $failedWritebacks 条回写操作多次失败，已暂停自动重试",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.rose,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = onRetryFailedWritebacks) {
                            Text("重试", color = colors.primary)
                        }
                        TextButton(onClick = onClearFailedWritebacks) {
                            Text("忽略", color = colors.inkSecondary)
                        }
                    }
                }
            }
            if (!LocalMailLayout.current.dualMaintenance) {
                Spacer(Modifier.height(12.dp))
                MaintenanceTools(onOpenTokenManager, onOpenTempMail, onOpenRules)
            }
            Spacer(Modifier.height(16.dp))
            if (largeFont) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp)
                ) {
                    Text(
                        text = "发件箱队列",
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.inkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (hasAccepted) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = colors.emeraldSoft,
                                onClick = onClearAccepted
                            ) {
                                Text(
                                    text = "清空已送达",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.emerald,
                                    maxLines = 1,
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
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            } else {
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
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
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
        }

        if (outboxItems.isEmpty()) {
            item {
                ZmailEmptyState(
                    icon = Icons.Default.Outbox,
                    title = "发件箱队列为空",
                    subtitle = "发送后可在这里查看投递结果，处理失败或状态未知的邮件。",
                    inset = 0.dp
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
                    shape = ZmailCardShape,
                    color = if (isUnknown) colors.roseSoft else colors.card,
                    border = if (isUnknown) BorderStroke(1.dp, colors.rose.copy(alpha = .6f)) else null
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (largeFont) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.fillMaxWidth()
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
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                ZmailPillBadge(
                                    text = "${state.displayName} · ${item.channel}",
                                    containerColor = badgeBg,
                                    contentColor = badgeFg
                                )
                            }
                        } else {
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
                        }

                        Text(
                            text = "发自 ${item.accountEmail} → ${item.toSummary}",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.inkSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )

                        if (state == OutboxState.QUEUED && item.nextRetryAt > 0L) {
                            val nowMs = System.currentTimeMillis()
                            val remainSec = ((item.nextRetryAt - nowMs + 999L) / 1000L).coerceAtLeast(0L)
                            val retryLabel = if (remainSec > 0L) {
                                "下次尝试：${formatDateTimeSec(item.nextRetryAt)}（约 ${remainSec} 秒后，第 ${item.retryCount + 1} 次）"
                            } else {
                                "下次尝试：已到期等待执行（第 ${item.retryCount + 1} 次）"
                            }
                            Text(
                                text = retryLabel,
                                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                color = colors.amber
                            )
                        }

                        if (isUnknown) {
                            Text(
                                text = "已提交结束符后连接中断，系统已禁止自动重试以免重复投递。请先在已发送确认后再操作。",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.rose
                            )
                        }

                        if (!item.lastError.isNullOrBlank()) {
                            Text(
                                text = "失败原因：${item.lastError}",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (state == OutboxState.QUEUED) colors.inkSecondary else colors.rose
                            )
                        }

                        if (isUnknown || isFailed) {
                            val itemBusy = item.id in busyOutboxIds
                            if (largeFont) {
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 2.dp)
                                ) {
                                    Button(
                                        onClick = {
                                            if (isUnknown) confirmUnknownRetry = item else onRetry(item.id, false)
                                        },
                                        enabled = !itemBusy,
                                        shape = RoundedCornerShape(999.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = colors.rose,
                                            contentColor = Color.White
                                        ),
                                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 38.dp)
                                    ) {
                                        Text(if (isUnknown) "再次发送…" else "确认重发", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                                    }
                                    OutlinedButton(
                                        onClick = { onResolve(item.id) },
                                        enabled = !itemBusy,
                                        shape = RoundedCornerShape(999.dp),
                                        border = BorderStroke(1.dp, colors.cardBorder),
                                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 38.dp)
                                    ) {
                                        Text(
                                            text = "已确认送达",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = colors.inkPrimary,
                                            maxLines = 1
                                        )
                                    }
                                }
                            } else {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.padding(top = 2.dp)
                                ) {
                                    Button(
                                        onClick = {
                                            if (isUnknown) confirmUnknownRetry = item else onRetry(item.id, false)
                                        },
                                        enabled = !itemBusy,
                                        shape = RoundedCornerShape(999.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = colors.rose,
                                            contentColor = Color.White
                                        ),
                                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                                        modifier = Modifier.heightIn(min = 34.dp)
                                    ) {
                                        Text(if (isUnknown) "再次发送…" else "确认重发", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                                    }
                                    OutlinedButton(
                                        onClick = { onResolve(item.id) },
                                        enabled = !itemBusy,
                                        shape = RoundedCornerShape(999.dp),
                                        border = BorderStroke(1.dp, colors.cardBorder),
                                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                                        modifier = Modifier.heightIn(min = 34.dp)
                                    ) {
                                        Text(
                                            text = "已确认送达",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = colors.inkPrimary,
                                            maxLines = 1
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

    confirmUnknownRetry?.let { target ->
        AlertDialog(
            onDismissRequest = { confirmUnknownRetry = null },
            containerColor = colors.card,
            title = { Text("可能造成重复投递") },
            text = {
                Text("「${target.subject.ifBlank { "(无主题)" }}」在提交结束符后连接中断，服务器可能已接收。请确认已发送文件夹中无此邮件后再重发。")
            },
            confirmButton = {
                Button(
                    onClick = {
                        confirmUnknownRetry = null
                        onRetry(target.id, true)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = colors.rose, contentColor = Color.White),
                    shape = RoundedCornerShape(999.dp)
                ) { Text("仍要重发") }
            },
            dismissButton = {
                TextButton(onClick = { confirmUnknownRetry = null }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun MaintenanceTools(onTokenManager: () -> Unit, onTempMail: () -> Unit, onRules: () -> Unit) {
    val colors = ZmailTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        ZmailGroupTitle("效率工具")
        ZmailLinkGroup {
            ZmailLinkRow(Icons.Default.Key, colors.indigo, "Token 管理", "续期策略、进度与历史", onTokenManager)
            HorizontalDivider(Modifier.padding(start = 64.dp), color = colors.cardBorder)
            ZmailLinkRow(Icons.Rounded.Timer, colors.rose, "临时邮箱", "一次性收信", onTempMail)
            HorizontalDivider(Modifier.padding(start = 64.dp), color = colors.cardBorder)
            ZmailLinkRow(Icons.AutoMirrored.Rounded.AltRoute, colors.primary, "邮件规则与转发", "", onRules)
        }
    }
}

private val MAINT_DATE_FMT = DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.ROOT)
private val MAINT_TIME_SEC_FMT = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss", Locale.ROOT)

private fun formatDate(epochMs: Long): String =
    MAINT_DATE_FMT.format(Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()))

private fun formatDateTimeSec(epochMs: Long): String =
    MAINT_TIME_SEC_FMT.format(Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()))
