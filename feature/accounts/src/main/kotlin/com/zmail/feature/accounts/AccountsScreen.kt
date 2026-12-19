package com.zmail.feature.accounts

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Label
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.ManageAccounts
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import com.zmail.core.designsystem.SenderAvatar
import com.zmail.core.designsystem.ZmailCircleIconButton
import com.zmail.core.designsystem.ZmailCleanTextField
import com.zmail.core.designsystem.ZmailEmptyState
import com.zmail.core.designsystem.ZmailFilterPill
import com.zmail.core.designsystem.ZmailPillBadge
import com.zmail.core.designsystem.ZmailSearchPill
import com.zmail.core.designsystem.ZmailTheme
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
    val colors = ZmailTheme.colors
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
    var showAddSheet by remember { mutableStateOf(false) }
    var showImportSheet by remember { mutableStateOf(false) }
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
        containerColor = colors.canvas,
        floatingActionButton = {
            if (!selectionMode) {
                Box {
                    FloatingActionButton(
                        onClick = { fabExpanded = true },
                        containerColor = colors.primary,
                        contentColor = colors.onPrimary,
                        shape = RoundedCornerShape(18.dp),
                        elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 4.dp)
                    ) {
                        Icon(Icons.Default.Add, contentDescription = "添加账号")
                    }
                    DropdownMenu(expanded = fabExpanded, onDismissRequest = { fabExpanded = false }) {
                        DropdownMenuItem(
                            text = { Text("添加单个账号") },
                            leadingIcon = { Icon(Icons.Default.Add, contentDescription = null) },
                            onClick = {
                                fabExpanded = false
                                viewModel.clearTestResult()
                                showAddSheet = true
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("批量导入账号") },
                            leadingIcon = { Icon(Icons.AutoMirrored.Filled.PlaylistAdd, contentDescription = null) },
                            onClick = {
                                fabExpanded = false
                                showImportSheet = true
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
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    shape = RoundedCornerShape(20.dp),
                    color = colors.card,
                    shadowElevation = 8.dp,
                    border = BorderStroke(1.dp, colors.cardBorder)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        TextButton(onClick = { viewModel.batchSyncSelected() }) {
                            Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(16.dp), tint = colors.primary)
                            Spacer(Modifier.width(4.dp))
                            Text("拉信", color = colors.primary)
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
                            Text("删除", color = colors.rose)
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
                .padding(bottom = padding.calculateBottomPadding())
        ) {
            // Custom Top Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (selectionMode) {
                    ZmailCircleIconButton(
                        icon = Icons.Default.Close,
                        contentDescription = "取消选择",
                        onClick = { viewModel.clearSelection() },
                        containerColor = colors.card
                    )
                    Text(
                        text = "已选 ${selectedIds.size} 个",
                        style = MaterialTheme.typography.titleLarge,
                        color = colors.inkPrimary,
                        modifier = Modifier.weight(1f).padding(start = 4.dp)
                    )
                } else {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("账号库", style = MaterialTheme.typography.titleLarge, color = colors.inkPrimary)
                        ZmailPillBadge("$totalCount", colors.primarySoft, colors.primary)
                    }
                }
                ZmailCircleIconButton(
                    icon = Icons.AutoMirrored.Filled.Label,
                    contentDescription = "标签管理",
                    onClick = { showTagDialog = true },
                    containerColor = colors.card
                )
                ZmailCircleIconButton(
                    icon = Icons.Default.Folder,
                    contentDescription = "分组管理",
                    onClick = { showGroupDialog = true },
                    containerColor = colors.card
                )
                ZmailCircleIconButton(
                    icon = Icons.Default.CheckBox,
                    contentDescription = "批量多选",
                    onClick = { viewModel.toggleSelectionMode() },
                    containerColor = if (selectionMode) colors.primarySoft else colors.card,
                    tint = if (selectionMode) colors.primary else colors.inkPrimary
                )
            }

            batchProgress?.let { p ->
                Surface(
                    color = colors.primarySoft,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, colors.primary.copy(alpha = 0.2f)),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp)
                ) {
                    Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "批量同步 ${p.completed}/${p.total} · 成功 ${p.succeeded} · 失败 ${p.failed}",
                                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                color = colors.primary,
                                modifier = Modifier.weight(1f)
                            )
                            if (p.completed >= p.total) {
                                TextButton(onClick = { viewModel.dismissBatchProgress() }) { Text("关闭") }
                            } else {
                                TextButton(onClick = { viewModel.cancelBatchSync() }) { Text("取消", color = colors.rose) }
                            }
                        }
                        LinearProgressIndicator(
                            progress = { if (p.total == 0) 0f else p.completed.toFloat() / p.total },
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(999.dp)),
                            color = colors.primary,
                            trackColor = colors.card
                        )
                    }
                }
            }

            // Capsule Search bar
            ZmailSearchPill(
                value = filter.search,
                onValueChange = viewModel::setSearch,
                placeholder = "搜索邮箱、别名、备注…",
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
            )

            // Tier & Status pills
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                ZmailFilterPill(
                    label = "全部",
                    selected = filter.tier == null && filter.status == null,
                    onClick = {
                        viewModel.setTierFilter(null)
                        viewModel.setStatusFilter(null)
                    }
                )
                SyncTier.entries.forEach { tier ->
                    ZmailFilterPill(
                        label = tier.displayName,
                        selected = filter.tier == tier,
                        onClick = { viewModel.setTierFilter(if (filter.tier == tier) null else tier) }
                    )
                }
                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .height(18.dp)
                        .background(colors.cardBorder)
                )
                ZmailFilterPill(
                    label = "异常",
                    selected = filter.status == AccountStatus.ERROR,
                    selectedContainerColor = colors.rose,
                    selectedContentColor = Color.White,
                    onClick = { viewModel.setStatusFilter(if (filter.status == AccountStatus.ERROR) null else AccountStatus.ERROR) }
                )
                ZmailFilterPill(
                    label = "已停用",
                    selected = filter.status == AccountStatus.DISABLED,
                    selectedContainerColor = colors.inkSecondary,
                    selectedContentColor = colors.card,
                    onClick = { viewModel.setStatusFilter(if (filter.status == AccountStatus.DISABLED) null else AccountStatus.DISABLED) }
                )
            }

            // Group pills
            if (groups.size > 1) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 14.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ZmailFilterPill(
                        label = "全部分组",
                        selected = filter.groupId == null,
                        onClick = { viewModel.setGroupFilter(null) }
                    )
                    groups.forEach { g ->
                        ZmailFilterPill(
                            label = "${g.name} (${g.accountCount})",
                            selected = filter.groupId == g.id,
                            onClick = { viewModel.setGroupFilter(if (filter.groupId == g.id) null else g.id) }
                        )
                    }
                }
            }

            // Tag pills
            if (tags.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 14.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ZmailFilterPill(
                        label = "全部标签",
                        selected = filter.tagId == null,
                        onClick = { viewModel.setTagFilter(null) }
                    )
                    tags.forEach { t ->
                        ZmailFilterPill(
                            label = "#${t.name}",
                            selected = filter.tagId == t.id,
                            onClick = { viewModel.setTagFilter(if (filter.tagId == t.id) null else t.id) }
                        )
                    }
                }
            }

            if (pagingItems.itemCount == 0) {
                val hasActiveFilter = filter.search.isNotBlank() ||
                    filter.tier != null ||
                    filter.status != null ||
                    filter.groupId != null ||
                    filter.tagId != null
                if (totalCount > 0 && hasActiveFilter) {
                    ZmailEmptyState(
                        icon = Icons.Default.ManageAccounts,
                        title = "当前筛选无匹配账号",
                        subtitle = "账号库共有 $totalCount 个账号，可清除筛选条件查看全部",
                        actions = {
                            Button(
                                onClick = {
                                    viewModel.setSearch("")
                                    viewModel.setTierFilter(null)
                                    viewModel.setStatusFilter(null)
                                    viewModel.setGroupFilter(null)
                                    viewModel.setTagFilter(null)
                                },
                                shape = RoundedCornerShape(999.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = colors.primary)
                            ) { Text("重置筛选") }
                        }
                    )
                } else {
                    ZmailEmptyState(
                        icon = Icons.Default.ManageAccounts,
                        title = "还没有添加邮箱账号",
                        subtitle = "支持 QQ / 163 / Gmail / iCloud / Outlook\n以及千号批量导入与三级代理模板",
                        actions = {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                OutlinedButton(
                                    onClick = { showAddSheet = true },
                                    shape = RoundedCornerShape(999.dp),
                                    border = BorderStroke(1.dp, colors.cardBorder)
                                ) { Text("单个添加", color = colors.inkPrimary) }
                                Button(
                                    onClick = { showImportSheet = true },
                                    shape = RoundedCornerShape(999.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = colors.primary)
                                ) { Text("批量导入") }
                            }
                        }
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 92.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(
                        count = pagingItems.itemCount,
                        key = pagingItems.itemKey { it.id }
                    ) { idx ->
                        val item = pagingItems[idx] ?: return@items
                        val checked = item.id in selectedIds
                        AccountCard(
                            item = item,
                            selectionMode = selectionMode,
                            checked = checked,
                            onClick = {
                                if (selectionMode) viewModel.toggleSelect(item.id)
                                else viewModel.syncSingleAccount(item.id)
                            },
                            onLongClick = { viewModel.toggleSelect(item.id) },
                            onEditMeta = { editingAccount = item }
                        )
                    }
                }
            }
        }
    }

    if (showAddSheet) {
        ModalBottomSheet(
            onDismissRequest = { showAddSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = colors.card
        ) {
            AddAccountSheetContent(
                groups = groups,
                testResultText = testResult?.let { (if (it.success) "✅ " else "❌ ") + it.message },
                onTest = { email, pw, preset, host, port, tls, gId, proxy ->
                    viewModel.testSingleConnection(email, pw, preset, host, port, tls, gId, proxy)
                },
                onSave = { email, pw, preset, host, port, tls, gId, tier, proxy ->
                    viewModel.addSingleAccount(email, pw, preset, host, port, tls, gId, tier, proxy)
                    showAddSheet = false
                }
            )
        }
    }

    if (showImportSheet) {
        ModalBottomSheet(
            onDismissRequest = { showImportSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = colors.card
        ) {
            BatchImportSheetContent(
                groups = groups,
                onImport = { text, gId, tier, proxy ->
                    viewModel.importBatch(text, gId, tier, proxy) {
                        showImportSheet = false
                    }
                }
            )
        }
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
            containerColor = colors.card,
            title = { Text("标签管理") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    tags.forEach { t ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            ZmailPillBadge("#${t.name}", colors.indigoSoft, colors.indigo)
                            Spacer(Modifier.weight(1f))
                            IconButton(onClick = { viewModel.deleteTag(t.id) }) {
                                Icon(Icons.Default.Delete, contentDescription = "删除标签", tint = colors.rose)
                            }
                        }
                    }
                    HorizontalDivider(color = colors.cardBorder)
                    ZmailCleanTextField(value = newTagName, onValueChange = { newTagName = it }, label = "新建标签名")
                    OutlinedButton(
                        onClick = {
                            if (newTagName.isNotBlank()) {
                                viewModel.createTag(newTagName)
                                newTagName = ""
                            }
                        },
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("添加标签") }
                }
            },
            confirmButton = { TextButton(onClick = { showTagDialog = false }) { Text("完成") } }
        )
    }

    if (showBatchTierDialog) {
        AlertDialog(
            onDismissRequest = { showBatchTierDialog = false },
            containerColor = colors.card,
            title = { Text("批量修改活跃层级") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SyncTier.entries.forEach { tier ->
                        OutlinedButton(
                            onClick = {
                                viewModel.batchUpdateTier(tier)
                                showBatchTierDialog = false
                            },
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, colors.cardBorder),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("${tier.displayName}（保留最新 ${tier.defaultHeaderRetention} 封头）", color = colors.inkPrimary)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showBatchTierDialog = false }) { Text("取消") } }
        )
    }

    if (showBatchMoveDialog) {
        AlertDialog(
            onDismissRequest = { showBatchMoveDialog = false },
            containerColor = colors.card,
            title = { Text("批量移动到分组") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    groups.forEach { g ->
                        OutlinedButton(
                            onClick = {
                                viewModel.batchMoveToGroup(g.id)
                                showBatchMoveDialog = false
                            },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(g.name) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showBatchMoveDialog = false }) { Text("取消") } }
        )
    }

    if (showBatchTagDialog) {
        AlertDialog(
            onDismissRequest = { showBatchTagDialog = false },
            containerColor = colors.card,
            title = { Text("批量打标签 / 移除") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (tags.isEmpty()) Text("暂无标签，请先在右上角创建标签。")
                    tags.forEach { t ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            ZmailPillBadge("#${t.name}", colors.indigoSoft, colors.indigo)
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = {
                                viewModel.batchApplyTag(t.id, add = true)
                                showBatchTagDialog = false
                            }) { Text("添加") }
                            TextButton(onClick = {
                                viewModel.batchApplyTag(t.id, add = false)
                                showBatchTagDialog = false
                            }) { Text("移除", color = colors.rose) }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showBatchTagDialog = false }) { Text("关闭") } }
        )
    }

    if (showBatchProxyDialog) {
        var proxyInput by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showBatchProxyDialog = false },
            containerColor = colors.card,
            title = { Text("批量设置代理模板") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "支持 socks5h://user.{mail}:pass@host:port；留空清除独立代理并继承分组/全局设置",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.inkSecondary
                    )
                    ZmailCleanTextField(
                        value = proxyInput,
                        onValueChange = { proxyInput = it },
                        label = "代理 URL 模板",
                        placeholder = "socks5h://outlook.{mail}:token@127.0.0.1:2260"
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.batchSetProxy(proxyInput)
                        showBatchProxyDialog = false
                    },
                    shape = RoundedCornerShape(999.dp)
                ) { Text("应用") }
            },
            dismissButton = { TextButton(onClick = { showBatchProxyDialog = false }) { Text("取消") } }
        )
    }

    if (showBatchExportDialog) {
        AlertDialog(
            onDismissRequest = { showBatchExportDialog = false },
            containerColor = colors.card,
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
                        shape = RoundedCornerShape(14.dp),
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
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("完整格式（含密码 / Token）") }
                }
            },
            confirmButton = { TextButton(onClick = { showBatchExportDialog = false }) { Text("取消") } }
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
            containerColor = colors.card,
            title = { Text("编辑别名与备注") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    ZmailPillBadge(target.email, colors.primarySoft, colors.primary)
                    ZmailCleanTextField(value = remarks, onValueChange = { remarks = it }, label = "备注")
                    ZmailCleanTextField(
                        value = aliasesText,
                        onValueChange = { aliasesText = it },
                        label = "别名邮箱（每行一个，自动兼容 + 号子地址）",
                        singleLine = false,
                        minLines = 3
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.saveAccountAliasesAndRemarks(target.id, remarks, aliasesText)
                        editingAccount = null
                    },
                    shape = RoundedCornerShape(999.dp)
                ) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { editingAccount = null }) { Text("取消") } }
        )
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            containerColor = colors.card,
            title = { Text("确认删除") },
            text = { Text("确定要从本地删除选中的 ${selectedIds.size} 个账号及其缓存邮件吗？不会删除服务器邮件。") },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.batchDelete()
                        showDeleteConfirm = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = colors.rose),
                    shape = RoundedCornerShape(999.dp)
                ) { Text("删除") }
            },
            dismissButton = { TextButton(onClick = { showDeleteConfirm = false }) { Text("取消") } }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AccountCard(
    item: AccountListItem,
    selectionMode: Boolean,
    checked: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onEditMeta: () -> Unit
) {
    val colors = ZmailTheme.colors
    val tier = runCatching { SyncTier.valueOf(item.syncTier) }.getOrDefault(SyncTier.P1_ACTIVE)
    val status = runCatching { AccountStatus.valueOf(item.status) }.getOrDefault(AccountStatus.ACTIVE)
    val statusColor = when (status) {
        AccountStatus.ACTIVE -> colors.emerald
        AccountStatus.DISABLED -> colors.inkMuted
        AccountStatus.AUTH_EXPIRED -> colors.amber
        AccountStatus.ERROR -> colors.rose
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        shape = RoundedCornerShape(16.dp),
        color = if (checked) colors.primarySoft.copy(alpha = 0.7f) else colors.card,
        border = BorderStroke(1.dp, if (checked) colors.primary else colors.cardBorder)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (selectionMode) {
                Checkbox(checked = checked, onCheckedChange = { onClick() })
                Spacer(Modifier.width(4.dp))
            } else {
                Box(modifier = Modifier.size(40.dp)) {
                    SenderAvatar(label = item.email, seed = item.email, size = 38.dp)
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .size(12.dp)
                            .clip(CircleShape)
                            .background(colors.card)
                            .padding(2.dp)
                            .clip(CircleShape)
                            .background(statusColor)
                    )
                }
                Spacer(Modifier.width(10.dp))
            }

            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = item.email,
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.inkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val (tierBg, tierFg, tierLabel) = when (tier) {
                        SyncTier.P0_PINNED -> Triple(colors.primarySoft, colors.primary, "P0 主力")
                        SyncTier.P1_ACTIVE -> Triple(colors.indigoSoft, colors.indigo, "P1 活跃")
                        SyncTier.P2_DORMANT -> Triple(colors.surfaceSoft, colors.inkSecondary, "P2 冷备")
                    }
                    ZmailPillBadge(tierLabel, tierBg, tierFg)
                    ZmailPillBadge(
                        text = if (item.protocol == "OUTLOOK_GRAPH") "Graph" else "IMAP",
                        containerColor = colors.surfaceSoft,
                        contentColor = colors.inkSecondary
                    )
                    if (!item.proxyUrlOverride.isNullOrBlank()) {
                        ZmailPillBadge("代理", colors.emeraldSoft, colors.emerald, icon = Icons.Default.VpnKey)
                    }
                    Text(
                        text = item.groupName,
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.inkMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (!item.lastSyncError.isNullOrBlank()) {
                    Text(
                        text = item.lastSyncError!!,
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.rose,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (item.unreadCount > 0) {
                ZmailPillBadge("${item.unreadCount}", colors.primary, colors.onPrimary)
                Spacer(Modifier.width(4.dp))
            }
            if (!selectionMode) {
                IconButton(onClick = onEditMeta, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Default.Edit, contentDescription = "编辑别名", tint = colors.inkMuted, modifier = Modifier.size(17.dp))
                }
            }
        }
    }
}

