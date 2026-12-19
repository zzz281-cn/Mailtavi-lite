package com.zmail.feature.settings

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zmail.core.designsystem.ZmailBrandMark
import com.zmail.core.designsystem.ZmailCleanTextField
import com.zmail.core.designsystem.ZmailFilterPill
import com.zmail.core.designsystem.ZmailPillBadge
import com.zmail.core.designsystem.ZmailSectionCard
import com.zmail.core.designsystem.ZmailSegmentedTabs
import com.zmail.core.designsystem.ZmailTheme
import com.zmail.core.designsystem.zmailSwitchColors
import com.zmail.core.model.RemoteImagePolicy
import com.zmail.core.model.ThemeMode

@Composable
fun SettingsScreen(
    onOpenTempMail: () -> Unit = {},
    onOpenRules: () -> Unit = {},
    viewModel: SettingsViewModel = hiltViewModel()
) {
    val colors = ZmailTheme.colors
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val trustedSenders by viewModel.trustedSenders.collectAsStateWithLifecycle()
    val cacheBytes by viewModel.cacheBytes.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    var showPinDialog by remember { mutableStateOf(false) }
    var pinDraft by remember { mutableStateOf("") }
    var enableLockOnPinSave by remember { mutableStateOf(false) }

    var proxyDraft by remember(settings.globalProxyUrl) { mutableStateOf(settings.globalProxyUrl) }
    var backupPassphrase by remember { mutableStateOf("") }
    var includeSecrets by remember { mutableStateOf(false) }
    var webDavUrl by remember(settings.webDavUrl) { mutableStateOf(settings.webDavUrl) }
    var webDavUser by remember(settings.webDavUsername) { mutableStateOf(settings.webDavUsername) }
    var webDavPass by remember { mutableStateOf("") }
    var globalConcurrencyDraft by remember(settings.maxGlobalConcurrency) { mutableFloatStateOf(settings.maxGlobalConcurrency.toFloat()) }
    var perBucketConcurrencyDraft by remember(settings.maxPerBucketConcurrency) { mutableFloatStateOf(settings.maxPerBucketConcurrency.toFloat()) }
    var quotaMbDraft by remember(settings.blobCacheQuotaMb) { mutableFloatStateOf(settings.blobCacheQuotaMb.toFloat()) }
    var pendingSyncInterval by remember { mutableStateOf<Int?>(null) }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        pendingSyncInterval?.let { interval ->
            viewModel.updateBackgroundSync(context, true, interval)
        }
        pendingSyncInterval = null
    }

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

    LaunchedEffect(message) {
        val msg = message ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.consumeMessage()
    }

    val cacheMb = cacheBytes / (1024.0 * 1024.0)
    val quotaMb = settings.blobCacheQuotaMb.coerceAtLeast(1)
    val cacheRatio = (cacheMb / quotaMb.toDouble()).toFloat().coerceIn(0f, 1f)

    Scaffold(
        containerColor = colors.canvas,
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.canvas)
                .statusBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(bottom = padding.calculateBottomPadding() + 24.dp)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            // Custom Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "设置与存储",
                        style = MaterialTheme.typography.headlineSmall,
                        color = colors.inkPrimary
                    )
                    Text(
                        text = "主题 · 代理策略 · 并发限流 · 端到端备份",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.inkMuted
                    )
                }
                ZmailBrandMark(size = 34.dp)
            }

            // 1. Appearance
            ZmailSectionCard(title = "外观主题") {
                val modes = ThemeMode.entries
                val selectedIdx = modes.indexOf(settings.themeMode).coerceAtLeast(0)
                ZmailSegmentedTabs(
                    tabs = modes.map { it.displayName },
                    selectedIndex = selectedIdx,
                    onSelect = { idx -> viewModel.setThemeMode(modes[idx]) }
                )
            }

            // 1.5 Quick Tools
            ZmailSectionCard(title = "效率工具") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = colors.surfaceSoft,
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
                                Text("一次性收验证码", style = MaterialTheme.typography.labelSmall, color = colors.inkSecondary, maxLines = 1)
                            }
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = colors.surfaceSoft,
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
                                Text("TG · Webhook · 转发", style = MaterialTheme.typography.labelSmall, color = colors.inkSecondary, maxLines = 1)
                            }
                        }
                    }
                }
            }

            // 1.8 Local App Lock
            ZmailSectionCard(
                title = "安全与应用锁",
                subtitle = "支持生物识别（指纹/人脸）与 PBKDF2 哈希 PIN 码回退；锁定时启用防截屏保护。"
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("启用本地应用锁", style = MaterialTheme.typography.bodyMedium, color = colors.inkPrimary)
                        val pinState = if (settings.appLockPinHash.isNotBlank()) "已设置 PIN 码" else "未设置 PIN 码（仅生物识别）"
                        Text(pinState, style = MaterialTheme.typography.bodySmall, color = colors.inkSecondary)
                    }
                    Switch(
                        checked = settings.appLockEnabled,
                        onCheckedChange = { enabled ->
                            if (enabled && settings.appLockPinHash.isBlank()) {
                                pinDraft = ""
                                enableLockOnPinSave = true
                                showPinDialog = true
                            } else {
                                viewModel.setAppLock(enabled, settings.appLockTimeoutSec)
                            }
                        },
                        colors = zmailSwitchColors()
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = {
                            pinDraft = ""
                            enableLockOnPinSave = false
                            showPinDialog = true
                        },
                        shape = RoundedCornerShape(999.dp),
                        border = BorderStroke(1.dp, colors.cardBorder),
                        modifier = Modifier.height(38.dp)
                    ) {
                        Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(
                            if (settings.appLockPinHash.isNotBlank()) "修改 PIN" else "设置 PIN",
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(0 to "立即", 60 to "1 分钟", 300 to "5 分钟").forEach { (sec, label) ->
                            ZmailFilterPill(
                                label = label,
                                selected = settings.appLockTimeoutSec == sec,
                                onClick = { viewModel.setAppLock(settings.appLockEnabled, sec) }
                            )
                        }
                    }
                }
            }

            // 2. Proxy
            ZmailSectionCard(
                title = "网络与全局代理 (Fail-Closed)",
                subtitle = "优先级：账号独立代理 > 三级分组树 > 全局默认。支持 socks5h://user.{mail}:pass@host:port；代理失败绝不静默回退直连。"
            ) {
                ZmailCleanTextField(
                    value = proxyDraft,
                    onValueChange = { proxyDraft = it },
                    label = "全局默认代理",
                    placeholder = "留空表示默认直连"
                )
                Button(
                    onClick = { viewModel.saveGlobalProxy(proxyDraft) },
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.primary,
                        contentColor = colors.onPrimary
                    ),
                    modifier = Modifier.height(40.dp)
                ) {
                    Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("保存全局代理", style = MaterialTheme.typography.labelLarge)
                }
            }

            // 3. Concurrency
            ZmailSectionCard(title = "千号并发限流") {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "全局最大并发连接",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.inkPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        ZmailPillBadge(
                            text = "${globalConcurrencyDraft.toInt()}",
                            containerColor = colors.primarySoft,
                            contentColor = colors.primary
                        )
                    }
                    Slider(
                        value = globalConcurrencyDraft,
                        onValueChange = { globalConcurrencyDraft = it },
                        onValueChangeFinished = {
                            viewModel.saveConcurrency(globalConcurrencyDraft.toInt(), perBucketConcurrencyDraft.toInt())
                        },
                        valueRange = 2f..24f,
                        colors = SliderDefaults.colors(
                            thumbColor = colors.primary,
                            activeTrackColor = colors.primary,
                            inactiveTrackColor = colors.surfaceSoft
                        )
                    )
                }

                HorizontalDivider(color = colors.cardBorder)

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "单出口 / 单邮局并发上限",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.inkPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        ZmailPillBadge(
                            text = "${perBucketConcurrencyDraft.toInt()}",
                            containerColor = colors.primarySoft,
                            contentColor = colors.primary
                        )
                    }
                    Slider(
                        value = perBucketConcurrencyDraft,
                        onValueChange = { perBucketConcurrencyDraft = it },
                        onValueChangeFinished = {
                            viewModel.saveConcurrency(globalConcurrencyDraft.toInt(), perBucketConcurrencyDraft.toInt())
                        },
                        valueRange = 1f..6f,
                        colors = SliderDefaults.colors(
                            thumbColor = colors.primary,
                            activeTrackColor = colors.primary,
                            inactiveTrackColor = colors.surfaceSoft
                        )
                    )
                }
            }

            // 4. Storage & Cache Quota
            ZmailSectionCard(title = "存储与缓存配额") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "正文 / 附件缓存占用",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.inkPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    ZmailPillBadge(
                        text = "%.2f / %d MB".format(cacheMb, settings.blobCacheQuotaMb),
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
                            text = "LRU 缓存配额上限",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.inkSecondary,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "${((quotaMbDraft.toInt() / 50) * 50).coerceAtLeast(100)} MB",
                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                            color = colors.inkPrimary,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Slider(
                        value = quotaMbDraft,
                        onValueChange = { quotaMbDraft = it },
                        onValueChangeFinished = {
                            viewModel.saveQuotaMb(((quotaMbDraft.toInt() / 50) * 50).coerceAtLeast(100))
                        },
                        valueRange = 100f..2000f,
                        colors = SliderDefaults.colors(
                            thumbColor = colors.primary,
                            activeTrackColor = colors.primary,
                            inactiveTrackColor = colors.surfaceSoft
                        )
                    )
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = colors.surfaceSoft,
                    onClick = { viewModel.clearNonP0Cache() }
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
                            text = "清理非主力 (P1/P2) 正文缓存",
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.inkPrimary
                        )
                    }
                }
            }

            // 5. Privacy & Background Sync
            ZmailSectionCard(title = "隐私与后台同步") {
                Text(
                    text = "默认外部图片策略",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.inkPrimary
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    RemoteImagePolicy.entries.forEach { policy ->
                        ZmailFilterPill(
                            label = policy.displayName,
                            selected = settings.remoteImagePolicy == policy,
                            onClick = { viewModel.setRemoteImagePolicy(policy) }
                        )
                    }
                }

                HorizontalDivider(color = colors.cardBorder)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "仅后台同步 P0 主力账号",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.inkPrimary
                        )
                        Text(
                            text = "触发本地新邮件通知及「一键复制验证码」；实际唤醒受 Android 省电调度影响。",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.inkSecondary
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Switch(
                        checked = settings.backgroundSyncEnabled,
                        onCheckedChange = { enabled ->
                            if (enabled &&
                                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                            ) {
                                pendingSyncInterval = settings.backgroundSyncIntervalMinutes
                                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else {
                                viewModel.updateBackgroundSync(context, enabled, settings.backgroundSyncIntervalMinutes)
                            }
                        },
                        colors = zmailSwitchColors()
                    )
                }

                if (settings.backgroundSyncEnabled) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(15, 30, 60).forEach { min ->
                            ZmailFilterPill(
                                label = "${min} 分钟",
                                selected = settings.backgroundSyncIntervalMinutes == min,
                                onClick = { viewModel.updateBackgroundSync(context, true, min) }
                            )
                        }
                    }
                }

                HorizontalDivider(color = colors.cardBorder)
                Text(
                    text = "可信外部图片白名单 (${trustedSenders.size})",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.inkPrimary
                )
                if (trustedSenders.isEmpty()) {
                    Text(
                        text = "暂无条目，可在邮件详情的隐私防护栏一键信任发件人或域名。",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.inkMuted
                    )
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        trustedSenders.forEach { entry ->
                            val label = if (entry.matchType == "DOMAIN") "@${entry.pattern}" else entry.pattern
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = colors.surfaceSoft,
                                border = BorderStroke(1.dp, colors.cardBorder),
                                onClick = { viewModel.removeTrustedSender(entry.id) }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.inkPrimary,
                                        maxLines = 1
                                    )
                                    Icon(
                                        Icons.Default.Close,
                                        contentDescription = "移除",
                                        tint = colors.inkMuted,
                                        modifier = Modifier.size(13.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 6. E2E Encrypted Backup & WebDAV
            ZmailSectionCard(
                title = "端到端加密备份与 WebDAV",
                subtitle = "仅备份分组、标签、账号配置与别名（不含邮件正文/草稿）。采用 PBKDF2-SHA256 + AES-256-GCM 口令加密。"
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
                        text = "包含密码与 Refresh Token",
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
                        onClick = { exportLauncher.launch("zmail_backup.zmailbak") },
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

                HorizontalDivider(color = colors.cardBorder)

                ZmailCleanTextField(
                    value = webDavUrl,
                    onValueChange = { webDavUrl = it },
                    label = "WebDAV 目录 URL",
                    placeholder = "https://dav.jianguoyun.com/dav/zmailBackup"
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

            // Footer
            Text(
                text = "zmail · 纯端侧直连 · 零 AI · Porcelain & Obsidian",
                style = MaterialTheme.typography.labelSmall,
                color = colors.inkMuted,
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .padding(top = 6.dp)
            )
        }
    }

    if (showPinDialog) {
        AlertDialog(
            onDismissRequest = {
                showPinDialog = false
                enableLockOnPinSave = false
            },
            containerColor = colors.card,
            title = { Text("设置应用锁 PIN 码", color = colors.inkPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (enableLockOnPinSave) {
                        Text(
                            text = "请先设置 4–6 位数字 PIN 码以启用本地应用锁",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.inkSecondary
                        )
                    }
                    ZmailCleanTextField(
                        value = pinDraft,
                        onValueChange = { if (it.length <= 6 && it.all(Char::isDigit)) pinDraft = it },
                        label = "4–6 位数字 PIN",
                        visualTransformation = PasswordVisualTransformation()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.setAppLockPin(pinDraft, enableLockAfterSave = enableLockOnPinSave)
                        showPinDialog = false
                        enableLockOnPinSave = false
                    },
                    enabled = pinDraft.length in 4..6,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.primary,
                        contentColor = colors.onPrimary,
                        disabledContainerColor = colors.surfaceSoft,
                        disabledContentColor = colors.inkSecondary
                    )
                ) { Text(if (enableLockOnPinSave) "保存并启用" else "保存") }
            },
            dismissButton = {
                TextButton(onClick = {
                    showPinDialog = false
                    enableLockOnPinSave = false
                }) {
                    Text("取消", color = colors.inkSecondary)
                }
            }
        )
    }
}
