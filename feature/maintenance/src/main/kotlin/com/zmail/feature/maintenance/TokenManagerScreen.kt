package com.zmail.feature.maintenance

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import com.zmail.core.designsystem.LocalMailLayout
import com.zmail.core.designsystem.SenderAvatar
import com.zmail.core.designsystem.ZmailCardShape
import com.zmail.core.designsystem.ZmailCircleIconButton
import com.zmail.core.designsystem.ZmailEmptyState
import com.zmail.core.designsystem.ZmailFilterPill
import com.zmail.core.designsystem.ZmailMessageEffect
import com.zmail.core.designsystem.ZmailPillBadge
import com.zmail.core.designsystem.ZmailSearchPill
import com.zmail.core.designsystem.ZmailSectionCard
import com.zmail.core.designsystem.ZmailSegmentedTabs
import com.zmail.core.designsystem.ZmailSnackbarHost
import com.zmail.core.designsystem.ZmailTheme
import com.zmail.core.designsystem.ZmailTopBar
import com.zmail.core.designsystem.zmailSwitchColors
import com.zmail.core.model.OutlookGrant
import com.zmail.core.model.TokenBatchJobStatus
import com.zmail.core.model.TokenBatchRunMode
import com.zmail.core.model.TokenHealthState
import com.zmail.core.model.TokenHistoryRange
import com.zmail.core.model.TokenRefreshOutcomeCode
import com.zmail.core.model.TokenRefreshSource
import com.zmail.core.model.TokenRefreshTrigger
import com.zmail.core.model.TokenRenewalMode
import com.zmail.core.model.TokenRenewalPolicy
import com.zmail.core.model.TokenRenewalSettings
import com.zmail.core.storage.AccountEntity
import com.zmail.core.storage.TokenBatchJobEntity
import com.zmail.core.storage.TokenHistoryDailyBucket
import com.zmail.core.storage.TokenHistoryListItem
import com.zmail.core.storage.TokenHistoryStats
import com.zmail.core.storage.TokenSummaryCounts
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
fun TokenManagerScreen(
    onBack: () -> Unit,
    onOpenOAuth: (String) -> Unit,
    viewModel: TokenManagerViewModel = hiltViewModel()
) {
    val colors = ZmailTheme.colors
    val context = LocalContext.current
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val summary by viewModel.summaryCounts.collectAsStateWithLifecycle()
    val filter by viewModel.filter.collectAsStateWithLifecycle()
    val search by viewModel.search.collectAsStateWithLifecycle()
    val selectionMode by viewModel.selectionMode.collectAsStateWithLifecycle()
    val selectedIds by viewModel.selectedIds.collectAsStateWithLifecycle()
    val busySingleIds by viewModel.busySingleIds.collectAsStateWithLifecycle()
    val activeAndPausedJobs by viewModel.activeAndPausedJobs.collectAsStateWithLifecycle()
    val latestFinishedJob by viewModel.latestFinishedJob.collectAsStateWithLifecycle()
    val historyRange by viewModel.historyRange.collectAsStateWithLifecycle()
    val historyFilter by viewModel.historyFilter.collectAsStateWithLifecycle()
    val historySearch by viewModel.historySearch.collectAsStateWithLifecycle()
    val historyStats by viewModel.historyStats.collectAsStateWithLifecycle()
    val historyTrend by viewModel.historyDailyTrend.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    ZmailMessageEffect(message, snackbarHostState, viewModel::consumeMessage)

    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var pendingMode by remember { mutableStateOf<TokenBatchRunMode?>(null) }

    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        pendingMode?.let { mode ->
            val explicit = if (mode == TokenBatchRunMode.SELECTED) selectedIds.toList() else null
            viewModel.startBatchJob(context, mode, explicit)
        }
        pendingMode = null
    }

    fun launchBatch(mode: TokenBatchRunMode) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingMode = mode
            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            val explicit = if (mode == TokenBatchRunMode.SELECTED) selectedIds.toList() else null
            viewModel.startBatchJob(context, mode, explicit)
        }
    }

    val dual = LocalMailLayout.current.dualMaintenance

    Scaffold(
        containerColor = colors.canvas,
        snackbarHost = { ZmailSnackbarHost(snackbarHostState) },
        bottomBar = {
            if (selectedTab == 0 && selectionMode && selectedIds.isNotEmpty()) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    shape = RoundedCornerShape(20.dp),
                    color = colors.card,
                    shadowElevation = 6.dp,
                    border = BorderStroke(1.dp, colors.cardBorder)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "已选 ${selectedIds.size}",
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.inkPrimary,
                            modifier = Modifier.padding(horizontal = 6.dp)
                        )
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = { viewModel.batchSetAutoRenew(true) }) {
                            Text("开自动", color = colors.emerald)
                        }
                        TextButton(onClick = { viewModel.batchSetAutoRenew(false) }) {
                            Text("关自动", color = colors.inkSecondary)
                        }
                        Button(
                            onClick = { launchBatch(TokenBatchRunMode.SELECTED) },
                            shape = RoundedCornerShape(999.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = colors.primary, contentColor = colors.onPrimary),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                        ) {
                            Text("续期选中", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                        }
                    }
                }
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.canvas)
                .statusBarsPadding()
                .padding(bottom = padding.calculateBottomPadding())
        ) {
            ZmailTopBar("Token 管理", onBack = onBack) {
                ZmailCircleIconButton(
                    icon = Icons.Outlined.Checklist,
                    contentDescription = "多选账号",
                    onClick = {
                        selectedTab = 0
                        viewModel.toggleSelectionMode()
                    },
                    containerColor = if (selectionMode) colors.primarySoft else colors.card,
                    tint = if (selectionMode) colors.primary else colors.inkPrimary
                )
                ZmailCircleIconButton(
                    icon = Icons.Default.Key,
                    contentDescription = "新增或重新授权",
                    onClick = { onOpenOAuth("") },
                    containerColor = colors.card,
                    tint = colors.primary
                )
            }

            if (dual) {
                Row(Modifier.fillMaxSize()) {
                    Column(Modifier.weight(1.15f)) {
                        TokenAccountsPane(
                            summary = summary,
                            settings = settings,
                            activeAndPausedJobs = activeAndPausedJobs,
                            latestFinishedJob = latestFinishedJob,
                            filter = filter,
                            search = search,
                            selectionMode = selectionMode,
                            selectedIds = selectedIds,
                            busySingleIds = busySingleIds,
                            viewModel = viewModel,
                            onLaunchBatch = ::launchBatch,
                            onPauseJob = { viewModel.pauseJob(context, it) },
                            onResumeJob = { viewModel.resumeJob(context, it) },
                            onCancelJob = { viewModel.cancelJob(context, it) },
                            onOpenOAuth = onOpenOAuth
                        )
                    }
                    VerticalDivider(color = colors.cardBorder)
                    Column(Modifier.weight(1f)) {
                        var sideTab by rememberSaveable { mutableIntStateOf(0) }
                        ZmailSegmentedTabs(
                            tabs = listOf("历史统计", "策略设置"),
                            selectedIndex = sideTab,
                            onSelect = { sideTab = it },
                            modifier = Modifier.padding(horizontal = 16.dp)
                        )
                        Spacer(Modifier.height(6.dp))
                        if (sideTab == 0) {
                            TokenHistoryPane(
                                range = historyRange,
                                filter = historyFilter,
                                search = historySearch,
                                stats = historyStats,
                                trend = historyTrend,
                                viewModel = viewModel
                            )
                        } else {
                            TokenSettingsPane(
                                settings = settings,
                                onSave = viewModel::saveSettings
                            )
                        }
                    }
                }
            } else {
                ZmailSegmentedTabs(
                    tabs = listOf("账号 (${summary.total})", "历史统计", "策略设置"),
                    selectedIndex = selectedTab,
                    onSelect = { selectedTab = it },
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
                Spacer(Modifier.height(6.dp))
                when (selectedTab) {
                    0 -> TokenAccountsPane(
                        summary = summary,
                        settings = settings,
                        activeAndPausedJobs = activeAndPausedJobs,
                        latestFinishedJob = latestFinishedJob,
                        filter = filter,
                        search = search,
                        selectionMode = selectionMode,
                        selectedIds = selectedIds,
                        busySingleIds = busySingleIds,
                        viewModel = viewModel,
                        onLaunchBatch = ::launchBatch,
                        onPauseJob = { viewModel.pauseJob(context, it) },
                        onResumeJob = { viewModel.resumeJob(context, it) },
                        onCancelJob = { viewModel.cancelJob(context, it) },
                        onOpenOAuth = onOpenOAuth
                    )
                    1 -> TokenHistoryPane(
                        range = historyRange,
                        filter = historyFilter,
                        search = historySearch,
                        stats = historyStats,
                        trend = historyTrend,
                        viewModel = viewModel
                    )
                    else -> TokenSettingsPane(
                        settings = settings,
                        onSave = viewModel::saveSettings
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TokenAccountsPane(
    summary: TokenSummaryCounts,
    settings: TokenRenewalSettings,
    activeAndPausedJobs: List<TokenBatchJobEntity>,
    latestFinishedJob: TokenBatchJobEntity?,
    filter: TokenAccountFilter,
    search: String,
    selectionMode: Boolean,
    selectedIds: Set<Long>,
    busySingleIds: Set<Long>,
    viewModel: TokenManagerViewModel,
    onLaunchBatch: (TokenBatchRunMode) -> Unit,
    onPauseJob: (Long) -> Unit,
    onResumeJob: (Long) -> Unit,
    onCancelJob: (Long) -> Unit,
    onOpenOAuth: (String) -> Unit
) {
    val colors = ZmailTheme.colors
    val paged = viewModel.pagedAccounts.collectAsLazyPagingItems()
    var summaryExpanded by rememberSaveable { mutableStateOf(true) }
    var expandedAccountId by rememberSaveable { mutableStateOf<Long?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Collapsible compact stats card
        item(key = "summary") {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = ZmailCardShape,
                color = colors.card
            ) {
                Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { summaryExpanded = !summaryExpanded },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "授权概览 · 共 ${summary.total} 个 Outlook",
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.inkPrimary
                            )
                            Text(
                                text = if (settings.globalAutoRenewEnabled && settings.mode != TokenRenewalMode.MANUAL_ONLY) {
                                    "${settings.mode.displayName} · 提前 ${settings.leadDays} 天 · 自动开启 ${summary.autoRenewCount} 个"
                                } else {
                                    "自动续期已关闭或仅手动"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.inkSecondary
                            )
                        }
                        Icon(
                            imageVector = if (summaryExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = if (summaryExpanded) "收起统计" else "展开统计",
                            tint = colors.inkSecondary
                        )
                    }
                    AnimatedVisibility(visible = summaryExpanded) {
                        FlowRow(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            StatChip("健康 ${summary.healthyCount}", colors.emeraldSoft, colors.emerald) {
                                viewModel.setFilter(TokenAccountFilter.HEALTHY)
                            }
                            StatChip("临期 ${summary.expiringCount}", colors.amberSoft, colors.amber) {
                                viewModel.setFilter(TokenAccountFilter.EXPIRING)
                            }
                            StatChip("未知 ${summary.unknownCount}", colors.indigoSoft, colors.indigo) {
                                viewModel.setFilter(TokenAccountFilter.UNKNOWN)
                            }
                            StatChip("失败 ${summary.failedCount}", colors.roseSoft, colors.rose) {
                                viewModel.setFilter(TokenAccountFilter.FAILED)
                            }
                            StatChip("需授权 ${summary.needsAuthCount}", colors.roseSoft, colors.rose) {
                                viewModel.setFilter(TokenAccountFilter.NEEDS_AUTH)
                            }
                            StatChip("已停用 ${summary.disabledCount}", colors.surfaceSoft, colors.inkSecondary) {
                                viewModel.setFilter(TokenAccountFilter.DISABLED)
                            }
                        }
                    }
                }
            }
        }

        // Always show ALL active and paused jobs so a newer completed job never hides a paused batch.
        activeAndPausedJobs.forEach { job ->
            item(key = "job-${job.id}") {
                BatchJobCard(
                    job = job,
                    onPause = { onPauseJob(job.id) },
                    onResume = { onResumeJob(job.id) },
                    onCancel = { onCancelJob(job.id) }
                )
            }
        }
        if (latestFinishedJob != null && activeAndPausedJobs.none { it.id == latestFinishedJob.id }) {
            item(key = "job-finished-${latestFinishedJob.id}") {
                BatchJobCard(
                    job = latestFinishedJob,
                    onPause = { onPauseJob(latestFinishedJob.id) },
                    onResume = { onResumeJob(latestFinishedJob.id) },
                    onCancel = { onCancelJob(latestFinishedJob.id) }
                )
            }
        }

        // Batch trigger actions
        item(key = "actions") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = { onLaunchBatch(TokenBatchRunMode.EXPIRING) },
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = colors.primary, contentColor = colors.onPrimary),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("临期续期", maxLines = 1, style = MaterialTheme.typography.labelLarge)
                }
                OutlinedButton(
                    onClick = { onLaunchBatch(TokenBatchRunMode.ALL) },
                    shape = RoundedCornerShape(999.dp),
                    border = BorderStroke(1.dp, colors.cardBorder),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Text("全量续期", maxLines = 1, color = colors.inkPrimary, style = MaterialTheme.typography.labelLarge)
                }
                OutlinedButton(
                    onClick = { onLaunchBatch(TokenBatchRunMode.RETRY_FAILED) },
                    shape = RoundedCornerShape(999.dp),
                    border = BorderStroke(1.dp, colors.cardBorder),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Text("仅重试失败", maxLines = 1, color = colors.amber, style = MaterialTheme.typography.labelLarge)
                }
            }
        }

        // Search & filter pills
        item(key = "filters") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ZmailSearchPill(
                    value = search,
                    onValueChange = viewModel::setSearch,
                    placeholder = "搜索邮箱、别名或备注…"
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    TokenAccountFilter.entries.forEach { f ->
                        ZmailFilterPill(
                            label = f.displayName,
                            selected = filter == f,
                            onClick = { viewModel.setFilter(f) }
                        )
                    }
                }
            }
        }

        when {
            paged.loadState.refresh is LoadState.Loading -> item(key = "loading") {
                Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = colors.primary)
                }
            }
            paged.itemCount == 0 -> item(key = "empty") {
                ZmailEmptyState(
                    icon = Icons.Default.Key,
                    title = if (filter == TokenAccountFilter.ALL && search.isBlank()) "暂无 Outlook 账号" else "当前筛选无匹配账号",
                    subtitle = "添加 Outlook/Hotmail 账号后即可管理 OAuth 续期策略与授权状态。",
                    inset = 0.dp
                )
            }
            else -> {
                items(count = paged.itemCount, key = paged.itemKey { it.id }) { idx ->
                    val account = paged[idx] ?: return@items
                    val expanded = expandedAccountId == account.id
                    TokenAccountCard(
                        account = account,
                        settings = settings,
                        expanded = expanded,
                        selectionMode = selectionMode,
                        checked = account.id in selectedIds,
                        busy = account.id in busySingleIds,
                        viewModel = viewModel,
                        onToggleExpand = {
                            if (selectionMode) {
                                viewModel.toggleSelect(account.id)
                            } else {
                                expandedAccountId = if (expanded) null else account.id
                            }
                        },
                        onToggleSelect = { viewModel.toggleSelect(account.id) },
                        onToggleAutoRenew = { enabled -> viewModel.toggleAutoRenew(account.id, enabled) },
                        onRefresh = { viewModel.refreshSingle(account.id) },
                        onAuthorize = { onOpenOAuth(account.email) }
                    )
                }
            }
        }
    }
}

