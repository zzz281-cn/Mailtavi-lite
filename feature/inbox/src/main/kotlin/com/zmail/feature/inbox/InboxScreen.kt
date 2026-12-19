package com.zmail.feature.inbox

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.MarkEmailRead
import androidx.compose.material.icons.filled.MarkEmailUnread
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import com.zmail.core.designsystem.SenderAvatar
import com.zmail.core.designsystem.ZmailBrandMark
import com.zmail.core.designsystem.ZmailCircleIconButton
import com.zmail.core.designsystem.ZmailEmptyState
import com.zmail.core.designsystem.ZmailFilterPill
import com.zmail.core.designsystem.ZmailOtpCapsule
import com.zmail.core.designsystem.ZmailPillBadge
import com.zmail.core.designsystem.ZmailSearchPill
import com.zmail.core.designsystem.ZmailTheme
import com.zmail.core.designsystem.avatarAccentColor
import com.zmail.core.storage.GroupWithCount
import com.zmail.core.storage.MessageListItem
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InboxScreen(
    onOpenMessage: (Long) -> Unit,
    onNavigateToAccounts: () -> Unit,
    onCompose: () -> Unit = {},
    onOpenTempMail: () -> Unit = {},
    onOpenRules: () -> Unit = {},
    pendingOpenAccount: Pair<Long, String>? = null,
    onConsumeOpenAccount: () -> Unit = {},
    viewModel: InboxViewModel = hiltViewModel()
) {
    val colors = ZmailTheme.colors
    val scope by viewModel.scope.collectAsStateWithLifecycle()
    val p0Filter by viewModel.p0Filter.collectAsStateWithLifecycle()
    val activeFolders by viewModel.activeAccountFolders.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val isSyncing by viewModel.isSyncing.collectAsStateWithLifecycle()
    val syncMessage by viewModel.syncMessage.collectAsStateWithLifecycle()
    val pinnedAccounts by viewModel.pinnedAccounts.collectAsStateWithLifecycle()
    val groups by viewModel.groups.collectAsStateWithLifecycle()
    val totalAccounts by viewModel.totalAccounts.collectAsStateWithLifecycle()
    val pagingItems = viewModel.messages.collectAsLazyPagingItems()

    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val coroutineScope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    var searchExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(pendingOpenAccount) {
        val target = pendingOpenAccount ?: return@LaunchedEffect
        viewModel.selectAccount(target.first, target.second)
        onConsumeOpenAccount()
    }

    LaunchedEffect(syncMessage) {
        val msg = syncMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.consumeSyncMessage()
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(
                modifier = Modifier.width(304.dp),
                drawerContainerColor = colors.card
            ) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 22.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    ZmailBrandMark(size = 38.dp)
                    Column {
                        Text("zmail", style = MaterialTheme.typography.titleLarge, color = colors.inkPrimary)
                        Text(
                            "$totalAccounts 个本地托管账号",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.inkSecondary
                        )
                    }
                }
                HorizontalDivider(color = colors.cardBorder, thickness = 1.dp)
                Spacer(Modifier.height(10.dp))

                NavigationDrawerItem(
                    label = { Text("主力收件箱", fontWeight = FontWeight.SemiBold) },
                    badge = {
                        ZmailPillBadge("P0", colors.primarySoft, colors.primary)
                    },
                    selected = scope is InboxScope.UnifiedP0,
                    onClick = {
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

                if (pinnedAccounts.isNotEmpty()) {
                    Text(
                        text = "置顶主力账号",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.inkSecondary,
                        modifier = Modifier.padding(horizontal = 22.dp, vertical = 10.dp)
                    )
                    pinnedAccounts.forEach { acc ->
                        NavigationDrawerItem(
                            label = { Text(acc.email, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium) },
                            badge = {
                                if (acc.unreadCount > 0) {
                                    ZmailPillBadge("${acc.unreadCount}", colors.primary, colors.onPrimary)
                                }
                            },
                            selected = scope is InboxScope.Account && (scope as InboxScope.Account).accountId == acc.id,
                            onClick = {
                                viewModel.selectAccount(acc.id, acc.email)
                                coroutineScope.launch { drawerState.close() }
                            },
                            icon = { SenderAvatar(label = acc.email, seed = acc.email, size = 28.dp) },
                            colors = NavigationDrawerItemDefaults.colors(selectedContainerColor = colors.primarySoft),
                            modifier = Modifier.padding(horizontal = 12.dp)
                        )
                    }
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp), color = colors.cardBorder, thickness = 1.dp)
                Text(
                    text = "账号分组",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.inkSecondary,
                    modifier = Modifier.padding(horizontal = 22.dp, vertical = 6.dp)
                )
                val orderedGroupsWithDepth = remember(groups) {
                    val childrenByParent = groups.groupBy { it.parentId }
                    val byId = groups.associateBy { it.id }
                    val result = mutableListOf<Pair<GroupWithCount, Int>>()
                    val visited = mutableSetOf<Long>()
                    fun visit(g: GroupWithCount, depth: Int) {
                        if (!visited.add(g.id)) return
                        result += g to depth
                        childrenByParent[g.id].orEmpty().forEach { child -> visit(child, depth + 1) }
                    }
                    groups.filter { it.parentId == null || it.parentId !in byId }.forEach { visit(it, 0) }
                    groups.forEach { visit(it, 0) }
                    result
                }
                orderedGroupsWithDepth.forEach { (g, depth) ->
                    val prefix = "  ".repeat(depth) + if (g.parentId != null) "└ " else ""
                    NavigationDrawerItem(
                        label = { Text("$prefix${g.name}", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        badge = {
                            Text(
                                "${g.accountCount}",
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                color = colors.inkSecondary
                            )
                        },
                        selected = scope is InboxScope.Group && (scope as InboxScope.Group).groupId == g.id,
                        onClick = {
                            viewModel.selectGroup(g.id, g.name)
                            coroutineScope.launch { drawerState.close() }
                        },
                        icon = { Icon(Icons.Default.Folder, contentDescription = null, tint = colors.inkSecondary) },
                        colors = NavigationDrawerItemDefaults.colors(selectedContainerColor = colors.primarySoft),
                        modifier = Modifier.padding(horizontal = 12.dp)
                    )
                }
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
                    label = { Text("规则推送与转发", fontWeight = FontWeight.Medium) },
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
                FloatingActionButton(
                    onClick = onCompose,
                    containerColor = colors.primary,
                    contentColor = colors.onPrimary,
                    shape = RoundedCornerShape(18.dp),
                    elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 4.dp)
                ) {
                    Icon(Icons.Default.Edit, contentDescription = "写邮件", modifier = Modifier.size(22.dp))
                }
            },
            snackbarHost = { SnackbarHost(snackbarHostState) }
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = padding.calculateBottomPadding())
            ) {
                // Clean custom header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    ZmailCircleIconButton(
                        icon = Icons.Default.Menu,
                        contentDescription = "菜单",
                        onClick = { coroutineScope.launch { drawerState.open() } },
                        containerColor = colors.card
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = when (val s = scope) {
                                    InboxScope.UnifiedP0 -> "主力收件箱"
                                    is InboxScope.Group -> s.groupName
                                    is InboxScope.Account -> s.email.substringBefore('@')
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.titleLarge,
                                color = colors.inkPrimary
                            )
                            if (scope is InboxScope.UnifiedP0) {
                                ZmailPillBadge("P0", colors.primarySoft, colors.primary)
                            }
                        }
                        Text(
                            text = when (val s = scope) {
                                InboxScope.UnifiedP0 -> "仅聚合置顶主力账号"
                                is InboxScope.Group -> "分组收件箱视图"
                                is InboxScope.Account -> "${s.email} · ${s.folderName}"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.inkSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    ZmailCircleIconButton(
                        icon = if (searchExpanded) Icons.Default.Close else Icons.Default.Search,
                        contentDescription = "搜索",
                        onClick = {
                            if (searchExpanded) viewModel.updateSearchQuery("")
                            searchExpanded = !searchExpanded
                        },
                        containerColor = if (searchExpanded) colors.primarySoft else colors.card,
                        tint = if (searchExpanded) colors.primary else colors.inkPrimary
                    )
                    ZmailCircleIconButton(
                        icon = Icons.Default.Refresh,
                        contentDescription = "刷新",
                        onClick = { viewModel.refresh() },
                        enabled = !isSyncing,
                        containerColor = colors.card
                    )
                }

                AnimatedVisibility(
                    visible = searchExpanded,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut()
                ) {
                    ZmailSearchPill(
                        value = searchQuery,
                        onValueChange = viewModel::updateSearchQuery,
                        placeholder = "搜索主题、发件人、正文关键词…",
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp)
                    )
                }

                if (isSyncing) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 2.dp)
                            .clip(RoundedCornerShape(999.dp)),
                        color = colors.primary,
                        trackColor = colors.primarySoft
                    )
                }

                // Quick filter pills (Unified P0) or Folder switcher (Account scope)
                if (searchQuery.isBlank() && scope is InboxScope.UnifiedP0) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        P0QuickFilter.entries.forEach { f ->
                            ZmailFilterPill(
                                label = f.displayName,
                                selected = p0Filter == f,
                                onClick = { viewModel.selectP0Filter(f) }
                            )
                        }
                    }
                } else if (searchQuery.isBlank() && scope is InboxScope.Account && activeFolders.size > 1) {
                    val activeFolderId = (scope as InboxScope.Account).folderId
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        activeFolders.forEach { folder ->
                            ZmailFilterPill(
                                label = folder.displayName,
                                selected = folder.id == activeFolderId,
                                onClick = { viewModel.selectFolder(folder) }
                            )
                        }
                    }
                }

                PullToRefreshBox(
                    isRefreshing = isSyncing,
                    onRefresh = { viewModel.refresh() },
                    modifier = Modifier.fillMaxSize()
                ) {
                val refreshState = pagingItems.loadState.refresh
                if (refreshState is LoadState.Error && pagingItems.itemCount == 0) {
                    ZmailEmptyState(
                        icon = Icons.Default.Inbox,
                        title = "加载邮件列表失败",
                        subtitle = refreshState.error.message ?: "请检查搜索关键词或重试",
                        actions = {
                            Button(
                                onClick = { pagingItems.retry() },
                                shape = RoundedCornerShape(999.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = colors.primary)
                            ) { Text("重试") }
                        }
                    )
                } else if (pagingItems.itemCount == 0 && !isSyncing && refreshState !is LoadState.Loading) {
                    ZmailEmptyState(
                        icon = Icons.Default.Inbox,
                        title = if (searchQuery.isNotBlank()) "未找到匹配邮件" else "收件箱干干净净",
                        subtitle = if (totalAccounts == 0) {
                            "前往账号库添加或批量导入邮箱账号，\n即可开始纯端侧直连收信"
                        } else {
                            "点击右上角刷新同步 P0 主力账号最新邮件"
                        },
                        actions = if (totalAccounts == 0) {
                            {
                                Button(
                                    onClick = onNavigateToAccounts,
                                    shape = RoundedCornerShape(999.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = colors.primary),
                                    contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp)
                                ) {
                                    Text("前往账号库")
                                }
                            }
                        } else null
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(
                            count = pagingItems.itemCount,
                            key = pagingItems.itemKey { it.id }
                        ) { idx ->
                            val item = pagingItems[idx] ?: return@items
                            val currentItem by rememberUpdatedState(item)
                            val dismissState = rememberSwipeToDismissBoxState(
                                confirmValueChange = { value ->
                                    when (value) {
                                        SwipeToDismissBoxValue.StartToEnd -> {
                                            val target = currentItem
                                            viewModel.toggleSeen(target.accountId, target.id, target.isSeen)
                                            coroutineScope.launch {
                                                snackbarHostState.currentSnackbarData?.dismiss()
                                                snackbarHostState.showSnackbar(
                                                    message = if (target.isSeen) "已标为未读" else "已标为已读",
                                                    duration = SnackbarDuration.Short
                                                )
                                            }
                                            false
                                        }
                                        SwipeToDismissBoxValue.EndToStart -> {
                                            val target = currentItem
                                            val delAccountId = target.accountId
                                            val delMsgId = target.id
                                            viewModel.deleteMessage(delAccountId, delMsgId)
                                            // Launch snackbar in parent coroutineScope so removing the item never cancels Undo
                                            coroutineScope.launch {
                                                snackbarHostState.currentSnackbarData?.dismiss()
                                                val result = snackbarHostState.showSnackbar(
                                                    message = "已移出收件箱",
                                                    actionLabel = "撤销",
                                                    duration = SnackbarDuration.Short
                                                )
                                                if (result == SnackbarResult.ActionPerformed) {
                                                    viewModel.undoDelete(delMsgId)
                                                }
                                            }
                                            true
                                        }
                                        else -> false
                                    }
                                }
                            )

                            SwipeToDismissBox(
                                state = dismissState,
                                enableDismissFromStartToEnd = true,
                                backgroundContent = {
                                    val isStartToEnd = dismissState.dismissDirection == SwipeToDismissBoxValue.StartToEnd
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .clip(RoundedCornerShape(18.dp))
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
                                MessageCard(
                                    item = item,
                                    showAccountBadge = scope !is InboxScope.Account,
                                    onClick = { onOpenMessage(item.id) },
                                    onCopyOtp = { otp ->
                                        val cm = context.getSystemService(ClipboardManager::class.java)
                                        cm?.setPrimaryClip(ClipData.newPlainText("验证码", otp))
                                        coroutineScope.launch {
                                            snackbarHostState.showSnackbar("已复制验证码: $otp")
                                        }
                                    }
                                )
                            }
                        }
                        item { Spacer(Modifier.height(80.dp)) }
                    }
                }
                }
            }
        }
    }
}

