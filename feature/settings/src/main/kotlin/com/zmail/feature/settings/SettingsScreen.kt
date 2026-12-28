package com.zmail.feature.settings

import android.content.pm.PackageManager
import android.Manifest
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.VerticalDivider
import com.zmail.core.designsystem.LocalMailLayout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zmail.core.designsystem.ZmailCircleIconButton
import com.zmail.core.designsystem.ZmailCleanTextField
import com.zmail.core.designsystem.ZmailFilterPill
import com.zmail.core.designsystem.ZmailMessageEffect
import com.zmail.core.designsystem.ZmailSearchPill
import com.zmail.core.designsystem.ZmailSectionCard
import com.zmail.core.designsystem.ZmailSegmentedTabs
import com.zmail.core.designsystem.ZmailSnackbarHost
import com.zmail.core.designsystem.zmailSwitchColors
import com.zmail.core.designsystem.ZmailTheme
import com.zmail.core.designsystem.ZmailTopBar
import com.zmail.core.model.RemoteImagePolicy
import com.zmail.core.model.ThemeMode
import com.zmail.core.storage.ZmailSettingsSnapshot

@Composable
fun SettingsScreen(
    onOpenTempMail: () -> Unit = {},
    onOpenRules: () -> Unit = {},
    viewModel: SettingsViewModel = hiltViewModel()
) {
    val colors = ZmailTheme.colors
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val updates: UpdateViewModel = hiltViewModel()
    var page by rememberSaveable { mutableStateOf(PrefPage.HOME) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    val focus = LocalFocusManager.current
    val homeScroll = rememberScrollState()
    fun closeSearch() {
        focus.clearFocus()
        searching = false
        query = ""
    }
    val dual = LocalMailLayout.current.dualSettings
    val detail = if (dual && page == PrefPage.HOME) PrefPage.APPEARANCE else page
    BackHandler((!dual && page != PrefPage.HOME) || searching) {
        if (dual || page == PrefPage.HOME) closeSearch() else page = PrefPage.HOME
    }
    ZmailMessageEffect(message, snackbarHostState, viewModel::consumeMessage)
    Scaffold(
        containerColor = colors.canvas,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { ZmailSnackbarHost(snackbarHostState) }
    ) { padding ->
        Row(Modifier.fillMaxSize().statusBarsPadding().padding(padding).imePadding()) {
            if (dual || page == PrefPage.HOME) {
                Column(if (dual) Modifier.width((LocalMailLayout.current.content * 0.38f).coerceIn(340f, 396f).dp)
                        else Modifier.fillMaxWidth()) {
                    ZmailTopBar(
                        title = PrefPage.HOME.title,
                        titleContent = if (searching) {
                            { ZmailSearchPill(query, { query = it }, "搜索设置", Modifier.weight(1f)) }
                        } else null
                    ) {
                        ZmailCircleIconButton(if (searching) Icons.Default.Close else Icons.Rounded.Search,
                            if (searching) "关闭搜索" else "搜索设置",
                            { if (searching) closeSearch() else searching = true }, containerColor = colors.card, size = 42.dp)
                    }
                    Column(Modifier.fillMaxWidth().verticalScroll(homeScroll)
                        .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(17.dp)) {
                        val bytes by viewModel.cacheBytes.collectAsStateWithLifecycle()
                        LaunchedEffect(query) { if (searching) homeScroll.scrollTo(0) }
                        SettingsHome(settings, bytes, updates.versionName, query, detail) { target ->
                            focus.clearFocus()
                            when (target) {
                                PrefPage.TEMP -> onOpenTempMail()
                                PrefPage.RULES -> onOpenRules()
                                else -> page = target
                            }
                        }
                    }
                }
            }
            if (dual) VerticalDivider(color = colors.cardBorder)
            if (detail != PrefPage.HOME) {
                Column(Modifier.weight(1f)) {
                    ZmailTopBar(title = detail.title, onBack = if (dual) null else ({ page = PrefPage.HOME }))
                    androidx.compose.runtime.key(detail) {
                        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                            .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
                            verticalArrangement = Arrangement.spacedBy(17.dp)) {
                            when (detail) {
                                PrefPage.APPEARANCE -> Appearance(settings, viewModel)
                                PrefPage.TRANSLATION -> TranslationSettingsSection(settings, viewModel)
                                PrefPage.COMPOSING -> ComposingPreferences(settings, viewModel)
                                PrefPage.SYNC -> BackgroundSync(settings, viewModel)
                                PrefPage.IMAGES -> ImagePrivacy(settings, viewModel)
                                PrefPage.LOCK -> AppLock(settings, viewModel)
                                PrefPage.NETWORK -> Network(settings, viewModel)
                                PrefPage.STORAGE -> CacheSettings(settings, viewModel)
                                PrefPage.BACKUP -> BackupSettings(settings, viewModel)
                                PrefPage.ABOUT -> AboutScreen(updates, settings.updateFeed, viewModel::setUpdateFeed)
                                else -> Unit
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Appearance(settings: ZmailSettingsSnapshot, viewModel: SettingsViewModel) {

    ZmailSectionCard(title = "外观主题") {
        val modes = ThemeMode.entries
        val selectedIdx = modes.indexOf(settings.themeMode).coerceAtLeast(0)
        ZmailSegmentedTabs(
            tabs = modes.map { it.displayName },
            selectedIndex = selectedIdx,
            onSelect = { idx -> viewModel.setThemeMode(modes[idx]) }
        )
    }
    ReaderSize(settings.readerTextZoom, viewModel::setReaderZoom)
}

@Composable
private fun ComposingPreferences(settings: ZmailSettingsSnapshot, viewModel: SettingsViewModel) {
    val options = ZmailSettingsSnapshot.UNDO_SEND_OPTIONS
    val labels = options.map { if (it <= 0) "关闭" else "${it}秒" }
    val selectedIdx = options.indexOf(settings.undoSendWindowSeconds).coerceAtLeast(1)
    ZmailSectionCard(
        title = "发送前撤销窗口",
        subtitle = "仅对手动写信生效。倒计时内不会连接网络或进入发件队列；返回、切后台或进程中止时会安全取消并保留草稿。"
    ) {
        ZmailSegmentedTabs(
            tabs = labels,
            selectedIndex = selectedIdx,
            onSelect = { idx -> viewModel.setUndoSendWindowSeconds(options[idx]) }
        )
    }
}

@Composable
private fun BackgroundSync(settings: ZmailSettingsSnapshot, viewModel: SettingsViewModel) {
    val colors = ZmailTheme.colors
    val context = LocalContext.current
    var pendingSyncInterval by rememberSaveable { mutableStateOf<Int?>(null) }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        pendingSyncInterval?.let { interval ->
            viewModel.updateBackgroundSync(context, true, interval)
        }
        pendingSyncInterval = null
    }
    NotificationLink()
    ZmailSectionCard(title = "后台同步", subtitle = "仅同步主要账号，实际时间由 Android 调度。") {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "自动收取新邮件",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.inkPrimary
                )
                Text(
                    text = "开启后可接收邮件通知，快速复制验证码。",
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
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(15, 30, 60, 120, 240).forEach { min ->
                    ZmailFilterPill(
                        label = "${min} 分钟",
                        selected = settings.backgroundSyncIntervalMinutes == min,
                        onClick = { viewModel.updateBackgroundSync(context, true, min) }
                    )
                }
            }
        }
    }
}

@Composable
private fun ImagePrivacy(settings: ZmailSettingsSnapshot, viewModel: SettingsViewModel) {
    val colors = ZmailTheme.colors
    val trustedSenders by viewModel.trustedSenders.collectAsStateWithLifecycle()
    ZmailSectionCard(title = "外部图片", subtitle = "外部图片可能让发件人知道你已打开邮件。") {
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
}

@Composable
private fun AppLock(settings: ZmailSettingsSnapshot, viewModel: SettingsViewModel) {
    val colors = ZmailTheme.colors
    var showPinDialog by remember { mutableStateOf(false) }
    var pinDraft by remember { mutableStateOf("") }
    var enableLockOnPinSave by remember { mutableStateOf(false) }
    ZmailSectionCard(
        title = "安全与应用锁",
        subtitle = "使用指纹、面容或 PIN 解锁。下方时间决定切到后台多久后上锁。"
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
