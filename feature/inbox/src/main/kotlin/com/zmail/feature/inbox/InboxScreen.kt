package com.zmail.feature.inbox

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.Mail
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.rememberSwipeToDismissBoxState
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.compose.collectAsLazyPagingItems
import com.zmail.core.storage.MessageListItem
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InboxScreen(
    onOpenMessage: (Long) -> Unit,
    onNavigateToAccounts: () -> Unit,
    onCompose: () -> Unit = {},
    viewModel: InboxViewModel = hiltViewModel()
) {
    val scope by viewModel.scope.collectAsStateWithLifecycle()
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

    LaunchedEffect(syncMessage) {
        val msg = syncMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.consumeSyncMessage()
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(modifier = Modifier.width(300.dp)) {
                Text(
                    text = "zmail",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 18.dp)
                )
                HorizontalDivider()
                Spacer(Modifier.height(8.dp))

                NavigationDrawerItem(
                    label = { Text("主力收件箱 (P0)") },
                    selected = scope is InboxScope.UnifiedP0,
                    onClick = {
                        viewModel.selectUnifiedP0()
                        coroutineScope.launch { drawerState.close() }
                    },
                    icon = { Icon(Icons.Default.Inbox, contentDescription = null) },
                    modifier = Modifier.padding(horizontal = 12.dp)
                )

                if (pinnedAccounts.isNotEmpty()) {
                    Text(
                        text = "置顶主力账号",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp)
                    )
                    pinnedAccounts.forEach { acc ->
                        NavigationDrawerItem(
                            label = { Text(acc.email, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            badge = {
                                if (acc.unreadCount > 0) Text("${acc.unreadCount}")
                            },
                            selected = scope is InboxScope.Account && (scope as InboxScope.Account).accountId == acc.id,
                            onClick = {
                                viewModel.selectAccount(acc.id, acc.email)
                                coroutineScope.launch { drawerState.close() }
                            },
                            icon = { Icon(Icons.Default.Mail, contentDescription = null) },
                            modifier = Modifier.padding(horizontal = 12.dp)
                        )
                    }
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                Text(
                    text = "账号分组 ($totalAccounts)",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)
                )
                groups.forEach { g ->
                    NavigationDrawerItem(
                        label = { Text(g.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        badge = { Text("${g.accountCount}") },
                        selected = scope is InboxScope.Group && (scope as InboxScope.Group).groupId == g.id,
                        onClick = {
                            viewModel.selectGroup(g.id, g.name)
                            coroutineScope.launch { drawerState.close() }
                        },
                        icon = { Icon(Icons.Default.Folder, contentDescription = null) },
                        modifier = Modifier.padding(horizontal = 12.dp)
                    )
                }
            }
        }
    ) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        if (searchExpanded) {
                            OutlinedTextField(
                                value = searchQuery,
                                onValueChange = viewModel::updateSearchQuery,
                                placeholder = { Text("本地全文搜索…") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        } else {
                            Column {
                                Text(
                                    text = when (val s = scope) {
                                        InboxScope.UnifiedP0 -> "主力收件箱"
                                        is InboxScope.Group -> s.groupName
                                        is InboxScope.Account -> s.email
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    text = when (scope) {
                                        InboxScope.UnifiedP0 -> "仅聚合 P0 主力账号"
                                        is InboxScope.Group -> "分组收件箱"
                                        is InboxScope.Account -> "按需同步"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = { coroutineScope.launch { drawerState.open() } }) {
                            Icon(Icons.Default.Menu, contentDescription = "菜单")
                        }
                    },
                    actions = {
                        IconButton(onClick = {
                            if (searchExpanded) {
                                viewModel.updateSearchQuery("")
                            }
                            searchExpanded = !searchExpanded
                        }) {
                            Icon(
                                if (searchExpanded) Icons.Default.Close else Icons.Default.Search,
                                contentDescription = "搜索"
                            )
                        }
                        IconButton(onClick = { viewModel.refresh() }, enabled = !isSyncing) {
                            Icon(Icons.Default.Refresh, contentDescription = "刷新")
                        }
                    }
                )
            },
            floatingActionButton = {
                FloatingActionButton(onClick = onCompose) {
                    Icon(Icons.Default.Edit, contentDescription = "写邮件")
                }
            },
            snackbarHost = { SnackbarHost(snackbarHostState) }
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) {
                if (isSyncing) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }

                if (pagingItems.itemCount == 0 && !isSyncing) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.padding(24.dp)
                        ) {
                            Icon(
                                Icons.Default.Inbox,
                                contentDescription = null,
                                modifier = Modifier.size(56.dp),
                                tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
                            )
                            Text(
                                text = if (searchQuery.isNotBlank()) "未找到匹配邮件" else "暂无邮件",
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = if (totalAccounts == 0) {
                                    "请先在账号库添加或批量导入邮箱账号"
                                } else {
                                    "点击右上角刷新同步最新邮件"
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (totalAccounts == 0) {
                                Button(onClick = onNavigateToAccounts) {
                                    Text("前往账号库")
                                }
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(vertical = 4.dp)
                    ) {
                        items(
                            count = pagingItems.itemCount,
                            key = { idx -> pagingItems[idx]?.id ?: "placeholder_$idx" }
                        ) { idx ->
                            val item = pagingItems[idx] ?: return@items
                            val dismissState = rememberSwipeToDismissBoxState()
                            LaunchedEffect(dismissState.currentValue) {
                                if (dismissState.currentValue == SwipeToDismissBoxValue.EndToStart) {
                                    viewModel.deleteMessage(item.accountId, item.id)
                                    val result = snackbarHostState.showSnackbar(
                                        message = "已移出收件箱",
                                        actionLabel = "撤销",
                                        duration = SnackbarDuration.Short
                                    )
                                    if (result == SnackbarResult.ActionPerformed) {
                                        viewModel.undoDelete(item.id)
                                    }
                                    dismissState.snapTo(SwipeToDismissBoxValue.Settled)
                                }
                            }

                            SwipeToDismissBox(
                                state = dismissState,
                                enableDismissFromStartToEnd = false,
                                backgroundContent = {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(MaterialTheme.colorScheme.errorContainer)
                                            .padding(horizontal = 24.dp),
                                        contentAlignment = Alignment.CenterEnd
                                    ) {
                                        Icon(
                                            Icons.Default.DeleteOutline,
                                            contentDescription = "删除",
                                            tint = MaterialTheme.colorScheme.onErrorContainer
                                        )
                                    }
                                }
                            ) {
                                MessageRow(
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
                            HorizontalDivider(
                                thickness = 0.5.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MessageRow(
    item: MessageListItem,
    showAccountBadge: Boolean,
    onClick: () -> Unit,
    onCopyOtp: (String) -> Unit
) {
    val accentColor = remember(item.accountId) { accountColor(item.accountId) }
    val senderLabel = item.fromName.ifBlank { item.fromAddr.ifBlank { "未知发件人" } }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .clickable(onClick = onClick)
            .padding(end = 14.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.Top
    ) {
        // Multi-account accent bar
        Box(
            modifier = Modifier
                .width(4.dp)
                .height(58.dp)
                .background(accentColor.copy(alpha = 0.85f))
        )
        Spacer(Modifier.width(8.dp))

        // Unread indicator column
        Box(
            modifier = Modifier
                .width(12.dp)
                .padding(top = 6.dp),
            contentAlignment = Alignment.Center
        ) {
            if (!item.isSeen) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary)
                )
            }
        }
        Spacer(Modifier.width(4.dp))

        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = senderLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (!item.isSeen) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = formatShortTime(item.dateUtc),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (!item.isSeen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = item.subject.ifBlank { "(无主题)" },
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (!item.isSeen) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (item.hasAttachments) {
                    Icon(
                        Icons.Default.AttachFile,
                        contentDescription = "有附件",
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (item.isStarred) {
                    Icon(
                        Icons.Default.Star,
                        contentDescription = "星标",
                        modifier = Modifier.size(16.dp),
                        tint = Color(0xFFF59E0B)
                    )
                }
            }

            if (item.previewText.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = item.previewText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (showAccountBadge || !item.extractedOtp.isNullOrBlank()) {
                Spacer(Modifier.height(6.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (showAccountBadge) {
                        Text(
                            text = item.accountEmail,
                            style = MaterialTheme.typography.labelSmall,
                            color = accentColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                    }
                    if (!item.extractedOtp.isNullOrBlank()) {
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.clickable { onCopyOtp(item.extractedOtp!!) }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    Icons.Default.ContentCopy,
                                    contentDescription = null,
                                    modifier = Modifier.size(12.dp),
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                                Text(
                                    text = "验证码 ${item.extractedOtp}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun accountColor(accountId: Long): Color {
    val palette = listOf(
        Color(0xFF2563EB),
        Color(0xFF059669),
        Color(0xFFD97706),
        Color(0xFF7C3AED),
        Color(0xFFDB2777),
        Color(0xFF0891B2)
    )
    return palette[abs(accountId % palette.size).toInt()]
}

private fun formatShortTime(epochMs: Long): String {
    val now = System.currentTimeMillis()
    val diff = now - epochMs
    val format = if (diff in 0..(24 * 60 * 60 * 1000L)) {
        SimpleDateFormat("HH:mm", Locale.getDefault())
    } else {
        SimpleDateFormat("MM/dd", Locale.getDefault())
    }
    return format.format(Date(epochMs))
}
