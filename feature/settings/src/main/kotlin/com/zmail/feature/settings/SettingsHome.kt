package com.zmail.feature.settings

import com.zmail.core.model.formatMailSize
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.automirrored.rounded.AltRoute
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ScheduleSend
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import com.zmail.core.designsystem.*
import com.zmail.core.storage.ZmailSettingsSnapshot

internal enum class PrefPage(val title: String, val keywords: String = "") {
    HOME("设置"),
    APPEARANCE("外观与阅读", "主题 字体 字号 缩放 深色 浅色 夜间"),
    TRANSLATION("语言与翻译", "翻译 离线 ML Kit AI 双语 语言包 缓存 隐私"),
    COMPOSING("写信与发送", "撤销 发送 延迟 倒计时 防误发"),
    SYNC("同步与通知", "推送 后台 间隔 主要 提醒"),
    LOCK("应用锁", "密码 PIN 指纹 安全 生物识别 锁定"),
    IMAGES("图片与隐私", "白名单 远程 外部图片 信任"),
    NETWORK("网络与代理", "并发 限流 socks5 HTTP 全局"),
    STORAGE("存储与缓存", "附件 正文 清理 空间 配额"),
    BACKUP("备份与恢复", "导出 导入 WebDAV 加密 还原"),
    RULES("邮件规则与转发", "自动化 过滤 Telegram Webhook"),
    TEMP("临时邮箱", "验证码 一次性"),
    ABOUT("关于与升级", "版本 更新 检查更新 下载 APK Mailtavi lite")
}

@Composable
internal fun BrandPanel(version: String, onOpen: (() -> Unit)? = null) {
    ZmailBrandPanel("Mailtavi lite", "版本 $version", action = "关于与升级", onClick = onOpen)
}

@Composable
internal fun SettingsHome(
    settings: ZmailSettingsSnapshot,
    cacheBytes: Long,
    version: String,
    query: String,
    selected: PrefPage,
    open: (PrefPage) -> Unit
) {
    val c = ZmailTheme.colors
    val sections = listOf(
        "使用偏好" to listOf(PrefPage.APPEARANCE, PrefPage.TRANSLATION, PrefPage.COMPOSING, PrefPage.SYNC, PrefPage.LOCK, PrefPage.IMAGES),
        "数据与连接" to listOf(PrefPage.NETWORK, PrefPage.STORAGE, PrefPage.BACKUP),
        "效率工具" to listOf(PrefPage.RULES, PrefPage.TEMP)
    )
    fun matches(page: PrefPage) = (page.title + " " + page.keywords).contains(query.trim(), ignoreCase = true)
    val about = matches(PrefPage.ABOUT)
    if (about) BrandPanel(version) { open(PrefPage.ABOUT) }
    if (!about && sections.none { it.second.any(::matches) }) {
        Text("未找到相关设置，试试「通知」或「备份」", color = c.inkSecondary)
    }
    sections.forEach { (name, entries) ->
        val shown = entries.filter(::matches)
        if (shown.isEmpty()) return@forEach
        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
            ZmailGroupTitle(name)
            ZmailLinkGroup {
                shown.forEachIndexed { index, page ->
                    if (index > 0) HorizontalDivider(Modifier.padding(start = 64.dp), color = c.cardBorder)
                    val (icon, tint, value) = when (page) {
                        PrefPage.APPEARANCE -> Triple(Icons.Rounded.Palette, c.indigo, settings.themeMode.displayName)
                        PrefPage.TRANSLATION -> Triple(Icons.Rounded.Translate, c.primary, settings.translationEngine.shortName)
                        PrefPage.COMPOSING -> Triple(
                            Icons.AutoMirrored.Rounded.ScheduleSend,
                            c.primary,
                            if (settings.undoSendWindowSeconds <= 0) "关闭" else "${settings.undoSendWindowSeconds} 秒"
                        )
                        PrefPage.SYNC -> Triple(Icons.Rounded.Notifications, c.primary,
                            if (settings.backgroundSyncEnabled) "每 ${settings.backgroundSyncIntervalMinutes} 分钟" else "后台关闭")
                        PrefPage.LOCK -> Triple(Icons.Rounded.Lock, c.emerald, if (settings.appLockEnabled) "已开启" else "未开启")
                        PrefPage.IMAGES -> Triple(Icons.Rounded.Image, c.amber, settings.remoteImagePolicy.displayName)
                        PrefPage.NETWORK -> Triple(Icons.Rounded.Public, c.primary, if (settings.globalProxyUrl.isBlank()) "默认直连" else "已配置代理")
                        PrefPage.STORAGE -> Triple(Icons.Rounded.Storage, c.indigo, formatMailSize(cacheBytes))
                        PrefPage.BACKUP -> Triple(Icons.Rounded.CloudUpload, c.emerald, "本地 / WebDAV")
                        PrefPage.RULES -> Triple(Icons.AutoMirrored.Rounded.AltRoute, c.primary, "")
                        PrefPage.TEMP -> Triple(Icons.Rounded.Timer, c.rose, "")
                        else -> return@forEachIndexed
                    }
                    Box(Modifier.background(if (selected == page) c.primarySoft else Color.Transparent)) {
                        ZmailLinkRow(icon, tint, page.title, value) { open(page) }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ReaderSize(zoom: Int, change: (Int) -> Unit) {
    val c = ZmailTheme.colors
    ZmailSectionCard(title = "邮件正文字号") {
        val sizes = listOf(85, 100, 115, 130)
        ZmailSegmentedTabs(listOf("小", "标准", "大", "特大"),
            sizes.indexOf(zoom), { change(sizes[it]) })
        Column(Modifier.fillMaxWidth().background(c.surfaceSoft, RoundedCornerShape(14.dp)).padding(16.dp)) {
            Text("预览  ·  $zoom%", color = c.primary, style = MaterialTheme.typography.labelMedium)
            Spacer(Modifier.height(8.dp))
            Text("周末的读书会改在下午三点，记得带上你最喜欢的那本书。", color = c.inkPrimary,
                fontSize = mailBodyTextSize(zoom), lineHeight = 1.65.em)
        }
    }
}

@Composable
internal fun NotificationLink() {
    val context = LocalContext.current
    val c = ZmailTheme.colors
    val manager = context.getSystemService(android.app.NotificationManager::class.java)
    var enabled by remember { mutableStateOf(manager.areNotificationsEnabled()) }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        enabled = manager.areNotificationsEnabled()
        onPauseOrDispose {}
    }
    ZmailLinkGroup {
        ZmailLinkRow(Icons.Rounded.NotificationsActive, c.primary, "系统通知设置", if (enabled) "已允许" else "未允许") {
            val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            runCatching { context.startActivity(intent) }.onFailure {
                context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
            }
        }
    }
}
