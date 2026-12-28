package com.zmail.feature.settings

import android.content.ClipboardManager
import android.content.ClipData
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zmail.core.designsystem.*

private fun formatSize(bytes: Long) = String.format(java.util.Locale.ROOT, "%.1f MiB", bytes / 1048576.0)

@Composable
internal fun AboutScreen(updates: UpdateViewModel, feed: String, saveFeed: (String) -> Unit) {
    val c = ZmailTheme.colors
    val ctx = LocalContext.current
    val state by updates.state.collectAsStateWithLifecycle()
    val busy = state is UpdateState.Busy
    var editing by remember { mutableStateOf(false) }
    val apkType = "application/vnd.android.package-archive"
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(updates::openLocal)
    }
    val debug = ctx.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
    val channel = if (debug) "调试版" else "正式构建"
    val packageUri = Uri.parse("package:${ctx.packageName}")
    fun launch(intent: Intent) {
        runCatching { ctx.startActivity(intent) }.onFailure {
            Toast.makeText(ctx, "无法打开系统页面，请检查设备设置", Toast.LENGTH_LONG).show()
        }
    }
    BrandPanel(updates.versionName)
    ZmailSectionCard(title = "版本升级") {
        when (val result = state) {
            UpdateState.Idle -> Text(
                if (feed.isBlank()) "默认更新源  ·  GitHub Releases（点击检查更新即可获取新版）"
                else "更新源  ·  ${Uri.parse(feed).host}",
                color = c.inkSecondary,
                style = MaterialTheme.typography.bodyMedium
            )
            is UpdateState.Busy -> {
                Text(result.message, color = c.primary)
                val total = result.total
                if (total != null && total > 0) {
                    val fraction = result.bytes.toFloat() / total
                    LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                    Text("${result.bytes * 100 / total}% · ${formatSize(result.bytes)} / ${formatSize(total)}",
                        style = MaterialTheme.typography.bodySmall, color = c.inkSecondary)
                } else {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (result.bytes > 0) Text("已读取 ${formatSize(result.bytes)}", color = c.inkSecondary)
                }
                TextButton(onClick = updates::cancel) { Text("取消") }
            }
            is UpdateState.Notice -> Text(result.message, color = c.inkPrimary)
            is UpdateState.Available -> {
                val release = result.release
                val versionLabel = if (release.code != null) "${release.name} (${release.code})" else release.name
                Text("发现新版本 $versionLabel", color = c.primary, style = MaterialTheme.typography.titleMedium)
                Text("下载自 ${Uri.parse(release.url).host}", color = c.inkSecondary, style = MaterialTheme.typography.bodySmall)
                result.error?.let { Text(it, color = c.rose) }
                val canVerify = release.digest != null || release.sha256Url != null
                if (!canVerify) Text("发布者未提供 SHA-256 校验值，已暂停在线下载。", color = c.rose)
                if (canVerify) {
                    Button(onClick = { updates.download(release) }, modifier = Modifier.fillMaxWidth()) {
                        Text(if (result.error != null) "重新下载" else "下载并校验" + release.size?.let { " · ${formatSize(it)}" }.orEmpty())
                    }
                }
                if (!canVerify || result.error != null) {
                    TextButton(onClick = { updates.check(feed) }) { Text("重新检查更新") }
                }
                if (release.notes.isNotBlank()) {
                    var expanded by remember(release) { mutableStateOf(false) }
                    var canExpand by remember(release) { mutableStateOf(false) }
                    Text(
                        release.notes, color = c.inkSecondary, maxLines = if (expanded) Int.MAX_VALUE else 4,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        onTextLayout = { if (!expanded) canExpand = it.hasVisualOverflow }
                    )
                    if (canExpand || expanded) {
                        TextButton(onClick = { expanded = !expanded }) {
                            Text(if (expanded) "收起说明" else "展开更新说明")
                        }
                    }
                }
            }
            is UpdateState.Ready -> {
                Text("可以升级到 ${result.name} (${result.code})", color = c.primary, style = MaterialTheme.typography.titleMedium)
                Text("已核对包名、签名和版本号。安装需要 Android 系统确认。", color = c.inkSecondary)
                var allowed by remember { mutableStateOf(ctx.packageManager.canRequestPackageInstalls()) }
                androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
                    allowed = ctx.packageManager.canRequestPackageInstalls()
                    onPauseOrDispose {}
                }
                Button(modifier = Modifier.fillMaxWidth(), onClick = {
                    if (!ctx.packageManager.canRequestPackageInstalls()) {
                        launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, packageUri))
                    } else if (result.file.exists()) {
                        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", result.file)
                        launch(Intent(Intent.ACTION_VIEW).setDataAndType(uri, apkType)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                    } else {
                        updates.reset()
                        Toast.makeText(ctx, "安装包已过期，请重新选择", Toast.LENGTH_SHORT).show()
                    }
                }) { Text(if (allowed) "交给系统安装" else "前往系统允许安装") }
            }
        }
        if (!busy) {
            if (state !is UpdateState.Ready && state !is UpdateState.Available) {
                Button(onClick = { updates.check(feed) },
                    modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.SystemUpdate, null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(7.dp))
                    Text("检查更新")
                }
            }
            OutlinedButton(onClick = { files.launch(arrayOf(apkType, "application/octet-stream")) },
                modifier = Modifier.fillMaxWidth()) { Text("选择本地 APK") }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = { editing = true }) { Text("设置更新源") }
                if (state !is UpdateState.Idle) TextButton(onClick = updates::reset) { Text("返回版本信息") }
            }
        }
    }
    ZmailSectionCard(title = "关于 Mailtavi lite") {
        val items = listOf("当前版本" to "${updates.versionName} (${updates.versionCode})",
            "构建类型" to channel, "应用包名" to ctx.packageName, "运行环境" to "Android ${Build.VERSION.RELEASE} · API ${Build.VERSION.SDK_INT}")
        items.forEach { (label, value) ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(label, color = c.inkSecondary, style = MaterialTheme.typography.bodyMedium)
                Text(value, color = c.inkPrimary, style = MaterialTheme.typography.bodyMedium)
            }
        }
        HorizontalDivider(color = c.cardBorder)
        TextButton(onClick = {
            val text = items.joinToString("\n") { "${it.first}  ${it.second}" }
            ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Mailtavi lite", text))
            if (Build.VERSION.SDK_INT < 33) Toast.makeText(ctx, "版本信息已复制", Toast.LENGTH_SHORT).show()
        }) {
            Icon(Icons.Rounded.ContentCopy, null, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(8.dp))
            Text("复制版本信息")
        }
    }
    ZmailLinkGroup {
        ZmailLinkRow(Icons.Rounded.Settings, c.primary, "系统应用信息", "") {
            launch(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri))
        }
    }
    if (editing) {
        var draft by remember { mutableStateOf(feed) }
        var error by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { editing = false },
            title = { Text("在线更新源") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("留空时默认检查 GitHub Releases；也可填写自定义 HTTPS 版本清单（version.json）地址。仅在你检查更新时连接。")
                    ZmailCleanTextField(value = draft, onValueChange = { draft = it; error = null },
                        label = "版本清单地址（可选）", placeholder = "留空默认 GitHub Releases")
                    error?.let { Text(it, color = c.rose) }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val url = try {
                        if (draft.isBlank()) "" else UpdatePolicy.https(draft)
                    } catch (e: IllegalArgumentException) {
                        error = e.message
                        return@TextButton
                    }
                    updates.reset()
                    saveFeed(url)
                    editing = false
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { editing = false }) { Text("取消") } }
        )
    }
}