@Composable
private fun MessageCard(
    item: MessageListItem,
    showAccountBadge: Boolean,
    onClick: () -> Unit,
    onCopyOtp: (String) -> Unit
) {
    val colors = ZmailTheme.colors
    val senderLabel = item.fromName.ifBlank { item.fromAddr.ifBlank { "未知发件人" } }
    val accColor = avatarAccentColor(item.accountEmail, colors.isDark)

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(18.dp),
        color = colors.card,
        border = BorderStroke(
            width = 1.dp,
            color = if (!item.isSeen) colors.primary.copy(alpha = 0.22f) else colors.cardBorder
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 13.dp),
            verticalAlignment = Alignment.Top
        ) {
            SenderAvatar(
                label = senderLabel,
                seed = item.fromAddr.ifBlank { senderLabel },
                size = 42.dp,
                showUnreadDot = !item.isSeen
            )
            Spacer(Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = senderLabel,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = if (!item.isSeen) FontWeight.Bold else FontWeight.Medium,
                        color = if (!item.isSeen) colors.inkPrimary else colors.inkSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = formatShortTime(item.dateUtc),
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
                        maxLines = 1,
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
                    if (item.isStarred) {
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

                if (showAccountBadge || !item.extractedOtp.isNullOrBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (showAccountBadge) {
                            ZmailPillBadge(
                                text = item.accountEmail,
                                containerColor = accColor.copy(alpha = 0.11f),
                                contentColor = accColor
                            )
                        }
                        if (!item.extractedOtp.isNullOrBlank()) {
                            ZmailOtpCapsule(
                                code = item.extractedOtp!!,
                                onClick = { onCopyOtp(item.extractedOtp!!) }
                            )
                        }
                    }
                }
            }
        }
    }
}

private val SHORT_TIME_FMT = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
private val SHORT_DATE_FMT = DateTimeFormatter.ofPattern("MM/dd", Locale.ROOT)

private fun formatShortTime(epochMs: Long): String {
    val now = System.currentTimeMillis()
    val diff = now - epochMs
    val zdt = Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault())
    return (if (diff in 0..(24 * 60 * 60 * 1000L)) SHORT_TIME_FMT else SHORT_DATE_FMT).format(zdt)
}
