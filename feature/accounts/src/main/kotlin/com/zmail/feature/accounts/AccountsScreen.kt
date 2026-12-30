package com.zmail.feature.accounts

import android.content.ClipboardManager
import android.content.ClipData
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.LazyGridState
import com.zmail.core.designsystem.LocalMailLayout
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.automirrored.outlined.Label
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.ManageAccounts
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.first
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import androidx.paging.LoadState
import com.zmail.core.designsystem.SenderAvatar
import com.zmail.core.designsystem.ZmailBanner
import com.zmail.core.designsystem.ZmailCardShape
import com.zmail.core.designsystem.ZmailCircleIconButton
import com.zmail.core.designsystem.ZmailCleanTextField
import com.zmail.core.designsystem.ZmailDropdownDivider
import com.zmail.core.designsystem.ZmailDropdownMenu
import com.zmail.core.designsystem.ZmailDropdownMenuItem
import com.zmail.core.designsystem.ZmailEmptyState
import com.zmail.core.designsystem.ZmailFilterPill
import com.zmail.core.designsystem.ZmailMessageEffect
import com.zmail.core.designsystem.ZmailModalWindow
import androidx.compose.ui.unit.sp
import com.zmail.core.designsystem.ZmailPillBadge
import com.zmail.core.designsystem.ZmailSearchPill
import com.zmail.core.designsystem.ZmailSegmentedTabs
import com.zmail.core.designsystem.ZmailSnackbarHost
import com.zmail.core.designsystem.ZmailTheme
import com.zmail.core.designsystem.ZmailTopBar
import com.zmail.core.model.AccountStatus
import com.zmail.core.model.BatchImportParser
import com.zmail.core.model.ConnectionTestResult
import com.zmail.core.model.MailProtocol
import com.zmail.core.model.PreferredChannel
import com.zmail.core.model.ProviderCategory
import com.zmail.core.model.ProviderPreset
import com.zmail.core.model.SyncTier
import com.zmail.core.storage.AccountCategoryCounts
import com.zmail.core.storage.AccountListItem
import com.zmail.core.storage.GroupWithCount
import com.zmail.core.storage.ProviderCountItem
import com.zmail.core.sync.MailServerProbeResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun AccountsScreen(
    onOpenAccount: (Long, String) -> Unit = { _, _ -> },
    onOpenOutlookOAuth: (String) -> Unit = {},
    viewModel: AccountsViewModel = hiltViewModel()
) {
    val colors = ZmailTheme.colors
    val filter = viewModel.filter.collectAsStateWithLifecycle().value
    val selectedIds by viewModel.selectedIds.collectAsStateWithLifecycle()
    val selectionMode by viewModel.selectionMode.collectAsStateWithLifecycle()
    val compactActions = LocalMailLayout.current.content < 800
    var searchFocused by remember { mutableStateOf(false) }
    val searching = searchFocused && WindowInsets.ime.getBottom(LocalDensity.current) > 0
    BackHandler(enabled = selectionMode) { viewModel.clearSelection() }
    val groups by viewModel.groups.collectAsStateWithLifecycle()
    val tags by viewModel.tags.collectAsStateWithLifecycle()
    val accountTagsByAccountId by viewModel.accountTagsByAccountId.collectAsStateWithLifecycle()
    val categoryCounts by viewModel.categoryCounts.collectAsStateWithLifecycle()
    val totalCount = categoryCounts?.total
    val message by viewModel.message.collectAsStateWithLifecycle()
    val batchProgress by viewModel.batchProgress.collectAsStateWithLifecycle()
    val testResult by viewModel.testResult.collectAsStateWithLifecycle()
    val isTestingConnection by viewModel.isTestingConnection.collectAsStateWithLifecycle()
    val isProbingServer by viewModel.isProbingServer.collectAsStateWithLifecycle()
    val requested = remember(filter, groups) { filter.query(groups) }
    val pages = viewModel.accountPages.collectAsStateWithLifecycle().value
    val pagingItems = pages.rows.collectAsLazyPagingItems()
    val loadState = pagingItems.loadState
    val listState = accountListState(requested, pages.query, totalCount, pagingItems.itemCount, loadState.refresh)
    val rowCount = if (listState == AccountListState.CONTENT) pagingItems.itemCount else 0

    val snackbarHostState = remember { SnackbarHostState() }
    val uiScope = rememberCoroutineScope()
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
    var logAccount by remember { mutableStateOf<AccountListItem?>(null) }
    var shareAccount by remember { mutableStateOf<AccountListItem?>(null) }
    var deleteAccount by remember { mutableStateOf<AccountListItem?>(null) }
    var editingAccount by remember { mutableStateOf<AccountListItem?>(null) }
    var editingLoginAccountId by remember { mutableStateOf<Long?>(null) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var showFilterSheet by remember { mutableStateOf(false) }
    var showSortMenu by remember { mutableStateOf(false) }

    ZmailMessageEffect(message, snackbarHostState, viewModel::consumeMessage)

    val accountGrid = rememberSaveable(requested, saver = LazyGridState.Saver) { LazyGridState() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    fun copySelectedAddresses() {
        uiScope.launch {
            try {
                val result = viewModel.exportSelectedText(includeSecrets = false)
                if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return@launch
                val cm = context.getSystemService(ClipboardManager::class.java)
                cm?.setPrimaryClip(ClipData.newPlainText("邮箱列表", result.text))
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                snackbarHostState.showSnackbar("未能复制邮箱列表，请重试")
            }
        }
    }

    Scaffold(
        containerColor = colors.canvas,
        floatingActionButton = {
            if (!selectionMode && !searching && (totalCount == 0 || !filter.hasAnyFilter || rowCount > 0)) {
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
                    ZmailDropdownMenu(expanded = fabExpanded, onDismissRequest = { fabExpanded = false }) {
                        ZmailDropdownMenuItem(
                            text = "添加单个账号",
                            leadingIcon = Icons.Default.Add,
                            onClick = {
                                fabExpanded = false
                                viewModel.clearTestResult()
                                showAddSheet = true
                            }
                        )
                        ZmailDropdownMenuItem(
                            text = "批量导入账号",
                            leadingIcon = Icons.AutoMirrored.Filled.PlaylistAdd,
                            onClick = {
                                fabExpanded = false
                                showImportSheet = true
                            }
                        )
                        ZmailDropdownDivider()
                        ZmailDropdownMenuItem(
                            text = "管理分组与代理",
                            leadingIcon = Icons.Outlined.Folder,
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
                    var more by remember { mutableStateOf(false) }
                    val actions = listOf<Pair<String, () -> Unit>>(
                        "拉信" to { viewModel.batchSyncSelected() },
                        "续期" to { viewModel.batchRefreshSelectedTokens(context) },
                        "开自动" to { viewModel.batchSetAutoRenew(true) },
                        "关自动" to { viewModel.batchSetAutoRenew(false) },
                        "分层" to { showBatchTierDialog = true },
                        "分组" to { showBatchMoveDialog = true },
                        "标签" to { showBatchTagDialog = true },
                        "改代理" to { showBatchProxyDialog = true },
                        "复制" to { copySelectedAddresses() },
                        "导出" to { showBatchExportDialog = true },
                        "停用" to { viewModel.batchSetStatus(AccountStatus.DISABLED) },
                        "启用" to { viewModel.batchSetStatus(AccountStatus.ACTIVE) },
                        "删除" to { showDeleteConfirm = true }
                    )
                    val visible = if (!compactActions) actions.size
                        else if (LocalMailLayout.current.fontScale > 1.35f) 3 else 4
                    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        actions.take(visible).forEach { (title, perform) ->
                            TextButton(onClick = perform, modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(0.dp)) {
                                Text(title, color = if (title == "删除") colors.rose else colors.primary)
                            }
                        }
                        if (visible < actions.size) {
                            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                                TextButton(onClick = { more = true }, contentPadding = PaddingValues(0.dp)) {
                                    Text("更多", color = colors.primary)
                                }
                                ZmailDropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                                    actions.drop(visible).forEach { (title, perform) ->
                                        if (title == "删除") ZmailDropdownDivider()
                                        ZmailDropdownMenuItem(
                                            text = title,
                                            destructive = title == "删除",
                                            onClick = { more = false; perform() }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        snackbarHost = { ZmailSnackbarHost(snackbarHostState) }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = padding.calculateBottomPadding())
        ) {
            if (selectionMode) {
                Row(
                    modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 18.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val matches by viewModel.selectionCandidates.collectAsStateWithLifecycle()
                    val candidates = matches?.selectableIds(requested, listState).orEmpty()
                    val allSelected = candidates.isNotEmpty() && selectedIds == candidates
                    if (!compactActions) ZmailCircleIconButton(
                        icon = Icons.Default.Close,
                        contentDescription = "取消选择",
                        onClick = { viewModel.clearSelection() },
                        containerColor = colors.card,
                        size = 34.dp
                    )
                    Text(
                        text = "已选 ${selectedIds.size}",
                        style = if (compactActions) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleMedium,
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
                        enabled = candidates.isNotEmpty(),
                        onClick = {
                            if (allSelected) {
                                viewModel.clearSelection()
                            } else {
                                viewModel.selectAll(candidates)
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
                }
            } else {
                val actions: @Composable RowScope.() -> Unit = {
                    AccountAction("标签", Icons.AutoMirrored.Outlined.Label) { showTagDialog = true }
                    AccountAction("分组", Icons.Outlined.Folder) { showGroupDialog = true }
                    AccountAction("多选", Icons.Outlined.Checklist) { viewModel.toggleSelectionMode() }
                }
                val window = LocalMailLayout.current
                if (window.content < 164 + 176 * window.fontScale) {
                    ZmailTopBar("邮箱库", Modifier.statusBarsPadding())
                    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween, content = actions)
                } else {
                    ZmailTopBar("邮箱库", Modifier.statusBarsPadding(), actions = actions)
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

            val layout = LocalMailLayout.current
            val scrollFilters = layout.scrollAccountFilters || layout.height < 690 || layout.fontScale >= 1.3f
            val filterInset = if (scrollFilters) 0.dp else 16.dp
            val filters: @Composable () -> Unit = {
                Column {
                    val allStatuses = filter.statusFilter == AccountStatusFilter.ALL
                    if (!searching) ZmailBanner(Modifier.padding(horizontal = filterInset, vertical = 2.dp), contentPadding = PaddingValues(horizontal = 5.dp, vertical = 4.dp)) {
                        if (layout.fontScale >= 1.5f) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    MailboxMetric("全部", totalCount, filter.tier == null && allStatuses) {
                                        viewModel.selectQuickViewAll()
                                    }
                                    MailboxMetric("主要 P0", categoryCounts?.p0Count, filter.tier == SyncTier.P0_PINNED && allStatuses) {
                                        viewModel.selectQuickViewTier(SyncTier.P0_PINNED)
                                    }
                                }
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    MailboxMetric("活跃 P1", categoryCounts?.p1Count, filter.tier == SyncTier.P1_ACTIVE && allStatuses) {
                                        viewModel.selectQuickViewTier(SyncTier.P1_ACTIVE)
                                    }
                                    MailboxMetric("异常", categoryCounts?.issueCount,
                                        filter.statusFilter == AccountStatusFilter.ISSUES && filter.tier == null, alert = true) {
                                        viewModel.selectQuickViewIssues()
                                    }
                                }
                            }
                        } else {
                            Row(Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                MailboxMetric("全部", totalCount, filter.tier == null && allStatuses) {
                                    viewModel.selectQuickViewAll()
                                }
                                MailboxMetric("主要 P0", categoryCounts?.p0Count, filter.tier == SyncTier.P0_PINNED && allStatuses) {
                                    viewModel.selectQuickViewTier(SyncTier.P0_PINNED)
                                }
                                MailboxMetric("活跃 P1", categoryCounts?.p1Count, filter.tier == SyncTier.P1_ACTIVE && allStatuses) {
                                    viewModel.selectQuickViewTier(SyncTier.P1_ACTIVE)
                                }
                                MailboxMetric("异常", categoryCounts?.issueCount,
                                    filter.statusFilter == AccountStatusFilter.ISSUES && filter.tier == null, alert = true) {
                                    viewModel.selectQuickViewIssues()
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = filterInset, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ZmailSearchPill(
                            value = filter.search,
                            onValueChange = viewModel::setSearch,
                            placeholder = "搜索邮箱、别名、备注…",
                            modifier = Modifier.weight(1f).onFocusChanged { searchFocused = it.hasFocus }
                        )
                        val advCount = filter.advancedFilterCount
                        Box {
                            Surface(
                                shape = CircleShape,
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

                    // Row 4: Removable Active Filter Chips (shown only when secondary/advanced filters are active)
                    val activeChips = buildList<Triple<String, Color, () -> Unit>> {
                        if (filter.tier == SyncTier.P2_DORMANT) {
                            add(Triple("冷备 P2", colors.inkSecondary) { viewModel.setTierFilter(null) })
                        }
                        if (filter.statusFilter != AccountStatusFilter.ALL && filter.statusFilter != AccountStatusFilter.ISSUES) {
                            val accent = when (filter.statusFilter) {
                                AccountStatusFilter.AUTH_EXPIRED, AccountStatusFilter.EXPIRING -> colors.amber
                                AccountStatusFilter.NEEDS_AUTH, AccountStatusFilter.ERROR -> colors.rose
                                AccountStatusFilter.ACTIVE -> colors.emerald
                                AccountStatusFilter.UNKNOWN_EXPIRY -> colors.indigo
                                else -> colors.inkSecondary
                            }
                            add(Triple(filter.statusFilter.displayName, accent) { viewModel.setStatusFilter(AccountStatusFilter.ALL) })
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
                }
            }
            val emptyState: @Composable () -> Unit = {
                if (listState == AccountListState.NO_MATCH) {
                    ZmailEmptyState(
                        icon = Icons.Default.ManageAccounts,
                        title = "当前筛选无匹配账号",
                        subtitle = "邮箱库共有 $totalCount 个账号，可清除筛选条件查看全部",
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
                        subtitle = "添加一个邮箱，或批量导入已有的账号列表。",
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
            }
            if (!scrollFilters) filters()
            val headerCount = (if (scrollFilters) 1 else 0) + (if (searching) 0 else 1)
            LaunchedEffect(lifecycle, accountGrid, pagingItems, headerCount) {
                lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                    val position = viewModel.returnPosition ?: return@repeatOnLifecycle
                    if (position.query != requested) {
                        viewModel.returnPosition = null
                        return@repeatOnLifecycle
                    }
                    if (pages.query != requested) return@repeatOnLifecycle
                    snapshotFlow { pagingItems.loadState.refresh }.first { it !is LoadState.Loading }
                    val ids = pagingItems.itemSnapshotList.items.map { it.id }
                    if (ids.isNotEmpty()) {
                        accountGrid.requestScrollToItem(position.indexFor(ids, headerCount), position.offset)
                    }
                    viewModel.returnPosition = null
                }
            }
            LazyVerticalGrid(
                state = accountGrid,
                columns = GridCells.Fixed(layout.accountColumns(rowCount)),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp,
                    bottom = if (searching) WindowInsets.ime.asPaddingValues().calculateBottomPadding() else 92.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (scrollFilters) {
                    item(key = "filters", span = { GridItemSpan(maxLineSpan) }) { filters() }
                }
                // Reserve the first row before Room emits counts so Paging cannot
                // anchor the first account above the newly inserted categories.
                if (!searching) {
                    item(key = "categories", span = { GridItemSpan(maxLineSpan) }) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text("邮箱分类", modifier = Modifier.weight(1f),
                                    style = MaterialTheme.typography.labelLarge, color = colors.inkSecondary)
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
                                    ZmailDropdownMenu(expanded = showSortMenu, onDismissRequest = { showSortMenu = false }) {
                                        AccountSortMode.entries.forEach { mode ->
                                            ZmailDropdownMenuItem(
                                                text = mode.displayName,
                                                selected = filter.sortMode == mode,
                                                onClick = {
                                                    viewModel.setSortMode(mode)
                                                    showSortMenu = false
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                            val groupTotals = remember(groups) { categoryGroupCounts(groups) }
                            val orderedGroups = remember(groups) { flattenGroupTree(groups) }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                GroupStripPill(
                                    label = "全部",
                                    count = totalCount,
                                    selected = filter.groupId == null,
                                    isChild = false,
                                    onClick = { viewModel.setGroupFilter(null) }
                                )
                                orderedGroups.forEach { (g, depth) ->
                                    GroupStripPill(
                                        label = g.name,
                                        count = groupTotals[g.id] ?: g.accountCount,
                                        selected = filter.groupId == g.id,
                                        isChild = depth > 0,
                                        onClick = { viewModel.setGroupFilter(g.id.takeUnless { it == filter.groupId }) }
                                    )
                                }
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = colors.card,
                                    border = BorderStroke(1.dp, colors.cardBorder),
                                    onClick = { showGroupDialog = true }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                                    ) {
                                        Icon(Icons.Default.Add, contentDescription = null, tint = colors.primary, modifier = Modifier.size(15.dp))
                                        Text(
                                            "管理",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Medium,
                                            color = colors.primary,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                when (listState) {
                    AccountListState.LOADING -> item(key = "loading", span = { GridItemSpan(maxLineSpan) }) {
                        AccountListNotice(if (filter.search.isBlank()) "正在读取邮箱…" else "正在搜索邮箱…")
                    }
                    AccountListState.EMPTY, AccountListState.NO_MATCH ->
                        item(key = "empty", span = { GridItemSpan(maxLineSpan) }) { emptyState() }
                    AccountListState.ERROR -> item(key = "error", span = { GridItemSpan(maxLineSpan) }) {
                        AccountListNotice("邮箱列表读取失败", pagingItems::retry)
                    }
                    AccountListState.CONTENT -> if (loadState.refresh is LoadState.Error || loadState.prepend is LoadState.Error) {
                        item(key = "retry", span = { GridItemSpan(maxLineSpan) }) {
                            AccountListNotice("邮箱列表未能更新", pagingItems::retry)
                        }
                    }
                }
                items(
                    count = rowCount,
                    key = pagingItems.itemKey { it.id }
                ) { idx ->
                    val item = pagingItems[idx] ?: return@items
                    val checked = item.id in selectedIds
                    AccountCard(
                        item = item,
                        accountTags = accountTagsByAccountId[item.id].orEmpty(),
                        selectionMode = selectionMode,
                        checked = checked,
                        onClick = {
                            if (selectionMode) viewModel.toggleSelect(item.id)
                            else {
                                val first = accountGrid.firstVisibleItemIndex
                                val key = accountGrid.layoutInfo.visibleItemsInfo.firstOrNull { it.index == first }?.key
                                viewModel.returnPosition = LibraryPosition(
                                    requested, key as? Long, first - headerCount, accountGrid.firstVisibleItemScrollOffset
                                )
                                onOpenAccount(item.id, item.email)
                            }
                        },
                        onLongClick = { viewModel.toggleSelect(item.id) },
                        onSync = { viewModel.syncSingleAccount(item.id) },
                        onRefreshToken = { viewModel.refreshSingleToken(item.id) },
                        onEditLogin = {
                            viewModel.clearTestResult()
                            editingLoginAccountId = item.id
                        },
                        onEditMeta = { editingAccount = item },
                        onLogs = { logAccount = item },
                        onShare = { shareAccount = item },
                        onToggle = { viewModel.changeEnabled(item.id, item.status == "DISABLED") },
                        onRenew = { viewModel.toggleRenewal(item.id, !item.autoRenew) },
                        onDelete = { deleteAccount = item }
                    )
                }
                if (rowCount > 0 && loadState.append is LoadState.Error) {
                    item(key = "retryMore", span = { GridItemSpan(maxLineSpan) }) {
                        AccountListNotice("更多邮箱读取失败", pagingItems::retry)
                    }
                }
            }
        }
    }

    if (showAddSheet) {
        var addSheetError by remember { mutableStateOf<String?>(null) }
        ZmailModalWindow(
            onDismissRequest = {
                addSheetError = null
                viewModel.clearTestResult()
                showAddSheet = false
            },
            containerColor = colors.card
        ) {
            AddAccountSheetContent(
                groups = groups,
                testResult = testResult,
                isTesting = isTestingConnection,
                isProbing = isProbingServer,
                inlineError = addSheetError,
                onClearError = { addSheetError = null },
                onProbeServer = { email, proxy, gId, onDone ->
                    viewModel.probeServer(email, proxy, gId, onDone)
                },
                onTest = { req ->
                    addSheetError = null
                    viewModel.testSingleConnection(req)
                },
                onOpenOutlookOAuth = { emailHint ->
                    showAddSheet = false
                    onOpenOutlookOAuth(emailHint)
                },
                onSave = { req ->
                    addSheetError = null
                    viewModel.addSingleAccount(
                        req = req,
                        onSuccess = { showAddSheet = false },
                        onError = { err -> addSheetError = err }
                    )
                }
            )
        }
    }

    if (showImportSheet) {
        ZmailModalWindow(
            onDismissRequest = { showImportSheet = false },
            containerColor = colors.card
        ) {
            BatchImportSheetContent(
                groups = groups,
                onImport = { text, gId, tier, proxy, delimiter ->
                    viewModel.importBatch(text, gId, tier, proxy, delimiter) {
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
            viewModel = viewModel,
            onDelete = { id -> viewModel.deleteGroup(id) }
        )
    }

    if (showTagDialog) {
        val tagCounts by viewModel.tagsWithCounts.collectAsStateWithLifecycle()
        val byId = remember(tagCounts) { tagCounts.associateBy { it.id } }
        var newTagName by remember { mutableStateOf("") }
        var newTagColor by remember { mutableStateOf(ZMAIL_TAG_COLORS.first()) }
        var editingTagId by remember { mutableStateOf<Long?>(null) }
        AlertDialog(
            onDismissRequest = { showTagDialog = false },
            containerColor = colors.card,
            title = { Text("标签管理") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (tags.isEmpty()) {
                        Text("暂无标签，在下方创建第一个彩色标签。", color = colors.inkSecondary, style = MaterialTheme.typography.bodySmall)
                    } else {
                        tags.forEach { t ->
                            val count = byId[t.id]?.accountCount ?: 0
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                Row(
                                    modifier = Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    SolidTagPill(t.name, t.colorHex)
                                    if (count > 0) {
                                        Text(
                                            "$count 个账号",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.inkMuted
                                        )
                                    }
                                }
                                IconButton(onClick = {
                                    editingTagId = t.id
                                    newTagName = t.name
                                    newTagColor = t.colorHex
                                }) {
                                    Icon(Icons.Default.Edit, contentDescription = "编辑标签", tint = colors.inkSecondary, modifier = Modifier.size(18.dp))
                                }
                                IconButton(onClick = {
                                    if (editingTagId == t.id) {
                                        editingTagId = null
                                        newTagName = ""
                                    }
                                    viewModel.deleteTag(t.id)
                                }) {
                                    Icon(Icons.Default.Delete, contentDescription = "删除标签", tint = colors.rose, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                    HorizontalDivider(color = colors.cardBorder)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            if (editingTagId == null) "新建标签" else "编辑标签",
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.inkPrimary
                        )
                        SolidTagPill(
                            name = newTagName.trim().ifEmpty { "标签预览" },
                            colorHex = newTagColor
                        )
                    }
                    ZmailCleanTextField(value = newTagName, onValueChange = { newTagName = it }, label = "标签名称")
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("标签颜色", style = MaterialTheme.typography.labelMedium, color = colors.inkSecondary)
                        TagColorSwatchRow(
                            selectedHex = newTagColor,
                            onSelect = { newTagColor = it }
                        )
                    }
                    val trimmed = newTagName.trim()
                    val duplicate = tags.any { it.name == trimmed && it.id != editingTagId }
                    if (duplicate) Text("标签已存在", color = colors.rose, style = MaterialTheme.typography.bodySmall)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (editingTagId != null) {
                            OutlinedButton(
                                onClick = {
                                    editingTagId = null
                                    newTagName = ""
                                    newTagColor = ZMAIL_TAG_COLORS.first()
                                },
                                shape = RoundedCornerShape(999.dp),
                                modifier = Modifier.weight(1f)
                            ) { Text("取消编辑") }
                        }
                        Button(
                            enabled = trimmed.isNotBlank() && !duplicate,
                            onClick = {
                                val targetId = editingTagId
                                if (targetId != null) {
                                    viewModel.updateTag(targetId, trimmed, newTagColor)
                                } else {
                                    viewModel.createTag(trimmed, newTagColor)
                                }
                                editingTagId = null
                                newTagName = ""
                            },
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.weight(1f)
                        ) { Text(if (editingTagId == null) "添加标签" else "保存修改") }
                    }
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
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (tags.isEmpty()) Text("暂无标签，请先在右上角创建标签。")
                    tags.forEach { t ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Box(Modifier.weight(1f)) {
                                SolidTagPill(t.name, t.colorHex)
                            }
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
        val proxyInvalid = remember(proxyInput) { viewModel.validateProxyTemplate(proxyInput) != null }
        ZmailModalWindow(
            onDismissRequest = { showBatchProxyDialog = false },
            containerColor = colors.card
        ) {
            Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("账号代理", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = { showBatchProxyDialog = false }) { Text("取消") }
                    Button(enabled = !proxyInvalid, onClick = {
                        viewModel.batchSetProxy(proxyInput)
                        showBatchProxyDialog = false
                    }) { Text(if (proxyInput.isBlank()) "清除" else "应用") }
                }
                ZmailCleanTextField(value = proxyInput, onValueChange = { proxyInput = it },
                    label = "代理地址（支持 {mail}）", placeholder = "socks5h://127.0.0.1:1080")
                Text(if (proxyInvalid) "代理格式无效，请检查协议、地址与端口"
                    else "将修改 ${selectedIds.size} 个账号。留空清除独立代理，继承分组或全局设置。",
                    color = if (proxyInvalid) colors.rose else colors.inkSecondary,
                    style = MaterialTheme.typography.bodySmall)
            }
        }
    }

    if (showBatchExportDialog) {
        var confirmPlaintextSecrets by remember { mutableStateOf(false) }
        var pinInput by remember { mutableStateOf("") }
        var pinError by remember { mutableStateOf<String?>(null) }
        val requiresPin by viewModel.requiresPinForSecretExport.collectAsStateWithLifecycle()

        if (!confirmPlaintextSecrets) {
            AlertDialog(
                onDismissRequest = { showBatchExportDialog = false },
                containerColor = colors.card,
                title = { Text("导出选中账号到剪贴板") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "文本格式仅用于离线测试，不包含 TLS 设置、分组、标签和备注；完整备份请前往「设置 → 数据与备份」导出加密 .zmailbak。",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.inkSecondary
                        )
                        OutlinedButton(
                            onClick = {
                                copySelectedAddresses()
                                showBatchExportDialog = false
                            },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("仅邮箱 + 别名") }
                        Button(
                            onClick = { confirmPlaintextSecrets = true },
                            colors = ButtonDefaults.buttonColors(containerColor = colors.rose, contentColor = Color.White),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("完整格式（含明文密码 / Token）") }
                    }
                },
                confirmButton = { TextButton(onClick = { showBatchExportDialog = false }) { Text("取消") } }
            )
        } else {
            // Leaving the confirmation dialog must cancel pending verification and clipboard work.
            val exportScope = rememberCoroutineScope()
            var exporting by remember { mutableStateOf(false) }
            AlertDialog(
                onDismissRequest = { showBatchExportDialog = false },
                containerColor = colors.card,
                title = { Text("确认导出明文凭据？") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "密码与 Refresh Token 将以明文写入系统剪贴板。Android 13+ 仅隐藏预览，低版本或其他有剪贴板权限的应用仍可读取。导出后 60 秒内如未被覆盖将尝试自动清空。\n\n含「----」分隔符的字段或缺少 Refresh Token 的 Outlook 账号将被跳过。",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.inkSecondary
                        )
                        if (requiresPin) {
                            ZmailCleanTextField(
                                value = pinInput,
                                onValueChange = { if (it.length <= 6 && it.all(Char::isDigit)) {
                                    pinInput = it
                                    pinError = null
                                } },
                                label = "请输入应用锁 PIN 以继续",
                                visualTransformation = PasswordVisualTransformation()
                            )
                        }
                        pinError?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = colors.rose) }
                    }
                },
                confirmButton = {
                    Button(
                        enabled = !exporting && (!requiresPin || pinInput.length in 4..6),
                        onClick = {
                            exporting = true
                            exportScope.launch {
                                try {
                                    val (text, skipped) = viewModel.exportSelectedText(includeSecrets = true, pin = pinInput)
                                    if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return@launch
                                    if (text.isNotBlank()) {
                                        com.zmail.core.sync.SensitiveClipboard.copy(
                                            context = context,
                                            label = "Mailtavi lite 完整导出",
                                            text = text,
                                            autoClearAfterMs = 60_000L
                                        )
                                    }
                                    val msg = when {
                                        text.isBlank() -> "未导出：${skipped.firstOrNull() ?: "未找到所选邮箱"}"
                                        skipped.isNotEmpty() -> "已复制敏感凭据（60 秒后尝试清空）；跳过 ${skipped.size} 个账号：${skipped.first()}"
                                        else -> "已复制敏感凭据（60 秒后尝试清空），请妥善保管"
                                    }
                                    showBatchExportDialog = false
                                    uiScope.launch { snackbarHostState.showSnackbar(msg) }
                                } catch (cancel: CancellationException) {
                                    throw cancel
                                } catch (_: SecurityException) {
                                    pinError = "请核对应用锁 PIN 后重试"
                                } catch (_: Exception) {
                                    pinError = "无法完成导出，请检查所选邮箱后重试"
                                } finally {
                                    exporting = false
                                }
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = colors.rose, contentColor = Color.White),
                        shape = RoundedCornerShape(999.dp)
                    ) { Text(if (exporting) "正在验证…" else "确认复制明文") }
                },
                dismissButton = { TextButton(onClick = { confirmPlaintextSecrets = false }) { Text("返回") } }
            )
        }
    }

    deleteAccount?.let { target ->
        AlertDialog(onDismissRequest = { deleteAccount = null }, title = { Text("删除账号？") },
            text = { Text("将从本机移除 ${target.email} 及关联的本地邮件、草稿和授权。服务器上的邮件不受影响。") },
            confirmButton = { TextButton(onClick = {
                viewModel.deleteOne(target.id)
                deleteAccount = null
            }) { Text("删除账号", color = colors.rose) } },
            dismissButton = { TextButton(onClick = { deleteAccount = null }) { Text("取消") } })
    }
    logAccount?.let { target -> ForwardHistory(target, viewModel) { logAccount = null } }
    shareAccount?.let { target -> ShareMailbox(target, viewModel) { shareAccount = null } }

    editingAccount?.let { target ->
        var remarks by remember(target.id) { mutableStateOf("") }
        var aliasesText by remember(target.id) { mutableStateOf("") }
        var selectedGroupId by remember(target.id) { mutableStateOf(target.groupId) }
        var selectedTags by remember(target.id) { mutableStateOf(emptySet<Long>()) }
        var loaded by remember(target.id) { mutableStateOf(false) }
        val invalidLine = remember(aliasesText) { AccountAliases.invalidLine(aliasesText) }
        LaunchedEffect(target.id) {
            val (r, al) = viewModel.loadAccountAliasesAndRemarks(target.id)
            remarks = r
            aliasesText = al.joinToString("\n")
            selectedGroupId = target.groupId
            selectedTags = viewModel.tagIds(target.id)
            loaded = true
        }
        ZmailModalWindow(
            onDismissRequest = { editingAccount = null },
            containerColor = colors.canvas
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            "别名、标签与备注",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = colors.inkPrimary
                        )
                        Text(
                            target.email,
                            color = colors.inkSecondary,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    TextButton(onClick = { editingAccount = null }) { Text("取消") }
                    Button(
                        enabled = loaded && invalidLine == null,
                        shape = RoundedCornerShape(999.dp),
                        onClick = {
                            viewModel.saveAccountAliasesAndRemarks(
                                accountId = target.id,
                                remarks = remarks,
                                aliasesMultiline = aliasesText,
                                groupId = selectedGroupId,
                                selectedTagIds = selectedTags
                            )
                            editingAccount = null
                        }
                    ) { Text("保存") }
                }
                Column(
                    Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (!loaded) {
                        Box(Modifier.fillMaxWidth().padding(vertical = 28.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.5.dp)
                        }
                    } else {
                        // 分组卡片（转移分组）
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp),
                            color = colors.card,
                            border = BorderStroke(1.dp, colors.cardBorder)
                        ) {
                            Column(
                                Modifier.fillMaxWidth().padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(Icons.Outlined.Folder, null, tint = colors.primary, modifier = Modifier.size(16.dp))
                                    Text("所属分组", style = MaterialTheme.typography.labelLarge, color = colors.inkPrimary)
                                }
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    flattenGroupTree(groups).forEach { (g, _) ->
                                        val isSelected = selectedGroupId == g.id
                                        ZmailFilterPill(
                                            label = g.name,
                                            selected = isSelected,
                                            onClick = { selectedGroupId = g.id }
                                        )
                                    }
                                }
                            }
                        }

                        // 标签卡片（实心彩色胶囊）
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp),
                            color = colors.card,
                            border = BorderStroke(1.dp, colors.cardBorder)
                        ) {
                            Column(
                                Modifier.fillMaxWidth().padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Icon(
                                            Icons.AutoMirrored.Outlined.Label,
                                            null,
                                            tint = colors.primary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Text("账号标签", style = MaterialTheme.typography.labelLarge, color = colors.inkPrimary)
                                    }
                                    TextButton(
                                        onClick = { showTagDialog = true },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                        modifier = Modifier.height(28.dp)
                                    ) {
                                        Text("＋ 管理标签", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                                if (tags.isEmpty()) {
                                    Text(
                                        "暂无标签，点击右上角「＋ 管理标签」新建。",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.inkSecondary
                                    )
                                } else {
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        tags.forEach { tag ->
                                            val selected = tag.id in selectedTags
                                            val tagColor = parseTagColor(tag.colorHex)
                                            Surface(
                                                shape = RoundedCornerShape(999.dp),
                                                color = if (selected) tagColor else tagColor.copy(alpha = 0.14f),
                                                border = if (selected) null else BorderStroke(1.dp, tagColor.copy(alpha = 0.45f)),
                                                onClick = {
                                                    selectedTags = if (selected) selectedTags - tag.id else selectedTags + tag.id
                                                }
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                                ) {
                                                    if (selected) {
                                                        Icon(
                                                            Icons.Default.Check,
                                                            contentDescription = null,
                                                            tint = Color.White,
                                                            modifier = Modifier.size(12.dp)
                                                        )
                                                    }
                                                    Text(
                                                        text = tag.name,
                                                        color = if (selected) Color.White else tagColor,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        fontWeight = FontWeight.SemiBold,
                                                        maxLines = 1
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // 备注与别名卡片
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp),
                            color = colors.card,
                            border = BorderStroke(1.dp, colors.cardBorder)
                        ) {
                            Column(
                                Modifier.fillMaxWidth().padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        Icons.Default.DriveFileRenameOutline,
                                        null,
                                        tint = colors.primary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text("备注与别名", style = MaterialTheme.typography.labelLarge, color = colors.inkPrimary)
                                }
                                ZmailCleanTextField(value = remarks, onValueChange = { remarks = it }, label = "备注")
                                ZmailCleanTextField(
                                    value = aliasesText,
                                    onValueChange = { aliasesText = it },
                                    label = "别名邮箱（每行一个）",
                                    singleLine = false,
                                    minLines = 3
                                )
                                if (invalidLine != null) {
                                    Text(
                                        "第 ${invalidLine} 行邮箱格式有误",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.rose
                                    )
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                }
            }
        }
    }

    editingLoginAccountId?.let { targetId ->
        var editError by remember(targetId) { mutableStateOf<String?>(null) }
        var existingTags by remember(targetId) { mutableStateOf(emptySet<Long>()) }
        var existingAliases by remember(targetId) { mutableStateOf("") }
        var existingPassword by remember(targetId) { mutableStateOf("") }
        var existingRefreshToken by remember(targetId) { mutableStateOf("") }
        var loadedAccount by remember(targetId) { mutableStateOf<com.zmail.core.storage.AccountEntity?>(null) }
        LaunchedEffect(targetId) {
            existingTags = viewModel.tagIds(targetId)
            existingAliases = viewModel.loadAccountAliasesAndRemarks(targetId).second.joinToString("\n")
            val (pw, rt) = viewModel.loadAccountSecretsForEdit(targetId)
            existingPassword = pw
            existingRefreshToken = rt
            loadedAccount = viewModel.loadAccountForLoginEdit(targetId)
        }
        ZmailModalWindow(
            onDismissRequest = {
                editError = null
                viewModel.clearTestResult()
                editingLoginAccountId = null
            },
            containerColor = colors.card
        ) {
            val acc = loadedAccount
            if (acc == null) {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 36.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = colors.primary)
                }
            } else {
                val blockedCloudIds by viewModel.cloudTranslationBlockedIds.collectAsStateWithLifecycle()
                EditAccountLoginSheetContent(
                    groups = groups,
                    tags = tags,
                    existingTags = existingTags,
                    existingAliases = existingAliases,
                    existingPassword = existingPassword,
                    existingRefreshToken = existingRefreshToken,
                    account = acc,
                    cloudTranslationBlocked = acc.id in blockedCloudIds,
                    onToggleCloudTranslationBlocked = { blocked ->
                        viewModel.setAccountCloudTranslationBlocked(acc.id, blocked)
                    },
                    testResult = testResult,
                    isTesting = isTestingConnection,
                    isProbing = isProbingServer,
                    inlineError = editError,
                    onClearError = { editError = null },
                    onOpenTagManager = { showTagDialog = true },
                    onCancel = {
                        editError = null
                        viewModel.clearTestResult()
                        editingLoginAccountId = null
                    },
                    onDelete = {
                        val listItem = AccountListItem(
                            id = acc.id,
                            groupId = acc.groupId,
                            groupName = groups.firstOrNull { it.id == acc.groupId }?.name.orEmpty(),
                            email = acc.email,
                            displayName = acc.displayName,
                            providerPreset = acc.providerPreset,
                            protocol = acc.protocol,
                            syncTier = acc.syncTier,
                            status = acc.status,
                            preferredChannel = acc.preferredChannel,
                            proxyUrlOverride = acc.proxyUrlOverride,
                            lastSyncError = acc.lastSyncError,
                            unreadCount = 0,
                            lastSyncAt = acc.lastSyncAt,
                            rtExpiresAt = acc.rtExpiresAt,
                            autoRenew = acc.autoRenew,
                            tokenScopePref = acc.tokenScopePref
                        )
                        viewModel.clearTestResult()
                        editingLoginAccountId = null
                        deleteAccount = listItem
                    },
                    onProbeServer = { email, proxy, gId, onDone ->
                        viewModel.probeServer(email, proxy, gId, onDone)
                    },
                    onTest = { req ->
                        editError = null
                        viewModel.testExistingAccountLogin(req)
                    },
                    onOpenOutlookOAuth = { req ->
                        viewModel.updateAccountLogin(req, onSuccess = {
                            viewModel.clearTestResult()
                            editingLoginAccountId = null
                            onOpenOutlookOAuth(req.email)
                        }, onError = { err -> editError = err })
                    },
                    onSave = { req ->
                        editError = null
                        viewModel.updateAccountLogin(
                            req = req,
                            onSuccess = {
                                viewModel.clearTestResult()
                                editingLoginAccountId = null
                            },
                            onError = { err -> editError = err }
                        )
                    }
                )
            }
        }
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            containerColor = colors.card,
            title = { Text("确认删除") },
            text = { Text("确定要从本地删除选中的 ${selectedIds.size} 个账号吗？这将一并清除其本地缓存邮件、附件、未发送草稿及发件队列记录，不会删除服务器邮件。") },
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

    if (showFilterSheet) {
        val providerCounts by viewModel.providerCounts.collectAsStateWithLifecycle()
        val expiringCount by viewModel.expiringCount.collectAsStateWithLifecycle(initialValue = null)
        val needsReauthCount by viewModel.needsReauthCount.collectAsStateWithLifecycle(initialValue = null)
        MultiFilterSheet(
            filter = filter,
            counts = categoryCounts,
            expiringCount = expiringCount,
            needsReauthCount = needsReauthCount,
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

@Composable
private fun AccountListNotice(label: String, retry: (() -> Unit)? = null) {
    val colors = ZmailTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth().background(colors.card, RoundedCornerShape(18.dp))
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (retry == null) {
            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = colors.primary)
        }
        Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = colors.inkSecondary)
        if (retry != null) TextButton(onClick = retry) { Text("重试") }
    }
}

@Composable
private fun RowScope.MailboxMetric(
    label: String, count: Int?, selected: Boolean, alert: Boolean = false, onClick: () -> Unit
) {
    val fg = if (selected) Color(0xFF174AB3) else Color.White
    val bg = when {
        selected -> Color.White
        alert && count != null && count > 0 -> Color.White.copy(alpha = .15f)
        else -> Color.Transparent
    }
    val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    Column(
        Modifier.weight(1f).clip(RoundedCornerShape(11.dp)).background(bg)
            .clickable(onClick = onClick).padding(vertical = 3.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(Modifier.height((18 * scale).dp), contentAlignment = Alignment.Center) {
            Text(
                count.countLabel(),
                color = fg,
                maxLines = 1,
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp, fontFeatureSettings = "tnum")
            )
        }
        Box(Modifier.height((14 * scale).dp), contentAlignment = Alignment.Center) {
            Text(
                label,
                color = fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp)
            )
        }
    }
}

@Composable
private fun AccountAction(label: String, icon: ImageVector, onClick: () -> Unit) {
    val colors = ZmailTheme.colors
    Surface(onClick = onClick, shape = RoundedCornerShape(20.dp), color = colors.card,
        border = BorderStroke(1.dp, colors.cardBorder)) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(icon, null, tint = colors.primary, modifier = Modifier.size(16.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, color = colors.inkPrimary, maxLines = 1)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CategoryLine(label: String, content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Box(Modifier.width((48 * LocalDensity.current.fontScale.coerceIn(1f, 1.8f)).dp).heightIn(min = 40.dp),
            contentAlignment = Alignment.CenterStart) {
            Text(label, color = ZmailTheme.colors.inkSecondary, style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium, modifier = Modifier.padding(vertical = 7.dp))
        }
        FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)) {
            CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 40.dp) { content() }
        }
    }
}

@Composable
private fun CategoryChoice(text: String, selected: Boolean, onClick: () -> Unit) {
    val colors = ZmailTheme.colors
    Surface(selected = selected, onClick = onClick, shape = RoundedCornerShape(10.dp),
        color = if (selected) colors.primarySoft else colors.surfaceSoft) {
        Text(text, modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            color = if (selected) colors.primary else colors.inkSecondary,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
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
    counts: AccountCategoryCounts?,
    expiringCount: Int?,
    needsReauthCount: Int?,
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
    ZmailModalWindow(
        onDismissRequest = onDismiss,
        containerColor = colors.card
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 14.dp),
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
                    label = "全部 (${counts?.total.countLabel()})",
                    selected = filter.tier == null,
                    onClick = { onSelectTier(null) }
                )
                ZmailFilterPill(
                    label = "P0 主要 (${counts?.p0Count.countLabel()})",
                    selected = filter.tier == SyncTier.P0_PINNED,
                    onClick = { onSelectTier(if (filter.tier == SyncTier.P0_PINNED) null else SyncTier.P0_PINNED) }
                )
                ZmailFilterPill(
                    label = "P1 活跃 (${counts?.p1Count.countLabel()})",
                    selected = filter.tier == SyncTier.P1_ACTIVE,
                    onClick = { onSelectTier(if (filter.tier == SyncTier.P1_ACTIVE) null else SyncTier.P1_ACTIVE) }
                )
                ZmailFilterPill(
                    label = "P2 冷备 (${counts?.p2Count.countLabel()})",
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
                    Triple(AccountStatusFilter.ALL, "全部", counts?.total),
                    Triple(AccountStatusFilter.ACTIVE, "正常", counts?.activeCount),
                    Triple(AccountStatusFilter.ISSUES, "全部异常", counts?.issueCount),
                    Triple(AccountStatusFilter.AUTH_EXPIRED, "授权失效", counts?.authExpiredCount),
                    Triple(AccountStatusFilter.NEEDS_AUTH, "需重新授权", needsReauthCount),
                    Triple(AccountStatusFilter.ERROR, "连接异常", counts?.errorCount),
                    Triple(AccountStatusFilter.EXPIRING, "Token 临期≤7天", expiringCount),
                    Triple(AccountStatusFilter.UNKNOWN_EXPIRY, "到期未知", null),
                    Triple(AccountStatusFilter.DISABLED, "已停用", counts?.disabledCount)
                )
                statusItems.forEach { (mode, label, c) ->
                    val (selBg, selFg) = when (mode) {
                        AccountStatusFilter.ISSUES, AccountStatusFilter.ERROR, AccountStatusFilter.NEEDS_AUTH -> colors.rose to Color.White
                        AccountStatusFilter.AUTH_EXPIRED, AccountStatusFilter.EXPIRING -> colors.amber to Color.White
                        AccountStatusFilter.UNKNOWN_EXPIRY -> colors.indigo to Color.White
                        AccountStatusFilter.ACTIVE -> colors.emerald to Color.White
                        AccountStatusFilter.DISABLED -> colors.inkSecondary to colors.card
                        AccountStatusFilter.ALL -> colors.primary to colors.onPrimary
                    }
                    ZmailFilterPill(
                        label = if (c != null) "$label (${c.countLabel()})" else label,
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
                    label = "独立代理 (${counts?.customProxyCount.countLabel()})",
                    selected = filter.proxyFilter == ProxyFilter.CUSTOM,
                    selectedContainerColor = colors.emerald,
                    selectedContentColor = Color.White,
                    onClick = { onSelectProxy(ProxyFilter.CUSTOM) }
                )
                ZmailFilterPill(
                    label = "默认/继承 (${counts?.let { (it.total - it.customProxyCount).coerceAtLeast(0) }.countLabel()})",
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

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun AccountCard(
    item: AccountListItem,
    accountTags: List<com.zmail.core.storage.TagEntity>,
    selectionMode: Boolean,
    checked: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onSync: () -> Unit,
    onRefreshToken: () -> Unit,
    onEditLogin: () -> Unit,
    onEditMeta: () -> Unit,
    onLogs: () -> Unit,
    onShare: () -> Unit,
    onToggle: () -> Unit,
    onRenew: () -> Unit,
    onDelete: () -> Unit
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
        shape = ZmailCardShape,
        color = if (checked) colors.primarySoft else colors.card,
        border = if (checked) BorderStroke(1.dp, colors.primary) else null
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 14.dp),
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
                    text = item.email.replace("@", "\u200B@"),
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.inkPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                FlowRow(
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val (tierBg, tierFg, tierLabel) = when (tier) {
                        SyncTier.P0_PINNED -> Triple(colors.primarySoft, colors.primary, "P0 主要")
                        SyncTier.P1_ACTIVE -> Triple(colors.indigoSoft, colors.indigo, "P1 活跃")
                        SyncTier.P2_DORMANT -> Triple(colors.surfaceSoft, colors.inkSecondary, "P2 冷备")
                    }
                    ZmailPillBadge(tierLabel, tierBg, tierFg)
                    val protoLabel = when {
                        item.protocol != "OUTLOOK_GRAPH" -> "IMAP"
                        item.preferredChannel == "IMAP" -> "IMAP"
                        item.preferredChannel == "GRAPH" -> "Graph"
                        item.tokenScopePref == "IMAP" -> "IMAP"
                        item.tokenScopePref == "GRAPH" -> "Graph"
                        else -> "Outlook"
                    }
                    ZmailPillBadge(
                        text = protoLabel,
                        containerColor = if (protoLabel == "Outlook") Color(0xFF2563EB) else colors.surfaceSoft,
                        contentColor = if (protoLabel == "Outlook") Color.White else colors.inkSecondary
                    )
                    if (status == AccountStatus.DISABLED) {
                        ZmailPillBadge("已停用", colors.amberSoft, colors.amber)
                    }
                    if (item.protocol == "OUTLOOK_GRAPH" && status != AccountStatus.DISABLED) {
                        val health = com.zmail.core.model.TokenRenewalPolicy.classifyHealth(
                            protocol = item.protocol,
                            status = item.status,
                            estimatedExpiresAt = item.rtExpiresAt,
                            consecutiveFailures = item.consecutiveFailures,
                            needsReauth = item.needsReauth,
                            nextRetryAt = item.nextRetryAt,
                            nowMs = System.currentTimeMillis()
                        )
                        val (hBg, hFg) = when (health) {
                            com.zmail.core.model.TokenHealthState.HEALTHY -> colors.emeraldSoft to colors.emerald
                            com.zmail.core.model.TokenHealthState.EXPIRING,
                            com.zmail.core.model.TokenHealthState.RETRY_WAIT -> colors.amberSoft to colors.amber
                            com.zmail.core.model.TokenHealthState.UNKNOWN -> colors.indigoSoft to colors.indigo
                            com.zmail.core.model.TokenHealthState.FAILED,
                            com.zmail.core.model.TokenHealthState.NEEDS_AUTH -> colors.roseSoft to colors.rose
                            com.zmail.core.model.TokenHealthState.DISABLED -> colors.surfaceSoft to colors.inkMuted
                        }
                        if (health != com.zmail.core.model.TokenHealthState.HEALTHY) {
                            ZmailPillBadge("授权:${health.displayName}", hBg, hFg)
                        }
                        if (item.autoRenew) {
                            ZmailPillBadge("自动续期", colors.emeraldSoft, colors.emerald)
                        }
                    }
                    if (!item.proxyUrlOverride.isNullOrBlank()) {
                        ZmailPillBadge("代理", colors.emeraldSoft, colors.emerald, icon = Icons.Default.VpnKey)
                    }
                    ZmailPillBadge(
                        text = item.groupName,
                        containerColor = colors.surfaceSoft,
                        contentColor = colors.inkPrimary,
                        icon = Icons.Outlined.Folder
                    )
                    accountTags.forEach { tag ->
                        SolidTagPill(tag.name, tag.colorHex)
                    }
                }
                if (!item.lastSyncError.isNullOrBlank()) {
                    Text(
                        text = com.zmail.core.model.OutlookGrant.displayError(item.lastSyncError!!),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.rose,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (!selectionMode && (status == AccountStatus.AUTH_EXPIRED || status == AccountStatus.ERROR || item.needsReauth || item.consecutiveFailures > 0)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (item.protocol == "OUTLOOK_GRAPH" && status != AccountStatus.AUTH_EXPIRED && !item.needsReauth && status != AccountStatus.DISABLED) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = colors.primarySoft,
                                border = BorderStroke(1.dp, colors.primary.copy(alpha = 0.35f)),
                                onClick = onRefreshToken
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Icon(Icons.Default.Sync, contentDescription = null, tint = colors.primary, modifier = Modifier.size(12.dp))
                                    Text(
                                        text = "重试刷新",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colors.primary
                                    )
                                }
                            }
                        }
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = colors.amberSoft,
                            border = BorderStroke(1.dp, colors.amber.copy(alpha = 0.35f)),
                            onClick = onEditLogin
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Icon(Icons.Default.Key, contentDescription = null, tint = colors.amber, modifier = Modifier.size(12.dp))
                                Text(
                                    text = "重新登录",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.amber
                                )
                            }
                        }
                    }
                }
            }

            if (item.unreadCount > 0) {
                ZmailPillBadge("${item.unreadCount}", colors.primary, colors.onPrimary)
                Spacer(Modifier.width(4.dp))
            }
            if (!selectionMode) {
                val context = LocalContext.current
                var expanded by remember(item.id) { mutableStateOf(false) }
                Box {
                    IconButton(onClick = { expanded = true }) {
                        Icon(Icons.Default.MoreVert, "邮箱操作", tint = colors.inkSecondary)
                    }
                    ZmailDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                        val isDisabled = status == AccountStatus.DISABLED
                        ZmailDropdownMenuItem(
                            text = "复制邮箱",
                            leadingIcon = Icons.Default.ContentCopy,
                            onClick = {
                                expanded = false
                                context.getSystemService(ClipboardManager::class.java)
                                    ?.setPrimaryClip(ClipData.newPlainText("邮箱地址", item.email))
                            }
                        )
                        ZmailDropdownMenuItem(
                            text = "分享邮箱",
                            leadingIcon = Icons.Default.Share,
                            onClick = { expanded = false; onShare() }
                        )
                        ZmailDropdownMenuItem(
                            text = "转发日志",
                            leadingIcon = Icons.Default.History,
                            onClick = { expanded = false; onLogs() }
                        )
                        if (!isDisabled) {
                            ZmailDropdownMenuItem(
                                text = "同步此邮箱",
                                leadingIcon = Icons.Default.Sync,
                                onClick = { expanded = false; onSync() }
                            )
                        }
                        ZmailDropdownMenuItem(
                            text = if (isDisabled) "启用账号" else "停用账号",
                            leadingIcon = if (isDisabled) Icons.Default.CheckCircle else Icons.Default.Block,
                            onClick = { expanded = false; onToggle() }
                        )
                        if (item.protocol == "OUTLOOK_GRAPH") {
                            if (!isDisabled) {
                                ZmailDropdownMenuItem(
                                    text = "刷新 Token",
                                    leadingIcon = Icons.Default.Sync,
                                    onClick = { expanded = false; onRefreshToken() }
                                )
                            }
                            ZmailDropdownMenuItem(
                                text = if (item.autoRenew) "移出自动续期" else "加入自动续期",
                                leadingIcon = Icons.Default.Key,
                                onClick = { expanded = false; onRenew() }
                            )
                        }
                        ZmailDropdownDivider()
                        ZmailDropdownMenuItem(
                            text = "编辑账号",
                            leadingIcon = Icons.Default.Edit,
                            onClick = { expanded = false; onEditLogin() }
                        )
                        ZmailDropdownMenuItem(
                            text = "别名、标签与备注",
                            leadingIcon = Icons.Default.DriveFileRenameOutline,
                            onClick = { expanded = false; onEditMeta() }
                        )
                        ZmailDropdownDivider()
                        ZmailDropdownMenuItem(
                            text = "删除账号",
                            leadingIcon = Icons.Default.DeleteOutline,
                            destructive = true,
                            onClick = { expanded = false; onDelete() }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AddAccountSheetContent(
    groups: List<GroupWithCount>,
    testResult: ConnectionTestResult?,
    isTesting: Boolean,
    isProbing: Boolean,
    inlineError: String?,
    onClearError: () -> Unit,
    onProbeServer: (String, String?, Long, (MailServerProbeResult) -> Unit) -> Unit,
    onTest: (AddAccountRequest) -> Unit,
    onOpenOutlookOAuth: (String) -> Unit,
    onSave: (AddAccountRequest) -> Unit
) {
    val colors = ZmailTheme.colors
    var selectedCategory by remember { mutableStateOf(ProviderCategory.CN_PERSONAL) }
    var selectedPreset by remember { mutableStateOf(ProviderPreset.QQ) }
    var email by remember { mutableStateOf("") }
    var displayName by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }

    // Outlook OAuth fields
    var outlookModeIdx by remember { mutableIntStateOf(0) } // 0 = Refresh Token, 1 = Browser OAuth
    var clientId by remember { mutableStateOf(AccountsViewModel.DEFAULT_OUTLOOK_CLIENT_ID) }
    var refreshToken by remember { mutableStateOf("") }
    var refreshTokenVisible by remember { mutableStateOf(false) }
    var preferredChannel by remember { mutableStateOf(PreferredChannel.AUTO) }

    // Server & TLS fields
    var imapHost by remember { mutableStateOf(ProviderPreset.QQ.imapHost) }
    var imapPort by remember { mutableStateOf(ProviderPreset.QQ.imapPort.toString()) }
    var imapUseTls by remember { mutableStateOf(ProviderPreset.QQ.imapUseTls) }
    var smtpHost by remember { mutableStateOf(ProviderPreset.QQ.smtpHost) }
    var smtpPort by remember { mutableStateOf(ProviderPreset.QQ.smtpPort.toString()) }
    var smtpUseTls by remember { mutableStateOf(ProviderPreset.QQ.smtpUseTls) }

    var showSetupSteps by remember { mutableStateOf(false) }
    var showAdvanced by remember { mutableStateOf(false) }
    var probeFeedback by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    var selectedTier by remember { mutableStateOf(SyncTier.P0_PINNED) }
    var selectedGroupId by remember {
        mutableLongStateOf(groups.firstOrNull { it.id == 1L }?.id ?: groups.firstOrNull()?.id ?: 1L)
    }
    var proxyOverride by remember { mutableStateOf("") }

    val enterprisePresets = remember {
        setOf(
            ProviderPreset.QQ_EXMAIL,
            ProviderPreset.ALI_EXMAIL,
            ProviderPreset.NETEASE_EXMAIL,
            ProviderPreset.FEISHU_MAIL,
            ProviderPreset.EXMAIL_263
        )
    }

    fun applyPreset(preset: ProviderPreset, currentEmail: String = email) {
        selectedPreset = preset
        selectedCategory = preset.category
        val (hImap, hSmtp) = preset.suggestedHostsForEmail(currentEmail)
        imapHost = hImap
        imapPort = preset.imapPort.toString()
        imapUseTls = preset.imapUseTls
        smtpHost = hSmtp
        smtpPort = preset.smtpPort.toString()
        smtpUseTls = preset.smtpUseTls
        showAdvanced = preset.category == ProviderCategory.ENTERPRISE_CUSTOM
        onClearError()
    }

    fun buildRequest(): AddAccountRequest {
        val isOutlook = selectedPreset == ProviderPreset.OUTLOOK
        return AddAccountRequest(
            email = email,
            displayName = displayName,
            password = password,
            preset = selectedPreset,
            protocol = if (isOutlook) MailProtocol.OUTLOOK_GRAPH else MailProtocol.IMAP_SMTP,
            imapHost = imapHost,
            imapPort = imapPort.toIntOrNull() ?: 0,
            imapUseTls = imapUseTls,
            smtpHost = smtpHost,
            smtpPort = smtpPort.toIntOrNull() ?: 0,
            smtpUseTls = smtpUseTls,
            groupId = selectedGroupId,
            tier = selectedTier,
            proxyOverride = proxyOverride,
            clientId = clientId,
            refreshToken = refreshToken,
            preferredChannel = preferredChannel
        )
    }

    val isOutlook = selectedPreset == ProviderPreset.OUTLOOK
    val categories = ProviderCategory.entries
    val categoryPresets = remember(selectedCategory) { ProviderPreset.byCategory(selectedCategory) }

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

        // Category tabs covering all 21 providers
        ZmailSegmentedTabs(
            tabs = categories.map { it.displayName },
            selectedIndex = categories.indexOf(selectedCategory).coerceAtLeast(0),
            onSelect = { idx ->
                val nextCat = categories[idx]
                selectedCategory = nextCat
                val first = ProviderPreset.byCategory(nextCat).firstOrNull()
                if (first != null && selectedPreset.category != nextCat) {
                    applyPreset(first)
                }
            }
        )

        // Provider pills in active category
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            categoryPresets.forEach { preset ->
                ZmailFilterPill(
                    label = preset.displayName,
                    selected = selectedPreset == preset,
                    onClick = { applyPreset(preset) }
                )
            }
        }

        // Provider setup hint & expandable numbered guide
        if (selectedPreset.setupHint.isNotBlank()) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = if (isOutlook) colors.amberSoft else colors.primarySoft,
                border = BorderStroke(1.dp, (if (isOutlook) colors.amber else colors.primary).copy(alpha = 0.22f))
            ) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = selectedPreset.setupHint,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isOutlook) colors.amber else colors.primary,
                            modifier = Modifier.weight(1f)
                        )
                        if (selectedPreset.setupSteps.isNotEmpty()) {
                            TextButton(
                                onClick = { showSetupSteps = !showSetupSteps },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                modifier = Modifier.height(26.dp)
                            ) {
                                Text(
                                    text = if (showSetupSteps) "收起" else "查看步骤",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isOutlook) colors.amber else colors.primary
                                )
                            }
                        }
                    }
                    AnimatedVisibility(visible = showSetupSteps && selectedPreset.setupSteps.isNotEmpty()) {
                        Column(
                            modifier = Modifier.padding(top = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            selectedPreset.setupSteps.forEachIndexed { i, step ->
                                Text(
                                    text = "${i + 1}. $step",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.inkPrimary
                                )
                            }
                        }
                    }
                }
            }
        }

        // Email address with smart auto-detection + 1-line Outlook paste
        ZmailCleanTextField(
            value = email,
            onValueChange = { raw ->
                onClearError()
                probeFeedback = null
                val isPaste = (raw.length - email.length) >= 6
                val parsedLine = if (isPaste) BatchImportParser.parseSingleLine(raw) else null
                if (parsedLine != null) {
                    if (parsedLine.protocol == MailProtocol.OUTLOOK_GRAPH) {
                        applyPreset(ProviderPreset.OUTLOOK, parsedLine.email)
                        outlookModeIdx = 0
                        email = parsedLine.email
                        password = parsedLine.password.orEmpty()
                        clientId = parsedLine.clientId ?: AccountsViewModel.DEFAULT_OUTLOOK_CLIENT_ID
                        refreshToken = parsedLine.refreshToken.orEmpty()
                    } else {
                        applyPreset(parsedLine.preset, parsedLine.email)
                        email = parsedLine.email
                        password = parsedLine.password.orEmpty()
                        imapHost = parsedLine.imapHost
                        imapPort = parsedLine.imapPort.toString()
                        imapUseTls = parsedLine.imapUseTls
                        smtpHost = parsedLine.smtpHost
                        smtpPort = parsedLine.smtpPort.toString()
                        smtpUseTls = parsedLine.smtpUseTls
                        if (parsedLine.preset.category == ProviderCategory.ENTERPRISE_CUSTOM) {
                            showAdvanced = true
                        }
                    }
                } else {
                    email = raw
                    val detected = ProviderPreset.detectByEmail(raw)
                    when {
                        detected != ProviderPreset.CUSTOM_IMAP -> {
                            if (selectedPreset != detected) {
                                applyPreset(detected, raw)
                            } else if (detected == ProviderPreset.ZOHO) {
                                val (hImap, hSmtp) = detected.suggestedHostsForEmail(raw)
                                imapHost = hImap
                                smtpHost = hSmtp
                            }
                        }
                        selectedPreset == ProviderPreset.CUSTOM_IMAP -> {
                            val (hImap, hSmtp) = ProviderPreset.CUSTOM_IMAP.suggestedHostsForEmail(raw)
                            if (hImap.isNotBlank()) imapHost = hImap
                            if (hSmtp.isNotBlank()) smtpHost = hSmtp
                        }
                        selectedPreset in enterprisePresets -> {
                            // Keep user-selected enterprise preset for custom corporate domain
                        }
                    }
                }
            },
            label = "邮箱地址",
            placeholder = when (selectedPreset) {
                ProviderPreset.OUTLOOK -> "user@outlook.com（支持整行粘贴 ---- 账号）"
                ProviderPreset.QQ -> "123456@qq.com（支持 邮箱----授权码 粘贴）"
                ProviderPreset.FOXMAIL -> "name@foxmail.com（支持 邮箱----授权码 粘贴）"
                ProviderPreset.GMAIL -> "name@gmail.com（支持 邮箱----应用密码 粘贴）"
                else -> "name@domain.com（支持 邮箱----密码 粘贴）"
            }
        )

        if (isOutlook) {
            ZmailSegmentedTabs(
                tabs = listOf("Refresh Token 导入", "浏览器 OAuth 授权"),
                selectedIndex = outlookModeIdx,
                onSelect = {
                    outlookModeIdx = it
                    onClearError()
                }
            )
            if (outlookModeIdx == 0) {
                ZmailCleanTextField(
                    value = refreshToken,
                    onValueChange = { raw ->
                        onClearError()
                        val isPaste = (raw.length - refreshToken.length) >= 6
                        val parsedOutlook = if (isPaste) BatchImportParser.parseSingleOutlookLine(raw) else null
                        if (parsedOutlook != null) {
                            email = parsedOutlook.email
                            password = parsedOutlook.password.orEmpty()
                            clientId = parsedOutlook.clientId ?: AccountsViewModel.DEFAULT_OUTLOOK_CLIENT_ID
                            refreshToken = parsedOutlook.refreshToken.orEmpty()
                        } else {
                            refreshToken = raw
                        }
                    },
                    label = "Refresh Token（支持整行粘贴自动拆解）",
                    placeholder = "0.AXEA... / M.C...",
                    visualTransformation = if (refreshTokenVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { refreshTokenVisible = !refreshTokenVisible }) {
                            Icon(
                                imageVector = if (refreshTokenVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = if (refreshTokenVisible) "隐藏" else "显示",
                                tint = colors.inkMuted
                            )
                        }
                    }
                )
                ZmailCleanTextField(
                    value = clientId,
                    onValueChange = { clientId = it },
                    label = "Client ID（默认 Thunderbird 公共 ID）"
                )
                Text("首选通道", style = MaterialTheme.typography.labelMedium, color = colors.inkSecondary)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        PreferredChannel.AUTO to "自动 (优先 Graph)",
                        PreferredChannel.GRAPH to "仅 Graph API",
                        PreferredChannel.IMAP to "仅 IMAP"
                    ).forEach { (ch, label) ->
                        ZmailFilterPill(
                            label = label,
                            selected = preferredChannel == ch,
                            onClick = { preferredChannel = ch }
                        )
                    }
                }
                ZmailCleanTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = "邮箱密码（可选，仅备份保留）",
                    visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { passwordVisible = !passwordVisible }) {
                            Icon(
                                imageVector = if (passwordVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = if (passwordVisible) "隐藏" else "显示",
                                tint = colors.inkMuted
                            )
                        }
                    }
                )
            } else {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = colors.surfaceSoft,
                    border = BorderStroke(1.dp, colors.cardBorder)
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "使用系统 Chrome Custom Tabs + PKCE 安全登录微软官方页面，授权后自动跳回 Mailtavi lite 保存账号。",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.inkSecondary
                        )
                        Button(
                            onClick = { onOpenOutlookOAuth(email.trim()) },
                            shape = RoundedCornerShape(999.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = colors.primary),
                            modifier = Modifier.fillMaxWidth().height(44.dp)
                        ) {
                            Icon(Icons.Default.OpenInBrowser, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("前往浏览器完成 Outlook 授权")
                        }
                    }
                }
            }
        } else {
            ZmailCleanTextField(
                value = password,
                onValueChange = {
                    password = it
                    onClearError()
                },
                label = selectedPreset.credentialLabel,
                visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { passwordVisible = !passwordVisible }) {
                        Icon(
                            imageVector = if (passwordVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                            contentDescription = if (passwordVisible) "隐藏" else "显示",
                            tint = colors.inkMuted
                        )
                    }
                }
            )
            if (selectedPreset.stripCredentialSpaces) {
                Text(
                    text = "粘贴带空格的授权码/应用密码时会自动去除空格",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.inkMuted
                )
            }
        }

        // Collapsible advanced server/TLS/nickname/proxy settings
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .clickable { showAdvanced = !showAdvanced },
            shape = RoundedCornerShape(14.dp),
            color = colors.surfaceSoft,
            border = BorderStroke(1.dp, colors.cardBorder)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "高级服务器与加密设置",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.inkPrimary,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = if (isOutlook) "可选代理/昵称" else "$imapHost:$imapPort",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.inkMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(end = 6.dp)
                )
                Icon(
                    imageVector = if (showAdvanced) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    contentDescription = null,
                    tint = colors.inkSecondary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        AnimatedVisibility(visible = showAdvanced) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ZmailCleanTextField(
                    value = displayName,
                    onValueChange = { displayName = it },
                    label = "发件人昵称（可选，默认取邮箱前缀）"
                )
                if (!isOutlook) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ZmailCleanTextField(
                            value = imapHost,
                            onValueChange = { imapHost = it; onClearError() },
                            label = "IMAP 主机",
                            modifier = Modifier.weight(1f)
                        )
                        ZmailCleanTextField(
                            value = imapPort,
                            onValueChange = { if (it.length <= 5 && it.all(Char::isDigit)) imapPort = it },
                            label = "端口",
                            modifier = Modifier.width(88.dp)
                        )
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("IMAP 加密：", style = MaterialTheme.typography.labelSmall, color = colors.inkSecondary)
                        ZmailFilterPill(
                            label = "SSL/TLS",
                            selected = imapUseTls,
                            onClick = {
                                imapUseTls = true
                                if (imapPort == "143") imapPort = "993"
                            }
                        )
                        ZmailFilterPill(
                            label = "STARTTLS",
                            selected = !imapUseTls,
                            onClick = {
                                imapUseTls = false
                                if (imapPort == "993") imapPort = "143"
                            }
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ZmailCleanTextField(
                            value = smtpHost,
                            onValueChange = { smtpHost = it; onClearError() },
                            label = "SMTP 主机",
                            modifier = Modifier.weight(1f)
                        )
                        ZmailCleanTextField(
                            value = smtpPort,
                            onValueChange = { if (it.length <= 5 && it.all(Char::isDigit)) smtpPort = it },
                            label = "端口",
                            modifier = Modifier.width(88.dp)
                        )
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("SMTP 加密：", style = MaterialTheme.typography.labelSmall, color = colors.inkSecondary)
                        ZmailFilterPill(
                            label = "SSL/TLS",
                            selected = smtpUseTls,
                            onClick = {
                                smtpUseTls = true
                                if (smtpPort == "587" || smtpPort == "25") smtpPort = "465"
                            }
                        )
                        ZmailFilterPill(
                            label = "STARTTLS",
                            selected = !smtpUseTls,
                            onClick = {
                                smtpUseTls = false
                                if (smtpPort == "465") smtpPort = "587"
                            }
                        )
                    }
                    OutlinedButton(
                        enabled = !isProbing && '@' in email,
                        onClick = {
                            probeFeedback = null
                            onProbeServer(email, proxyOverride, selectedGroupId) { res ->
                                probeFeedback = res.found to res.message
                                if (res.found) {
                                    imapHost = res.imapHost
                                    imapPort = res.imapPort.toString()
                                    imapUseTls = res.imapUseTls
                                    smtpHost = res.smtpHost
                                    smtpPort = res.smtpPort.toString()
                                    smtpUseTls = res.smtpUseTls
                                }
                            }
                        },
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.fillMaxWidth().height(38.dp)
                    ) {
                        if (isProbing) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = colors.primary)
                            Spacer(Modifier.width(6.dp))
                            Text("正在探测服务器…", style = MaterialTheme.typography.labelMedium)
                        } else {
                            Icon(Icons.Default.Radar, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("自动探测 IMAP/SMTP 服务器", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    probeFeedback?.let { (ok, msg) ->
                        Text(
                            text = (if (ok) "✅ " else "⚠️ ") + msg,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (ok) colors.emerald else colors.amber
                        )
                    }
                }
                ZmailCleanTextField(
                    value = proxyOverride,
                    onValueChange = { proxyOverride = it; onClearError() },
                    label = "独立代理（可选，支持 {mail}）",
                    placeholder = "socks5h://user.{mail}:pw@host:2260"
                )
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

        if (!inlineError.isNullOrBlank()) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = colors.roseSoft,
                border = BorderStroke(1.dp, colors.rose.copy(alpha = 0.35f))
            ) {
                Text(
                    text = inlineError,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.rose,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                )
            }
        }

        if (isTesting) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = colors.primarySoft
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = colors.primary)
                    Text("正在验证连接…", style = MaterialTheme.typography.bodySmall, color = colors.primary)
                }
            }
        } else if (testResult != null) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = if (testResult.success) colors.emeraldSoft else colors.roseSoft,
                border = BorderStroke(1.dp, (if (testResult.success) colors.emerald else colors.rose).copy(alpha = 0.35f))
            ) {
                Text(
                    text = (if (testResult.success) "✅ " else "❌ ") + testResult.message +
                        (if (testResult.latencyMs > 0L) "（${testResult.latencyMs}ms）" else ""),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (testResult.success) colors.emerald else colors.rose,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                )
            }
        }

        if (!(isOutlook && outlookModeIdx == 1)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = { onTest(buildRequest()) },
                    enabled = !isTesting,
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.weight(1f).height(44.dp)
                ) { Text(if (isTesting) "测试中…" else "测试连接") }
                Button(
                    onClick = { onSave(buildRequest()) },
                    enabled = !isTesting,
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = colors.primary),
                    modifier = Modifier.weight(1f).height(44.dp)
                ) { Text("保存账号") }
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun EditAccountLoginSheetContent(
    groups: List<GroupWithCount>,
    tags: List<com.zmail.core.storage.TagEntity>,
    existingTags: Set<Long>,
    existingAliases: String,
    existingPassword: String,
    existingRefreshToken: String,
    account: com.zmail.core.storage.AccountEntity,
    cloudTranslationBlocked: Boolean,
    onToggleCloudTranslationBlocked: (Boolean) -> Unit,
    testResult: ConnectionTestResult?,
    isTesting: Boolean,
    isProbing: Boolean,
    inlineError: String?,
    onClearError: () -> Unit,
    onOpenTagManager: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
    onProbeServer: (String, String?, Long, (MailServerProbeResult) -> Unit) -> Unit,
    onTest: (EditLoginRequest) -> Unit,
    onOpenOutlookOAuth: (EditLoginRequest) -> Unit,
    onSave: (EditLoginRequest) -> Unit
) {
    val colors = ZmailTheme.colors
    val context = LocalContext.current
    val preset = remember(account.providerPreset) { ProviderPreset.fromId(account.providerPreset) }
    val protocol = remember(account.protocol) {
        runCatching { MailProtocol.valueOf(account.protocol) }.getOrDefault(MailProtocol.IMAP_SMTP)
    }
    val isOutlook = protocol == MailProtocol.OUTLOOK_GRAPH

    var displayName by remember(account.id) { mutableStateOf(account.displayName) }
    var newPassword by remember(account.id, existingPassword) { mutableStateOf(existingPassword) }
    var passwordVisible by remember { mutableStateOf(false) }
    var newRefreshToken by remember(account.id, existingRefreshToken) { mutableStateOf(existingRefreshToken) }
    var rtVisible by remember(account.id) { mutableStateOf(false) }
    var pasteWarning by remember(account.id) { mutableStateOf<String?>(null) }
    var clientId by remember(account.id) { mutableStateOf(account.clientId ?: AccountsViewModel.DEFAULT_OUTLOOK_CLIENT_ID) }
    var preferredChannel by remember(account.id) {
        mutableStateOf(runCatching { PreferredChannel.valueOf(account.preferredChannel) }.getOrDefault(PreferredChannel.AUTO))
    }
    var imapHost by remember(account.id) { mutableStateOf(account.imapHost) }
    var imapPort by remember(account.id) { mutableStateOf(account.imapPort.toString()) }
    var imapUseTls by remember(account.id) { mutableStateOf(account.imapUseTls) }
    var smtpHost by remember(account.id) { mutableStateOf(account.smtpHost) }
    var smtpPort by remember(account.id) { mutableStateOf(account.smtpPort.toString()) }
    var smtpUseTls by remember(account.id) { mutableStateOf(account.smtpUseTls) }
    var proxyOverride by remember(account.id) { mutableStateOf(account.proxyUrlOverride.orEmpty()) }
    var probeFeedback by remember(account.id) { mutableStateOf<Pair<Boolean, String>?>(null) }

    var groupId by remember { mutableStateOf(account.groupId) }
    var disabled by remember { mutableStateOf(account.status == "DISABLED") }
    var alerts by remember { mutableStateOf(account.mailAlerts) }
    var order by remember { mutableStateOf(account.sortOrder.toString()) }
    var selectedTags by remember(account.id, existingTags) { mutableStateOf(existingTags) }
    var aliases by remember(account.id, existingAliases) { mutableStateOf(existingAliases) }
    var notes by remember(account.id) { mutableStateOf(account.remarks) }
    var scopeMode by remember(account.id) { mutableStateOf(account.scopeMode) }

    var showAuth by remember { mutableStateOf(true) }
    var showProxy by remember { mutableStateOf(!account.proxyUrlOverride.isNullOrBlank()) }
    var showMeta by remember { mutableStateOf(false) }
    var showAlerts by remember { mutableStateOf(false) }

    var groupMenu by remember { mutableStateOf(false) }
    var statusMenu by remember { mutableStateOf(false) }
    var authTypeMenu by remember { mutableStateOf(false) }
    var scopeMenu by remember { mutableStateOf(false) }
    var tagDropdownOpen by remember { mutableStateOf(false) }
    var tagSearch by remember { mutableStateOf("") }

    fun buildRequest() = EditLoginRequest(
        groupId = groupId, sortOrder = order.toIntOrNull() ?: -1, disabled = disabled, alerts = alerts,
        tagIds = selectedTags, remarks = notes, aliases = aliases, scopeMode = scopeMode,
        accountId = account.id,
        email = account.email,
        displayName = displayName,
        preset = preset,
        protocol = protocol,
        newPassword = changedSecret(newPassword, existingPassword),
        newRefreshToken = changedSecret(newRefreshToken, existingRefreshToken),
        clientId = clientId,
        preferredChannel = preferredChannel,
        imapHost = imapHost,
        imapPort = imapPort.toIntOrNull() ?: 0,
        imapUseTls = imapUseTls,
        smtpHost = smtpHost,
        smtpPort = smtpPort.toIntOrNull() ?: 0,
        smtpUseTls = smtpUseTls,
        proxyOverride = proxyOverride
    )

    val authTypeOptions = listOf(
        PreferredChannel.AUTO to "自动（首次优先 Graph）",
        PreferredChannel.GRAPH to "仅 Graph",
        PreferredChannel.IMAP to "仅 IMAP"
    )
    val scopeOptions = listOf(
        "AUTO" to "自动（依次回退并记住成功项）",
        "DEFAULT" to ".default（推荐）",
        "READ" to "只读（Mail.Read）",
        "FULL" to "完整 Graph 权限（读 / 写 / 发信）"
    )

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 18.dp, end = 10.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "编辑邮箱账号",
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = colors.inkPrimary
            )
            IconButton(onClick = onCancel, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Default.Close, contentDescription = "关闭", tint = colors.inkSecondary, modifier = Modifier.size(19.dp))
            }
        }
        HorizontalDivider(color = colors.cardBorder)

        Column(
            modifier = Modifier
                .weight(1f, fill = false)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { showAlerts = !showAlerts },
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, if (showAlerts) colors.primary else colors.cardBorder),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier.height(34.dp)
                ) {
                    Text(
                        "此邮箱的通知与翻译隐私",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (showAlerts) colors.primary else colors.inkPrimary
                    )
                }
            }
            if (showAlerts) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = colors.surfaceSoft.copy(alpha = 0.6f),
                    border = BorderStroke(1.dp, colors.cardBorder)
                ) {
                    Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("新邮件通知", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            androidx.compose.material3.Switch(
                                checked = alerts,
                                onCheckedChange = { alerts = it },
                                colors = com.zmail.core.designsystem.zmailSwitchColors()
                            )
                        }
                        Text(
                            "跟随全局后台同步与系统通知权限，仅主要 P0 邮箱会定期收信。",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.inkSecondary
                        )
                        HorizontalDivider(color = colors.cardBorder)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("禁止云端 AI 翻译", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            androidx.compose.material3.Switch(
                                checked = cloudTranslationBlocked,
                                onCheckedChange = onToggleCloudTranslationBlocked,
                                colors = com.zmail.core.designsystem.zmailSwitchColors()
                            )
                        }
                        Text(
                            "开启后，此账号仅允许本机离线翻译，绝不会将邮件文本发送至 AI HTTPS 服务。",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.inkSecondary
                        )
                    }
                }
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = colors.emeraldSoft.copy(alpha = if (colors.isDark) 0.16f else 0.32f),
                border = BorderStroke(1.dp, colors.emerald.copy(alpha = 0.25f))
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        "基础信息",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.emerald
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("邮箱地址", style = MaterialTheme.typography.labelSmall, color = colors.inkSecondary)
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            color = colors.card,
                            border = BorderStroke(1.dp, colors.cardBorder)
                        ) {
                            Text(
                                text = account.email,
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.inkPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                            )
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("邮箱类型", style = MaterialTheme.typography.labelSmall, color = colors.inkSecondary)
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(10.dp),
                                color = colors.card,
                                border = BorderStroke(1.dp, colors.cardBorder)
                            ) {
                                Text(
                                    text = if (isOutlook) "Outlook OAuth" else preset.displayName,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.inkPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp)
                                )
                            }
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("所属分组", style = MaterialTheme.typography.labelSmall, color = colors.inkSecondary)
                            Box {
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(10.dp),
                                    color = colors.card,
                                    border = BorderStroke(1.dp, colors.cardBorder),
                                    onClick = { groupMenu = true }
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 9.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = groups.firstOrNull { it.id == groupId }?.name.orEmpty(),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.inkPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Icon(Icons.Default.KeyboardArrowDown, null, tint = colors.inkMuted, modifier = Modifier.size(16.dp))
                                    }
                                }
                                ZmailDropdownMenu(expanded = groupMenu, onDismissRequest = { groupMenu = false }) {
                                    flattenGroupTree(groups).forEach { (g, depth) ->
                                        ZmailDropdownMenuItem(
                                            text = "${"  ".repeat(depth)}${if (depth > 0) "└ " else ""}${g.name}",
                                            selected = g.id == groupId,
                                            leadingIcon = Icons.Outlined.Folder,
                                            onClick = { groupId = g.id; groupMenu = false }
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("状态", style = MaterialTheme.typography.labelSmall, color = colors.inkSecondary)
                            Box {
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(10.dp),
                                    color = colors.card,
                                    border = BorderStroke(1.dp, colors.cardBorder),
                                    onClick = { statusMenu = true }
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 9.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = if (disabled) "停用" else "正常",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.inkPrimary,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Icon(Icons.Default.KeyboardArrowDown, null, tint = colors.inkMuted, modifier = Modifier.size(16.dp))
                                    }
                                }
                                ZmailDropdownMenu(expanded = statusMenu, onDismissRequest = { statusMenu = false }) {
                                    ZmailDropdownMenuItem(text = "正常", selected = !disabled, onClick = { disabled = false; statusMenu = false })
                                    ZmailDropdownMenuItem(text = "停用", selected = disabled, onClick = { disabled = true; statusMenu = false })
                                }
                            }
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("排序值", style = MaterialTheme.typography.labelSmall, color = colors.inkSecondary)
                            ZmailCleanTextField(
                                value = order,
                                onValueChange = { if (it.all(Char::isDigit)) order = it },
                                label = "",
                                placeholder = "0"
                            )
                        }
                    }
                    Text(
                        "值越小越靠前，填 0 表示不参与自定义排序。",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.inkMuted
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("标签", style = MaterialTheme.typography.labelSmall, color = colors.inkSecondary)
                            TextButton(
                                onClick = onOpenTagManager,
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                modifier = Modifier.height(24.dp)
                            ) {
                                Text("＋ 管理标签", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        val chosenNames = tags.filter { it.id in selectedTags }.map { it.name }
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            color = colors.card,
                            border = BorderStroke(1.dp, if (tagDropdownOpen) colors.primary else colors.cardBorder),
                            onClick = { tagDropdownOpen = !tagDropdownOpen }
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = if (chosenNames.isEmpty()) "未选择标签" else chosenNames.joinToString("、"),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (chosenNames.isEmpty()) colors.inkMuted else colors.inkPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                if (chosenNames.isNotEmpty()) {
                                    Box(
                                        modifier = Modifier
                                            .size(18.dp)
                                            .background(colors.inkPrimary, CircleShape),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            "${chosenNames.size}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.card,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                                Icon(
                                    if (tagDropdownOpen) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                                    null,
                                    tint = colors.inkMuted,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                        if (tagDropdownOpen) {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                                color = colors.card,
                                border = BorderStroke(1.dp, colors.cardBorder)
                            ) {
                                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        ZmailSearchPill(
                                            value = tagSearch,
                                            onValueChange = { tagSearch = it },
                                            placeholder = "搜索标签…",
                                            modifier = Modifier.weight(1f)
                                        )
                                        TextButton(onClick = { selectedTags = emptySet() }) {
                                            Text("清空", color = colors.inkSecondary)
                                        }
                                    }
                                    val filteredTags = tags.filter {
                                        tagSearch.isBlank() || it.name.contains(tagSearch.trim(), ignoreCase = true)
                                    }
                                    if (filteredTags.isEmpty()) {
                                        Text("暂无匹配标签", style = MaterialTheme.typography.bodySmall, color = colors.inkMuted)
                                    } else {
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            filteredTags.forEach { tag ->
                                                val selected = tag.id in selectedTags
                                                val tagColor = parseTagColor(tag.colorHex)
                                                Surface(
                                                    shape = RoundedCornerShape(999.dp),
                                                    color = if (selected) tagColor else tagColor.copy(alpha = 0.14f),
                                                    border = if (selected) null else BorderStroke(1.dp, tagColor.copy(alpha = 0.45f)),
                                                    onClick = {
                                                        selectedTags = if (selected) selectedTags - tag.id else selectedTags + tag.id
                                                    }
                                                ) {
                                                    Row(
                                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                                    ) {
                                                        if (selected) {
                                                            Icon(Icons.Default.Check, null, tint = Color.White, modifier = Modifier.size(12.dp))
                                                        }
                                                        Text(
                                                            tag.name,
                                                            color = if (selected) Color.White else tagColor,
                                                            style = MaterialTheme.typography.labelSmall,
                                                            fontWeight = FontWeight.SemiBold,
                                                            maxLines = 1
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
                }
            }

            if (!account.lastSyncError.isNullOrBlank()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = colors.amberSoft,
                    border = BorderStroke(1.dp, colors.amber.copy(alpha = 0.35f))
                ) {
                    Text(
                        text = "上次异常：${com.zmail.core.model.OutlookGrant.displayError(account.lastSyncError.orEmpty())}",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.amber,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = colors.card,
                border = BorderStroke(1.dp, colors.cardBorder)
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showAuth = !showAuth }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            "认证信息",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.inkPrimary
                        )
                        Text(
                            "Outlook Token 或 IMAP 授权",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.inkMuted,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Box(
                            modifier = Modifier
                                .size(22.dp)
                                .background(colors.emeraldSoft, RoundedCornerShape(6.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                if (showAuth) "−" else "+",
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.emerald,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    if (showAuth) {
                        HorizontalDivider(color = colors.cardBorder)
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (isOutlook) {
                                ZmailCleanTextField(
                                    value = newPassword,
                                    onValueChange = { newPassword = it; onClearError() },
                                    label = "密码（可选）",
                                    visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                                    trailingIcon = {
                                        IconButton(onClick = { passwordVisible = !passwordVisible }) {
                                            Icon(
                                                imageVector = if (passwordVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                                contentDescription = if (passwordVisible) "隐藏" else "显示",
                                                tint = colors.inkMuted
                                            )
                                        }
                                    }
                                )
                                ZmailCleanTextField(
                                    value = clientId,
                                    onValueChange = { clientId = it; onClearError() },
                                    label = "Client ID"
                                )
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text("授权类型", style = MaterialTheme.typography.labelSmall, color = colors.inkSecondary)
                                    Box {
                                        Surface(
                                            modifier = Modifier.fillMaxWidth(),
                                            shape = RoundedCornerShape(10.dp),
                                            color = colors.surfaceSoft,
                                            border = BorderStroke(1.dp, colors.cardBorder),
                                            onClick = { authTypeMenu = true }
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    authTypeOptions.firstOrNull { it.first == preferredChannel }?.second.orEmpty(),
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = colors.inkPrimary,
                                                    modifier = Modifier.weight(1f)
                                                )
                                                Icon(Icons.Default.KeyboardArrowDown, null, tint = colors.inkMuted, modifier = Modifier.size(16.dp))
                                            }
                                        }
                                        ZmailDropdownMenu(expanded = authTypeMenu, onDismissRequest = { authTypeMenu = false }) {
                                            authTypeOptions.forEach { (ch, label) ->
                                                ZmailDropdownMenuItem(
                                                    text = label,
                                                    selected = preferredChannel == ch,
                                                    onClick = {
                                                        preferredChannel = ch
                                                        if (ch != PreferredChannel.GRAPH && scopeMode == "READ") scopeMode = "AUTO"
                                                        authTypeMenu = false
                                                    }
                                                )
                                            }
                                        }
                                    }
                                    Text(
                                        "自动模式记住上次授权通道，仅在权限范围不匹配时尝试另一通道。固定通道不会自动切换。",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.inkMuted
                                    )
                                }
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text("Token Scope", style = MaterialTheme.typography.labelSmall, color = colors.inkSecondary)
                                    Box {
                                        Surface(
                                            modifier = Modifier.fillMaxWidth(),
                                            shape = RoundedCornerShape(10.dp),
                                            color = colors.surfaceSoft,
                                            border = BorderStroke(1.dp, colors.cardBorder),
                                            onClick = { scopeMenu = true }
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    scopeOptions.firstOrNull { it.first == scopeMode }?.second.orEmpty(),
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = colors.inkPrimary,
                                                    modifier = Modifier.weight(1f)
                                                )
                                                Icon(Icons.Default.KeyboardArrowDown, null, tint = colors.inkMuted, modifier = Modifier.size(16.dp))
                                            }
                                        }
                                        ZmailDropdownMenu(expanded = scopeMenu, onDismissRequest = { scopeMenu = false }) {
                                            scopeOptions.forEach { (id, label) ->
                                                ZmailDropdownMenuItem(
                                                    text = label,
                                                    selected = scopeMode == id,
                                                    onClick = {
                                                        scopeMode = id
                                                        if (id == "READ") preferredChannel = PreferredChannel.GRAPH
                                                        scopeMenu = false
                                                    }
                                                )
                                            }
                                        }
                                    }
                                    Text(
                                        "自动模式会按配置、只读、.default 顺序回退，并记住最近一次成功的 scope 加速后续请求。",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.inkMuted
                                    )
                                }
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text("Refresh Token", style = MaterialTheme.typography.labelSmall, color = colors.inkSecondary)
                                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                            if (newRefreshToken.isNotBlank()) {
                                                TextButton(
                                                    onClick = {
                                                        val copied = com.zmail.core.sync.SensitiveClipboard.copy(
                                                            context, "Refresh Token", newRefreshToken, autoClearAfterMs = 60_000L
                                                        )
                                                        android.widget.Toast.makeText(
                                                            context, if (copied) "已复制 Refresh Token" else "无法访问剪贴板",
                                                            android.widget.Toast.LENGTH_SHORT
                                                        ).show()
                                                    },
                                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                                    modifier = Modifier.height(24.dp)
                                                ) {
                                                    Text("复制", style = MaterialTheme.typography.labelSmall)
                                                }
                                            }
                                            TextButton(
                                                onClick = { rtVisible = !rtVisible },
                                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                                modifier = Modifier.height(24.dp)
                                            ) {
                                                Text(if (rtVisible) "隐藏" else "显示", style = MaterialTheme.typography.labelSmall)
                                            }
                                        }
                                    }
                                    ZmailCleanTextField(
                                        value = newRefreshToken,
                                        onValueChange = { raw ->
                                            onClearError()
                                            val result = outlookLineForMailbox(raw, account.email)
                                            pasteWarning = result.exceptionOrNull()?.message
                                            result.onSuccess { parsed ->
                                                if (parsed == null) {
                                                    newRefreshToken = raw
                                                } else {
                                                    newRefreshToken = parsed.refreshToken.orEmpty()
                                                    parsed.clientId?.let { clientId = it }
                                                    parsed.password?.let { newPassword = it }
                                                }
                                            }
                                        },
                                        label = "",
                                        placeholder = "0.AXEA... / M.C...",
                                        singleLine = false,
                                        minLines = 4,
                                        maxLines = 6,
                                        visualTransformation = if (rtVisible) VisualTransformation.None else PasswordVisualTransformation()
                                    )
                                    pasteWarning?.let { warning ->
                                        Text(warning, color = colors.rose, style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    OutlinedButton(
                                        onClick = { onOpenOutlookOAuth(buildRequest()) },
                                        enabled = !disabled && !isTesting,
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(1.dp, colors.cardBorder),
                                        modifier = Modifier.height(38.dp)
                                    ) {
                                        Icon(Icons.Default.OpenInBrowser, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("重新授权并刷新", style = MaterialTheme.typography.labelMedium)
                                    }
                                    Text(
                                        "为当前 Outlook 账号重新获取授权，保存后会自动执行一次 Token 刷新验证。",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.inkMuted
                                    )
                                }
                            } else {
                ZmailCleanTextField(
                    value = newPassword,
                    onValueChange = {
                        newPassword = it
                        onClearError()
                    },
                    label = "新${preset.credentialLabel}（留空保持不变）",
                    visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { passwordVisible = !passwordVisible }) {
                            Icon(
                                imageVector = if (passwordVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = if (passwordVisible) "隐藏" else "显示",
                                tint = colors.inkMuted
                            )
                        }
                    }
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ZmailCleanTextField(
                        value = imapHost,
                        onValueChange = { imapHost = it; onClearError() },
                        label = "IMAP 主机",
                        modifier = Modifier.weight(1f)
                    )
                    ZmailCleanTextField(
                        value = imapPort,
                        onValueChange = { if (it.length <= 5 && it.all(Char::isDigit)) imapPort = it },
                        label = "端口",
                        modifier = Modifier.width(88.dp)
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("IMAP 加密：", style = MaterialTheme.typography.labelSmall, color = colors.inkSecondary)
                    ZmailFilterPill(
                        label = "SSL/TLS",
                        selected = imapUseTls,
                        onClick = {
                            imapUseTls = true
                            if (imapPort == "143") imapPort = "993"
                        }
                    )
                    ZmailFilterPill(
                        label = "STARTTLS",
                        selected = !imapUseTls,
                        onClick = {
                            imapUseTls = false
                            if (imapPort == "993") imapPort = "143"
                        }
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ZmailCleanTextField(
                        value = smtpHost,
                        onValueChange = { smtpHost = it; onClearError() },
                        label = "SMTP 主机",
                        modifier = Modifier.weight(1f)
                    )
                    ZmailCleanTextField(
                        value = smtpPort,
                        onValueChange = { if (it.length <= 5 && it.all(Char::isDigit)) smtpPort = it },
                        label = "端口",
                        modifier = Modifier.width(88.dp)
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("SMTP 加密：", style = MaterialTheme.typography.labelSmall, color = colors.inkSecondary)
                    ZmailFilterPill(
                        label = "SSL/TLS",
                        selected = smtpUseTls,
                        onClick = {
                            smtpUseTls = true
                            if (smtpPort == "587" || smtpPort == "25") smtpPort = "465"
                        }
                    )
                    ZmailFilterPill(
                        label = "STARTTLS",
                        selected = !smtpUseTls,
                        onClick = {
                            smtpUseTls = false
                            if (smtpPort == "465") smtpPort = "587"
                        }
                    )
                }
                OutlinedButton(
                    enabled = !isProbing,
                    onClick = {
                        probeFeedback = null
                        onProbeServer(account.email, proxyOverride, account.groupId) { res ->
                            probeFeedback = res.found to res.message
                            if (res.found) {
                                imapHost = res.imapHost
                                imapPort = res.imapPort.toString()
                                imapUseTls = res.imapUseTls
                                smtpHost = res.smtpHost
                                smtpPort = res.smtpPort.toString()
                                smtpUseTls = res.smtpUseTls
                            }
                        }
                    },
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.fillMaxWidth().height(38.dp)
                ) {
                    if (isProbing) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = colors.primary)
                        Spacer(Modifier.width(6.dp))
                        Text("正在探测服务器…", style = MaterialTheme.typography.labelMedium)
                    } else {
                        Icon(Icons.Default.Radar, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("自动探测 IMAP/SMTP 服务器", style = MaterialTheme.typography.labelMedium)
                    }
                }
                probeFeedback?.let { (ok, msg) ->
                    Text(
                        text = (if (ok) "✅ " else "⚠️ ") + msg,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (ok) colors.emerald else colors.amber
                    )
                }
            }
                        }
                    }
                }
            }
            EditorSection("代理设置", showProxy) { showProxy = !showProxy }
            if (showProxy) ZmailCleanTextField(proxyOverride, { proxyOverride = it; onClearError() },
                "独立代理（留空继承分组或全局）")
            EditorSection("备注与别名", showMeta) { showMeta = !showMeta }
            if (showMeta) {
                ZmailCleanTextField(notes, { notes = it }, "备注")
                ZmailCleanTextField(aliases, { aliases = it }, "别名邮箱（每行一个）", singleLine = false, minLines = 2)
            }
            if (!inlineError.isNullOrBlank()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = colors.roseSoft,
                    border = BorderStroke(1.dp, colors.rose.copy(alpha = 0.35f))
                ) {
                    Text(
                        text = inlineError,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.rose,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
            }

            if (isTesting) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = colors.primarySoft
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = colors.primary)
                        Text("正在验证连接…", style = MaterialTheme.typography.bodySmall, color = colors.primary)
                    }
                }
            } else if (testResult != null) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = if (testResult.success) colors.emeraldSoft else colors.roseSoft,
                    border = BorderStroke(1.dp, (if (testResult.success) colors.emerald else colors.rose).copy(alpha = 0.35f))
                ) {
                    Text(
                        text = (if (testResult.success) "✅ " else "❌ ") + testResult.message +
                            (if (testResult.latencyMs > 0L) "（${testResult.latencyMs}ms）" else ""),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (testResult.success) colors.emerald else colors.rose,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
            }
        }

        HorizontalDivider(color = colors.cardBorder)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            TextButton(
                onClick = onDelete,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Text("删除", color = colors.rose, fontWeight = FontWeight.Medium)
            }
            Spacer(Modifier.weight(1f))
            OutlinedButton(
                onClick = { onTest(buildRequest()) },
                enabled = !isTesting,
                shape = RoundedCornerShape(999.dp),
                border = BorderStroke(1.dp, colors.cardBorder),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                modifier = Modifier.height(36.dp)
            ) { Text(if (isTesting) "测试中…" else "测试连接", style = MaterialTheme.typography.labelMedium) }
            TextButton(
                onClick = onCancel,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
            ) { Text("取消", color = colors.inkSecondary) }
            Button(
                onClick = { onSave(buildRequest()) },
                enabled = !isTesting,
                shape = RoundedCornerShape(999.dp),
                colors = ButtonDefaults.buttonColors(containerColor = colors.primary),
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 0.dp),
                modifier = Modifier.height(36.dp)
            ) { Text("保存", style = MaterialTheme.typography.labelMedium) }
        }
    }
}