@Composable
private fun AddAccountSheetContent(
    groups: List<GroupWithCount>,
    testResultText: String?,
    onTest: (String, String, ProviderPreset, String, Int, Boolean, Long, String?) -> Unit,
    onSave: (String, String, ProviderPreset, String, Int, Boolean, Long, SyncTier, String?) -> Unit
) {
    val colors = ZmailTheme.colors
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var selectedPreset by remember { mutableStateOf(ProviderPreset.QQ) }
    var imapHost by remember { mutableStateOf(ProviderPreset.QQ.imapHost) }
    var imapPort by remember { mutableStateOf(ProviderPreset.QQ.imapPort.toString()) }
    var selectedTier by remember { mutableStateOf(SyncTier.P0_PINNED) }
    val selectedGroupId = groups.firstOrNull()?.id ?: 1L
    var proxyOverride by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("添加邮箱账号", style = MaterialTheme.typography.titleLarge, color = colors.inkPrimary)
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
                ZmailFilterPill(
                    label = preset.displayName,
                    selected = selectedPreset == preset,
                    onClick = {
                        selectedPreset = preset
                        imapHost = preset.imapHost
                        imapPort = preset.imapPort.toString()
                    }
                )
            }
        }
        if (selectedPreset.setupHint.isNotBlank()) {
            Text(selectedPreset.setupHint, style = MaterialTheme.typography.bodySmall, color = colors.inkSecondary)
        }
        ZmailCleanTextField(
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
            label = "邮箱地址"
        )
        ZmailCleanTextField(
            value = password,
            onValueChange = { password = it },
            label = "密码 / 授权码",
            visualTransformation = PasswordVisualTransformation()
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ZmailCleanTextField(value = imapHost, onValueChange = { imapHost = it }, label = "IMAP 主机", modifier = Modifier.weight(1f))
            ZmailCleanTextField(value = imapPort, onValueChange = { imapPort = it }, label = "端口", modifier = Modifier.width(88.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SyncTier.entries.forEach { t ->
                ZmailFilterPill(label = t.displayName, selected = selectedTier == t, onClick = { selectedTier = t })
            }
        }
        ZmailCleanTextField(
            value = proxyOverride,
            onValueChange = { proxyOverride = it },
            label = "独立代理（可选，支持 {mail}）",
            placeholder = "socks5h://user.{mail}:pw@host:2260"
        )
        if (!testResultText.isNullOrBlank()) {
            Text(testResultText, style = MaterialTheme.typography.bodySmall, color = colors.inkPrimary)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(
                onClick = {
                    val p = imapPort.toIntOrNull() ?: 993
                    onTest(email, password, selectedPreset, imapHost, p, p == 993, selectedGroupId, proxyOverride)
                },
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier.weight(1f)
            ) { Text("测试连接") }
            Button(
                onClick = {
                    val p = imapPort.toIntOrNull() ?: 993
                    onSave(email, password, selectedPreset, imapHost, p, p == 993, selectedGroupId, selectedTier, proxyOverride)
                },
                shape = RoundedCornerShape(999.dp),
                colors = ButtonDefaults.buttonColors(containerColor = colors.primary),
                modifier = Modifier.weight(1f)
            ) { Text("保存账号") }
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun BatchImportSheetContent(
    groups: List<GroupWithCount>,
    onImport: (String, Long, SyncTier, String?) -> Unit
) {
    val colors = ZmailTheme.colors
    var rawText by remember { mutableStateOf("") }
    var selectedTier by remember { mutableStateOf(SyncTier.P1_ACTIVE) }
    val selectedGroupId = groups.firstOrNull()?.id ?: 1L
    var proxyOverride by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("批量导入账号", style = MaterialTheme.typography.titleLarge, color = colors.inkPrimary)
        Text(
            "每行一个账号：邮箱----授权码 · 邮箱----密码----host----port · 邮箱----密码----client_id----refresh_token",
            style = MaterialTheme.typography.bodySmall,
            color = colors.inkSecondary
        )
        ZmailCleanTextField(
            value = rawText,
            onValueChange = { rawText = it },
            label = "粘贴账号列表",
            placeholder = "user@qq.com----authcode\nuser@outlook.com----pw----uuid----0.AXEA...",
            singleLine = false,
            minLines = 4,
            maxLines = 8
        )
        Text("默认导入层级", style = MaterialTheme.typography.labelMedium, color = colors.inkSecondary)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SyncTier.entries.forEach { t ->
                ZmailFilterPill(label = t.displayName, selected = selectedTier == t, onClick = { selectedTier = t })
            }
        }
        ZmailCleanTextField(
            value = proxyOverride,
            onValueChange = { proxyOverride = it },
            label = "统一代理覆盖（可选，支持 {mail}）",
            placeholder = "socks5h://outlook.{mail}:token@127.0.0.1:2260"
        )
        Button(
            onClick = { onImport(rawText, selectedGroupId, selectedTier, proxyOverride) },
            shape = RoundedCornerShape(999.dp),
            colors = ButtonDefaults.buttonColors(containerColor = colors.primary),
            modifier = Modifier.fillMaxWidth().height(46.dp)
        ) { Text("开始导入") }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun GroupManagerDialog(
    groups: List<GroupWithCount>,
    onDismiss: () -> Unit,
    onCreate: (String, Long?, String?) -> Unit,
    onDelete: (Long) -> Unit
) {
    val colors = ZmailTheme.colors
    var name by remember { mutableStateOf("") }
    var proxy by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.card,
        title = { Text("管理分组与代理") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                groups.forEach { g ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("${g.name} (${g.accountCount})", fontWeight = FontWeight.Medium, color = colors.inkPrimary)
                            if (!g.proxyUrl.isNullOrBlank()) {
                                Text(g.proxyUrl!!, style = MaterialTheme.typography.labelSmall, color = colors.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        if (g.id != 1L) {
                            IconButton(onClick = { onDelete(g.id) }) {
                                Icon(Icons.Default.Delete, contentDescription = "删除分组", tint = colors.rose)
                            }
                        }
                    }
                }
                HorizontalDivider(color = colors.cardBorder)
                ZmailCleanTextField(value = name, onValueChange = { name = it }, label = "新建分组名称")
                ZmailCleanTextField(value = proxy, onValueChange = { proxy = it }, label = "分组代理模板（支持 {mail}）")
                OutlinedButton(
                    onClick = {
                        if (name.isNotBlank()) {
                            onCreate(name, null, proxy)
                            name = ""
                            proxy = ""
                        }
                    },
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.fillMaxWidth()
                ) { Text("添加分组") }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("完成") } }
    )
}
