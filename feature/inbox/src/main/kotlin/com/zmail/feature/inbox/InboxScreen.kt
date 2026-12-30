package com.zmail.feature.inbox

import androidx.activity.compose.BackHandler
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import com.zmail.core.designsystem.LocalMailLayout
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MarkEmailRead
import androidx.compose.material.icons.filled.MarkEmailUnread
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.Icons
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.ui.unit.sp
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.SwipeToDismissBoxDefaults
import androidx.compose.material3.SwipeToDismissBoxState
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import androidx.paging.LoadState
import com.zmail.core.designsystem.avatarAccentColor
import com.zmail.core.designsystem.zmailAccentGradient
import com.zmail.core.designsystem.ZmailIconTile
import com.zmail.core.designsystem.SenderAvatar
import com.zmail.core.designsystem.ZmailBrandMark
import com.zmail.core.designsystem.ZmailBrandPanel
import com.zmail.core.designsystem.ZmailCardShape
import com.zmail.core.designsystem.ZmailCircleIconButton
import com.zmail.core.designsystem.ZmailCleanTextField
import com.zmail.core.designsystem.ZmailDropdownDivider
import com.zmail.core.designsystem.ZmailDropdownMenu
import com.zmail.core.designsystem.ZmailDropdownMenuItem
import com.zmail.core.designsystem.ZmailEmptyState
import com.zmail.core.designsystem.ZmailFilterPill
import com.zmail.core.designsystem.ZmailMessageEffect
import com.zmail.core.designsystem.ZmailOtpCapsule
import com.zmail.core.designsystem.ZmailPillBadge
import com.zmail.core.designsystem.ZmailSearchPill
import com.zmail.core.designsystem.ZmailSegmentedTabs
import com.zmail.core.designsystem.ZmailSnackbarHost
import com.zmail.core.designsystem.ZmailTheme
import com.zmail.core.designsystem.ZmailTopBar
import com.zmail.core.storage.GroupWithCount
import com.zmail.core.storage.MessageListItem
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.runtime.snapshotFlow

class InboxListState internal constructor(
    internal val pages: InboxPages,
    internal val scroll: LazyListState
)

