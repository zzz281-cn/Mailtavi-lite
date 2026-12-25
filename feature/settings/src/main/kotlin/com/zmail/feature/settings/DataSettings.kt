package com.zmail.feature.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zmail.core.designsystem.ZmailCleanTextField
import com.zmail.core.designsystem.ZmailPillBadge
import com.zmail.core.designsystem.ZmailSectionCard
import com.zmail.core.designsystem.ZmailTheme
import com.zmail.core.designsystem.zmailSwitchColors
import com.zmail.core.storage.ZmailSettingsSnapshot

@Composable
internal fun Network(settings: ZmailSettingsSnapshot, viewModel: SettingsViewModel) {
    val colors = ZmailTheme.colors
    var proxyDraft by remember(settings.globalProxyUrl) { mutableStateOf(settings.globalProxyUrl) }
    var revealProxy by remember { mutableStateOf(false) }
    var globalConcurrencyDraft by remember(settings.maxGlobalConcurrency) { mutableFloatStateOf(settings.maxGlobalConcurrency.toFloat()) }
    var perBucketConcurrencyDraft by remember(settings.maxPerBucketConcurrency) { mutableFloatStateOf(settings.maxPerBucketConcurrency.toFloat()) }
    ZmailSectionCard(
        title = "全局代理",
        subtitle = "先使用账号代理，再查找分组代理，最后使用全局代理。连接失败时不会改用直连。"
    ) {
        ZmailCleanTextField(
            value = proxyDraft,
            onValueChange = { proxyDraft = it },
            label = "全局默认代理",
            placeholder = "socks5h://host:port，留空直连",
            visualTransformation = if (revealProxy) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
                TextButton(onClick = { revealProxy = !revealProxy }) {
                    Text(if (revealProxy) "隐藏" else "显示")
                }
            }
        )
        Button(
            onClick = { revealProxy = false; viewModel.saveGlobalProxy(proxyDraft) },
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
    ZmailSectionCard(title = "并发连接") {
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
                valueRange = 1f..32f,
                steps = 30,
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
                    text = "单个代理与邮件服务器",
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
                valueRange = 1f..8f,
                steps = 6,
                colors = SliderDefaults.colors(
                    thumbColor = colors.primary,
                    activeTrackColor = colors.primary,
                    inactiveTrackColor = colors.surfaceSoft
                )
            )
        }
    }
}

@Composable
internal fun CacheSettings(settings: ZmailSettingsSnapshot, viewModel: SettingsViewModel) {
    val colors = ZmailTheme.colors
    val cacheBytes by viewModel.cacheBytes.collectAsStateWithLifecycle()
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
                    text = "缓存上限",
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
                    text = "清理非主力 (P1/P2) 正文缓存",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.inkPrimary
                )
            }
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("清理非主力账号缓存？") },
        text = { Text("清理后，查看这些邮件的正文和附件时需要重新联网下载。") },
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