@Composable
private fun StatChip(label: String, bg: Color, fg: Color, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = bg,
        onClick = onClick
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
            fontWeight = FontWeight.SemiBold,
            color = fg,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
        )
    }
}

@Composable
private fun BatchJobCard(
    job: TokenBatchJobEntity,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit
) {
    val colors = ZmailTheme.colors
    val modeLabel = runCatching { TokenBatchRunMode.valueOf(job.mode).displayName }.getOrDefault(job.mode)
    val status = runCatching { TokenBatchJobStatus.valueOf(job.status) }.getOrDefault(TokenBatchJobStatus.COMPLETED)
    val active = status == TokenBatchJobStatus.RUNNING || status == TokenBatchJobStatus.PAUSED
    val progress = if (job.totalCount > 0) (job.completedCount.toFloat() / job.totalCount).coerceIn(0f, 1f) else 0f

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = ZmailCardShape,
        color = if (active) colors.primarySoft else colors.card,
        border = BorderStroke(1.dp, if (active) colors.primary.copy(alpha = 0.25f) else colors.cardBorder)
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "$modeLabel · ${status.displayName}",
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.inkPrimary,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "${job.completedCount}/${job.totalCount}",
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    color = colors.primary
                )
            }
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(999.dp)),
                color = when (status) {
                    TokenBatchJobStatus.CANCELLED -> colors.inkMuted
                    TokenBatchJobStatus.PAUSED -> colors.amber
                    else -> colors.primary
                },
                trackColor = colors.card
            )
            Text(
                text = "轮换 ${job.rotatedCount} · 有效未轮换 ${job.validUnrotatedCount} · 失败 ${job.failedCount} · 跳过 ${job.skippedCount}" +
                    if (job.needsAuthCount > 0) " · 需重授权 ${job.needsAuthCount}" else "",
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = colors.inkSecondary
            )
            if (active || status == TokenBatchJobStatus.FAILED) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (status == TokenBatchJobStatus.RUNNING) {
                        OutlinedButton(
                            onClick = onPause,
                            shape = RoundedCornerShape(999.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            modifier = Modifier.heightIn(min = 34.dp)
                        ) {
                            Icon(Icons.Default.Pause, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("暂停", style = MaterialTheme.typography.labelMedium)
                        }
                    } else {
                        Button(
                            onClick = onResume,
                            shape = RoundedCornerShape(999.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            modifier = Modifier.heightIn(min = 34.dp)
                        ) {
                            Icon(Icons.Default.PlayArrow, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("继续", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    TextButton(onClick = onCancel) {
                        Icon(Icons.Default.Cancel, null, tint = colors.rose, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("取消", color = colors.rose, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}

@Composable
private fun TokenAccountCard(
    account: AccountEntity,
    settings: TokenRenewalSettings,
    expanded: Boolean,
    selectionMode: Boolean,
    checked: Boolean,
    busy: Boolean,
    viewModel: TokenManagerViewModel,
    onToggleExpand: () -> Unit,
    onToggleSelect: () -> Unit,
    onToggleAutoRenew: (Boolean) -> Unit,
    onRefresh: () -> Unit,
    onAuthorize: () -> Unit
) {
    val colors = ZmailTheme.colors
    val now = System.currentTimeMillis()
    val health = TokenRenewalPolicy.classifyHealth(
        protocol = account.protocol,
        status = account.status,
        estimatedExpiresAt = account.rtExpiresAt,
        consecutiveFailures = account.consecutiveFailures,
        needsReauth = account.needsReauth,
        nextRetryAt = account.nextRetryAt,
        nowMs = now,
        leadDays = settings.leadDays
    )
    val (badgeBg, badgeFg) = when (health) {
        TokenHealthState.HEALTHY -> colors.emeraldSoft to colors.emerald
        TokenHealthState.EXPIRING -> colors.amberSoft to colors.amber
        TokenHealthState.UNKNOWN -> colors.indigoSoft to colors.indigo
        TokenHealthState.RETRY_WAIT -> colors.amberSoft to colors.amber
        TokenHealthState.FAILED, TokenHealthState.NEEDS_AUTH -> colors.roseSoft to colors.rose
        TokenHealthState.DISABLED -> colors.surfaceSoft to colors.inkMuted
    }
    val largeFont = LocalDensity.current.fontScale >= 1.4f

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggleExpand),
        shape = ZmailCardShape,
        color = if (checked) colors.primarySoft else colors.card,
        border = when {
            checked -> BorderStroke(1.dp, colors.primary)
            health == TokenHealthState.NEEDS_AUTH -> BorderStroke(1.dp, colors.rose.copy(alpha = 0.45f))
            else -> null
        }
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (selectionMode) {
                    Checkbox(checked = checked, onCheckedChange = { onToggleSelect() })
                    Spacer(Modifier.width(4.dp))
                } else {
                    SenderAvatar(label = account.email, seed = account.email, size = 38.dp)
                    Spacer(Modifier.width(10.dp))
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = account.email.replace("@", "\u200B@"),
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.inkPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ZmailPillBadge(health.displayName, badgeBg, badgeFg)
                        ZmailPillBadge(account.preferredChannel, colors.surfaceSoft, colors.inkSecondary)
                        if (account.autoRenew) {
                            ZmailPillBadge("自动", colors.emeraldSoft, colors.emerald)
                        }
                    }
                    Text(
                        text = "预计到期 ${account.rtExpiresAt?.let(::formatShortDateTime) ?: "未知"} · 连续失败 ${account.consecutiveFailures}",
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = colors.inkSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Icon(
                    imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = if (expanded) "收起详情" else "展开详情",
                    tint = colors.inkMuted
                )
            }

            if (!account.lastSyncError.isNullOrBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = OutlookGrant.displayError(account.lastSyncError!!),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.rose,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            AnimatedVisibility(visible = expanded) {
                val recentHistory by viewModel.observeAccountHistory(account.id)
                    .collectAsStateWithLifecycle(initialValue = emptyList())
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    HorizontalDivider(color = colors.cardBorder)
                    DetailLine("最近尝试", account.lastAttemptAt?.let(::formatShortDateTime) ?: "无记录")
                    DetailLine("最近成功", account.lastSuccessAt?.let(::formatShortDateTime) ?: "未知")
                    DetailLine("最近轮换", account.lastRotatedAt?.let(::formatShortDateTime) ?: "未记录")
                    DetailLine(
                        "预计到期",
                        account.rtExpiresAt?.let { "${formatShortDateTime(it)}（约90天估算）" } ?: "未知（不伪造）"
                    )
                    DetailLine("下次计划", account.nextScheduledAt?.let(::formatShortDateTime) ?: "未计划")
                    DetailLine(
                        "最近结果",
                        account.lastRefreshOutcome?.let {
                            runCatching { TokenRefreshOutcomeCode.valueOf(it).displayName }.getOrDefault(it)
                        } ?: "未知"
                    )
                    if (account.nextRetryAt != null && account.nextRetryAt!! > now) {
                        DetailLine("退避重试", formatShortDateTime(account.nextRetryAt!!))
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "自动续期",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.inkPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(
                            checked = account.autoRenew,
                            onCheckedChange = onToggleAutoRenew,
                            enabled = account.status != "DISABLED",
                            colors = zmailSwitchColors()
                        )
                    }
                    val actionButtons: @Composable () -> Unit = {
                        OutlinedButton(
                            onClick = onRefresh,
                            enabled = !busy && account.status != "DISABLED",
                            shape = RoundedCornerShape(999.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            if (busy) {
                                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = colors.primary)
                            } else {
                                Icon(Icons.Default.Refresh, null, modifier = Modifier.size(16.dp))
                            }
                            Spacer(Modifier.width(4.dp))
                            Text("刷新 Token", maxLines = 1, style = MaterialTheme.typography.labelMedium)
                        }
                        Button(
                            onClick = onAuthorize,
                            shape = RoundedCornerShape(999.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (health == TokenHealthState.NEEDS_AUTH) colors.rose else colors.primary,
                                contentColor = Color.White
                            ),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Icon(Icons.Default.Key, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(if (health == TokenHealthState.NEEDS_AUTH) "重新授权" else "授权管理", maxLines = 1, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    if (largeFont) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { actionButtons() }
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { actionButtons() }
                    }
                    if (recentHistory.isNotEmpty()) {
                        HorizontalDivider(color = colors.cardBorder, modifier = Modifier.padding(top = 4.dp))
                        Text(
                            text = "最近脱敏记录",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.inkSecondary
                        )
                        recentHistory.forEach { entry ->
                            val code = runCatching { TokenRefreshOutcomeCode.valueOf(entry.outcome) }
                                .getOrDefault(TokenRefreshOutcomeCode.UNKNOWN_ERROR)
                            val src = runCatching { TokenRefreshSource.valueOf(entry.source).displayName }
                                .getOrDefault(entry.source)
                            Text(
                                text = "${formatShortDateTime(entry.timestampMs)} · ${code.displayName} · $src · ${TokenRenewalPolicy.formatDurationMs(entry.durationMs)}",
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                color = when {
                                    code.isSuccess -> colors.emerald
                                    code.isAuthInvalid -> colors.rose
                                    code.isSkipped -> colors.inkMuted
                                    else -> colors.amber
                                },
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailLine(label: String, value: String) {
    val colors = ZmailTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = colors.inkSecondary,
            modifier = Modifier.width(68.dp)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
            color = colors.inkPrimary,
            modifier = Modifier.weight(1f)
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TokenHistoryPane(
    range: TokenHistoryRange,
    filter: TokenHistoryOutcomeFilter,
    search: String,
    stats: TokenHistoryStats,
    trend: List<TokenHistoryDailyBucket>,
    viewModel: TokenManagerViewModel
) {
    val colors = ZmailTheme.colors
    val paged = viewModel.pagedHistory.collectAsLazyPagingItems()

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(key = "range") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                TokenHistoryRange.entries.forEach { r ->
                    ZmailFilterPill(
                        label = r.label,
                        selected = range == r,
                        onClick = { viewModel.setHistoryRange(r) }
                    )
                }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = { viewModel.pruneHistoryNow() }) {
                    Icon(Icons.Default.DeleteSweep, contentDescription = "清理180天前记录", tint = colors.inkSecondary)
                }
            }
        }

        item(key = "stats") {
            ZmailSectionCard(
                title = "${range.label}统计汇总",
                subtitle = "仅存脱敏分类与时间戳，不含 Token/密码/原始响应，自动保留 180 天"
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    StatChip("总计 ${stats.total}", colors.surfaceSoft, colors.inkPrimary) {}
                    StatChip("轮换 ${stats.rotatedCount}", colors.emeraldSoft, colors.emerald) {}
                    StatChip("有效未轮换 ${stats.unrotatedCount}", colors.primarySoft, colors.primary) {}
                    StatChip("暂时失败 ${stats.transientFailCount}", colors.amberSoft, colors.amber) {}
                    StatChip("限流429 ${stats.rateLimitCount}", colors.amberSoft, colors.amber) {}
                    StatChip("需重授权 ${stats.authInvalidCount}", colors.roseSoft, colors.rose) {}
                    StatChip("跳过 ${stats.skippedCount}", colors.surfaceSoft, colors.inkSecondary) {}
                }
                Spacer(Modifier.height(10.dp))
                DailyTrendChart(trend = trend, rangeDays = range.days)
            }
        }

        item(key = "historyFilters") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ZmailSearchPill(
                    value = search,
                    onValueChange = viewModel::setHistorySearch,
                    placeholder = "按邮箱或结果说明搜索…"
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    TokenHistoryOutcomeFilter.entries.forEach { f ->
                        ZmailFilterPill(
                            label = f.displayName,
                            selected = filter == f,
                            onClick = { viewModel.setHistoryFilter(f) }
                        )
                    }
                }
            }
        }

        when {
            paged.loadState.refresh is LoadState.Loading -> item(key = "hload") {
                Box(Modifier.fillMaxWidth().padding(28.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = colors.primary)
                }
            }
            paged.itemCount == 0 -> item(key = "hempty") {
                ZmailEmptyState(
                    icon = Icons.Default.History,
                    title = "暂无续期历史",
                    subtitle = "执行手动刷新、自动续期或收发信触发 Token 更新后会在此显示趋势。",
                    inset = 0.dp
                )
            }
            else -> items(count = paged.itemCount, key = paged.itemKey { it.id }) { idx ->
                val item = paged[idx] ?: return@items
                HistoryRowCard(item)
            }
        }
    }
}

@Composable
private fun DailyTrendChart(trend: List<TokenHistoryDailyBucket>, rangeDays: Int) {
    val colors = ZmailTheme.colors
    if (trend.isEmpty()) {
        Text(
            text = "近 ${rangeDays} 天暂无趋势数据",
            style = MaterialTheme.typography.bodySmall,
            color = colors.inkMuted
        )
        return
    }
    val maxTotal = trend.maxOf { it.total }.coerceAtLeast(1)
    val recentBuckets = trend.takeLast(30)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = "每日趋势（近 ${recentBuckets.size} 个有记录日，峰值 $maxTotal 次）",
            style = MaterialTheme.typography.labelSmall,
            color = colors.inkSecondary
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(72.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            recentBuckets.forEach { bucket ->
                val totalFrac = (bucket.total.toFloat() / maxTotal).coerceIn(0.08f, 1f)
                val successW = bucket.successCount.toFloat()
                val failW = bucket.failCount.toFloat()
                val authW = bucket.authInvalidCount.toFloat()
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(totalFrac)
                        .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
                        .background(colors.surfaceSoft),
                    verticalArrangement = Arrangement.Bottom
                ) {
                    if (authW > 0f) Box(Modifier.fillMaxWidth().weight(authW).background(colors.rose))
                    if (failW > 0f) Box(Modifier.fillMaxWidth().weight(failW).background(colors.amber))
                    if (successW > 0f) Box(Modifier.fillMaxWidth().weight(successW).background(colors.emerald))
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            LegendDot("成功", colors.emerald)
            LegendDot("暂时失败/限流", colors.amber)
            LegendDot("需重授权", colors.rose)
        }
    }
}

@Composable
private fun LegendDot(label: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.size(8.dp).clip(RoundedCornerShape(50)).background(color))
        Text(label, style = MaterialTheme.typography.labelSmall, color = ZmailTheme.colors.inkSecondary)
    }
}

@Composable
private fun HistoryRowCard(item: TokenHistoryListItem) {
    val colors = ZmailTheme.colors
    val outcome = runCatching { TokenRefreshOutcomeCode.valueOf(item.outcome) }
        .getOrDefault(TokenRefreshOutcomeCode.UNKNOWN_ERROR)
    val source = runCatching { TokenRefreshSource.valueOf(item.source).displayName }.getOrDefault(item.source)
    val trigger = runCatching { TokenRefreshTrigger.valueOf(item.triggerType).displayName }.getOrDefault(item.triggerType)
    val (bg, fg) = when {
        outcome.isSuccess -> colors.emeraldSoft to colors.emerald
        outcome.isAuthInvalid -> colors.roseSoft to colors.rose
        outcome.isSkipped -> colors.surfaceSoft to colors.inkSecondary
        else -> colors.amberSoft to colors.amber
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = ZmailCardShape,
        color = colors.card
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ZmailPillBadge(outcome.displayName, bg, fg)
                ZmailPillBadge(item.channel, colors.surfaceSoft, colors.inkSecondary)
                Spacer(Modifier.weight(1f))
                Text(
                    text = formatShortDateTime(item.timestampMs),
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = colors.inkMuted
                )
            }
            Text(
                text = item.accountEmail.replace("@", "\u200B@"),
                style = MaterialTheme.typography.titleSmall,
                color = colors.inkPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "$source · $trigger · ${TokenRenewalPolicy.formatDurationMs(item.durationMs)}" +
                    (item.httpStatus?.let { " · HTTP $it" } ?: ""),
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = colors.inkSecondary
            )
            if (item.summary.isNotBlank() && item.summary != outcome.displayName) {
                Text(
                    text = item.summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (outcome.isAuthInvalid) colors.rose else colors.inkSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TokenSettingsPane(
    settings: TokenRenewalSettings,
    onSave: (TokenRenewalSettings) -> Unit
) {
    val colors = ZmailTheme.colors
    var draft by remember(settings) { mutableStateOf(settings) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ZmailSectionCard(
            title = "自动续期总开关",
            subtitle = "关闭后暂停全部后台续期，不会改动各账号自身的自动续期选择。"
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "允许后台自动续期",
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.inkPrimary,
                    modifier = Modifier.weight(1f)
                )
                Switch(
                    checked = draft.globalAutoRenewEnabled,
                    onCheckedChange = { draft = draft.copy(globalAutoRenewEnabled = it) },
                    colors = zmailSwitchColors()
                )
            }
            Text(
                text = "注意：基于 Android WorkManager 调度，属于最佳努力执行，受系统省电与 Doze 策略影响，并非精确定时。微软个人 Refresh Token 约 90 天到期仅为估算值。",
                style = MaterialTheme.typography.labelSmall,
                color = colors.inkSecondary
            )
        }

        ZmailSectionCard(title = "调度模式") {
            TokenRenewalMode.entries.forEach { mode ->
                val selected = draft.mode == mode
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (selected) colors.primarySoft else colors.surfaceSoft,
                    border = BorderStroke(1.dp, if (selected) colors.primary else Color.Transparent),
                    onClick = { draft = draft.copy(mode = mode) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(mode.displayName, style = MaterialTheme.typography.titleSmall, color = colors.inkPrimary)
                            Text(mode.description, style = MaterialTheme.typography.labelSmall, color = colors.inkSecondary)
                        }
                        if (selected) {
                            Icon(Icons.Default.CheckCircle, null, tint = colors.primary)
                        }
                    }
                }
            }
        }

        ZmailSectionCard(title = "候选窗口与时间") {
            if (draft.mode == TokenRenewalMode.SMART_DAILY) {
                StepperRow(
                    label = "提前续期天数",
                    valueText = "${draft.leadDays} 天",
                    onDec = { draft = draft.copy(leadDays = (draft.leadDays - 1).coerceAtLeast(1)) },
                    onInc = { draft = draft.copy(leadDays = (draft.leadDays + 1).coerceAtMost(30)) }
                )
            }
            if (draft.mode == TokenRenewalMode.PERIODIC) {
                StepperRow(
                    label = "续期周期天数",
                    valueText = "${draft.periodicIntervalDays} 天",
                    onDec = { draft = draft.copy(periodicIntervalDays = (draft.periodicIntervalDays - 1).coerceAtLeast(1)) },
                    onInc = { draft = draft.copy(periodicIntervalDays = (draft.periodicIntervalDays + 1).coerceAtMost(30)) }
                )
            }
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("包含到期日未知账号", style = MaterialTheme.typography.bodyMedium, color = colors.inkPrimary)
                    Text("默认开启，关闭后仅检查已有预计到期日的账号", style = MaterialTheme.typography.labelSmall, color = colors.inkSecondary)
                }
                Switch(
                    checked = draft.includeUnknownExpiry,
                    onCheckedChange = { draft = draft.copy(includeUnknownExpiry = it) },
                    colors = zmailSwitchColors()
                )
            }
            Text("允许执行时间段（${draft.windowStartHour}:00 – ${draft.windowEndHour}:00）", style = MaterialTheme.typography.labelMedium, color = colors.inkPrimary)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(
                    Triple("全天", 0, 24),
                    Triple("凌晨 0-6", 0, 6),
                    Triple("白天 8-22", 8, 22),
                    Triple("晚间 20-24", 20, 24)
                ).forEach { (label, s, e) ->
                    ZmailFilterPill(
                        label = label,
                        selected = draft.windowStartHour == s && draft.windowEndHour == e,
                        onClick = { draft = draft.copy(windowStartHour = s, windowEndHour = e) }
                    )
                }
            }
            StepperRow(
                label = "开始小时",
                valueText = "${draft.windowStartHour}:00",
                onDec = { draft = draft.copy(windowStartHour = (draft.windowStartHour - 1).coerceAtLeast(0)) },
                onInc = { draft = draft.copy(windowStartHour = (draft.windowStartHour + 1).coerceAtMost(23)) }
            )
            StepperRow(
                label = "结束小时",
                valueText = "${draft.windowEndHour}:00",
                onDec = { draft = draft.copy(windowEndHour = (draft.windowEndHour - 1).coerceAtLeast(1)) },
                onInc = { draft = draft.copy(windowEndHour = (draft.windowEndHour + 1).coerceAtMost(24)) }
            )
        }

        ZmailSectionCard(title = "网络、电量与并发") {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("仅在 Wi-Fi（非计费网络）下自动续期", style = MaterialTheme.typography.bodyMedium, color = colors.inkPrimary, modifier = Modifier.weight(1f))
                Switch(
                    checked = draft.requireWifi,
                    onCheckedChange = { draft = draft.copy(requireWifi = it) },
                    colors = zmailSwitchColors()
                )
            }
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("仅在充电时自动续期", style = MaterialTheme.typography.bodyMedium, color = colors.inkPrimary, modifier = Modifier.weight(1f))
                Switch(
                    checked = draft.requireCharging,
                    onCheckedChange = { draft = draft.copy(requireCharging = it) },
                    colors = zmailSwitchColors()
                )
            }
            StepperRow(
                label = "分批大小",
                valueText = "${draft.batchSize} 个/批",
                onDec = { draft = draft.copy(batchSize = (draft.batchSize - 5).coerceAtLeast(5)) },
                onInc = { draft = draft.copy(batchSize = (draft.batchSize + 5).coerceAtMost(100)) }
            )
            StepperRow(
                label = "并发上限",
                valueText = "${draft.maxConcurrency}",
                onDec = { draft = draft.copy(maxConcurrency = (draft.maxConcurrency - 1).coerceAtLeast(1)) },
                onInc = { draft = draft.copy(maxConcurrency = (draft.maxConcurrency + 1).coerceAtMost(8)) }
            )
        }

        Button(
            onClick = { onSave(draft) },
            shape = RoundedCornerShape(999.dp),
            colors = ButtonDefaults.buttonColors(containerColor = colors.primary, contentColor = colors.onPrimary),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
        ) {
            Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("保存策略并立即生效", style = MaterialTheme.typography.labelLarge)
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun StepperRow(
    label: String,
    valueText: String,
    onDec: () -> Unit,
    onInc: () -> Unit
) {
    val colors = ZmailTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = colors.inkPrimary, modifier = Modifier.weight(1f))
        OutlinedButton(
            onClick = onDec,
            shape = RoundedCornerShape(999.dp),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
            modifier = Modifier.heightIn(min = 32.dp)
        ) { Text("−") }
        Text(
            text = valueText,
            style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
            color = colors.primary,
            modifier = Modifier.padding(horizontal = 12.dp)
        )
        OutlinedButton(
            onClick = onInc,
            shape = RoundedCornerShape(999.dp),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
            modifier = Modifier.heightIn(min = 32.dp)
        ) { Text("+") }
    }
}

private val TOKEN_DATE_TIME_FMT = DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.ROOT)

private fun formatShortDateTime(epochMs: Long): String =
    TOKEN_DATE_TIME_FMT.format(Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()))
