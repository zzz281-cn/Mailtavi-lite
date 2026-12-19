package com.zmail.feature.accounts

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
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
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.automirrored.outlined.Label
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.ManageAccounts
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.Folder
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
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
import androidx.paging.LoadState
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import com.zmail.core.designsystem.SenderAvatar
import com.zmail.core.designsystem.ZmailCircleIconButton
import com.zmail.core.designsystem.ZmailCleanTextField
import com.zmail.core.designsystem.ZmailEmptyState
import com.zmail.core.designsystem.ZmailFilterPill
import com.zmail.core.designsystem.ZmailPillBadge
import com.zmail.core.designsystem.ZmailSearchPill
import com.zmail.core.designsystem.ZmailSegmentedTabs
import com.zmail.core.designsystem.ZmailTheme
import com.zmail.core.model.AccountStatus
import com.zmail.core.model.ProviderPreset
import com.zmail.core.model.SyncTier
import com.zmail.core.storage.AccountCategoryCounts
import com.zmail.core.storage.AccountListItem
import com.zmail.core.storage.GroupWithCount
import com.zmail.core.storage.ProviderCountItem
import com.zmail.core.storage.TagWithCount

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun AccountsScreen(
    onOpenAccount: (Long, String) -> Unit = { _, _ -> },
    viewModel: AccountsViewModel = hiltViewModel()
) {
    val colors = ZmailTheme.colors
    val filter by viewModel.filter.collectAsStateWithLifecycle()
    val selectedIds by viewModel.selectedIds.collectAsStateWithLifecycle()
    val selectionMode by viewModel.selectionMode.collectAsStateWithLifecycle()
    val groups by viewModel.groups.collectAsStateWithLifecycle()
    val tags by viewModel.tags.collectAsStateWithLifecycle()
    val tagsWithCounts by viewModel.tagsWithCounts.collectAsStateWithLifecycle()
    val categoryCounts by viewModel.categoryCounts.collectAsStateWithLifecycle()
    val providerCounts by viewModel.providerCounts.collectAsStateWithLifecycle()
    val expiringCount by viewModel.expiringCount.collectAsStateWithLifecycle()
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
    var showDirectorySheet by remember { mutableStateOf(false) }
    var directoryInitialTab by remember { mutableIntStateOf(0) }
    var showFilterSheet by remember { mutableStateOf(false) }
    var showSortMenu by remember { mutableStateOf(false) }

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
                    val loadedIds = pagingItems.itemSnapshotList.items.map { it.id }
                    val allSelected = loadedIds.isNotEmpty() && loadedIds.all { it in selectedIds }
                    ZmailCircleIconButton(
                        icon = Icons.Default.Close,
                        contentDescription = "取消选择",
                        onClick = { viewModel.clearSelection() },
                        containerColor = colors.card,
                        size = 34.dp
                    )
                    Text(
                        text = "已选 ${selectedIds.size} 个",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.inkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(start = 2.dp)
                    )
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = colors.card,
                        border = BorderStroke(1.dp, colors.cardBorder),
                        onClick = {
                            if (allSelected) {
                                viewModel.clearSelection()
                            } else {
                                viewModel.selectAll(loadedIds)
                            }
                        }
                    ) {
                        Row(
                            modifier = Modifier
                                .height(34.dp)
                                .padding(horizontal = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.SelectAll,
                                contentDescription = if (allSelected) "全不选" else "全选",
                                tint = colors.inkSecondary,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = if (allSelected) "全不选" else "全选",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium,
                                color = colors.inkPrimary,
                                maxLines = 1
                            )
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = colors.primary,
                        onClick = { viewModel.clearSelection() }
                    ) {
                        Box(
                            modifier = Modifier
                                .height(34.dp)
                                .padding(horizontal = 13.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "完成",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.onPrimary,
                                maxLines = 1
                            )
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "账号库",
                            style = MaterialTheme.typography.titleLarge,
                            color = colors.inkPrimary,
                            maxLines = 1
                        )
                        ZmailPillBadge("$totalCount", colors.primarySoft, colors.primary)
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        // Grouped porcelain management capsule: 标签 | 分组
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = colors.card,
                            border = BorderStroke(1.dp, colors.cardBorder)
                        ) {
                            Row(
                                modifier = Modifier.height(34.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxHeight()
                                        .clickable { showTagDialog = true }
                                        .padding(horizontal = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Outlined.Label,
                                        contentDescription = "标签管理",
                                        tint = colors.inkSecondary,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Text(
                                        text = "标签",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Medium,
                                        color = colors.inkPrimary,
                                        maxLines = 1
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .width(1.dp)
                                        .height(16.dp)
                                        .background(colors.inkMuted.copy(alpha = 0.35f))
                                )
                                Row(
                                    modifier = Modifier
                                        .fillMaxHeight()
                                        .clickable { showGroupDialog = true }
                                        .padding(horizontal = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Folder,
                                        contentDescription = "分组管理",
                                        tint = colors.inkSecondary,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Text(
                                        text = "分组",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Medium,
                                        color = colors.inkPrimary,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                        // Standalone tonal action pill: 多选
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = colors.primarySoft,
                            border = BorderStroke(1.dp, colors.primary.copy(alpha = 0.22f)),
                            onClick = { viewModel.toggleSelectionMode() }
                        ) {
                            Row(
                                modifier = Modifier
                                    .height(34.dp)
                                    .padding(horizontal = 11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Checklist,
                                    contentDescription = "批量多选",
                                    tint = colors.primary,
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(
                                    text = "多选",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.primary,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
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

            // Row 1: Capsule Search + Multi-Filter Trigger
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ZmailSearchPill(
                    value = filter.search,
                    onValueChange = viewModel::setSearch,
                    placeholder = "搜索邮箱、别名、备注…",
                    modifier = Modifier.weight(1f)
                )
                val advCount = filter.advancedFilterCount
                Box {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (advCount > 0) colors.primary else colors.card,
                        border = BorderStroke(1.dp, if (advCount > 0) colors.primary else colors.cardBorder),
                        onClick = { showFilterSheet = true },
                        modifier = Modifier.size(44.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.Tune,
                                contentDescription = "多维筛选",
                                tint = if (advCount > 0) colors.onPrimary else colors.inkPrimary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    if (advCount > 0) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .offset(x = 4.dp, y = (-4).dp)
                                .size(18.dp)
                                .clip(CircleShape)
                                .background(colors.canvas)
                                .padding(1.5.dp)
                                .clip(CircleShape)
                                .background(colors.rose),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "$advCount",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = Color.White
                            )
                        }
                    }
                }
            }

            // Row 2: Fixed 4-slot Primary Category Bar (zero clipping, single-select)
            val isAllQuick = filter.tier == null && filter.statusFilter == AccountStatusFilter.ALL
            val isP0Quick = filter.tier == SyncTier.P0_PINNED && filter.statusFilter == AccountStatusFilter.ALL
            val isP1Quick = filter.tier == SyncTier.P1_ACTIVE && filter.statusFilter == AccountStatusFilter.ALL
            val isIssueQuick = filter.statusFilter == AccountStatusFilter.ISSUES && filter.tier == null
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                QuickCategorySlot(
                    label = "全部",
                    count = categoryCounts.total,
                    selected = isAllQuick,
                    accentColor = colors.primary,
                    softColor = colors.primarySoft,
                    modifier = Modifier.weight(1f),
                    onClick = { viewModel.selectQuickViewAll() }
                )
                QuickCategorySlot(
                    label = "主力 P0",
                    count = categoryCounts.p0Count,
                    selected = isP0Quick,
                    accentColor = colors.primary,
                    softColor = colors.primarySoft,
                    modifier = Modifier.weight(1f),
                    onClick = { viewModel.selectQuickViewTier(SyncTier.P0_PINNED) }
                )
                QuickCategorySlot(
                    label = "活跃 P1",
                    count = categoryCounts.p1Count,
                    selected = isP1Quick,
                    accentColor = colors.indigo,
                    softColor = colors.indigoSoft,
                    modifier = Modifier.weight(1f),
                    onClick = { viewModel.selectQuickViewTier(SyncTier.P1_ACTIVE) }
                )
                QuickCategorySlot(
                    label = "异常",
                    count = categoryCounts.issueCount,
                    selected = isIssueQuick,
                    accentColor = colors.rose,
                    softColor = colors.roseSoft,
                    alertWhenNonZero = true,
                    modifier = Modifier.weight(1f),
                    onClick = { viewModel.selectQuickViewIssues() }
                )
            }

            // Row 3: Compact Directory & Sort Utility Row
            val selectedGroupName = groups.firstOrNull { it.id == filter.groupId }?.name
            val selectedProviderName = filter.providerPreset?.let { ProviderPreset.fromId(it).displayName }
            val selectedTagName = tagsWithCounts.firstOrNull { it.id == filter.tagId }?.name
            val directoryLabel = buildList {
                if (selectedGroupName != null) add(selectedGroupName)
                if (selectedProviderName != null) add(selectedProviderName)
                if (selectedTagName != null) add("#$selectedTagName")
            }.joinToString(" · ").ifBlank { "分类目录" }
            val hasDirectoryFilter = selectedGroupName != null || selectedProviderName != null || selectedTagName != null

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = if (hasDirectoryFilter) colors.primarySoft else colors.card,
                        border = BorderStroke(1.dp, if (hasDirectoryFilter) colors.primary.copy(alpha = 0.45f) else colors.cardBorder),
                        onClick = {
                            directoryInitialTab = when {
                                selectedTagName != null -> 2
                                selectedProviderName != null -> 1
                                else -> 0
                            }
                            showDirectorySheet = true
                        },
                        modifier = Modifier.height(32.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Folder,
                                contentDescription = null,
                                tint = if (hasDirectoryFilter) colors.primary else colors.inkSecondary,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = directoryLabel,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (hasDirectoryFilter) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (hasDirectoryFilter) colors.primary else colors.inkSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Icon(
                                imageVector = Icons.Default.KeyboardArrowDown,
                                contentDescription = null,
                                tint = if (hasDirectoryFilter) colors.primary else colors.inkMuted,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    }
                }
                Box {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = colors.card,
                        border = BorderStroke(1.dp, colors.cardBorder),
                        onClick = { showSortMenu = true },
                        modifier = Modifier.height(32.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Sort,
                                contentDescription = "排序",
                                tint = colors.inkSecondary,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = filter.sortMode.displayName,
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.inkSecondary,
                                maxLines = 1
                            )
                            Icon(
                                imageVector = Icons.Default.KeyboardArrowDown,
                                contentDescription = null,
                                tint = colors.inkMuted,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                    DropdownMenu(expanded = showSortMenu, onDismissRequest = { showSortMenu = false }) {
                        AccountSortMode.entries.forEach { mode ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = mode.displayName,
                                        color = if (filter.sortMode == mode) colors.primary else colors.inkPrimary,
                                        fontWeight = if (filter.sortMode == mode) FontWeight.SemiBold else FontWeight.Normal
                                    )
                                },
                                onClick = {
                                    viewModel.setSortMode(mode)
                                    showSortMenu = false
                                }
                            )
                        }
                    }
                }
            }

            // Row 4: Removable Active Filter Chips (shown only when secondary/advanced filters are active)
            val activeChips = buildList<Triple<String, Color, () -> Unit>> {
                if (filter.tier == SyncTier.P2_DORMANT) {
                    add(Triple("冷备 P2", colors.inkSecondary) { viewModel.setTierFilter(null) })
                }
                if (filter.statusFilter != AccountStatusFilter.ALL && filter.statusFilter != AccountStatusFilter.ISSUES) {
                    val accent = when (filter.statusFilter) {
                        AccountStatusFilter.AUTH_EXPIRED, AccountStatusFilter.EXPIRING -> colors.amber
                        AccountStatusFilter.ERROR -> colors.rose
                        AccountStatusFilter.ACTIVE -> colors.emerald
                        else -> colors.inkSecondary
                    }
                    add(Triple(filter.statusFilter.displayName, accent) { viewModel.setStatusFilter(AccountStatusFilter.ALL) })
                }
                if (selectedGroupName != null) {
                    add(Triple("分组: $selectedGroupName", colors.primary) { viewModel.setGroupFilter(null) })
                }
                if (selectedProviderName != null) {
                    add(Triple("服务商: $selectedProviderName", colors.indigo) { viewModel.setProviderFilter(null) })
                }
                if (selectedTagName != null) {
                    add(Triple("#$selectedTagName", colors.primary) { viewModel.setTagFilter(null) })
                }
                if (filter.proxyFilter != ProxyFilter.ALL) {
                    add(Triple(filter.proxyFilter.displayName, colors.emerald) { viewModel.setProxyFilter(ProxyFilter.ALL) })
                }
            }
            if (activeChips.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 14.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    activeChips.forEach { (label, accent, onRemove) ->
                        RemovableFilterChip(label = label, accentColor = accent, onRemove = onRemove)
                    }
                    TextButton(
                        onClick = { viewModel.resetAllFilters() },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        modifier = Modifier.height(28.dp)
                    ) {
                        Text("重置", style = MaterialTheme.typography.labelSmall, color = colors.inkSecondary)
                    }
                }
            }

            if (pagingItems.itemCount == 0 && pagingItems.loadState.refresh !is LoadState.Loading) {
                val hasActiveFilter = filter.hasAnyFilter
                if (totalCount > 0 && hasActiveFilter) {
                    ZmailEmptyState(
                        icon = Icons.Default.ManageAccounts,
                        title = "当前筛选无匹配账号",
                        subtitle = "账号库共有 $totalCount 个账号，可清除筛选条件查看全部",
                        actions = {
                            Button(
                                onClick = { viewModel.resetAllFilters() },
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
                                else onOpenAccount(item.id, item.email)
                            },
                            onLongClick = { viewModel.toggleSelect(item.id) },
                            onSync = { viewModel.syncSingleAccount(item.id) },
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
                onSave = { email, pw, preset, host, port, tls, gId, tier, proxy, smtpHost, smtpPort, smtpTls ->
                    viewModel.addSingleAccount(email, pw, preset, host, port, tls, gId, tier, proxy, smtpHost, smtpPort, smtpTls)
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
            onUpdateProxy = { id, proxy -> viewModel.updateGroupProxy(id, proxy) },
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

    if (showDirectorySheet) {
        CategoryDirectorySheet(
            initialTab = directoryInitialTab,
            groups = groups,
            providerCounts = providerCounts,
            tags = tagsWithCounts,
            totalCount = totalCount,
            selectedGroupId = filter.groupId,
            selectedProvider = filter.providerPreset,
            selectedTagId = filter.tagId,
            onSelectGroup = {
                viewModel.setGroupFilter(it)
                showDirectorySheet = false
            },
            onSelectProvider = {
                viewModel.setProviderFilter(it)
                showDirectorySheet = false
            },
            onSelectTag = {
                viewModel.setTagFilter(it)
                showDirectorySheet = false
            },
            onManageGroups = {
                showDirectorySheet = false
                showGroupDialog = true
            },
            onManageTags = {
                showDirectorySheet = false
                showTagDialog = true
            },
            onDismiss = { showDirectorySheet = false }
        )
    }

    if (showFilterSheet) {
        MultiFilterSheet(
            filter = filter,
            counts = categoryCounts,
            expiringCount = expiringCount,
            providerCounts = providerCounts,
            onSelectTier = { viewModel.setTierFilter(it) },
            onSelectStatus = { viewModel.setStatusFilter(it) },
            onSelectProvider = { viewModel.setProviderFilter(it) },
            onSelectProxy = { viewModel.setProxyFilter(it) },
            onSelectSort = { viewModel.setSortMode(it) },
            onResetAll = { viewModel.resetAllFilters() },
            onDismiss = { showFilterSheet = false }
        )
    }
}

@Composable
private fun QuickCategorySlot(
    label: String,
    count: Int,
    selected: Boolean,
    accentColor: Color,
    softColor: Color,
    modifier: Modifier = Modifier,
    alertWhenNonZero: Boolean = false,
    onClick: () -> Unit
) {
    val colors = ZmailTheme.colors
    val showAlertTint = alertWhenNonZero && count > 0 && !selected
    val bg = when {
        selected -> accentColor
        showAlertTint -> colors.roseSoft
        else -> colors.card
    }
    val border = when {
        selected -> accentColor
        showAlertTint -> colors.rose.copy(alpha = 0.45f)
        else -> colors.cardBorder
    }
    val countColor = when {
        selected -> Color.White
        showAlertTint -> colors.rose
        else -> colors.inkPrimary
    }
    val labelColor = when {
        selected -> Color.White.copy(alpha = 0.92f)
        showAlertTint -> colors.rose
        else -> colors.inkSecondary
    }

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = bg,
        border = BorderStroke(1.dp, border),
        onClick = onClick
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = "$count",
                style = MaterialTheme.typography.titleSmall.copy(
                    fontWeight = FontWeight.Bold,
                    fontFeatureSettings = "tnum"
                ),
                color = countColor,
                maxLines = 1
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = labelColor,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun RemovableFilterChip(
    label: String,
    accentColor: Color,
    onRemove: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = accentColor.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.35f)),
        onClick = onRemove,
        modifier = Modifier.height(28.dp)
    ) {
        Row(
            modifier = Modifier.padding(start = 10.dp, end = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = accentColor,
                maxLines = 1
            )
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = "移除筛选",
                tint = accentColor,
                modifier = Modifier.size(12.dp)
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CategoryDirectorySheet(
    initialTab: Int,
    groups: List<GroupWithCount>,
    providerCounts: List<ProviderCountItem>,
    tags: List<TagWithCount>,
    totalCount: Int,
    selectedGroupId: Long?,
    selectedProvider: String?,
    selectedTagId: Long?,
    onSelectGroup: (Long?) -> Unit,
    onSelectProvider: (String?) -> Unit,
    onSelectTag: (Long?) -> Unit,
    onManageGroups: () -> Unit,
    onManageTags: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = ZmailTheme.colors
    var selectedTab by remember { mutableIntStateOf(initialTab) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.card
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "分类目录",
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.inkPrimary,
                    modifier = Modifier.weight(1f)
                )
                if (selectedTab == 0) {
                    TextButton(onClick = onManageGroups) { Text("管理分组") }
                } else if (selectedTab == 2) {
                    TextButton(onClick = onManageTags) { Text("管理标签") }
                }
            }

            ZmailSegmentedTabs(
                tabs = listOf("分组树 (${groups.size})", "服务商 (${providerCounts.size})", "标签 (${tags.size})"),
                selectedIndex = selectedTab,
                onSelect = { selectedTab = it }
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(320.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                when (selectedTab) {
                    0 -> {
                        DirectoryOptionRow(
                            title = "全部分组",
                            count = totalCount,
                            selected = selectedGroupId == null,
                            onClick = { onSelectGroup(null) }
                        )
                        val orderedTree = remember(groups) { flattenGroupTree(groups) }
                        orderedTree.forEach { (g, depth) ->
                            DirectoryOptionRow(
                                title = if (depth > 0) "${"└ ".repeat(1)}${g.name}" else g.name,
                                count = g.accountCount,
                                selected = selectedGroupId == g.id,
                                indentDp = (depth * 18).dp,
                                badge = if (!g.proxyUrl.isNullOrBlank()) "代理" else null,
                                onClick = { onSelectGroup(g.id) }
                            )
                        }
                    }
                    1 -> {
                        DirectoryOptionRow(
                            title = "全部服务商",
                            count = totalCount,
                            selected = selectedProvider == null,
                            onClick = { onSelectProvider(null) }
                        )
                        providerCounts.forEach { item ->
                            val preset = ProviderPreset.fromId(item.providerPreset)
                            DirectoryOptionRow(
                                title = preset.displayName,
                                count = item.count,
                                selected = selectedProvider == item.providerPreset,
                                onClick = { onSelectProvider(item.providerPreset) }
                            )
                        }
                    }
                    else -> {
                        DirectoryOptionRow(
                            title = "全部标签",
                            count = totalCount,
                            selected = selectedTagId == null,
                            onClick = { onSelectTag(null) }
                        )
                        if (tags.isEmpty()) {
                            Box(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 36.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("暂无标签，点击右上角「管理标签」新建", style = MaterialTheme.typography.bodySmall, color = colors.inkMuted)
                            }
                        } else {
                            tags.forEach { t ->
                                val dotColor = runCatching { Color(android.graphics.Color.parseColor(t.colorHex)) }
                                    .getOrDefault(colors.primary)
                                DirectoryOptionRow(
                                    title = "#${t.name}",
                                    count = t.accountCount,
                                    selected = selectedTagId == t.id,
                                    dotColor = dotColor,
                                    onClick = { onSelectTag(t.id) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DirectoryOptionRow(
    title: String,
    count: Int,
    selected: Boolean,
    indentDp: androidx.compose.ui.unit.Dp = 0.dp,
    badge: String? = null,
    dotColor: Color? = null,
    onClick: () -> Unit
) {
    val colors = ZmailTheme.colors
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (selected) colors.primarySoft else colors.surfaceSoft,
        border = BorderStroke(1.dp, if (selected) colors.primary.copy(alpha = 0.4f) else Color.Transparent),
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = indentDp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (dotColor != null) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(dotColor)
                )
            }
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (selected) colors.primary else colors.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (badge != null) {
                ZmailPillBadge(badge, colors.emeraldSoft, colors.emerald)
            }
            ZmailPillBadge(
                text = "$count",
                containerColor = if (selected) colors.primary else colors.card,
                contentColor = if (selected) colors.onPrimary else colors.inkSecondary
            )
        }
    }
}

private fun flattenGroupTree(groups: List<GroupWithCount>): List<Pair<GroupWithCount, Int>> {
    val byParent = groups.groupBy { it.parentId }
    val out = mutableListOf<Pair<GroupWithCount, Int>>()
    val visited = mutableSetOf<Long>()
    fun walk(parentId: Long?, depth: Int) {
        if (depth > 4) return
        byParent[parentId].orEmpty().forEach { g ->
            if (visited.add(g.id)) {
                out += g to depth
                walk(g.id, depth + 1)
            }
        }
    }
    walk(null, 0)
    // Include any orphaned children cleanly at root level
    groups.filter { it.id !in visited }.forEach { out += it to 0 }
    return out
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun MultiFilterSheet(
    filter: AccountsFilter,
    counts: AccountCategoryCounts,
    expiringCount: Int,
    providerCounts: List<ProviderCountItem>,
    onSelectTier: (SyncTier?) -> Unit,
    onSelectStatus: (AccountStatusFilter) -> Unit,
    onSelectProvider: (String?) -> Unit,
    onSelectProxy: (ProxyFilter) -> Unit,
    onSelectSort: (AccountSortMode) -> Unit,
    onResetAll: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = ZmailTheme.colors
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.card
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text("多维筛选与排序", style = MaterialTheme.typography.titleLarge, color = colors.inkPrimary)

            // 1. Sync Tier
            FilterSectionTitle("同步层级")
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ZmailFilterPill(
                    label = "全部 (${counts.total})",
                    selected = filter.tier == null,
                    onClick = { onSelectTier(null) }
                )
                ZmailFilterPill(
                    label = "P0 主力 (${counts.p0Count})",
                    selected = filter.tier == SyncTier.P0_PINNED,
                    onClick = { onSelectTier(if (filter.tier == SyncTier.P0_PINNED) null else SyncTier.P0_PINNED) }
                )
                ZmailFilterPill(
                    label = "P1 活跃 (${counts.p1Count})",
                    selected = filter.tier == SyncTier.P1_ACTIVE,
                    onClick = { onSelectTier(if (filter.tier == SyncTier.P1_ACTIVE) null else SyncTier.P1_ACTIVE) }
                )
                ZmailFilterPill(
                    label = "P2 冷备 (${counts.p2Count})",
                    selected = filter.tier == SyncTier.P2_DORMANT,
                    onClick = { onSelectTier(if (filter.tier == SyncTier.P2_DORMANT) null else SyncTier.P2_DORMANT) }
                )
            }

            // 2. Health Status
            FilterSectionTitle("健康状态")
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val statusItems = listOf(
                    Triple(AccountStatusFilter.ALL, "全部", counts.total),
                    Triple(AccountStatusFilter.ACTIVE, "正常", counts.activeCount),
                    Triple(AccountStatusFilter.ISSUES, "全部异常", counts.issueCount),
                    Triple(AccountStatusFilter.AUTH_EXPIRED, "授权失效", counts.authExpiredCount),
                    Triple(AccountStatusFilter.ERROR, "连接异常", counts.errorCount),
                    Triple(AccountStatusFilter.EXPIRING, "Token 临期≤7天", expiringCount),
                    Triple(AccountStatusFilter.DISABLED, "已停用", counts.disabledCount)
                )
                statusItems.forEach { (mode, label, c) ->
                    val (selBg, selFg) = when (mode) {
                        AccountStatusFilter.ISSUES, AccountStatusFilter.ERROR -> colors.rose to Color.White
                        AccountStatusFilter.AUTH_EXPIRED, AccountStatusFilter.EXPIRING -> colors.amber to Color.White
                        AccountStatusFilter.ACTIVE -> colors.emerald to Color.White
                        AccountStatusFilter.DISABLED -> colors.inkSecondary to colors.card
                        AccountStatusFilter.ALL -> colors.primary to colors.onPrimary
                    }
                    ZmailFilterPill(
                        label = "$label ($c)",
                        selected = filter.statusFilter == mode,
                        selectedContainerColor = selBg,
                        selectedContentColor = selFg,
                        onClick = { onSelectStatus(mode) }
                    )
                }
            }

            // 3. Providers
            if (providerCounts.isNotEmpty()) {
                FilterSectionTitle("邮箱服务商")
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ZmailFilterPill(
                        label = "全部服务商",
                        selected = filter.providerPreset == null,
                        onClick = { onSelectProvider(null) }
                    )
                    providerCounts.forEach { p ->
                        val name = ProviderPreset.fromId(p.providerPreset).displayName
                        ZmailFilterPill(
                            label = "$name (${p.count})",
                            selected = filter.providerPreset == p.providerPreset,
                            onClick = {
                                onSelectProvider(if (filter.providerPreset == p.providerPreset) null else p.providerPreset)
                            }
                        )
                    }
                }
            }

            // 4. Proxy Routing
            FilterSectionTitle("代理路由")
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ZmailFilterPill(
                    label = "全部路由",
                    selected = filter.proxyFilter == ProxyFilter.ALL,
                    onClick = { onSelectProxy(ProxyFilter.ALL) }
                )
                ZmailFilterPill(
                    label = "独立代理 (${counts.customProxyCount})",
                    selected = filter.proxyFilter == ProxyFilter.CUSTOM,
                    selectedContainerColor = colors.emerald,
                    selectedContentColor = Color.White,
                    onClick = { onSelectProxy(ProxyFilter.CUSTOM) }
                )
                ZmailFilterPill(
                    label = "默认/继承 (${(counts.total - counts.customProxyCount).coerceAtLeast(0)})",
                    selected = filter.proxyFilter == ProxyFilter.DEFAULT,
                    onClick = { onSelectProxy(ProxyFilter.DEFAULT) }
                )
            }

            // 5. Sort Mode
            FilterSectionTitle("排序方式")
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AccountSortMode.entries.forEach { mode ->
                    ZmailFilterPill(
                        label = mode.displayName,
                        selected = filter.sortMode == mode,
                        onClick = { onSelectSort(mode) }
                    )
                }
            }

            HorizontalDivider(color = colors.cardBorder)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onResetAll,
                    shape = RoundedCornerShape(999.dp),
                    border = BorderStroke(1.dp, colors.cardBorder),
                    modifier = Modifier.weight(1f).height(44.dp)
                ) {
                    Text("重置全部", color = colors.inkPrimary)
                }
                Button(
                    onClick = onDismiss,
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = colors.primary),
                    modifier = Modifier.weight(1f).height(44.dp)
                ) {
                    Text("完成")
                }
            }
        }
    }
}

@Composable
private fun FilterSectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = ZmailTheme.colors.inkPrimary
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AccountCard(
    item: AccountListItem,
    selectionMode: Boolean,
    checked: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onSync: () -> Unit,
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
                IconButton(onClick = onSync, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Default.Sync, contentDescription = "同步此账号", tint = colors.primary, modifier = Modifier.size(17.dp))
                }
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
    onSave: (String, String, ProviderPreset, String, Int, Boolean, Long, SyncTier, String?, String, Int, Boolean) -> Unit
) {
    val colors = ZmailTheme.colors
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var selectedPreset by remember { mutableStateOf(ProviderPreset.QQ) }
    var imapHost by remember { mutableStateOf(ProviderPreset.QQ.imapHost) }
    var imapPort by remember { mutableStateOf(ProviderPreset.QQ.imapPort.toString()) }
    var smtpHost by remember { mutableStateOf(ProviderPreset.QQ.smtpHost) }
    var smtpPort by remember { mutableStateOf(ProviderPreset.QQ.smtpPort.toString()) }
    var selectedTier by remember { mutableStateOf(SyncTier.P0_PINNED) }
    var selectedGroupId by remember {
        mutableLongStateOf(groups.firstOrNull { it.id == 1L }?.id ?: groups.firstOrNull()?.id ?: 1L)
    }
    var proxyOverride by remember { mutableStateOf("") }
    val isOutlookEmail = ProviderPreset.detectByEmail(email) == ProviderPreset.OUTLOOK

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
                        smtpHost = preset.smtpHost
                        smtpPort = preset.smtpPort.toString()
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
                    smtpHost = detected.smtpHost
                    smtpPort = detected.smtpPort.toString()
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
        if (isOutlookEmail) {
            Text(
                "提示：Outlook / Hotmail 需使用 OAuth2 授权，请前往「维护」页发起浏览器授权或使用批量导入。",
                style = MaterialTheme.typography.bodySmall,
                color = colors.amber
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ZmailCleanTextField(value = imapHost, onValueChange = { imapHost = it }, label = "IMAP 主机", modifier = Modifier.weight(1f))
            ZmailCleanTextField(value = imapPort, onValueChange = { imapPort = it }, label = "端口", modifier = Modifier.width(88.dp))
        }
        if (selectedPreset == ProviderPreset.CUSTOM_IMAP) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ZmailCleanTextField(value = smtpHost, onValueChange = { smtpHost = it }, label = "SMTP 主机", modifier = Modifier.weight(1f))
                ZmailCleanTextField(value = smtpPort, onValueChange = { smtpPort = it }, label = "端口", modifier = Modifier.width(88.dp))
            }
        }
        if (groups.size > 1) {
            Text("所属分组", style = MaterialTheme.typography.labelMedium, color = colors.inkSecondary)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                groups.forEach { g ->
                    ZmailFilterPill(
                        label = g.name,
                        selected = selectedGroupId == g.id,
                        onClick = { selectedGroupId = g.id }
                    )
                }
            }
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
                    val sp = smtpPort.toIntOrNull() ?: 465
                    onSave(email, password, selectedPreset, imapHost, p, p == 993, selectedGroupId, selectedTier, proxyOverride, smtpHost, sp, sp == 465)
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
    var selectedGroupId by remember {
        mutableLongStateOf(groups.firstOrNull { it.id == 1L }?.id ?: groups.firstOrNull()?.id ?: 1L)
    }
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
        if (groups.size > 1) {
            Text("导入目标分组", style = MaterialTheme.typography.labelMedium, color = colors.inkSecondary)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                groups.forEach { g ->
                    ZmailFilterPill(
                        label = g.name,
                        selected = selectedGroupId == g.id,
                        onClick = { selectedGroupId = g.id }
                    )
                }
            }
        }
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
    onUpdateProxy: (Long, String?) -> Unit,
    onDelete: (Long) -> Unit
) {
    val colors = ZmailTheme.colors
    var name by remember { mutableStateOf("") }
    var proxy by remember { mutableStateOf("") }
    var parentId by remember { mutableStateOf<Long?>(null) }
    var editingGroup by remember { mutableStateOf<GroupWithCount?>(null) }
    var editProxyDraft by remember { mutableStateOf("") }

    val parentMap = remember(groups) { groups.associateBy { it.id } }
    fun depthOf(g: GroupWithCount): Int {
        var d = 0
        var cur = g.parentId?.let { parentMap[it] }
        while (cur != null && d < 5) {
            d++
            cur = cur.parentId?.let { parentMap[it] }
        }
        return d
    }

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
                    val prefix = "  ".repeat(depthOf(g)) + if (g.parentId != null) "└ " else ""
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("$prefix${g.name} (${g.accountCount})", fontWeight = FontWeight.Medium, color = colors.inkPrimary)
                            if (!g.proxyUrl.isNullOrBlank()) {
                                Text(g.proxyUrl!!, style = MaterialTheme.typography.labelSmall, color = colors.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        IconButton(onClick = {
                            editingGroup = g
                            editProxyDraft = g.proxyUrl.orEmpty()
                        }) {
                            Icon(Icons.Default.Edit, contentDescription = "编辑分组代理", tint = colors.inkSecondary)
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
                val eligibleParents = groups.filter { depthOf(it) < 2 }
                if (eligibleParents.isNotEmpty()) {
                    Text("父分组（支持三级代理继承）", style = MaterialTheme.typography.labelSmall, color = colors.inkSecondary)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ZmailFilterPill(label = "顶层", selected = parentId == null, onClick = { parentId = null })
                        eligibleParents.forEach { p ->
                            ZmailFilterPill(
                                label = p.name,
                                selected = parentId == p.id,
                                onClick = { parentId = p.id }
                            )
                        }
                    }
                }
                ZmailCleanTextField(value = proxy, onValueChange = { proxy = it }, label = "分组代理模板（支持 {mail}）")
                OutlinedButton(
                    onClick = {
                        if (name.isNotBlank()) {
                            onCreate(name, parentId, proxy)
                            name = ""
                            proxy = ""
                            parentId = null
                        }
                    },
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.fillMaxWidth()
                ) { Text("添加分组") }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("完成") } }
    )

    editingGroup?.let { target ->
        AlertDialog(
            onDismissRequest = { editingGroup = null },
            containerColor = colors.card,
            title = { Text("编辑「${target.name}」代理") },
            text = {
                ZmailCleanTextField(
                    value = editProxyDraft,
                    onValueChange = { editProxyDraft = it },
                    label = "代理模板（留空清除并继承上级/全局）"
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onUpdateProxy(target.id, editProxyDraft)
                        editingGroup = null
                    },
                    shape = RoundedCornerShape(999.dp)
                ) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { editingGroup = null }) { Text("取消") } }
        )
    }
}
