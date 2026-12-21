package com.zmail.feature.maintenance

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zmail.core.designsystem.ZmailCardShape
import com.zmail.core.designsystem.ZmailCleanTextField
import com.zmail.core.designsystem.ZmailEmptyState
import com.zmail.core.designsystem.ZmailFilterPill
import com.zmail.core.designsystem.ZmailIconTile
import com.zmail.core.designsystem.ZmailMessageEffect
import com.zmail.core.designsystem.ZmailPillBadge
import com.zmail.core.designsystem.ZmailSegmentedTabs
import com.zmail.core.designsystem.ZmailSnackbarHost
import com.zmail.core.designsystem.zmailSwitchColors
import com.zmail.core.designsystem.ZmailTheme
import com.zmail.core.designsystem.ZmailTopBar
import com.zmail.core.sync.MailRuleAction

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MailRulesScreen(
    onBack: () -> Unit,
    viewModel: MailRulesViewModel = hiltViewModel()
) {
    val colors = ZmailTheme.colors
    val rules by viewModel.rules.collectAsStateWithLifecycle()
    val accounts by viewModel.accounts.collectAsStateWithLifecycle()
    val accountEmailById = remember(accounts) { accounts.associate { it.id to it.email } }
    val message by viewModel.message.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var showCreateSheet by remember { mutableStateOf(false) }

    ZmailMessageEffect(message, snackbarHostState, viewModel::consumeMessage)

    Scaffold(
        containerColor = colors.canvas,
        floatingActionButton = {
            if (rules.isNotEmpty()) {
                FloatingActionButton(
                    onClick = { showCreateSheet = true },
                    containerColor = colors.primary,
                    contentColor = colors.onPrimary,
                    shape = RoundedCornerShape(18.dp),
                    elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 4.dp)
                ) {
                    Icon(Icons.Default.Add, contentDescription = "新建规则")
                }
            }
        },
        snackbarHost = { ZmailSnackbarHost(snackbarHostState) }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.canvas)
                .statusBarsPadding()
                .padding(bottom = padding.calculateBottomPadding())
        ) {
            ZmailTopBar("邮件规则与转发", onBack = onBack)

            if (rules.isEmpty()) {
                ZmailEmptyState(
                    icon = Icons.Default.NotificationsActive,
                    title = "还没有邮件规则",
                    subtitle = "按发件人、主题或验证码筛选新邮件，再自动推送或转发。",
                    actions = {
                        Button(
                            onClick = { showCreateSheet = true },
                            shape = RoundedCornerShape(999.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = colors.primary)
                        ) { Text("新建规则") }
                    }
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 92.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(rules, key = { it.id }) { rule ->
                        val action = MailRuleAction.fromName(rule.actionType)
                        val (badgeBg, badgeFg) = when (action) {
                            MailRuleAction.TELEGRAM -> colors.primarySoft to colors.primary
                            MailRuleAction.WEBHOOK -> colors.indigoSoft to colors.indigo
                            MailRuleAction.FORWARD -> colors.emeraldSoft to colors.emerald
                        }
                        val conditions = buildList {
                            if (rule.senderContains.isNotBlank()) add("发件含 ${rule.senderContains}")
                            if (rule.subjectContains.isNotBlank()) add("主题含 ${rule.subjectContains}")
                            if (rule.requireOtpOnly) add("仅含验证码")
                        }.joinToString(" · ").ifBlank { "所有新邮件" }

                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = ZmailCardShape,
                            color = colors.card
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    ZmailIconTile(Icons.Default.NotificationsActive, badgeFg)
                                    Text(
                                        text = rule.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = colors.inkPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    ZmailPillBadge(action.displayName, badgeBg, badgeFg)
                                    Switch(
                                        checked = rule.enabled,
                                        onCheckedChange = { viewModel.toggleRule(rule.id, it) },
                                        colors = zmailSwitchColors()
                                    )
                                }
                                Text(
                                    text = "条件：$conditions",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.inkSecondary
                                )
                                Text(
                                    text = "目标：${rule.target}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.inkMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    if (rule.accountId != null) {
                                        ZmailPillBadge(
                                            text = accountEmailById[rule.accountId] ?: "账号 #${rule.accountId}",
                                            containerColor = colors.primarySoft,
                                            contentColor = colors.primary
                                        )
                                    }
                                    ZmailPillBadge(
                                        text = "已触发 ${rule.triggerCount} 次",
                                        containerColor = colors.surfaceSoft,
                                        contentColor = colors.inkSecondary
                                    )
                                    Spacer(Modifier.weight(1f))
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = colors.primarySoft,
                                        onClick = { viewModel.testRule(rule) }
                                    ) {
                                        Text(
                                            text = "测试",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = colors.primary,
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                                        )
                                    }
                                    IconButton(onClick = { viewModel.deleteRule(rule.id) }) {
                                        Icon(
                                            Icons.Default.DeleteOutline,
                                            contentDescription = "删除规则",
                                            tint = colors.rose,
                                            modifier = Modifier.size(20.dp)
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

    if (showCreateSheet) {
        var name by remember { mutableStateOf("") }
        var selectedAccountId by remember { mutableStateOf<Long?>(null) }
        var senderKw by remember { mutableStateOf("") }
        var subjectKw by remember { mutableStateOf("") }
        var otpOnly by remember { mutableStateOf(true) }
        var actionIdx by remember { mutableIntStateOf(0) }
        var target by remember { mutableStateOf("") }
        var secret by remember { mutableStateOf("") }
        val actions = MailRuleAction.entries
        val currentAction = actions[actionIdx]

        ModalBottomSheet(
            onDismissRequest = { showCreateSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = colors.card
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .imePadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("新建推送 / 转发规则", style = MaterialTheme.typography.titleLarge, color = colors.inkPrimary)
                ZmailSegmentedTabs(
                    tabs = actions.map { it.displayName },
                    selectedIndex = actionIdx,
                    onSelect = { actionIdx = it }
                )
                ZmailCleanTextField(value = name, onValueChange = { name = it }, label = "规则名称", placeholder = "如：GitHub 验证码推 TG")
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("作用账号范围", style = MaterialTheme.typography.labelMedium, color = colors.inkSecondary)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ZmailFilterPill(
                            label = "全部账号",
                            selected = selectedAccountId == null,
                            onClick = { selectedAccountId = null }
                        )
                        accounts.forEach { acc ->
                            ZmailFilterPill(
                                label = acc.email,
                                selected = selectedAccountId == acc.id,
                                onClick = { selectedAccountId = acc.id }
                            )
                        }
                    }
                }
                ZmailCleanTextField(value = senderKw, onValueChange = { senderKw = it }, label = "发件人包含（可选）", placeholder = "github.com")
                ZmailCleanTextField(value = subjectKw, onValueChange = { subjectKw = it }, label = "主题包含（可选）", placeholder = "验证码")
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("仅当识别到验证码时触发", style = MaterialTheme.typography.bodyMedium, color = colors.inkPrimary, modifier = Modifier.weight(1f))
                    Switch(
                        checked = otpOnly,
                        onCheckedChange = { otpOnly = it },
                        colors = zmailSwitchColors()
                    )
                }
                ZmailCleanTextField(
                    value = target,
                    onValueChange = { target = it },
                    label = when (currentAction) {
                        MailRuleAction.TELEGRAM -> "Telegram Chat ID"
                        MailRuleAction.WEBHOOK -> "Webhook URL (飞书/钉钉/企微/自定义)"
                        MailRuleAction.FORWARD -> "转发目标邮箱"
                    },
                    placeholder = when (currentAction) {
                        MailRuleAction.TELEGRAM -> "123456789"
                        MailRuleAction.WEBHOOK -> "https://open.feishu.cn/open-apis/bot/v2/hook/..."
                        MailRuleAction.FORWARD -> "main@gmail.com"
                    }
                )
                if (currentAction != MailRuleAction.FORWARD) {
                    ZmailCleanTextField(
                        value = secret,
                        onValueChange = { secret = it },
                        label = if (currentAction == MailRuleAction.TELEGRAM) "Telegram Bot Token（Tink 加密存储）" else "Bearer Secret（可选，加密存储）",
                        visualTransformation = PasswordVisualTransformation()
                    )
                }
                Spacer(Modifier.height(4.dp))
                val canSave = target.isNotBlank() && (currentAction != MailRuleAction.TELEGRAM || secret.isNotBlank())
                val helperHint = when {
                    canSave -> null
                    currentAction == MailRuleAction.TELEGRAM -> "请填写 Telegram Chat ID 与 Bot Token"
                    currentAction == MailRuleAction.WEBHOOK -> "请填写 Webhook URL"
                    else -> "请填写转发目标邮箱"
                }
                if (helperHint != null) {
                    Text(
                        text = helperHint,
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.inkSecondary
                    )
                }
                Button(
                    onClick = {
                        val saved = viewModel.createRule(
                            name = name,
                            accountId = selectedAccountId,
                            senderContains = senderKw,
                            subjectContains = subjectKw,
                            requireOtpOnly = otpOnly,
                            action = currentAction,
                            target = target,
                            secret = secret
                        )
                        if (saved) showCreateSheet = false
                    },
                    enabled = canSave,
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.primary,
                        contentColor = colors.onPrimary,
                        disabledContainerColor = colors.surfaceSoft,
                        disabledContentColor = colors.inkSecondary
                    ),
                    modifier = Modifier.fillMaxWidth().height(44.dp)
                ) {
                    Text("保存规则", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}