@Composable
private fun BatchImportSheetContent(
    groups: List<GroupWithCount>,
    onImport: (String, Long, SyncTier, String?, String) -> Unit
) {
    val colors = ZmailTheme.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var rawText by remember { mutableStateOf("") }
    var delimiter by remember { mutableStateOf("----") }
    var fileLoadError by remember { mutableStateOf<String?>(null) }
    var selectedTier by remember { mutableStateOf(SyncTier.P1_ACTIVE) }
    var selectedGroupId by remember {
        mutableLongStateOf(groups.firstOrNull { it.id == 1L }?.id ?: groups.firstOrNull()?.id ?: 1L)
    }
    var proxyOverride by remember { mutableStateOf("") }

    val preview = remember(rawText, delimiter) {
        if (rawText.isBlank()) null else BatchImportParser.parse(rawText, delimiter)
    }
    val imapCount = preview?.parsed?.count { it.protocol == MailProtocol.IMAP_SMTP } ?: 0
    val outlookCount = preview?.parsed?.count { it.protocol == MailProtocol.OUTLOOK_GRAPH } ?: 0

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            fileLoadError = null
            val loaded = withContext(Dispatchers.IO) {
                runCatching {
                    val maxBytes = 5 * 1024 * 1024
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        val out = java.io.ByteArrayOutputStream()
                        val buf = ByteArray(16 * 1024)
                        var total = 0
                        while (true) {
                            val read = input.read(buf)
                            if (read < 0) break
                            total += read
                            require(total <= maxBytes) { "文件超过 5 MB 上限" }
                            out.write(buf, 0, read)
                        }
                        out.toString(Charsets.UTF_8.name())
                    } ?: error("无法读取所选文件")
                }
            }
            loaded.fold(
                onSuccess = { rawText = it },
                onFailure = { fileLoadError = it.message ?: "读取文件失败" }
            )
        }
    }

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
            "支持格式：邮箱{sep}授权码 · 邮箱{sep}密码{sep}IMAP{sep}端口 · 邮箱{sep}密码{sep}IMAP{sep}端口{sep}SMTP{sep}端口 · Outlook 4 段令牌"
                .replace("{sep}", if (delimiter == "\t") "Tab" else delimiter),
            style = MaterialTheme.typography.bodySmall,
            color = colors.inkSecondary
        )
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text("分隔符：", style = MaterialTheme.typography.labelSmall, color = colors.inkSecondary)
            listOf(
                "----" to "----",
                ":" to ":",
                "|" to "|",
                "," to ",",
                "\t" to "Tab"
            ).forEach { (value, label) ->
                ZmailFilterPill(
                    label = label,
                    selected = delimiter == value,
                    onClick = { delimiter = value }
                )
            }
        }
        OutlinedButton(
            onClick = { filePicker.launch(arrayOf("text/*", "application/csv", "*/*")) },
            shape = RoundedCornerShape(999.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("从文件导入 (.txt / .csv)")
        }
        if (!fileLoadError.isNullOrBlank()) {
            Text(fileLoadError!!, style = MaterialTheme.typography.labelSmall, color = colors.rose)
        }
        ZmailCleanTextField(
            value = rawText,
            onValueChange = { rawText = it },
            label = "粘贴账号列表",
            placeholder = "user@qq.com----authcode\nuser@outlook.com----pw----uuid----0.AXEA...",
            singleLine = false,
            minLines = 4,
            maxLines = 8
        )
        if (preview != null) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = if (preview.errors.isEmpty()) colors.emeraldSoft else colors.amberSoft,
                border = BorderStroke(
                    1.dp,
                    (if (preview.errors.isEmpty()) colors.emerald else colors.amber).copy(alpha = 0.3f)
                )
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text(
                        text = "实时解析：有效 ${preview.parsed.size} 条（IMAP $imapCount · Outlook OAuth $outlookCount），错误 ${preview.errors.size} 条",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (preview.errors.isEmpty()) colors.emerald else colors.inkPrimary
                    )
                    preview.errors.take(3).forEach { err ->
                        Text(
                            text = "第 ${err.lineNumber} 行：${err.reason}",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.rose,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (preview.errors.size > 3) {
                        Text(
                            text = "另有 ${preview.errors.size - 3} 行格式错误…",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.inkSecondary
                        )
                    }
                }
            }
        }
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
            onClick = { onImport(rawText, selectedGroupId, selectedTier, proxyOverride, delimiter) },
            enabled = (preview?.parsed?.isNotEmpty() == true),
            shape = RoundedCornerShape(999.dp),
            colors = ButtonDefaults.buttonColors(containerColor = colors.primary),
            modifier = Modifier.fillMaxWidth().height(46.dp)
        ) {
            Text(
                if (preview != null && preview.parsed.isNotEmpty()) "开始导入 (${preview.parsed.size})"
                else "开始导入"
            )
        }
        Spacer(Modifier.height(12.dp))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GroupManagerDialog(
    groups: List<GroupWithCount>,
    onDismiss: () -> Unit,
    onCreate: (String, Long?, String?) -> Unit,
    viewModel: AccountsViewModel,
    onDelete: (Long) -> Unit
) {
    val colors = ZmailTheme.colors
    var formOpen by remember { mutableStateOf(false) }
    var editingGroup by remember { mutableStateOf<GroupWithCount?>(null) }
    var draftName by remember { mutableStateOf("") }
    var draftProxy by remember { mutableStateOf("") }
    var draftParentId by remember { mutableStateOf<Long?>(null) }
    var showProxyField by remember { mutableStateOf(false) }
    var moving by remember { mutableStateOf<GroupWithCount?>(null) }
    var deletingGroup by remember { mutableStateOf<GroupWithCount?>(null) }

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

    fun openCreate() {
        editingGroup = null
        draftName = ""
        draftProxy = ""
        draftParentId = null
        showProxyField = false
        formOpen = true
    }

    fun openEdit(group: GroupWithCount) {
        editingGroup = group
        draftName = group.name
        draftProxy = group.proxyUrl.orEmpty()
        draftParentId = group.parentId
        showProxyField = !group.proxyUrl.isNullOrBlank()
        formOpen = true
    }

    moving?.let { source ->
        MoveMailboxes(source, groups, viewModel) { moving = null }
        return
    }

    ZmailModalWindow(
        onDismissRequest = onDismiss,
        containerColor = colors.canvas
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (!formOpen) {
                val totalAccounts = groups.sumOf { it.accountCount }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            "邮箱分组管理",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = colors.inkPrimary
                        )
                        Text(
                            "共 ${groups.size} 个分组 · $totalAccounts 个邮箱",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.inkSecondary
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = colors.primary,
                        onClick = { openCreate() }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null, tint = colors.onPrimary, modifier = Modifier.size(16.dp))
                            Text(
                                "新建",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.onPrimary
                            )
                        }
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    flattenGroupTree(groups).forEach { (g, _) ->
                        val depth = depthOf(g)
                        val isDefault = g.id == 1L
                        val canMove = g.accountCount > 0 && groups.size > 1
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = (depth * 18).dp),
                            shape = RoundedCornerShape(16.dp),
                            color = colors.card,
                            border = BorderStroke(1.dp, colors.cardBorder),
                            onClick = { openEdit(g) }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .background(
                                            if (isDefault) colors.primarySoft else colors.surfaceSoft,
                                            RoundedCornerShape(11.dp)
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = if (depth == 0) Icons.Default.Folder else Icons.Outlined.Folder,
                                        contentDescription = null,
                                        tint = if (isDefault) colors.primary else colors.inkSecondary,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            g.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = colors.inkPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (isDefault) ZmailPillBadge("默认", colors.primarySoft, colors.primary)
                                        if (!g.proxyUrl.isNullOrBlank()) {
                                            ZmailPillBadge("代理", colors.emeraldSoft, colors.emerald)
                                        }
                                    }
                                    Text(
                                        "${g.accountCount} 个邮箱",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.inkSecondary
                                    )
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (canMove) {
                                        IconButton(
                                            onClick = { moving = g },
                                            modifier = Modifier.size(34.dp)
                                        ) {
                                            Icon(
                                                Icons.Outlined.Folder,
                                                contentDescription = "移动邮箱",
                                                tint = colors.primary,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                    IconButton(
                                        onClick = { openEdit(g) },
                                        modifier = Modifier.size(34.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.Edit,
                                            contentDescription = "编辑分组",
                                            tint = colors.inkSecondary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    if (!isDefault) {
                                        IconButton(
                                            onClick = { deletingGroup = g },
                                            modifier = Modifier.size(34.dp)
                                        ) {
                                            Icon(
                                                Icons.Default.DeleteOutline,
                                                contentDescription = "删除分组",
                                                tint = colors.rose,
                                                modifier = Modifier.size(19.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (groups.size == 1) {
                        Text(
                            "点击右上角「+ 新建」添加更多分组，支持三级父子嵌套与代理继承。",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.inkSecondary,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                        )
                    }
                }

                OutlinedButton(
                    onClick = onDismiss,
                    shape = RoundedCornerShape(999.dp),
                    border = BorderStroke(1.dp, colors.cardBorder),
                    modifier = Modifier.fillMaxWidth().height(42.dp)
                ) {
                    Text("完成", color = colors.inkPrimary)
                }
            } else {
                val target = editingGroup
                val isEditing = target != null
                val nameError = groupNameError(draftName, target?.id, draftParentId, groups)
                val proxyError = viewModel.validateProxyTemplate(draftProxy)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TextButton(
                        onClick = { formOpen = false },
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text("← 返回")
                    }
                    Text(
                        if (isEditing) "编辑分组" else "新建分组",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = colors.inkPrimary
                    )
                }

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = colors.card,
                    border = BorderStroke(1.dp, colors.cardBorder)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        ZmailCleanTextField(
                            value = draftName,
                            onValueChange = { draftName = it },
                            label = "分组名称"
                        )
                        if (draftName.isNotBlank() && nameError != null) {
                            Text(nameError, style = MaterialTheme.typography.labelSmall, color = colors.rose)
                        }

                        if (!isEditing) {
                            val eligibleParents = groups.filter { depthOf(it) < 2 }
                            if (eligibleParents.isNotEmpty()) {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        "上级分组",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = colors.inkSecondary
                                    )
                                    Row(
                                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        ZmailFilterPill(
                                            label = "顶层",
                                            selected = draftParentId == null,
                                            onClick = { draftParentId = null }
                                        )
                                        eligibleParents.forEach { p ->
                                            ZmailFilterPill(
                                                label = p.name,
                                                selected = draftParentId == p.id,
                                                onClick = { draftParentId = p.id }
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        HorizontalDivider(color = colors.cardBorder)

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { showProxyField = !showProxyField }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                Text(
                                    "独立代理设置（可选）",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.inkPrimary
                                )
                                Text(
                                    if (draftProxy.isBlank()) "留空继承上级分组或全局代理" else "已填入自定义代理模板",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (draftProxy.isBlank()) colors.inkSecondary else colors.emerald
                                )
                            }
                            Icon(
                                imageVector = if (showProxyField) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                                contentDescription = null,
                                tint = colors.inkSecondary
                            )
                        }

                        if (showProxyField) {
                            ZmailCleanTextField(
                                value = draftProxy,
                                onValueChange = { draftProxy = it },
                                label = "代理模板（支持 {mail}）",
                                placeholder = "socks5h://user:pass@127.0.0.1:1080"
                            )
                            if (proxyError != null) {
                                Text("代理格式无效", style = MaterialTheme.typography.labelSmall, color = colors.rose)
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = { formOpen = false },
                        shape = RoundedCornerShape(999.dp),
                        border = BorderStroke(1.dp, colors.cardBorder),
                        modifier = Modifier.weight(1f).height(44.dp)
                    ) { Text("取消", color = colors.inkPrimary) }
                    Button(
                        enabled = nameError == null && proxyError == null,
                        onClick = {
                            if (target != null) {
                                viewModel.updateGroup(target.id, draftName, draftProxy)
                            } else {
                                onCreate(draftName, draftParentId, draftProxy)
                            }
                            formOpen = false
                        },
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.weight(1f).height(44.dp)
                    ) { Text(if (isEditing) "保存修改" else "创建分组") }
                }
            }
        }
    }

    deletingGroup?.let { group ->
        AlertDialog(
            onDismissRequest = { deletingGroup = null },
            containerColor = colors.card,
            title = { Text("删除分组「${group.name}」？") },
            text = { Text("组内账号将移回默认分组，子分组将移到顶层。账号和邮件都会保留。") },
            confirmButton = {
                TextButton(onClick = {
                    if (draftParentId == group.id) draftParentId = null
                    deletingGroup = null
                    onDelete(group.id)
                }) { Text("删除分组", color = colors.rose) }
            },
            dismissButton = { TextButton(onClick = { deletingGroup = null }) { Text("取消") } }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MoveMailboxes(
    source: GroupWithCount,
    groups: List<GroupWithCount>,
    viewModel: AccountsViewModel,
    onDismiss: () -> Unit
) {
    val colors = ZmailTheme.colors
    val accounts by remember(source.id) { viewModel.groupMembers(source.id) }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    var selected by remember { mutableStateOf(emptySet<Long>()) }
    var query by remember { mutableStateOf("") }
    var destinationId by remember { mutableStateOf<Long?>(null) }
    var menu by remember { mutableStateOf(false) }
    val targets = remember(groups, source.id) { flattenGroupTree(groups).filter { it.first.id != source.id } }
    val destination = targets.firstOrNull { it.first.id == destinationId }?.first
    val matches = remember(accounts, query) {
        accounts.filter { it.email.contains(query.trim(), ignoreCase = true) }
    }
    val all = matches.isNotEmpty() && matches.all { it.id in selected }
    ZmailModalWindow(
        onDismissRequest = onDismiss,
        containerColor = colors.card
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("移动邮箱", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                TextButton(onClick = onDismiss) { Text("取消") }
                Button(enabled = destination != null && selected.isNotEmpty(), onClick = {
                    destination?.let { viewModel.moveMembers(source.id, it.id, selected) }
                    onDismiss()
                }) { Text("移动 (${selected.size})") }
            }
            Box {
                OutlinedButton(onClick = { menu = true }, modifier = Modifier.fillMaxWidth()) {
                    Text(destination?.name?.let { "移至「$it」" } ?: "选择目标分组", modifier = Modifier.weight(1f))
                    Icon(Icons.Default.KeyboardArrowDown, null)
                }
                ZmailDropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    targets.forEach { (group, depth) ->
                        ZmailDropdownMenuItem(
                            text = "${"└".repeat(depth)}${group.name}",
                            selected = group.id == destinationId,
                            leadingIcon = Icons.Outlined.Folder,
                            onClick = { destinationId = group.id; menu = false }
                        )
                    }
                }
            }
            ZmailSearchPill(query, { query = it; selected = emptySet() }, "搜索组内邮箱")
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${source.name} · ${matches.size} 个邮箱", modifier = Modifier.weight(1f),
                    maxLines = 1, overflow = TextOverflow.Ellipsis, color = colors.inkSecondary)
                TextButton(enabled = matches.isNotEmpty(), onClick = {
                    selected = if (all) emptySet() else matches.map { it.id }.toSet()
                }) { Text(if (all) "取消全选" else "全选") }
            }
            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 410.dp)) {
                items(matches, key = { it.id }) { account ->
                    val checked = account.id in selected
                    Row(Modifier.fillMaxWidth().toggleable(checked) {
                        selected = if (it) selected + account.id else selected - account.id
                    }.heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = checked, onCheckedChange = null)
                        Text(account.email, modifier = Modifier.padding(start = 10.dp),
                            style = MaterialTheme.typography.bodyMedium, color = colors.inkPrimary)
                    }
                }
                if (matches.isEmpty()) item { Text("没有匹配的邮箱", color = colors.inkMuted) }
            }
        }
    }
}

@Composable
private fun EditorSection(title: String, open: Boolean, toggle: () -> Unit) {
    val c = ZmailTheme.colors
    Surface(onClick = toggle, color = c.surfaceSoft, shape = RoundedCornerShape(14.dp)) {
        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, color = c.inkPrimary)
            Icon(if (open) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                if (open) "收起" else "展开", tint = c.primary)
        }
    }
}

