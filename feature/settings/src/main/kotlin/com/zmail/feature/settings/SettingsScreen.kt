package com.zmail.feature.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zmail.core.model.RemoteImagePolicy
import com.zmail.core.model.ThemeMode

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel = hiltViewModel()
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val cacheBytes by viewModel.cacheBytes.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current

    var proxyDraft by remember(settings.globalProxyUrl) { mutableStateOf(settings.globalProxyUrl) }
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

    LaunchedEffect(message) {
        val msg = message ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.consumeMessage()
    }

    Scaffold(
        topBar = {
            TopAppBar(title = { Text("设置与存储") })
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Proxy section
            Text("网络与全局代理 (Fail-Closed)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(
                "优先级：账号独立代理 > 三级分组树 > 全局默认。支持 socks5h://user.{mail}:pass@host:port；代理失败绝不静默回退直连。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedTextField(
                value = proxyDraft,
                onValueChange = { proxyDraft = it },
                label = { Text("全局默认代理") },
                placeholder = { Text("留空表示默认直连") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Button(onClick = { viewModel.saveGlobalProxy(proxyDraft) }) {
                Text("保存全局代理")
            }

            HorizontalDivider()

            // Concurrency section
            Text("千号并发限流", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text("全局最大并发连接：${settings.maxGlobalConcurrency}")
            Slider(
                value = settings.maxGlobalConcurrency.toFloat(),
                onValueChange = { viewModel.saveConcurrency(it.toInt(), settings.maxPerBucketConcurrency) },
                valueRange = 2f..24f
            )
            Text("单出口 / 单邮局并发上限：${settings.maxPerBucketConcurrency}")
            Slider(
                value = settings.maxPerBucketConcurrency.toFloat(),
                onValueChange = { viewModel.saveConcurrency(settings.maxGlobalConcurrency, it.toInt()) },
                valueRange = 1f..6f
            )

            HorizontalDivider()

            // Storage & LRU section
            Text("存储与缓存配额", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(
                "当前正文/附件缓存占用：%.2f MB（上限 ${settings.blobCacheQuotaMb} MB）".format(cacheBytes / (1024.0 * 1024.0)),
                style = MaterialTheme.typography.bodyMedium
            )
            Slider(
                value = settings.blobCacheQuotaMb.toFloat(),
                onValueChange = { viewModel.saveQuotaMb((it.toInt() / 50) * 50) },
                valueRange = 100f..2000f
            )
            OutlinedButton(onClick = { viewModel.clearNonP0Cache() }) {
                Text("清理非主力 (P1/P2) 正文缓存")
            }

            HorizontalDivider()

            // Privacy section
            Text("隐私与正文隔离", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text("默认外部图片策略：", style = MaterialTheme.typography.bodySmall)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                RemoteImagePolicy.entries.forEach { policy ->
                    FilterChip(
                        selected = settings.remoteImagePolicy == policy,
                        onClick = { viewModel.setRemoteImagePolicy(policy) },
                        label = { Text(policy.displayName) }
                    )
                }
            }

            HorizontalDivider()

            // Background sync section
            Text("后台周期同步与通知", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("仅同步 P0 主力账号", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "触发本地新邮件通知及通知栏「一键复制验证码」；实际唤醒受 Android 省电调度影响。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = settings.backgroundSyncEnabled,
                    onCheckedChange = { enabled ->
                        viewModel.updateBackgroundSync(context, enabled, settings.backgroundSyncIntervalMinutes)
                    }
                )
            }
            if (settings.backgroundSyncEnabled) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(15, 30, 60).forEach { min ->
                        FilterChip(
                            selected = settings.backgroundSyncIntervalMinutes == min,
                            onClick = { viewModel.updateBackgroundSync(context, true, min) },
                            label = { Text("${min}分钟") }
                        )
                    }
                }
            }

            HorizontalDivider()

            // E2E Encrypted Backup & WebDAV section
            Text("端到端加密备份与 WebDAV", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(
                "仅备份分组、标签、账号配置与别名（不含邮件正文/草稿）。采用 PBKDF2-SHA256 + AES-256-GCM 口令加密。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedTextField(
                value = backupPassphrase,
                onValueChange = { backupPassphrase = it },
                label = { Text("备份加密口令（至少 6 位）") },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("包含密码与 Refresh Token", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                Switch(checked = includeSecrets, onCheckedChange = { includeSecrets = it })
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { exportLauncher.launch("zmail_backup.zmailbak") },
                    enabled = backupPassphrase.length >= 6,
                    modifier = Modifier.weight(1f)
                ) { Text("导出 .zmailbak") }
                OutlinedButton(
                    onClick = { importLauncher.launch(arrayOf("*/*")) },
                    enabled = backupPassphrase.length >= 6,
                    modifier = Modifier.weight(1f)
                ) { Text("导入恢复") }
            }
            OutlinedTextField(
                value = webDavUrl,
                onValueChange = { webDavUrl = it },
                label = { Text("WebDAV 目录 URL") },
                placeholder = { Text("https://dav.jianguoyun.com/dav/zmailBackup") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = webDavUser,
                    onValueChange = { webDavUser = it },
                    label = { Text("WebDAV 用户名") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = webDavPass,
                    onValueChange = { webDavPass = it },
                    label = { Text(if (settings.webDavPasswordCipherBase64.isNotBlank()) "密码（留空保留）" else "密码/应用密码") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { viewModel.saveWebDavConfig(webDavUrl, webDavUser, webDavPass) }) { Text("保存") }
                OutlinedButton(onClick = { viewModel.testWebDav(webDavUrl, webDavUser, webDavPass) }) { Text("测试") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { viewModel.uploadWebDavBackup(backupPassphrase, includeSecrets) },
                    enabled = backupPassphrase.length >= 6 && settings.webDavUrl.isNotBlank(),
                    modifier = Modifier.weight(1f)
                ) { Text("上传备份到云端") }
                OutlinedButton(
                    onClick = { viewModel.restoreLatestFromWebDav(backupPassphrase) },
                    enabled = backupPassphrase.length >= 6 && settings.webDavUrl.isNotBlank(),
                    modifier = Modifier.weight(1f)
                ) { Text("恢复最新备份") }
            }

            HorizontalDivider()

            // Appearance section
            Text("外观主题", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ThemeMode.entries.forEach { mode ->
                    FilterChip(
                        selected = settings.themeMode == mode,
                        onClick = { viewModel.setThemeMode(mode) },
                        label = { Text(mode.displayName) }
                    )
                }
            }

            Spacer(Modifier.height(24.dp))
            Text(
                "zmail · 纯端侧直连 · 零 AI · Android 原生 Kotlin + Jetpack Compose",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
