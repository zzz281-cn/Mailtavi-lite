package com.zmail.feature.composer

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ComposerScreen(
    onClose: () -> Unit,
    viewModel: ComposerViewModel = hiltViewModel()
) {
    val accounts by viewModel.activeAccounts.collectAsStateWithLifecycle()
    val selectedAccountId by viewModel.selectedAccountId.collectAsStateWithLifecycle()
    val toInput by viewModel.toInput.collectAsStateWithLifecycle()
    val ccInput by viewModel.ccInput.collectAsStateWithLifecycle()
    val subject by viewModel.subject.collectAsStateWithLifecycle()
    val body by viewModel.body.collectAsStateWithLifecycle()
    val attachments by viewModel.attachments.collectAsStateWithLifecycle()
    val sending by viewModel.sending.collectAsStateWithLifecycle()
    val statusMessage by viewModel.statusMessage.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    var accountMenuExpanded by remember { mutableStateOf(false) }
    var showCc by remember { mutableStateOf(false) }

    val attachPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.addAttachmentsFromUris(context.contentResolver, uris)
        }
    }

    LaunchedEffect(accounts, selectedAccountId) {
        if (selectedAccountId == null && accounts.isNotEmpty()) {
            viewModel.selectAccount(accounts.first().id)
        }
    }

    LaunchedEffect(statusMessage) {
        val msg = statusMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.consumeMessage()
    }

    val selectedAccount = accounts.firstOrNull { it.id == selectedAccountId }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("写邮件") },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    IconButton(onClick = { viewModel.saveDraft() }, enabled = !sending) {
                        Icon(Icons.Default.Save, contentDescription = "保存草稿")
                    }
                    IconButton(onClick = { attachPicker.launch(arrayOf("*/*")) }, enabled = !sending) {
                        Icon(Icons.Default.AttachFile, contentDescription = "添加附件")
                    }
                    IconButton(
                        onClick = { viewModel.send(onQueued = onClose) },
                        enabled = !sending
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "发送")
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (sending) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            Box {
                OutlinedButton(
                    onClick = { accountMenuExpanded = true },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = if (selectedAccount != null) {
                            "发件人：${selectedAccount.email} (${if (selectedAccount.protocol == "OUTLOOK_GRAPH") "Graph" else "SMTP"})"
                        } else {
                            "请选择发件账号"
                        }
                    )
                }
                DropdownMenu(
                    expanded = accountMenuExpanded,
                    onDismissRequest = { accountMenuExpanded = false }
                ) {
                    accounts.forEach { acc ->
                        DropdownMenuItem(
                            text = { Text("${acc.email} (${acc.syncTier.take(2)})") },
                            onClick = {
                                viewModel.selectAccount(acc.id)
                                accountMenuExpanded = false
                            }
                        )
                    }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = toInput,
                    onValueChange = viewModel::updateTo,
                    label = { Text("收件人（多个用逗号分隔）") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                if (!showCc) {
                    TextButton(onClick = { showCc = true }) { Text("抄送") }
                }
            }

            if (showCc || ccInput.isNotBlank()) {
                OutlinedTextField(
                    value = ccInput,
                    onValueChange = viewModel::updateCc,
                    label = { Text("抄送") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            OutlinedTextField(
                value = subject,
                onValueChange = viewModel::updateSubject,
                label = { Text("主题") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            if (attachments.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    attachments.forEachIndexed { idx, att ->
                        InputChip(
                            selected = false,
                            onClick = { viewModel.removeAttachment(idx) },
                            label = { Text("${att.filename} (${att.bytes.size / 1024} KB)") },
                            trailingIcon = {
                                Icon(Icons.Default.Close, contentDescription = "移除", modifier = Modifier.size(16.dp))
                            }
                        )
                    }
                }
            }

            OutlinedTextField(
                value = body,
                onValueChange = viewModel::updateBody,
                label = { Text("正文") },
                minLines = 10,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(Modifier.height(4.dp))
            Text(
                "发送通过本地发件箱队列完成；若投递确认前网络中断，邮件将标记为“状态未知 (UNKNOWN)”且不会自动重发。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
