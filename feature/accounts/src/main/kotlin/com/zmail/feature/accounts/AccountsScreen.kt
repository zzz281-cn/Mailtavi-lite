package com.zmail.feature.accounts

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Label
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.compose.collectAsLazyPagingItems
import com.zmail.core.model.AccountStatus
import com.zmail.core.model.ProviderPreset
import com.zmail.core.model.SyncTier
import com.zmail.core.storage.AccountListItem
import com.zmail.core.storage.GroupWithCount

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun AccountsScreen(
    viewModel: AccountsViewModel = hiltViewModel()
) {
    val filter by viewModel.filter.collectAsStateWithLifecycle()
    val selectedIds by viewModel.selectedIds.collectAsStateWithLifecycle()
    val selectionMode by viewModel.selectionMode.collectAsStateWithLifecycle()
    val groups by viewModel.groups.collectAsStateWithLifecycle()
    val tags by viewModel.tags.collectAsStateWithLifecycle()
    val totalCount by viewModel.totalCount.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val batchProgress by viewModel.batchProgress.collectAsStateWithLifecycle()
    val testResult by viewModel.testResult.collectAsStateWithLifecycle()
    val pagingItems = viewModel.accountsPaging.collectAsLazyPagingItems()

    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    var fabExpanded by remember { mutableStateOf(false) }
    var showAddDialog by remember { mutableStateOf(false) }
    var showImportDialog by remember { mutableStateOf(false) }
    var showGroupDialog by remember { mutableStateOf(false) }
    var showTagDialog by remember { mutableStateOf(false) }
    var showBatchTierDialog by remember { mutableStateOf(false) }
    var showBatchProxyDialog by remember { mutableStateOf(false) }
    var showBatchMoveDialog by remember { mutableStateOf(false) }
    var showBatchTagDialog by remember { mutableStateOf(false) }
    var showBatchExportDialog by remember { mutableStateOf(false) }
    var editingAccount by remember { mutableStateOf<AccountListItem?>(null) }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    LaunchedEffect(message) {
        val msg = message ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.consumeMessage()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    if (selectionMode) {
                        Text("已选 ${selectedIds.size} 个账号")
                    } else {
                        Text("账号库 ($totalCount)")
                    }
                },
                navigationIcon = {
                    if (selectionMode) {
                        IconButton(onClick = { viewModel.clearSelection() }) {
                            Icon(Icons.Default.Close, contentDescription = "取消选择")
                        }
                    }
                },
                actions = {
                    IconButton(onClick = { showTagDialog = true }) {
                        Icon(Icons.AutoMirrored.Filled.Label, contentDescription = "标签管理")
                    }
                    IconButton(onClick = { showGroupDialog = true }) {
                        Icon(Icons.Default.Folder, contentDescription = "分组管理")
                    }
                    IconButton(onClick = { viewModel.toggleSelectionMode() }) {
                        Icon(Icons.Default.CheckBox, contentDescription = "批量多选")
                    }
                }
            )
        },
        floatingActionButton = {
            if (!selectionMode) {
                Box {
                    FloatingActionButton(onClick = { fabExpanded = true }) {
                        Icon(Icons.Default.Add, contentDescription = "添加账号")
                    }
                    DropdownMenu(expanded = fabExpanded, onDismissRequest = { fabExpanded = false }) {
                        DropdownMenuItem(
                            text = { Text("添加单个账号") },
                            leadingIcon = { Icon(Icons.Default.Add, contentDescription = null) },
                            onClick = {
                                fabExpanded = false
                                viewModel.clearTestResult()
                                showAddDialog = true
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("批量导入账号") },
                            leadingIcon = { Icon(Icons.AutoMirrored.Filled.PlaylistAdd, contentDescription = null) },
                            onClick = {
                                fabExpanded = false
                                showImportDialog = true
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("管理分组与代理") },
                            leadingIcon = { Icon(Icons.Default.Folder, contentDescription = null) },
                            onClick = {
                                fabExpanded = false
                                showGroupDialog = true
                            }
                        )
                    }
                }
            }
        },
        bottomBar = {
            if (selectionMode && selectedIds.isNotEmpty()) {
                Surface(tonalElevation = 6.dp, shadowElevation = 8.dp) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        TextButton(onClick = { viewModel.batchSyncSelected() }) {
                            Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("拉信")
                        }
                        TextButton(onClick = { showBatchTierDialog = true }) { Text("改分层") }
                        TextButton(onClick = { showBatchMoveDialog = true }) { Text("移分组") }
                        TextButton(onClick = { showBatchTagDialog = true }) { Text("标签") }
                        TextButton(onClick = { showBatchProxyDialog = true }) { Text("改代理") }
                        TextButton(onClick = {
                            viewModel.exportSelectedText(includeSecrets = false) { text ->
                                val cm = context.getSystemService(ClipboardManager::class.java)
                                cm?.setPrimaryClip(ClipData.newPlainText("邮箱列表", text))
                            }
                        }) { Text("复制") }
                        TextButton(onClick = { showBatchExportDialog = true }) { Text("导出") }
                        TextButton(onClick = { viewModel.batchSetStatus(AccountStatus.DISABLED) }) { Text("停用") }
                        TextButton(onClick = { viewModel.batchSetStatus(AccountStatus.ACTIVE) }) { Text("启用") }
                        TextButton(onClick = { showDeleteConfirm = true }) {
                            Text("删除", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            batchProgress?.let { p ->
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "批量同步 ${p.completed}/${p.total} (成功 ${p.succeeded}, 失败 ${p.failed})",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f)
                            )
                            if (p.completed >= p.total) {
                                TextButton(onClick = { viewModel.dismissBatchProgress() }) { Text("关闭") }
                            }
                        }
                        LinearProgressIndicator(
                            progress = { if (p.total == 0) 0f else p.completed.toFloat() / p.total },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            // Search bar
            OutlinedTextField(
                value = filter.search,
                onValueChange = viewModel::setSearch,
                placeholder = { Text("搜索邮箱、备注…") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            )

            // Tier & Status filters
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = filter.tier == null,
                    onClick = { viewModel.setTierFilter(null) },
                    label = { Text("全部层级") }
                )
                SyncTier.entries.forEach { tier ->
                    FilterChip(
                        selected = filter.tier == tier,
                        onClick = { viewModel.setTierFilter(if (filter.tier == tier) null else tier) },
                        label = { Text(tier.displayName) }
                    )
                }
                FilterChip(
                    selected = filter.status == AccountStatus.ERROR,
                    onClick = { viewModel.setStatusFilter(if (filter.status == AccountStatus.ERROR) null else AccountStatus.ERROR) },
                    label = { Text("异常") }
                )
                FilterChip(
                    selected = filter.status == AccountStatus.DISABLED,
                    onClick = { viewModel.setStatusFilter(if (filter.status == AccountStatus.DISABLED) null else AccountStatus.DISABLED) },
                    label = { Text("已停用") }
                )
            }

            // Group filter chips
            if (groups.size > 1) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = filter.groupId == null,
                        onClick = { viewModel.setGroupFilter(null) },
                        label = { Text("全部分组") }
                    )
                    groups.forEach { g ->
                        FilterChip(
                            selected = filter.groupId == g.id,
                            onClick = { viewModel.setGroupFilter(if (filter.groupId == g.id) null else g.id) },
                            label = { Text("${g.name} (${g.accountCount})") }
                        )
                    }
                }
            }

            // Tag filter chips
            if (tags.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = filter.tagId == null,
                        onClick = { viewModel.setTagFilter(null) },
                        label = { Text("全部标签") }
                    )
                    tags.forEach { t ->
                        FilterChip(
                            selected = filter.tagId == t.id,
                            onClick = { viewModel.setTagFilter(if (filter.tagId == t.id) null else t.id) },
                            label = { Text("#${t.name}") }
                        )
                    }
                }
            }

            HorizontalDivider(modifier = Modifier.padding(top = 4.dp))

            if (pagingItems.itemCount == 0) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("暂无匹配账号", style = MaterialTheme.typography.titleMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            OutlinedButton(onClick = { showAddDialog = true }) { Text("单个添加") }
                            Button(onClick = { showImportDialog = true }) { Text("批量导入") }
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 84.dp)
                ) {
                    items(
                        count = pagingItems.itemCount,
                        key = { idx -> pagingItems[idx]?.id ?: "acc_$idx" }
                    ) { idx ->
                        val item = pagingItems[idx] ?: return@items
                        val checked = item.id in selectedIds
                        AccountRow(
                            item = item,
                            selectionMode = selectionMode,
                            checked = checked,
                            onClick = {
                                if (selectionMode) viewModel.toggleSelect(item.id)
                                else viewModel.syncSingleAccount(item.id)
                            },
                            onLongClick = {
                                if (selectionMode) viewModel.toggleSelect(item.id)
                                else editingAccount = item
                            }
                        )
                        HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    }
                }
            }
        }
    }

    if (showAddDialog) {
        AddAccountDialog(
            groups = groups,
            testResultText = testResult?.let { (if (it.success) "✅ " else "❌ ") + it.message },
            onDismiss = { showAddDialog = false },
            onTest = { email, pw, preset, host, port, tls, gId, proxy ->
                viewModel.testSingleConnection(email, pw, preset, host, port, tls, gId, proxy)
            },
            onSave = { email, pw, preset, host, port, tls, gId, tier, proxy ->
                viewModel.addSingleAccount(email, pw, preset, host, port, tls, gId, tier, proxy)
                showAddDialog = false
            }
        )
    }

    if (showImportDialog) {
        BatchImportDialog(
            groups = groups,
            onDismiss = { showImportDialog = false },
            onImport = { text, gId, tier, proxy ->
                viewModel.importBatch(text, gId, tier, proxy) {
                    showImportDialog = false
                }
            }
        )
    }

    if (showGroupDialog) {
        GroupManagerDialog(
            groups = groups,
            onDismiss = { showGroupDialog = false },
            onCreate = { name, parentId, proxy -> viewModel.createGroup(name, parentId, proxy) },
            onDelete = { id -> viewModel.deleteGroup(id) }
        )
    }

    if (showTagDialog) {
        var newTagName by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showTagDialog = false },
            title = { Text("标签管理") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    tags.forEach { t ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Text("#${t.name}", modifier = Modifier.weight(1f))
                            IconButton(onClick = { viewModel.deleteTag(t.id) }) {
                                Icon(Icons.Default.Delete, contentDescription = "删除标签", tint = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                    HorizontalDivider()
                    OutlinedTextField(
                        value = newTagName,
                        onValueChange = { newTagName = it },
                        label = { Text("新建标签名") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedButton(
                        onClick = {
                            if (newTagName.isNotBlank()) {
                                viewModel.createTag(newTagName)
                                newTagName = ""
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("添加标签") }
                }
            },
            confirmButton = {
                TextButton(onClick = { showTagDialog = false }) { Text("完成") }
            }
        )
    }

    if (showBatchMoveDialog) {
        AlertDialog(
            onDismissRequest = { showBatchMoveDialog = false },
            title = { Text("批量移动到分组") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    groups.forEach { g ->
                        OutlinedButton(
                            onClick = {
                                viewModel.batchMoveToGroup(g.id)
                                showBatchMoveDialog = false
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(g.name) }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showBatchMoveDialog = false }) { Text("取消") }
            }
        )
    }

    if (showBatchTagDialog) {
        AlertDialog(
            onDismissRequest = { showBatchTagDialog = false },
            title = { Text("批量打标签 / 移除") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (tags.isEmpty()) {
                        Text("暂无标签，请先在右上角创建标签。")
                    }
                    tags.forEach { t ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Text("#${t.name}", modifier = Modifier.weight(1f))
                            TextButton(onClick = {
                                viewModel.batchApplyTag(t.id, add = true)
                                showBatchTagDialog = false
                            }) { Text("添加") }
                            TextButton(onClick = {
                                viewModel.batchApplyTag(t.id, add = false)
                                showBatchTagDialog = false
                            }) { Text("移除") }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showBatchTagDialog = false }) { Text("关闭") }
            }
        )
    }

    if (showBatchExportDialog) {
        AlertDialog(
            onDismissRequest = { showBatchExportDialog = false },
            title = { Text("导出选中账号到剪贴板") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            viewModel.exportSelectedText(includeSecrets = false) { text ->
                                val cm = context.getSystemService(ClipboardManager::class.java)
                                cm?.setPrimaryClip(ClipData.newPlainText("zmail导出", text))
                            }
                            showBatchExportDialog = false
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("仅邮箱 + 别名") }
                    Button(
                        onClick = {
                            viewModel.exportSelectedText(includeSecrets = true) { text ->
                                val cm = context.getSystemService(ClipboardManager::class.java)
                                cm?.setPrimaryClip(ClipData.newPlainText("zmail完整导出", text))
                            }
                            showBatchExportDialog = false
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("完整格式（含密码 / Token）") }
                }
            },
            confirmButton = {
                TextButton(onClick = { showBatchExportDialog = false }) { Text("取消") }
            }
        )
    }

    editingAccount?.let { target ->
        var remarks by remember(target.id) { mutableStateOf("") }
        var aliasesText by remember(target.id) { mutableStateOf("") }
        LaunchedEffect(target.id) {
            val (r, al) = viewModel.loadAccountAliasesAndRemarks(target.id)
            remarks = r
            aliasesText = al.joinToString("\n")
        }
        AlertDialog(
            onDismissRequest = { editingAccount = null },
            title = { Text("编辑别名与备注") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(target.email, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    OutlinedTextField(
                        value = remarks,
                        onValueChange = { remarks = it },
                        label = { Text("备注") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = aliasesText,
                        onValueChange = { aliasesText = it },
                        label = { Text("别名邮箱（每行一个，自动兼容 + 号子地址）") },
                        minLines = 3,
                        maxLines = 6,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.saveAccountAliasesAndRemarks(target.id, remarks, aliasesText)
                    editingAccount = null
                }) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { editingAccount = null }) { Text("取消") }
            }
        )
    }

    if (showBatchTierDialog) {
        AlertDialog(
            onDismissRequest = { showBatchTierDialog = false },
            title = { Text("批量修改活跃层级") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SyncTier.entries.forEach { tier ->
                        OutlinedButton(
                            onClick = {
                                viewModel.batchUpdateTier(tier)
                                showBatchTierDialog = false
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("${tier.displayName}（保留最新 ${tier.defaultHeaderRetention} 封头）")
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showBatchTierDialog = false }) { Text("取消") }
            }
        )
    }

    if (showBatchProxyDialog) {
        var proxyInput by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showBatchProxyDialog = false },
            title = { Text("批量设置代理模板") },
            text = {
                Column {
                    Text(
                        "支持 socks5h://user.{mail}:pass@host:port；留空清除独立代理并继承分组/全局设置",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = proxyInput,
                        onValueChange = { proxyInput = it },
                        placeholder = { Text("socks5h://outlook.{mail}:token@127.0.0.1:2260") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.batchSetProxy(proxyInput)
                    showBatchProxyDialog = false
                }) { Text("应用") }
            },
            dismissButton = {
                TextButton(onClick = { showBatchProxyDialog = false }) { Text("取消") }
            }
        )
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("确认删除") },
            text = { Text("确定要从本地删除选中的 ${selectedIds.size} 个账号及其缓存邮件吗？不会删除服务器邮件。") },
            confirmButton = {
                Button(onClick = {
                    viewModel.batchDelete()
                    showDeleteConfirm = false
                }) { Text("删除") }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) { Text("取消") }
            }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AccountRow(
    item: AccountListItem,
    selectionMode: Boolean,
    checked: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val tier = runCatching { SyncTier.valueOf(item.syncTier) }.getOrDefault(SyncTier.P1_ACTIVE)
    val status = runCatching { AccountStatus.valueOf(item.status) }.getOrDefault(AccountStatus.ACTIVE)
    val statusColor = when (status) {
        AccountStatus.ACTIVE -> Color(0xFF10B981)
        AccountStatus.DISABLED -> Color(0xFF6B7280)
        AccountStatus.AUTH_EXPIRED -> Color(0xFFF59E0B)
        AccountStatus.ERROR -> Color(0xFFEF4444)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (selectionMode) {
            Checkbox(checked = checked, onCheckedChange = { onClick() })
            Spacer(Modifier.width(4.dp))
        } else {
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(statusColor)
            )
            Spacer(Modifier.width(12.dp))
        }

        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = item.email,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Surface(
                    color = when (tier) {
                        SyncTier.P0_PINNED -> MaterialTheme.colorScheme.primaryContainer
                        SyncTier.P1_ACTIVE -> MaterialTheme.colorScheme.secondaryContainer
                        SyncTier.P2_DORMANT -> MaterialTheme.colorScheme.surfaceVariant
                    },
                    shape = RoundedCornerShape(6.dp)
                ) {
                    Text(
                        text = when (tier) {
                            SyncTier.P0_PINNED -> "P0"
                            SyncTier.P1_ACTIVE -> "P1"
                            SyncTier.P2_DORMANT -> "P2"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                    )
                }
            }
            Spacer(Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = item.groupName,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = if (item.protocol == "OUTLOOK_GRAPH") "Graph/OAuth" else "IMAP",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (!item.proxyUrlOverride.isNullOrBlank()) {
                    Icon(Icons.Default.VpnKey, contentDescription = "独立代理", modifier = Modifier.size(12.dp), tint = MaterialTheme.colorScheme.primary)
                }
            }
            if (!item.lastSyncError.isNullOrBlank()) {
                Text(
                    text = item.lastSyncError!!,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        if (item.unreadCount > 0) {
            Surface(
                color = MaterialTheme.colorScheme.primary,
                shape = CircleShape
            ) {
                Text(
                    text = "${item.unreadCount}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                )
            }
        }
    }
}

@Composable
private fun AddAccountDialog(
    groups: List<GroupWithCount>,
    testResultText: String?,
    onDismiss: () -> Unit,
    onTest: (String, String, ProviderPreset, String, Int, Boolean, Long, String?) -> Unit,
    onSave: (String, String, ProviderPreset, String, Int, Boolean, Long, SyncTier, String?) -> Unit
) {
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var selectedPreset by remember { mutableStateOf(ProviderPreset.QQ) }
    var imapHost by remember { mutableStateOf(ProviderPreset.QQ.imapHost) }
    var imapPort by remember { mutableStateOf(ProviderPreset.QQ.imapPort.toString()) }
    var selectedTier by remember { mutableStateOf(SyncTier.P0_PINNED) }
    var selectedGroupId by remember { mutableStateOf(groups.firstOrNull()?.id ?: 1L) }
    var proxyOverride by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("添加邮箱账号") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(
                        ProviderPreset.QQ,
                        ProviderPreset.NETEASE_163,
                        ProviderPreset.GMAIL,
                        ProviderPreset.ICLOUD,
                        ProviderPreset.CUSTOM_IMAP
                    ).forEach { preset ->
                        FilterChip(
                            selected = selectedPreset == preset,
                            onClick = {
                                selectedPreset = preset
                                imapHost = preset.imapHost
                                imapPort = preset.imapPort.toString()
                            },
                            label = { Text(preset.displayName) }
                        )
                    }
                }
                if (selectedPreset.setupHint.isNotBlank()) {
                    Text(selectedPreset.setupHint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                OutlinedTextField(
                    value = email,
                    onValueChange = {
                        email = it
                        val detected = ProviderPreset.detectByEmail(it)
                        if (detected != ProviderPreset.CUSTOM_IMAP) {
                            selectedPreset = detected
                            imapHost = detected.imapHost
                            imapPort = detected.imapPort.toString()
                        }
                    },
                    label = { Text("邮箱地址") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("密码 / 授权码") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = imapHost,
                        onValueChange = { imapHost = it },
                        label = { Text("IMAP 主机") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = imapPort,
                        onValueChange = { imapPort = it },
                        label = { Text("端口") },
                        singleLine = true,
                        modifier = Modifier.width(82.dp)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SyncTier.entries.forEach { t ->
                        FilterChip(
                            selected = selectedTier == t,
                            onClick = { selectedTier = t },
                            label = { Text(t.displayName) }
                        )
                    }
                }
                OutlinedTextField(
                    value = proxyOverride,
                    onValueChange = { proxyOverride = it },
                    label = { Text("独立代理 (可选，支持 {mail})") },
                    placeholder = { Text("socks5h://user.{mail}:pw@host:2260") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (!testResultText.isNullOrBlank()) {
                    Text(testResultText, style = MaterialTheme.typography.bodySmall)
                }
                OutlinedButton(
                    onClick = {
                        onTest(
                            email,
                            password,
                            selectedPreset,
                            imapHost,
                            imapPort.toIntOrNull() ?: 993,
                            (imapPort.toIntOrNull() ?: 993) == 993,
                            selectedGroupId,
                            proxyOverride
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("测试 IMAP 连接") }
            }
        },
        confirmButton = {
            Button(onClick = {
                onSave(
                    email,
                    password,
                    selectedPreset,
                    imapHost,
                    imapPort.toIntOrNull() ?: 993,
                    (imapPort.toIntOrNull() ?: 993) == 993,
                    selectedGroupId,
                    selectedTier,
                    proxyOverride
                )
            }) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

@Composable
private fun BatchImportDialog(
    groups: List<GroupWithCount>,
    onDismiss: () -> Unit,
    onImport: (String, Long, SyncTier, String?) -> Unit
) {
    var rawText by remember { mutableStateOf("") }
    var selectedTier by remember { mutableStateOf(SyncTier.P1_ACTIVE) }
    var selectedGroupId by remember { mutableStateOf(groups.firstOrNull()?.id ?: 1L) }
    var proxyOverride by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("批量导入账号") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    "每行一个账号，支持：\n• 邮箱----授权码\n• 邮箱----密码----host----port\n• 邮箱----密码----client_id----refresh_token",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = rawText,
                    onValueChange = { rawText = it },
                    placeholder = { Text("user@qq.com----authcode\nuser@outlook.com----pw----uuid----0.AXEA...") },
                    minLines = 5,
                    maxLines = 9,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SyncTier.entries.forEach { t ->
                        FilterChip(
                            selected = selectedTier == t,
                            onClick = { selectedTier = t },
                            label = { Text(t.displayName) }
                        )
                    }
                }
                OutlinedTextField(
                    value = proxyOverride,
                    onValueChange = { proxyOverride = it },
                    label = { Text("统一代理覆盖 (可选，支持 {mail})") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(onClick = { onImport(rawText, selectedGroupId, selectedTier, proxyOverride) }) {
                Text("开始导入")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

@Composable
private fun GroupManagerDialog(
    groups: List<GroupWithCount>,
    onDismiss: () -> Unit,
    onCreate: (String, Long?, String?) -> Unit,
    onDelete: (Long) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var proxy by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("管理分组与代理") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                groups.forEach { g ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("${g.name} (${g.accountCount})", fontWeight = FontWeight.Medium)
                            if (!g.proxyUrl.isNullOrBlank()) {
                                Text(g.proxyUrl!!, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        if (g.id != 1L) {
                            IconButton(onClick = { onDelete(g.id) }) {
                                Icon(Icons.Default.Delete, contentDescription = "删除分组", tint = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
                HorizontalDivider()
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("新建分组名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = proxy,
                    onValueChange = { proxy = it },
                    label = { Text("分组代理模板 (可选，支持 {mail})") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedButton(
                    onClick = {
                        if (name.isNotBlank()) {
                            onCreate(name, null, proxy)
                            name = ""
                            proxy = ""
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("添加分组") }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("完成") }
        }
    )
}