@Composable
private fun ForwardHistory(item: AccountListItem, model: AccountsViewModel, close: () -> Unit) {
    val records by remember(item.id) { model.history(item.id) }.collectAsStateWithLifecycle(initialValue = emptyList())
    AlertDialog(onDismissRequest = close, title = { Text("转发日志") },
        text = {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item { Text(item.email, color = ZmailTheme.colors.primary) }
                if (records.isEmpty()) item { Text("暂无记录。这里显示新版中由规则发起的邮件转发，显示最近 100 条队列记录。") }
                items(records, key = { it.id }) { record ->
                    val state = when (record.state) {
                        "ACCEPTED" -> "服务器已接受"
                        "UNKNOWN" -> "投递结果未知"
                        "FAILED" -> "发送失败"
                        "SENDING" -> "正在发送"
                        else -> "排队中"
                    }
                    Column {
                        Text("${record.forwardRule} · $state", fontWeight = FontWeight.SemiBold)
                        Text(record.toSummary, style = MaterialTheme.typography.bodyMedium)
                        Text(java.text.DateFormat.getDateTimeInstance().format(java.util.Date(record.createdAt)),
                            style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }, confirmButton = { TextButton(onClick = close) { Text("关闭") } })
}

@Composable
private fun ShareMailbox(target: AccountListItem, model: AccountsViewModel, close: () -> Unit) {
    val context = LocalContext.current
    var include by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(include) {
        preview = if (include) model.shareSummary(target.id) else null
    }
    AlertDialog(onDismissRequest = close, title = { Text("分享邮箱") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(target.email)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(include, { include = it })
                    Text("附带最近 5 封收件的发件人和主题")
                }
                Text("仅分享下方预览中的信息，不含密码或令牌。请检查主题是否包含验证码等敏感信息。")
                Text(if (include) preview ?: "正在读取…" else target.email, color = ZmailTheme.colors.primary)
            }
        }, confirmButton = {
            TextButton(enabled = !include || !preview.isNullOrEmpty(), onClick = {
                val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(android.content.Intent.EXTRA_TEXT, if (include) preview else target.email)
                }
                context.startActivity(android.content.Intent.createChooser(send, "分享邮箱"))
                close()
            }) { Text("选择分享应用") }
        }, dismissButton = { TextButton(onClick = close) { Text("取消") } })
}