/** A reader or tab reuses its list. A different query replaces the data and scroll state together. */
@Composable
fun rememberInboxListState(viewModel: InboxViewModel): InboxListState {
    val pages by viewModel.pages.collectAsStateWithLifecycle()
    val scroll = rememberSaveable(pages, saver = LazyListState.Saver) { LazyListState() }
    return remember(pages, scroll) { InboxListState(pages, scroll) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InboxScreen(
    onOpenMessage: (Long) -> Unit,
    onNavigateToAccounts: () -> Unit,
    onCompose: () -> Unit = {},
    onOpenTempMail: () -> Unit = {},
    onOpenRules: () -> Unit = {},
    folderWidth: Int = 0,
    readingId: Long? = null,
    onDismissReader: () -> Unit = {},
    viewModel: InboxViewModel = hiltViewModel(),
    inboxState: InboxListState = rememberInboxListState(viewModel)
) {
    val colors = ZmailTheme.colors
    val scope by viewModel.scope.collectAsStateWithLifecycle()
    val homeTier by viewModel.homeTier.collectAsStateWithLifecycle()
    val p0Filter by viewModel.p0Filter.collectAsStateWithLifecycle()
    val activeFolders by viewModel.activeAccountFolders.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val progress by viewModel.refreshProgress.collectAsStateWithLifecycle()
    val isSyncing = progress != null
    val syncFailure by viewModel.syncFailure.collectAsStateWithLifecycle()
    val openingAccountEmail by viewModel.openingAccountEmail.collectAsStateWithLifecycle()
    val pullState = rememberPullToRefreshState()
    val syncMessage by viewModel.syncMessage.collectAsStateWithLifecycle()
    val groups by viewModel.groups.collectAsStateWithLifecycle()
    val counts = viewModel.overview.collectAsStateWithLifecycle().value
    val totalAccounts = counts?.totalAccounts
    val unreadCount = counts?.unread(homeTier) ?: 0
    val listState = inboxState.scroll
    val pagingItems = inboxState.pages.rows.collectAsLazyPagingItems()
    val requested = remember(scope, homeTier, p0Filter, searchQuery, groups) {
        inboxQuery(scope, homeTier, p0Filter, searchQuery, groups)
    }
    val switchingList = requested != inboxState.pages.query || openingAccountEmail != null
    val syncingCurrentScope = isSyncing && (progress?.query == null || progress?.query == requested)
    val visibleSyncFailure = syncFailure?.takeIf { it.query == requested && !switchingList }
    val canResetList = !switchingList && readingId == null
    ScrollAfterSync(
        pages = inboxState.pages,
        listState = listState,
        completions = viewModel.refreshResults,
        active = canResetList,
        refreshStarts = viewModel.refreshStarts,
        firstMessageId = { pagingItems.itemSnapshotList.firstOrNull()?.id }
    )
    fun refreshInbox() {
        if (canResetList) listState.requestScrollToItem(0)
        viewModel.refresh()
    }

    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val drawerScroll = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    val view = LocalView.current
    val haptics = LocalHapticFeedback.current
    val layout = LocalMailLayout.current
    var otpCopyJob by remember { mutableStateOf<Job?>(null) }
    var otpCopiedKey by remember { mutableStateOf<Triple<Long, Long, String>?>(null) }
    var otpFailedKey by remember { mutableStateOf<Triple<Long, Long, String>?>(null) }
    val showScrollToTop by remember(listState) { derivedStateOf { listState.firstVisibleItemIndex >= 5 } }
    fun goToTop() {
        coroutineScope.launch {
            if (listState.firstVisibleItemIndex > inboxPaging.jumpThreshold) {
                listState.scrollToItem(0)
            } else {
                listState.animateScrollToItem(0)
            }
        }
    }
    // The ViewModel retains its query while a message is open.
    var searchExpanded by remember { mutableStateOf(searchQuery.isNotEmpty()) }
    val searchFocus = remember { FocusRequester() }
    var focusSearch by remember { mutableStateOf(false) }
    fun closeSearch() {
        focusSearch = false
        searchExpanded = false
        viewModel.updateSearchQuery("")
    }
    var selectedItems by remember { mutableStateOf<Map<Long, MessageListItem>>(emptyMap()) }
    var showMarkAllReadDialog by remember { mutableStateOf(false) }
    var collapsedGroupIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var groupsSectionExpanded by remember { mutableStateOf(true) }
    var groupSearchExpanded by remember { mutableStateOf(false) }
    var groupSearchQuery by remember { mutableStateOf("") }
    var createGroupParent by remember { mutableStateOf<Pair<Long?, String?>?>(null) }
    var renamingGroup by remember { mutableStateOf<GroupWithCount?>(null) }
    var deletingGroup by remember { mutableStateOf<GroupWithCount?>(null) }
    val inSelectionMode = selectedItems.isNotEmpty()
    val currentReadingId by rememberUpdatedState(readingId)
    val dismissCurrentReader by rememberUpdatedState(onDismissReader)

    LaunchedEffect(scope, groups) {
        val gScope = scope as? InboxScope.Group ?: return@LaunchedEffect
        val currentGroup = groups.firstOrNull { it.id == gScope.groupId }
        if (currentGroup != null && currentGroup.name != gScope.groupName) {
            viewModel.updateGroupTitle(currentGroup.id, currentGroup.name)
        }
        val ancestors = SidebarGroupTreeHelper.collectAncestorIds(gScope.groupId, groups)
        if (ancestors.any { it in collapsedGroupIds }) {
            collapsedGroupIds = collapsedGroupIds - ancestors
        }
    }

    LaunchedEffect(scope, homeTier, p0Filter, searchQuery) {
        selectedItems = emptyMap()
        otpCopyJob?.cancel()
        otpCopiedKey = null
        otpFailedKey = null
    }

    val backTarget = scope.backTarget()
    BackHandler(enabled = backTarget != null && readingId == null && !drawerState.isOpen &&
        !inSelectionMode && !searchExpanded) {
        viewModel.selectUnifiedP0()
        if (backTarget == InboxBackTarget.LIBRARY) onNavigateToAccounts()
    }
    BackHandler(enabled = searchExpanded && readingId == null && !drawerState.isOpen && !inSelectionMode) {
        closeSearch()
    }
    BackHandler(enabled = inSelectionMode) {
        selectedItems = emptyMap()
    }

    // Keep the undo window alive across the return from a full-screen reader.
    val pendingDelete by viewModel.pendingDelete.collectAsStateWithLifecycle()
    LaunchedEffect(pendingDelete) {
        val attempt = pendingDelete ?: return@LaunchedEffect
        snackbarHostState.currentSnackbarData?.dismiss()
        val result = snackbarHostState.showSnackbar(
            message = if (attempt.messageIds.size == 1) "已移出收件箱" else "已移出 ${attempt.messageIds.size} 封邮件",
            actionLabel = "撤销", duration = SnackbarDuration.Indefinite,
            withDismissAction = false
        )
        val undo = result == SnackbarResult.ActionPerformed
        viewModel.finishDelete(attempt, undo)
        if (undo) coroutineScope.launch {
            // Paging keeps the next row anchored when the top row reappears.
            val index = withTimeoutOrNull(2000L) {
                snapshotFlow {
                    pagingItems.itemSnapshotList.positionOfAny(attempt.messageIds)
                }.first { it != null }
            } ?: return@launch
            if (index <= listState.firstVisibleItemIndex) listState.scrollToItem(index)
        }
    }
    ZmailMessageEffect(syncMessage.takeIf { pendingDelete == null }, snackbarHostState, viewModel::consumeSyncMessage)

    MailboxDrawer(
        drawerState = drawerState,
        folderWidth = folderWidth,
        drawerContent = {
            val visibleGroupNodes = remember(groups, collapsedGroupIds, groupSearchQuery) {
                SidebarGroupTreeHelper.buildVisibleNodes(groups, collapsedGroupIds, groupSearchQuery)
            }
            LazyColumn(state = drawerScroll, modifier = Modifier.fillMaxSize()) {
                item(key = "navigation") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 22.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (folderWidth == 0) ZmailBrandMark(size = 38.dp)
                        Column {
                            Text(if (folderWidth > 0) "邮箱与分组" else "Mailtavi lite", style = MaterialTheme.typography.titleLarge, color = colors.inkPrimary)
                            Text(
                                if (totalAccounts == null || groups.isEmpty()) "正在读取邮箱…" else "$totalAccounts 个账号 · ${groups.size} 个分组",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.inkSecondary
                            )
                        }
                    }
                    HorizontalDivider(color = colors.cardBorder, thickness = 1.dp)
                    Spacer(Modifier.height(10.dp))

                    NavigationDrawerItem(
                        label = { Text("收件箱", fontWeight = FontWeight.SemiBold) },
                        badge = {
                            ZmailPillBadge("主要+活跃", colors.primarySoft, colors.primary)
                        },
                        selected = scope is InboxScope.UnifiedP0,
                        onClick = {
                            onDismissReader()
                            viewModel.selectHomeTier(HomeTierFilter.ALL)
                            viewModel.selectUnifiedP0()
                            coroutineScope.launch { drawerState.close() }
                        },
                        icon = { Icon(Icons.Default.Inbox, contentDescription = null) },
                        colors = NavigationDrawerItemDefaults.colors(
                            selectedContainerColor = colors.primarySoft,
                            selectedIconColor = colors.primary,
                            selectedTextColor = colors.primary
                        ),
                        modifier = Modifier.padding(horizontal = 12.dp)
                    )
                }

                item(key = "group-controls") {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 14.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier.weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(enabled = groups.size > 1) { groupsSectionExpanded = !groupsSectionExpanded }
                                .heightIn(min = 40.dp)
                                .padding(horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text("账号分组", style = MaterialTheme.typography.labelLarge, color = colors.inkPrimary)
                            ZmailPillBadge(groups.size.toString(), colors.surfaceSoft, colors.inkSecondary)
                            if (groups.size > 1) {
                                Icon(
                                    if (groupsSectionExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                                    contentDescription = if (groupsSectionExpanded) "折叠分组列表" else "展开分组列表",
                                    tint = colors.inkSecondary, modifier = Modifier.size(17.dp)
                                )
                            }
                        }
                        if (groups.size >= 4) {
                            ZmailCircleIconButton(
                                icon = if (groupSearchExpanded) Icons.Default.Close else Icons.Default.Search,
                                contentDescription = if (groupSearchExpanded) "关闭分组筛选" else "筛选分组",
                                size = 34.dp,
                                onClick = {
                                    if (groupSearchExpanded) groupSearchQuery = ""
                                    groupSearchExpanded = !groupSearchExpanded
                                    groupsSectionExpanded = true
                                }
                            )
                            Spacer(Modifier.width(8.dp))
                        }
                        Row(
                            modifier = Modifier.clip(RoundedCornerShape(50))
                                .background(zmailAccentGradient())
                                .clickable { createGroupParent = null to null }
                                .padding(start = 10.dp, end = 13.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(Icons.Default.Add, null, tint = Color.White, modifier = Modifier.size(16.dp))
                            Text("新建", style = MaterialTheme.typography.labelMedium, color = Color.White)
                        }
                    }
                    AnimatedVisibility(visible = groupsSectionExpanded && groupSearchExpanded) {
                        ZmailSearchPill(
                            value = groupSearchQuery,
                            onValueChange = { groupSearchQuery = it },
                            placeholder = "搜索分组名称…",
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
                if (groupsSectionExpanded) {
                    if (visibleGroupNodes.isEmpty() && groupSearchQuery.isNotBlank()) {
                        item(key = "no-groups") {
                            Text(
                                text = "未找到匹配的分组",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.inkMuted,
                                modifier = Modifier.padding(horizontal = 22.dp, vertical = 8.dp)
                            )
                        }
                    }
                    items(visibleGroupNodes, key = { "group-${it.group.id}" }, contentType = { "group" }) { node ->
                        val g = node.group
                        SidebarGroupRow(
                            node = node,
                            selected = scope is InboxScope.Group && (scope as InboxScope.Group).groupId == g.id,
                            onSelect = {
                                onDismissReader()
                                viewModel.selectGroup(g.id, g.name)
                                coroutineScope.launch { drawerState.close() }
                            },
                            onToggleExpand = {
                                collapsedGroupIds = if (g.id in collapsedGroupIds) {
                                    collapsedGroupIds - g.id
                                } else {
                                    collapsedGroupIds + g.id
                                }
                            },
                            onSync = {
                                coroutineScope.launch { drawerState.close() }
                                viewModel.syncGroup(g.id)
                            },
                            onCreateChild = { createGroupParent = g.id to g.name },
                            onRename = { renamingGroup = g },
                            onMoveUp = { viewModel.moveGroup(g.id, moveUp = true) },
                            onMoveDown = { viewModel.moveGroup(g.id, moveUp = false) },
                            onDelete = { deletingGroup = g }
                        )
                        Spacer(Modifier.height(6.dp))
                    }
                }
                item(key = "tools") {
                    HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp), color = colors.cardBorder, thickness = 1.dp)
                    Text(
                        text = "效率工具",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.inkSecondary,
                        modifier = Modifier.padding(horizontal = 22.dp, vertical = 6.dp)
                    )
                    NavigationDrawerItem(
                        label = { Text("临时邮箱", fontWeight = FontWeight.Medium) },
                        badge = { ZmailPillBadge("即用", colors.emeraldSoft, colors.emerald) },
                        selected = false,
                        onClick = {
                            coroutineScope.launch { drawerState.close() }
                            onOpenTempMail()
                        },
                        icon = { Icon(Icons.Default.Schedule, contentDescription = null, tint = colors.emerald) },
                        modifier = Modifier.padding(horizontal = 12.dp)
                    )
                    NavigationDrawerItem(
                        label = { Text(if (layout.fontScale > 1.3f) "邮件规则" else "规则推送与转发", fontWeight = FontWeight.Medium) },
                        badge = { ZmailPillBadge("规则", colors.amberSoft, colors.amber) },
                        selected = false,
                        onClick = {
                            coroutineScope.launch { drawerState.close() }
                            onOpenRules()
                        },
                        icon = { Icon(Icons.Default.NotificationsActive, contentDescription = null, tint = colors.amber) },
                        modifier = Modifier.padding(horizontal = 12.dp)
                    )
                    Spacer(Modifier.height(20.dp))
                }
            }
        }
    ) {
        Scaffold(
            containerColor = colors.canvas,
            floatingActionButton = {
                if (!inSelectionMode && layout.rail == 0 && !layout.toolbarCompose) {
                    Column(
                        horizontalAlignment = Alignment.End,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        AnimatedVisibility(visible = showScrollToTop, enter = fadeIn(), exit = fadeOut()) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = colors.card,
                                shadowElevation = 3.dp,
                                border = BorderStroke(1.dp, colors.cardBorder),
                                onClick = ::goToTop
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        Icons.Default.KeyboardArrowUp,
                                        contentDescription = "回到顶部",
                                        tint = colors.primary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        "顶部",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colors.inkPrimary
                                    )
                                }
                            }
                        }
                        FloatingActionButton(
                            onClick = onCompose,
                            containerColor = colors.primary,
                            contentColor = colors.onPrimary,
                            shape = RoundedCornerShape(18.dp),
                            elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 4.dp)
                        ) {
                            Icon(Icons.Default.Edit, contentDescription = "写邮件", modifier = Modifier.size(22.dp))
                        }
                    }
                }
            },
            bottomBar = {
                if (inSelectionMode) {
                    val chosen = selectedItems.values.toList()
                    val pairs = chosen.map { it.accountId to it.id }
                    val ids = chosen.map { it.id }
                    val allStarred = chosen.isNotEmpty() && chosen.all { it.isStarred }
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = colors.card,
                        shadowElevation = 6.dp
                    ) {
                        Column {
                            HorizontalDivider(thickness = 1.dp, color = colors.cardBorder)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceEvenly,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                SelectionActionPill(
                                    icon = Icons.Default.MarkEmailRead,
                                    label = "已读",
                                    tint = colors.primary,
                                    onClick = {
                                        viewModel.batchSetSeen(pairs, true)
                                        selectedItems = emptyMap()
                                    }
                                )
                                SelectionActionPill(
                                    icon = Icons.Default.MarkEmailUnread,
                                    label = "未读",
                                    tint = colors.inkPrimary,
                                    onClick = {
                                        viewModel.batchSetSeen(pairs, false)
                                        selectedItems = emptyMap()
                                    }
                                )
                                SelectionActionPill(
                                    icon = if (allStarred) Icons.Default.StarBorder else Icons.Default.Star,
                                    label = if (allStarred) "取消星标" else "星标",
                                    tint = colors.amber,
                                    onClick = {
                                        viewModel.batchSetStarred(pairs, !allStarred)
                                        selectedItems = emptyMap()
                                    }
                                )
                                SelectionActionPill(
                                    icon = Icons.Default.DeleteOutline,
                                    label = "删除",
                                    tint = colors.rose,
                                    onClick = {
                                        if (readingId != null && readingId in ids) onDismissReader()
                                        viewModel.batchDelete(pairs)
                                        selectedItems = emptyMap()
                                    }
                                )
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
                // Clean custom header or multi-select bar
                if (inSelectionMode) {
                    val loadedItems = pagingItems.itemSnapshotList.items
                    val allLoadedSelected = loadedItems.isNotEmpty() && loadedItems.all { it.id in selectedItems }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        ZmailCircleIconButton(
                            icon = Icons.Default.Close,
                            contentDescription = "取消选择",
                            onClick = { selectedItems = emptyMap() },
                            containerColor = colors.card
                        )
                        Text(
                            text = "已选 ${selectedItems.size} 封",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.inkPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = {
                                selectedItems = if (allLoadedSelected) {
                                    emptyMap()
                                } else {
                                    selectedItems + loadedItems.associateBy { it.id }
                                }
                            }
                        ) {
                            Text(
                                text = if (allLoadedSelected) "取消全选" else "全选本页",
                                color = colors.primary,
                                style = MaterialTheme.typography.labelLarge
                            )
                        }
                    }
                } else {
                    val isAccountView = searchQuery.isBlank() && scope is InboxScope.Account && openingAccountEmail == null
                    val title = if (openingAccountEmail != null) {
                        "正在打开邮箱"
                    } else if (searchQuery.isNotBlank()) {
                        if (layout.shortSearchTitle) "全部邮箱" else "搜索全部邮箱"
                    } else when (val s = scope) {
                        InboxScope.UnifiedP0 -> "收件箱"
                        is InboxScope.Group -> s.groupName
                        is InboxScope.Account -> if (s.filter == MailboxFilter.JUNK) "垃圾邮件" else s.folderName
                    }
                    val accountTitleContent: (@Composable androidx.compose.foundation.layout.RowScope.() -> Unit)? =
                        if (isAccountView) {
                            {
                                val account = scope as InboxScope.Account
                                var folderMenu by remember(account.accountId, account.folderId) { mutableStateOf(false) }
                                val folders = activeFolders.filter { it.accountId == account.accountId }
                                val folderLabel = if (account.filter == MailboxFilter.JUNK) "垃圾邮件" else account.folderName
                                val accColor = avatarAccentColor(account.email, colors.isDark)
                                Box(modifier = Modifier.weight(1f)) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 44.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable { folderMenu = true }
                                            .semantics {
                                                role = Role.DropdownList
                                                contentDescription = "当前文件夹 $folderLabel，账号 ${account.email}，点击切换文件夹"
                                            }
                                            .padding(horizontal = 4.dp, vertical = 2.dp),
                                        verticalArrangement = Arrangement.Center
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                                        ) {
                                            Text(
                                                text = folderLabel,
                                                style = if (layout.compactInboxBar) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge,
                                                color = colors.inkPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Icon(
                                                Icons.Default.KeyboardArrowDown,
                                                contentDescription = null,
                                                tint = colors.inkSecondary,
                                                modifier = Modifier.size(20.dp)
                                            )
                                            if (showScrollToTop && layout.toolbarCompose) {
                                                Icon(
                                                    Icons.Default.KeyboardArrowUp,
                                                    contentDescription = "回到顶部",
                                                    tint = colors.primary,
                                                    modifier = Modifier
                                                        .size(20.dp)
                                                        .clickable(onClick = ::goToTop)
                                                )
                                            }
                                        }
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                                        ) {
                                            Box(
                                                Modifier
                                                    .size(7.dp)
                                                    .clip(CircleShape)
                                                    .background(accColor)
                                            )
                                            Text(
                                                text = account.email,
                                                color = colors.inkSecondary,
                                                style = MaterialTheme.typography.labelSmall,
                                                maxLines = 1,
                                                overflow = TextOverflow.MiddleEllipsis
                                            )
                                        }
                                    }
                                    ZmailDropdownMenu(expanded = folderMenu, onDismissRequest = { folderMenu = false }) {
                                        ZmailDropdownMenuItem(
                                            "收件箱",
                                            selected = account.filter != MailboxFilter.JUNK &&
                                                folders.none { it.id == account.folderId && it.role != "INBOX" },
                                            onClick = {
                                                folderMenu = false
                                                onDismissReader()
                                                viewModel.selectMailboxFilter(MailboxFilter.ALL)
                                            }
                                        )
                                        folders.filterNot { it.role == "INBOX" || it.role == "JUNK" }.forEach { folder ->
                                            val name = when (folder.role) {
                                                "SENT" -> "已发送"
                                                "DRAFTS" -> "草稿箱"
                                                "TRASH" -> "已删除"
                                                "ARCHIVE" -> "归档"
                                                else -> folder.displayName
                                            }
                                            ZmailDropdownMenuItem(
                                                name,
                                                selected = account.filter == MailboxFilter.ALL && account.folderId == folder.id,
                                                onClick = {
                                                    folderMenu = false
                                                    onDismissReader()
                                                    viewModel.selectFolder(folder)
                                                }
                                            )
                                        }
                                        if (account.filter == MailboxFilter.ALL || account.filter == MailboxFilter.UNREAD) {
                                            ZmailDropdownDivider()
                                            ZmailDropdownMenuItem("全部已读", onClick = {
                                                folderMenu = false
                                                showMarkAllReadDialog = true
                                            })
                                        }
                                    }
                                }
                            }
                        } else if (layout.toolbarCompose && showScrollToTop) {
                            {
                                Row(
                                    Modifier.weight(1f).heightIn(min = 42.dp).clickable(onClick = ::goToTop),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(title, style = MaterialTheme.typography.titleMedium, color = colors.inkPrimary,
                                        modifier = Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Icon(Icons.Default.KeyboardArrowUp, "回到顶部", Modifier.size(19.dp), tint = colors.primary)
                                }
                            }
                        } else null
                    ZmailTopBar(
                        title = title,
                        modifier = Modifier.statusBarsPadding(),
                        compact = layout.compactInboxBar || scope is InboxScope.UnifiedP0 || isAccountView,
                        titleContent = accountTitleContent,
                        leading = if (folderWidth > 0) null else {
                            { ZmailCircleIconButton(Icons.Default.Menu, "菜单", { coroutineScope.launch { drawerState.open() } },
                                containerColor = colors.card, size = 42.dp) }
                        }
                    ) {
                        ZmailCircleIconButton(
                            icon = if (searchExpanded) Icons.Default.Close else Icons.Default.Search,
                            size = 42.dp,
                            contentDescription = if (searchExpanded) "关闭搜索" else "搜索",
                            onClick = {
                                if (searchExpanded) closeSearch() else {
                                    searchExpanded = true
                                    focusSearch = true
                                }
                            },
                            containerColor = if (searchExpanded) colors.primarySoft else colors.card,
                            tint = if (searchExpanded) colors.primary else colors.inkPrimary
                        )
                        val batch = progress?.takeIf { it.total > 1 }
                        if (syncingCurrentScope) {
                            Box(
                                Modifier.size(42.dp).background(colors.card, CircleShape).semantics {
                                    contentDescription = batch?.let { "刷新中，已完成 ${it.done} / ${it.total} 个邮箱" } ?: "正在刷新"
                                },
                                contentAlignment = Alignment.Center
                            ) {
                                if (batch == null || batch.done == 0) {
                                    CircularProgressIndicator(Modifier.size(28.dp), colors.primary, 2.dp)
                                } else {
                                    CircularProgressIndicator(
                                        progress = { batch.done.toFloat() / batch.total },
                                        modifier = Modifier.size(34.dp),
                                        color = colors.primary,
                                        strokeWidth = 2.dp,
                                        trackColor = colors.primarySoft
                                    )
                                    Text("${100 * batch.done / batch.total}%", fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold, color = colors.primary)
                                }
                            }
                        } else {
                            Box(contentAlignment = Alignment.Center) {
                                ZmailCircleIconButton(
                                    icon = Icons.Default.Refresh,
                                    size = 42.dp,
                                    contentDescription = if (isSyncing) "后台正在同步其他视图" else "刷新",
                                    enabled = !isSyncing && openingAccountEmail == null,
                                    onClick = ::refreshInbox,
                                    containerColor = colors.card
                                )
                                if (pullState.distanceFraction > 0f) {
                                    CircularProgressIndicator(
                                        progress = { pullState.distanceFraction.coerceIn(0f, 1f) },
                                        modifier = Modifier.size(42.dp),
                                        color = colors.primary,
                                        strokeWidth = 2.dp
                                    )
                                }
                            }
                        }
                        if (layout.toolbarCompose) {
                            ZmailCircleIconButton(Icons.Default.Edit, "写邮件", onCompose,
                                containerColor = colors.primary, tint = colors.onPrimary, size = 42.dp)
                        }
                    }
                }

                if (!layout.split && !inSelectionMode && !searchExpanded && openingAccountEmail == null &&
                    scope is InboxScope.UnifiedP0 &&
                    LocalConfiguration.current.screenHeightDp >= 600) {
                    val useCompactBanner = (totalAccounts != null && totalAccounts > 0) || layout.toolbarCompose
                    val banner = inboxBanner(counts, homeTier, useCompactBanner)
                    ZmailBrandPanel(
                        title = banner.title,
                        description = banner.description,
                        compact = useCompactBanner && totalAccounts != 0,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 6.dp),
                        action = banner.action,
                        onClick = onNavigateToAccounts
                    )
                }
                if (openingAccountEmail != null) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        shape = RoundedCornerShape(12.dp),
                        color = colors.primarySoft
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CircularProgressIndicator(Modifier.size(14.dp), color = colors.primary, strokeWidth = 2.dp)
                            Text(
                                "正在切换到 $openingAccountEmail…",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.primary,
                                maxLines = 1,
                                overflow = TextOverflow.MiddleEllipsis
                            )
                        }
                    }
                }

                AnimatedVisibility(
                    visible = searchExpanded,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut()
                ) {
                    ZmailSearchPill(
                        value = searchQuery,
                        onValueChange = { onDismissReader(); viewModel.updateSearchQuery(it) },
                        placeholder = "搜索全部邮箱的主题、发件人或正文",
                        modifier = Modifier.focusRequester(searchFocus).padding(start = 16.dp, end = 16.dp, bottom = 10.dp)
                    )
                    LaunchedEffect(focusSearch) {
                        if (focusSearch) {
                            searchFocus.requestFocus()
                            focusSearch = false
                        }
                    }
                }

                // Quick filter pills (Unified Primary + Active) or Folder switcher (Account scope)
                if (searchQuery.isBlank() && !inSelectionMode && openingAccountEmail == null) {
                    when (scope) {
                        InboxScope.UnifiedP0 -> {
                            ZmailSegmentedTabs(
                                tabs = HomeTierFilter.entries.map { it.displayName },
                                selectedIndex = HomeTierFilter.entries.indexOf(homeTier).coerceAtLeast(0),
                                onSelect = { idx ->
                                    val chosen = HomeTierFilter.entries[idx]
                                    if (chosen != homeTier) onDismissReader()
                                    viewModel.selectHomeTier(chosen)
                                },
                                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 4.dp)
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 2.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    modifier = Modifier
                                        .weight(1f)
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    P0QuickFilter.entries.forEach { f ->
                                        val pillLabel = if (f == P0QuickFilter.UNREAD && unreadCount > 0) {
                                            "未读 $unreadCount"
                                        } else {
                                            f.displayName
                                        }
                                        ZmailFilterPill(
                                            label = pillLabel,
                                            selected = p0Filter == f,
                                            onClick = { if (p0Filter != f) onDismissReader(); viewModel.selectP0Filter(f) }
                                        )
                                    }
                                }
                                if (unreadCount > 0) {
                                    if (layout.compactFilters || layout.fontScale >= 1.5f) {
                                        ZmailCircleIconButton(Icons.Default.DoneAll, "全部已读",
                                            { showMarkAllReadDialog = true }, size = 34.dp, tint = colors.primary,
                                            containerColor = colors.card)
                                    } else {
                                        MarkAllReadPill(onClick = { showMarkAllReadDialog = true })
                                    }
                                }
                            }
                        }
                        is InboxScope.Group -> {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 2.dp),
                                horizontalArrangement = Arrangement.End
                            ) {
                                MarkAllReadPill(onClick = { showMarkAllReadDialog = true })
                            }
                        }
                        is InboxScope.Account -> {
                            val account = scope as InboxScope.Account
                            val selected = if (account.filter == MailboxFilter.ALL &&
                                activeFolders.any { it.accountId == account.accountId && it.id == account.folderId && it.role != "INBOX" }) -1
                                else account.filter.ordinal
                            val filters = MailboxFilter.entries
                            fun choose(index: Int) {
                                onDismissReader()
                                viewModel.selectMailboxFilter(filters[index])
                            }
                            val inset = Modifier.padding(horizontal = 16.dp, vertical = 3.dp)
                            if (layout.content < 326 * layout.fontScale) {
                                Row(inset.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    filters.forEachIndexed { index, entry ->
                                        ZmailFilterPill(entry.label, selected == index, onClick = { choose(index) })
                                    }
                                }
                            } else {
                                ZmailSegmentedTabs(tabs = filters.map { it.label }, selectedIndex = selected,
                                    onSelect = ::choose, modifier = inset)
                            }
                        }
                    }
                }

                visibleSyncFailure?.let { failure ->
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        shape = RoundedCornerShape(14.dp),
                        color = if (failure.partial) colors.amberSoft else colors.roseSoft,
                        border = BorderStroke(
                            1.dp,
                            (if (failure.partial) colors.amber else colors.rose).copy(alpha = 0.35f)
                        )
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                Icons.Default.ErrorOutline,
                                contentDescription = null,
                                tint = if (failure.partial) colors.amber else colors.rose,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = failure.message,
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.inkPrimary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = ::refreshInbox,
                                enabled = !isSyncing,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier.heightIn(min = 34.dp)
                            ) {
                                Text(
                                    "重试",
                                    color = if (failure.partial) colors.amber else colors.rose,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            ZmailCircleIconButton(
                                icon = Icons.Default.Close,
                                contentDescription = "关闭提示",
                                size = 32.dp,
                                containerColor = Color.Transparent,
                                tint = colors.inkSecondary,
                                onClick = viewModel::dismissSyncFailure
                            )
                        }
                    }
                }

                val loads = pagingItems.loadState
                val failedWithItems = !switchingList && pagingItems.itemCount > 0 &&
                    (loads.refresh is LoadState.Error || loads.prepend is LoadState.Error || loads.append is LoadState.Error)
                if (failedWithItems) {
                    TextButton(onClick = { pagingItems.retry() }, modifier = Modifier.fillMaxWidth()) {
                        Text("部分邮件加载失败，点此重试")
                    }
                }

                PullToRefreshBox(
                    state = pullState,
                    indicator = {}, // The toolbar owns both pull feedback and sync progress.
                    isRefreshing = syncingCurrentScope,
                    onRefresh = ::refreshInbox,
                    modifier = Modifier.fillMaxSize()
                ) {
                val refreshState = loads.refresh
                if (switchingList && searchQuery.isNotBlank()) {
                    Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) {
                        Text("正在搜索…", color = colors.inkSecondary, style = MaterialTheme.typography.bodySmall)
                    }
                } else if (switchingList || (pagingItems.itemCount == 0 &&
                    (refreshState is LoadState.Loading || (totalAccounts == null && refreshState !is LoadState.Error)))
                ) {
                    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
                        .semantics { contentDescription = "正在读取邮件" }) {
                        InboxRowPlaceholder()
                    }
                } else if (refreshState is LoadState.Error && pagingItems.itemCount == 0) {
                    ZmailEmptyState(
                        icon = Icons.Default.Inbox,
                        title = "加载邮件列表失败",
                        subtitle = "请检查搜索关键词或重试",
                        actions = {
                            Button(
                                onClick = { pagingItems.retry() },
                                shape = RoundedCornerShape(999.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = colors.primary)
                            ) { Text("重试") }
                        }
                    )
                } else if (pagingItems.itemCount == 0 && !isSyncing && totalAccounts != null) {
                    val accountFilter = (scope as? InboxScope.Account)?.filter
                    val emptyTitle = when {
                        searchQuery.isNotBlank() -> "未找到匹配邮件"
                        accountFilter == MailboxFilter.JUNK -> "暂无垃圾邮件"
                        accountFilter == MailboxFilter.UNREAD -> "暂无未读邮件"
                        accountFilter == MailboxFilter.STARRED -> "暂无星标邮件"
                        totalAccounts == 0 -> "暂无邮件"
                        scope is InboxScope.UnifiedP0 && p0Filter == P0QuickFilter.UNREAD -> "当前视图没有未读邮件"
                        scope is InboxScope.UnifiedP0 && p0Filter == P0QuickFilter.OTP -> "暂无验证码邮件"
                        scope is InboxScope.UnifiedP0 && p0Filter == P0QuickFilter.STARRED -> "暂无星标邮件"
                        else -> "收件箱干干净净"
                    }
                    val emptySubtitle = when {
                        searchQuery.isNotBlank() -> "换个关键词试试，或清空搜索查看全部邮件"
                        totalAccounts == 0 -> "添加主要或活跃邮箱后，在这里统一查看邮件和验证码。"
                        accountFilter == MailboxFilter.JUNK -> "下拉刷新，同步此邮箱的垃圾邮件"
                        scope is InboxScope.Group -> "下拉刷新同步「${(scope as InboxScope.Group).groupName}」最新邮件"
                        scope is InboxScope.Account -> "下拉刷新同步 ${(scope as InboxScope.Account).folderName} 邮件"
                        scope is InboxScope.UnifiedP0 && p0Filter == P0QuickFilter.UNREAD -> "已处理完所有未读邮件，下拉可刷新新邮件"
                        scope is InboxScope.UnifiedP0 && p0Filter == P0QuickFilter.OTP -> "收到的包含验证码的邮件会自动出现在这里"
                        scope is InboxScope.UnifiedP0 && p0Filter == P0QuickFilter.STARRED -> "点击邮件右侧星标按钮可收藏重要邮件"
                        scope is InboxScope.UnifiedP0 && homeTier == HomeTierFilter.PRIMARY -> "点击右上角刷新同步 P0 主要邮箱最新邮件"
                        scope is InboxScope.UnifiedP0 && homeTier == HomeTierFilter.ACTIVE -> "点击右上角刷新同步 P1 活跃邮箱最新邮件"
                        else -> "点击右上角刷新同步主要与活跃邮箱最新邮件"
                    }
                    ZmailEmptyState(
                        icon = Icons.Default.Inbox,
                        title = emptyTitle,
                        subtitle = emptySubtitle,
                        actions = if (totalAccounts == 0 && (layout.split || LocalConfiguration.current.screenHeightDp < 600)) {
                            {
                                Button(
                                    onClick = onNavigateToAccounts,
                                    shape = RoundedCornerShape(999.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = colors.primary),
                                    contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp)
                                ) {
                                    Text("前往邮箱库")
                                }
                            }
                        } else null
                    )
                } else {
                    val hasFloatingFab = !inSelectionMode && layout.rail == 0 && !layout.toolbarCompose
                    val listBottomPadding = when {
                        hasFloatingFab && layout.fontScale >= 1.5f -> 152.dp
                        hasFloatingFab -> 136.dp
                        else -> 16.dp
                    }
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = listBottomPadding),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(
                            count = pagingItems.itemCount,
                            key = pagingItems.itemKey { it.id }
                        ) { idx ->
                            val item = pagingItems[idx]
                            if (item == null) {
                                // A real height bounds prefetch when jumping across thousands of rows.
                                InboxRowPlaceholder()
                                return@items
                            }
                            val currentItem by rememberUpdatedState(item)
                            // A removed Paging row can return under the same key after Undo. Never
                            // save its off-screen position or replay its action after recreation.
                            val threshold = SwipeToDismissBoxDefaults.positionalThreshold
                            val dismissState = remember(item.id, threshold) {
                                SwipeToDismissBoxState(SwipeToDismissBoxValue.Settled, threshold)
                            }
                            val rowScope = rememberCoroutineScope()
                            SwipeToDismissBox(
                                state = dismissState,
                                gesturesEnabled = !inSelectionMode,
                                onDismiss = { direction ->
                                    val target = currentItem
                                    when (direction) {
                                        SwipeToDismissBoxValue.StartToEnd ->
                                            viewModel.toggleSeen(target.accountId, target.id, target.isSeen)
                                        SwipeToDismissBoxValue.EndToStart -> {
                                            if (currentReadingId == target.id) dismissCurrentReader()
                                            viewModel.deleteMessage(target.accountId, target.id)
                                        }
                                        SwipeToDismissBoxValue.Settled -> Unit
                                    }
                                    rowScope.launch { dismissState.reset() }
                                },
                                backgroundContent = {
                                    val isStartToEnd = dismissState.dismissDirection == SwipeToDismissBoxValue.StartToEnd
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .clip(ZmailCardShape)
                                            .background(if (isStartToEnd) colors.primarySoft else colors.roseSoft)
                                            .padding(horizontal = 22.dp),
                                        contentAlignment = if (isStartToEnd) Alignment.CenterStart else Alignment.CenterEnd
                                    ) {
                                        if (isStartToEnd) {
                                            Icon(
                                                imageVector = if (currentItem.isSeen) Icons.Default.MarkEmailUnread else Icons.Default.MarkEmailRead,
                                                contentDescription = if (currentItem.isSeen) "标为未读" else "标为已读",
                                                tint = colors.primary
                                            )
                                        } else {
                                            Icon(
                                                Icons.Default.DeleteOutline,
                                                contentDescription = "删除",
                                                tint = colors.rose
                                            )
                                        }
                                    }
                                }
                            ) {
                                val isSelected = item.id in selectedItems
                                val itemOtpKey = item.extractedOtp?.takeIf { it.isNotBlank() }?.let { Triple(item.accountId, item.id, it) }
                                MessageCard(
                                    item = item,
                                    showAccountBadge = scope !is InboxScope.Account || searchQuery.isNotBlank(),
                                    selected = isSelected,
                                    reading = !inSelectionMode && readingId == item.id,
                                    inSelectionMode = inSelectionMode,
                                    otpCopied = itemOtpKey != null && otpCopiedKey == itemOtpKey,
                                    otpCopyFailed = itemOtpKey != null && otpFailedKey == itemOtpKey,
                                    onClick = {
                                        if (inSelectionMode) {
                                            selectedItems = if (isSelected) {
                                                selectedItems - item.id
                                            } else {
                                                selectedItems + (item.id to item)
                                            }
                                        } else {
                                            onOpenMessage(item.id)
                                        }
                                    },
                                    onLongClick = {
                                        selectedItems = if (isSelected) {
                                            selectedItems - item.id
                                        } else {
                                            selectedItems + (item.id to item)
                                        }
                                    },
                                    onToggleStar = {
                                        viewModel.toggleStar(item.accountId, item.id, item.isStarred)
                                    },
                                    onCopyOtp = { otp ->
                                        val copied = com.zmail.core.sync.SensitiveClipboard.copy(context, "验证码", otp)
                                        val key = Triple(item.accountId, item.id, otp)
                                        otpCopyJob?.cancel()
                                        if (copied) {
                                            otpFailedKey = null
                                            otpCopiedKey = key
                                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        } else {
                                            otpCopiedKey = null
                                            otpFailedKey = key
                                        }
                                        @Suppress("DEPRECATION")
                                        view.announceForAccessibility(if (copied) "已复制验证码" else "复制失败，请重试")
                                        otpCopyJob = coroutineScope.launch {
                                            delay(if (copied) 2200L else 2400L)
                                            if (otpCopiedKey == key) otpCopiedKey = null
                                            if (otpFailedKey == key) otpFailedKey = null
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
                if (syncingCurrentScope && !switchingList) {
                    val batch = progress?.takeIf { it.total > 1 }
                    if (batch == null || batch.done == 0) {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth().height(2.dp).align(Alignment.TopCenter),
                            color = colors.primary,
                            trackColor = Color.Transparent
                        )
                    } else {
                        LinearProgressIndicator(
                            progress = { (batch.done.toFloat() / batch.total.toFloat()).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().height(2.dp).align(Alignment.TopCenter),
                            color = colors.primary,
                            trackColor = colors.primarySoft.copy(alpha = 0.4f)
                        )
                    }
                }
                }
            }
        }
    }

    if (showMarkAllReadDialog) {
        val targetLabel = when (val s = scope) {
            InboxScope.UnifiedP0 -> when (homeTier) {
                HomeTierFilter.ALL -> "收件箱（主要+活跃）"
                HomeTierFilter.PRIMARY -> "主要邮箱"
                HomeTierFilter.ACTIVE -> "活跃邮箱"
            }
            is InboxScope.Group -> "分组「${s.groupName}」"
            is InboxScope.Account -> "${s.email} · ${s.folderName}"
        }
        AlertDialog(
            onDismissRequest = { showMarkAllReadDialog = false },
            containerColor = colors.card,
            title = { Text("全部标为已读", color = colors.inkPrimary) },
            text = { Text("确认将 $targetLabel 中的所有未读邮件标为已读？", color = colors.inkSecondary) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showMarkAllReadDialog = false
                        viewModel.markCurrentScopeAllRead()
                    }
                ) {
                    Text("确认", color = colors.primary, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showMarkAllReadDialog = false }) {
                    Text("取消", color = colors.inkSecondary)
                }
            }
        )
    }

    createGroupParent?.let { (presetParentId, presetParentName) ->
        var newName by remember(presetParentId) { mutableStateOf("") }
        var chosenParentId by remember(presetParentId) { mutableStateOf(presetParentId) }
        val eligibleParents = remember(groups) {
            groups.filter { SidebarGroupTreeHelper.depthOf(it.id, groups) < 2 }
        }
        AlertDialog(
            onDismissRequest = { createGroupParent = null },
            containerColor = colors.card,
            title = {
                Text(
                    text = if (presetParentName != null) "在「$presetParentName」下新建子分组" else "新建分组",
                    color = colors.inkPrimary
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    ZmailCleanTextField(
                        value = newName,
                        onValueChange = { newName = it },
                        label = "分组名称",
                        placeholder = "例如：工作邮箱、验证码号"
                    )
                    if (presetParentId == null && eligibleParents.isNotEmpty()) {
                        Text("上级分组（可选，最多三级）", style = MaterialTheme.typography.labelSmall, color = colors.inkSecondary)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            ZmailFilterPill(
                                label = "顶层分组",
                                selected = chosenParentId == null,
                                onClick = { chosenParentId = null }
                            )
                            eligibleParents.forEach { p ->
                                ZmailFilterPill(
                                    label = p.name,
                                    selected = chosenParentId == p.id,
                                    onClick = { chosenParentId = p.id }
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = newName.trim().isNotEmpty(),
                    onClick = {
                        viewModel.createGroup(newName, chosenParentId)
                        createGroupParent = null
                    }
                ) {
                    Text(
                        "创建",
                        color = if (newName.trim().isNotEmpty()) colors.primary else colors.inkMuted,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { createGroupParent = null }) {
                    Text("取消", color = colors.inkSecondary)
                }
            }
        )
    }

    renamingGroup?.let { target ->
        var editedName by remember(target.id) { mutableStateOf(target.name) }
        AlertDialog(
            onDismissRequest = { renamingGroup = null },
            containerColor = colors.card,
            title = { Text("重命名分组", color = colors.inkPrimary) },
            text = {
                ZmailCleanTextField(
                    value = editedName,
                    onValueChange = { editedName = it },
                    label = "分组名称"
                )
            },
            confirmButton = {
                TextButton(
                    enabled = editedName.trim().isNotEmpty(),
                    onClick = {
                        viewModel.renameGroup(target.id, editedName)
                        renamingGroup = null
                    }
                ) {
                    Text(
                        "保存",
                        color = if (editedName.trim().isNotEmpty()) colors.primary else colors.inkMuted,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { renamingGroup = null }) {
                    Text("取消", color = colors.inkSecondary)
                }
            }
        )
    }

    deletingGroup?.let { target ->
        AlertDialog(
            onDismissRequest = { deletingGroup = null },
            containerColor = colors.card,
            title = { Text("删除分组", color = colors.inkPrimary) },
            text = {
                Text(
                    "确认删除分组「${target.name}」？所属账号将自动移回默认分组，子分组将提升为顶层分组。",
                    color = colors.inkSecondary
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteGroup(target.id)
                        deletingGroup = null
                    }
                ) {
                    Text("删除", color = colors.rose, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingGroup = null }) {
                    Text("取消", color = colors.inkSecondary)
                }
            }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SidebarGroupRow(
    node: SidebarGroupNode,
    selected: Boolean,
    onSelect: () -> Unit,
    onToggleExpand: () -> Unit,
    onSync: () -> Unit,
    onCreateChild: () -> Unit,
    onRename: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = ZmailTheme.colors
    val g = node.group
    var menuExpanded by remember(g.id) { mutableStateOf(false) }

    val metaHint = buildList {
        add("${node.totalAccountCount} 个账号")
        if (node.hasChildren && !node.isExpanded) add("已折叠")
        if (!g.proxyUrl.isNullOrBlank()) add("独立代理")
    }.joinToString(" · ")

    val accent = when {
        selected -> colors.primary
        node.depth == 0 -> colors.indigo
        node.depth == 1 -> colors.emerald
        else -> colors.amber
    }
    Box(
        modifier = modifier.fillMaxWidth()
            .padding(start = 12.dp + (node.depth.coerceAtMost(2) * 14).dp, end = 12.dp)
    ) {
        val shape = RoundedCornerShape(18.dp)
        Surface(
            modifier = Modifier.fillMaxWidth().clip(shape)
                .combinedClickable(onClick = onSelect, onLongClick = { menuExpanded = true }),
            shape = shape,
            color = if (selected) colors.primarySoft else colors.canvas,
            border = if (selected) BorderStroke(1.dp, colors.primary.copy(alpha = .28f)) else null
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ZmailIconTile(
                    if (selected || (node.hasChildren && node.isExpanded)) Icons.Default.FolderOpen else Icons.Default.Folder,
                    accent
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = g.name,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (selected) colors.primary else colors.inkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = metaHint,
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.inkSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (node.totalUnreadCount > 0) {
                    ZmailPillBadge(
                        text = if (node.totalUnreadCount > 99) "99+" else "${node.totalUnreadCount}",
                        containerColor = colors.primary,
                        contentColor = colors.onPrimary
                    )
                    Spacer(Modifier.width(2.dp))
                }
                if (node.hasChildren) {
                    ZmailCircleIconButton(
                        icon = if (node.isExpanded) Icons.Default.KeyboardArrowDown else Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = if (node.isExpanded) "折叠子分组" else "展开子分组",
                        tint = accent, containerColor = Color.Transparent, size = 34.dp, onClick = onToggleExpand
                    )
                }
                Box {
                    ZmailCircleIconButton(
                        icon = Icons.Rounded.MoreHoriz,
                        contentDescription = "分组操作",
                        tint = if (selected) colors.primary else colors.inkSecondary,
                        containerColor = Color.Transparent,
                        size = 38.dp,
                        onClick = { menuExpanded = true }
                    )
                    ZmailDropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false }
                    ) {
                        ZmailDropdownMenuItem(
                            text = "立即同步",
                            leadingIcon = Icons.Default.Sync,
                            onClick = {
                                menuExpanded = false
                                onSync()
                            }
                        )
                        if (node.depth < 2) {
                            ZmailDropdownMenuItem(
                                text = "新建子分组",
                                leadingIcon = Icons.Default.CreateNewFolder,
                                onClick = {
                                    menuExpanded = false
                                    onCreateChild()
                                }
                            )
                        }
                        ZmailDropdownMenuItem(
                            text = "重命名",
                            leadingIcon = Icons.Default.DriveFileRenameOutline,
                            onClick = {
                                menuExpanded = false
                                onRename()
                            }
                        )
                        if (node.siblingIndex > 0) {
                            ZmailDropdownMenuItem(
                                text = "上移",
                                leadingIcon = Icons.Default.ArrowUpward,
                                onClick = {
                                    menuExpanded = false
                                    onMoveUp()
                                }
                            )
                        }
                        if (node.siblingIndex < node.siblingCount - 1) {
                            ZmailDropdownMenuItem(
                                text = "下移",
                                leadingIcon = Icons.Default.ArrowDownward,
                                onClick = {
                                    menuExpanded = false
                                    onMoveDown()
                                }
                            )
                        }
                        if (g.id != 1L) {
                            ZmailDropdownDivider()
                            ZmailDropdownMenuItem(
                                text = "删除分组",
                                leadingIcon = Icons.Default.DeleteOutline,
                                destructive = true,
                                onClick = {
                                    menuExpanded = false
                                    onDelete()
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MarkAllReadPill(onClick: () -> Unit) {
    val colors = ZmailTheme.colors
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = colors.card,
        border = BorderStroke(1.dp, colors.cardBorder),
        onClick = onClick
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(Icons.Default.DoneAll, contentDescription = null, modifier = Modifier.size(14.dp), tint = colors.primary)
            Text(
                text = "全部已读",
                style = MaterialTheme.typography.labelMedium,
                color = colors.primary
            )
        }
    }
}

@Composable
private fun SelectionActionPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: androidx.compose.ui.graphics.Color,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = tint.copy(alpha = 0.08f),
        onClick = onClick
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(19.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                color = tint
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun MessageCard(
    item: MessageListItem,
    showAccountBadge: Boolean,
    selected: Boolean,
    reading: Boolean,
    inSelectionMode: Boolean,
    otpCopied: Boolean = false,
    otpCopyFailed: Boolean = false,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onToggleStar: () -> Unit,
    onCopyOtp: (String) -> Unit
) {
    val colors = ZmailTheme.colors
    val senderLabel = item.fromName.ifBlank { item.fromAddr.ifBlank { "未知发件人" } }
    val accColor = avatarAccentColor(item.accountEmail, colors.isDark)

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        shape = ZmailCardShape,
        color = if (selected || reading) colors.primarySoft else colors.card,
        border = if (selected || reading) BorderStroke(1.5.dp, colors.primary) else null
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.Top
        ) {
            if (selected) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(colors.primary),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Default.CheckCircle,
                        contentDescription = "已选中",
                        tint = colors.onPrimary,
                        modifier = Modifier.size(24.dp)
                    )
                }
            } else {
                SenderAvatar(
                    label = senderLabel,
                    seed = item.fromAddr.ifBlank { senderLabel },
                    size = 42.dp,
                    showUnreadDot = !item.isSeen
                )
            }
            Spacer(Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = senderLabel,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = if (!item.isSeen) FontWeight.Bold else FontWeight.Medium,
                        color = if (!item.isSeen) colors.inkPrimary else colors.inkSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = InboxDateFormatter.formatMessageTime(item.dateUtc),
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = if (!item.isSeen) colors.primary else colors.inkMuted
                    )
                }

                Spacer(Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = item.subject.ifBlank { "(无主题)" },
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = if (!item.isSeen) FontWeight.SemiBold else FontWeight.Normal,
                        color = colors.inkPrimary,
                        maxLines = if (LocalMailLayout.current.list < 360 || LocalMailLayout.current.fontScale >= 1.25f) 2 else 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (item.threadCount > 1) {
                        ZmailPillBadge(
                            text = "${item.threadCount} 封",
                            containerColor = colors.primarySoft,
                            contentColor = colors.primary
                        )
                    }
                    if (item.hasAttachments) {
                        Icon(
                            Icons.Default.AttachFile,
                            contentDescription = "有附件",
                            modifier = Modifier.size(15.dp),
                            tint = colors.inkMuted
                        )
                    }
                    if (!inSelectionMode) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .clickable(onClick = onToggleStar),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (item.isStarred) Icons.Default.Star else Icons.Default.StarBorder,
                                contentDescription = if (item.isStarred) "取消星标" else "加星标",
                                modifier = Modifier.size(18.dp),
                                tint = if (item.isStarred) colors.amber else colors.inkMuted
                            )
                        }
                    } else if (item.isStarred) {
                        Icon(
                            Icons.Default.Star,
                            contentDescription = "星标",
                            modifier = Modifier.size(15.dp),
                            tint = colors.amber
                        )
                    }
                }

                if (item.previewText.isNotBlank()) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = item.previewText,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.inkSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                val code = item.extractedOtp?.takeIf { it.isNotBlank() }
                if (showAccountBadge || code != null) {
                    Spacer(Modifier.height(6.dp))
                    FlowRow(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (showAccountBadge) {
                            ZmailPillBadge(
                                text = item.accountEmail,
                                overflow = TextOverflow.MiddleEllipsis,
                                modifier = Modifier.align(Alignment.CenterVertically),
                                containerColor = accColor.copy(alpha = 0.11f),
                                contentColor = accColor
                            )
                        }
                        if (code != null) {
                            ZmailOtpCapsule(
                                code = code,
                                copied = otpCopied,
                                copyFailed = otpCopyFailed,
                                modifier = Modifier.align(Alignment.CenterVertically),
                                onClick = { onCopyOtp(code) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ScrollAfterSync(
    pages: InboxPages,
    listState: LazyListState,
    completions: kotlinx.coroutines.flow.Flow<InboxPages>,
    active: Boolean,
    firstMessageId: () -> Long?
) = ScrollAfterSync(pages, listState, completions, active, refreshStarts = null, firstMessageId = firstMessageId)

@Composable
internal fun ScrollAfterSync(
    pages: InboxPages,
    listState: LazyListState,
    completions: kotlinx.coroutines.flow.Flow<InboxPages>,
    active: Boolean,
    refreshStarts: kotlinx.coroutines.flow.Flow<InboxPages>?,
    firstMessageId: () -> Long?
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val currentHead by rememberUpdatedState(firstMessageId)
    LaunchedEffect(lifecycle, pages, listState, completions, refreshStarts, active) {
        if (!active) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            var userDraggedSinceStart = false
            var followJob: Job? = null
            val dragWatcher = launch {
                listState.interactionSource.interactions.collect { interaction ->
                    if (interaction is DragInteraction.Start) {
                        userDraggedSinceStart = true
                        followJob?.cancel()
                    }
                }
            }
            fun beginFollow(windowMs: Long) {
                followJob?.cancel()
                followJob = launch {
                    listState.requestScrollToItem(0)
                    // Room may publish the new first row after sync completes (or during batch sync).
                    // LazyColumn otherwise anchors the old row by its key, hiding new messages.
                    // Yield immediately to the user's scroll/drag and never yank them back.
                    withTimeoutOrNull(windowMs) {
                        snapshotFlow { (userDraggedSinceStart || listState.isScrollInProgress) to currentHead() }
                            .takeWhile { (scrolling, _) -> !scrolling }
                            .collect { (_, head) ->
                                if (head != null) listState.requestScrollToItem(0)
                            }
                    }
                }
            }
            try {
                if (refreshStarts != null) {
                    launch {
                        refreshStarts.collectLatest { origin ->
                            if (origin !== pages) return@collectLatest
                            userDraggedSinceStart = false
                            beginFollow(30_000L)
                        }
                    }
                }
                completions.collectLatest { origin ->
                    if (origin !== pages) return@collectLatest
                    if (userDraggedSinceStart) return@collectLatest
                    userDraggedSinceStart = false
                    beginFollow(5_000L)
                }
            } finally {
                followJob?.cancel()
                dragWatcher.cancel()
            }
        }
    }
}

@Composable
private fun InboxRowPlaceholder() {
    val colors = ZmailTheme.colors
    Box(Modifier.fillMaxWidth().height(104.dp).clip(ZmailCardShape).background(colors.card)) {
        Box(Modifier.padding(16.dp).size(38.dp).background(colors.surfaceSoft, CircleShape))
        Column(Modifier.padding(start = 68.dp, end = 22.dp, top = 22.dp)) {
            Spacer(Modifier.fillMaxWidth(.5f).height(12.dp).background(colors.surfaceSoft, CircleShape))
            Spacer(Modifier.height(14.dp))
            Spacer(Modifier.fillMaxWidth().height(10.dp).background(colors.surfaceSoft, CircleShape))
        }
    }
}
