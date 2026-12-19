package com.zmail.feature.maintenance

import android.content.ClipData
import android.content.ClipboardManager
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.MarkEmailRead
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zmail.core.designsystem.ZmailCircleIconButton
import com.zmail.core.designsystem.ZmailCleanTextField
import com.zmail.core.designsystem.ZmailEmptyState
import com.zmail.core.designsystem.ZmailFilterPill
import com.zmail.core.designsystem.ZmailOtpCapsule
import com.zmail.core.designsystem.ZmailPillBadge
import com.zmail.core.designsystem.ZmailSectionCard
import com.zmail.core.designsystem.ZmailTheme
import com.zmail.core.storage.TempMessageEntity
import com.zmail.core.sync.TempMailProvider
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun TempMailScreen(
    onBack: () -> Unit,
    viewModel: TempMailViewModel = hiltViewModel()
) {
    val colors = ZmailTheme.colors
    val mailboxes by viewModel.mailboxes.collectAsStateWithLifecycle()
    val selectedId by viewModel.selectedMailboxId.collectAsStateWithLifecycle()
    val messages by viewModel.messages.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val statusMessage by viewModel.statusMessage.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()
    val context = LocalContext.current

    var selectedProvider by remember { mutableStateOf(TempMailProvider.GPTMAIL) }
    var customUrl by remember { mutableStateOf("") }
    var secretInput by remember { mutableStateOf("") }
    var readingMessage by remember { mutableStateOf<TempMessageEntity?>(null) }
    var showGenerator by remember { mutableStateOf(false) }

    LaunchedEffect(mailboxes) {
        viewModel.ensureSelection(mailboxes)
        if (mailboxes.isEmpty()) showGenerator = true
    }

    LaunchedEffect(statusMessage) {
        val msg = statusMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.consumeMessage()
    }

    val activeBox = mailboxes.firstOrNull { it.id == selectedId }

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
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                ZmailCircleIconButton(
                    icon = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "返回",
                    onClick = onBack,
                    containerColor = colors.card
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text("临时邮箱", style = MaterialTheme.typography.titleLarge, color = colors.inkPrimary)
                    Text("一次性收信与秒取验证码 · 不污染主力账号库", style = MaterialTheme.typography.labelSmall, color = colors.inkMuted)
                }
                if (mailboxes.isNotEmpty()) {
                    ZmailCircleIconButton(
                        icon = Icons.Default.Add,
                        contentDescription = "新建临时邮箱",
                        onClick = { showGenerator = !showGenerator },
                        containerColor = if (showGenerator) colors.primarySoft else colors.card,
                        tint = if (showGenerator) colors.primary else colors.inkPrimary
                    )
                }
                ZmailCircleIconButton(
                    icon = Icons.Default.Refresh,
                    contentDescription = "刷新",
                    onClick = { viewModel.refreshSelected() },
                    enabled = activeBox != null && !busy,
                    containerColor = colors.card
                )
            }

            if (busy) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 2.dp)
                        .clip(RoundedCornerShape(999.dp)),
                    color = colors.primary,
                    trackColor = colors.primarySoft
                )
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (showGenerator || mailboxes.isEmpty()) {
                    item {
                        ZmailSectionCard(
                            title = "生成新临时邮箱",
                            subtitle = "全部请求严格走全局代理设置（Fail-Closed）"
                        ) {
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                TempMailProvider.entries.forEach { p ->
                                    ZmailFilterPill(
                                        label = p.displayName,
                                        selected = selectedProvider == p,
                                        onClick = { selectedProvider = p }
                                    )
                                }
                            }
                            ZmailCleanTextField(
                                value = customUrl,
                                onValueChange = { customUrl = it },
                                label = if (selectedProvider == TempMailProvider.CLOUDFLARE) "Worker 地址（必填）" else "自定义 API 地址（可选）",
                                placeholder = selectedProvider.defaultBaseUrl.ifBlank { "https://temp-mail.example.workers.dev" }
                            )
                            if (selectedProvider != TempMailProvider.DUCKMAIL) {
                                ZmailCleanTextField(
                                    value = secretInput,
                                    onValueChange = { secretInput = it },
                                    label = if (selectedProvider == TempMailProvider.CLOUDFLARE) "Admin 密码（可选）" else "X-API-Key（可选）",
                                    visualTransformation = PasswordVisualTransformation()
                                )
                            }
                            Button(
                                onClick = {
                                    viewModel.createMailbox(selectedProvider, customUrl, secretInput)
                                    showGenerator = false
                                },
                                enabled = !busy && (selectedProvider != TempMailProvider.CLOUDFLARE || customUrl.isNotBlank()),
                                shape = RoundedCornerShape(999.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = colors.primary,
                                    contentColor = colors.onPrimary,
                                    disabledContainerColor = colors.surfaceSoft,
                                    disabledContentColor = colors.inkSecondary
                                ),
                                modifier = Modifier.fillMaxWidth().height(42.dp)
                            ) {
                                Text("一键生成临时邮箱", style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }

                if (mailboxes.isEmpty()) {
                    item {
                        ZmailSectionCard(title = "使用说明") {
                            listOf(
                                "1" to "选择服务商并一键生成一次性地址",
                                "2" to "复制地址用于注册或接收登录验证码",
                                "3" to "刷新自动提取验证码，用完即删不污染主账号库"
                            ).forEach { (step, desc) ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    ZmailPillBadge(
                                        text = step,
                                        containerColor = colors.primarySoft,
                                        contentColor = colors.primary
                                    )
                                    Text(
                                        text = desc,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.inkSecondary
                                    )
                                }
                            }
                        }
                    }
                }

                if (mailboxes.isNotEmpty()) {
                    item {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            mailboxes.forEach { box ->
                                ZmailFilterPill(
                                    label = box.address.substringBefore('@').take(12) + " (${TempMailProvider.fromName(box.provider).displayName})",
                                    selected = box.id == selectedId,
                                    onClick = { viewModel.selectMailbox(box.id) }
                                )
                            }
                        }
                    }
                }

                if (activeBox != null) {
                    item {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(18.dp),
                            color = colors.primarySoft,
                            border = BorderStroke(1.dp, colors.primary.copy(alpha = 0.25f))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    ZmailPillBadge(
                                        text = TempMailProvider.fromName(activeBox.provider).displayName,
                                        containerColor = colors.card,
                                        contentColor = colors.primary
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = activeBox.address,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = colors.inkPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                ZmailCircleIconButton(
                                    icon = Icons.Default.ContentCopy,
                                    contentDescription = "复制邮箱",
                                    onClick = {
                                        val cm = context.getSystemService(ClipboardManager::class.java)
                                        cm?.setPrimaryClip(ClipData.newPlainText("临时邮箱", activeBox.address))
                                        coroutineScope.launch { snackbarHostState.showSnackbar("已复制：${activeBox.address}") }
                                    },
                                    containerColor = colors.primary,
                                    tint = colors.onPrimary
                                )
                                ZmailCircleIconButton(
                                    icon = Icons.Default.DeleteOutline,
                                    contentDescription = "删除邮箱",
                                    onClick = { viewModel.deleteMailbox(activeBox.id) },
                                    containerColor = colors.card,
                                    tint = colors.rose
                                )
                            }
                        }
                    }
                }

                if (activeBox != null && messages.isEmpty()) {
                    item {
                        ZmailEmptyState(
                            icon = Icons.Default.MarkEmailRead,
                            title = "暂无临时邮件",
                            subtitle = "复制上方邮箱去接收验证码，然后点击右上角刷新",
                            modifier = Modifier.padding(vertical = 36.dp)
                        )
                    }
                } else {
                    items(messages, key = { it.id }) { msg ->
                        val preview = remember(msg.id) { viewModel.safePreviewText(msg).take(140) }
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp),
                            color = colors.card,
                            border = BorderStroke(1.dp, colors.cardBorder),
                            onClick = { readingMessage = msg }
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = msg.fromAddr.ifBlank { "未知发件人" },
                                        style = MaterialTheme.typography.labelMedium,
                                        color = colors.inkSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = formatTempTime(msg.receivedAt),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.inkMuted
                                    )
                                }
                                Text(
                                    text = msg.subject.ifBlank { "(无主题)" },
                                    style = MaterialTheme.typography.titleSmall,
                                    color = colors.inkPrimary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (preview.isNotBlank()) {
                                    Text(
                                        text = preview,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.inkSecondary,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (!msg.extractedOtp.isNullOrBlank()) {
                                    Spacer(Modifier.height(2.dp))
                                    ZmailOtpCapsule(
                                        code = msg.extractedOtp!!,
                                        onClick = {
                                            val cm = context.getSystemService(ClipboardManager::class.java)
                                            cm?.setPrimaryClip(ClipData.newPlainText("验证码", msg.extractedOtp))
                                            coroutineScope.launch { snackbarHostState.showSnackbar("已复制验证码：${msg.extractedOtp}") }
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    readingMessage?.let { msg ->
        val safeText = remember(msg.id) { viewModel.safePreviewText(msg).ifBlank { "(空正文)" } }
        AlertDialog(
            onDismissRequest = { readingMessage = null },
            containerColor = colors.card,
            title = { Text(msg.subject.ifBlank { "(无主题)" }, style = MaterialTheme.typography.titleMedium) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("发件：${msg.fromAddr}", style = MaterialTheme.typography.labelSmall, color = colors.inkSecondary)
                    if (!msg.extractedOtp.isNullOrBlank()) {
                        ZmailOtpCapsule(
                            code = msg.extractedOtp!!,
                            prominent = true,
                            onClick = {
                                val cm = context.getSystemService(ClipboardManager::class.java)
                                cm?.setPrimaryClip(ClipData.newPlainText("验证码", msg.extractedOtp))
                                coroutineScope.launch { snackbarHostState.showSnackbar("已复制验证码：${msg.extractedOtp}") }
                            }
                        )
                    }
                    Text(safeText, style = MaterialTheme.typography.bodySmall, color = colors.inkPrimary)
                }
            },
            confirmButton = {
                TextButton(onClick = { readingMessage = null }) { Text("关闭") }
            }
        )
    }
}

private fun formatTempTime(epochMs: Long): String =
    SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(epochMs))