private val ZMAIL_TAG_COLORS = listOf(
    "#2563EB",
    "#B91C1C",
    "#059669",
    "#7C3AED",
    "#D97706",
    "#0891B2",
    "#DB2777",
    "#475569"
)

private fun parseTagColor(hex: String): Color = runCatching {
    Color(android.graphics.Color.parseColor(hex.trim().ifBlank { "#2563EB" }))
}.getOrDefault(Color(0xFF2563EB))

@Composable
private fun SolidTagPill(name: String, colorHex: String, modifier: Modifier = Modifier) {
    ZmailPillBadge(
        text = name,
        containerColor = parseTagColor(colorHex),
        contentColor = Color.White,
        modifier = modifier
    )
}

@Composable
private fun GroupStripPill(
    label: String,
    count: Int?,
    selected: Boolean,
    isChild: Boolean,
    onClick: () -> Unit
) {
    val colors = ZmailTheme.colors
    val container = if (selected) colors.primary else colors.card
    val content = if (selected) colors.onPrimary else colors.inkPrimary
    val badgeBg = if (selected) Color.White.copy(alpha = 0.22f) else colors.surfaceSoft
    val badgeFg = if (selected) Color.White else colors.inkSecondary
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = container,
        border = if (selected) null else BorderStroke(1.dp, colors.cardBorder),
        onClick = onClick
    ) {
        Row(
            modifier = Modifier.padding(start = 10.dp, end = 7.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            if (isChild) {
                Box(
                    modifier = Modifier
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(if (selected) Color.White.copy(alpha = 0.85f) else colors.primary.copy(alpha = 0.6f))
                )
            } else {
                Icon(
                    imageVector = Icons.Outlined.Folder,
                    contentDescription = null,
                    tint = if (selected) Color.White else colors.inkSecondary,
                    modifier = Modifier.size(14.dp)
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = content,
                maxLines = 1
            )
            Box(
                modifier = Modifier
                    .background(badgeBg, RoundedCornerShape(999.dp))
                    .padding(horizontal = 6.dp, vertical = 1.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = count.countLabel(),
                    style = MaterialTheme.typography.labelSmall,
                    color = badgeFg,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun TagColorSwatchRow(selectedHex: String, onSelect: (String) -> Unit) {
    val rows = ZMAIL_TAG_COLORS.chunked(4)
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = ZmailTheme.colors.surfaceSoft
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            rows.forEach { rowColors ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    rowColors.forEach { hex ->
                        val selected = selectedHex.equals(hex, ignoreCase = true)
                        val color = parseTagColor(hex)
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .then(
                                    if (selected) Modifier.border(2.dp, color, CircleShape)
                                    else Modifier
                                )
                                .clickable { onSelect(hex) },
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(if (selected) 26.dp else 28.dp)
                                    .clip(CircleShape)
                                    .background(color)
                                    .border(1.dp, Color.Black.copy(alpha = 0.06f), CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                if (selected) {
                                    Icon(
                                        Icons.Default.Check,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(14.dp)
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
