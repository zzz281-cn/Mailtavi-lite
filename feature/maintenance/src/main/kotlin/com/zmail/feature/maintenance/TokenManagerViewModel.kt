package com.zmail.feature.maintenance

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.cachedIn
import com.zmail.core.model.TokenBatchJobStatus
import com.zmail.core.model.TokenBatchRunMode
import com.zmail.core.model.TokenHistoryRange
import com.zmail.core.model.TokenRefreshSource
import com.zmail.core.model.TokenRefreshTrigger
import com.zmail.core.model.TokenRenewalPolicy
import com.zmail.core.model.TokenRenewalSettings
import com.zmail.core.storage.AccountEntity
import com.zmail.core.storage.AppPreferences
import com.zmail.core.storage.TokenBatchJobEntity
import com.zmail.core.storage.TokenHistoryDailyBucket
import com.zmail.core.storage.TokenHistoryListItem
import com.zmail.core.storage.TokenHistoryStats
import com.zmail.core.storage.TokenRefreshHistoryEntity
import com.zmail.core.storage.TokenSummaryCounts
import com.zmail.core.storage.ZmailDatabase
import com.zmail.core.sync.TokenBatchEnqueueResult
import com.zmail.core.sync.TokenBatchRunner
import com.zmail.core.sync.TokenRefreshCoordinator
import com.zmail.core.sync.TokenRefreshForegroundService
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.ZoneId
import javax.inject.Inject

enum class TokenAccountFilter(val displayName: String, val sqlMode: String) {
    ALL("全部", "ALL"),
    HEALTHY("健康", "HEALTHY"),
    EXPIRING("临期", "EXPIRING"),
    UNKNOWN("未知", "UNKNOWN"),
    FAILED("失败", "FAILED"),
    NEEDS_AUTH("需授权", "NEEDS_AUTH"),
    DISABLED("已停用", "DISABLED")
}

enum class TokenHistoryOutcomeFilter(val displayName: String, val sqlMode: String?) {
    ALL("全部", null),
    SUCCESS("成功", "SUCCESS"),
    FAILED("失败", "FAILED"),
    AUTH_INVALID("需授权", "AUTH_INVALID"),
    SKIPPED("跳过", "SKIPPED")
}

@HiltViewModel
class TokenManagerViewModel @Inject constructor(
    private val database: ZmailDatabase,
    private val appPreferences: AppPreferences,
    private val tokenRefreshCoordinator: TokenRefreshCoordinator,
    private val tokenBatchRunner: TokenBatchRunner
) : ViewModel() {

    val settings: StateFlow<TokenRenewalSettings> = appPreferences.settingsFlow
        .map { it.toTokenRenewalSettings() }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), TokenRenewalSettings())

    private val _filter = MutableStateFlow(TokenAccountFilter.ALL)
    val filter: StateFlow<TokenAccountFilter> = _filter.asStateFlow()

    private val _search = MutableStateFlow("")
    val search: StateFlow<String> = _search.asStateFlow()

    private val _selectionMode = MutableStateFlow(false)
    val selectionMode: StateFlow<Boolean> = _selectionMode.asStateFlow()

    private val _selectedIds = MutableStateFlow<Set<Long>>(emptySet())
    val selectedIds: StateFlow<Set<Long>> = _selectedIds.asStateFlow()

    private val _historyRange = MutableStateFlow(TokenHistoryRange.DAYS_30)
    val historyRange: StateFlow<TokenHistoryRange> = _historyRange.asStateFlow()

    private val _historyFilter = MutableStateFlow(TokenHistoryOutcomeFilter.ALL)
    val historyFilter: StateFlow<TokenHistoryOutcomeFilter> = _historyFilter.asStateFlow()

    private val _historySearch = MutableStateFlow("")
    val historySearch: StateFlow<String> = _historySearch.asStateFlow()

    private val _busySingleIds = MutableStateFlow<Set<Long>>(emptySet())
    val busySingleIds: StateFlow<Set<Long>> = _busySingleIds.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    val activeAndPausedJobs: StateFlow<List<TokenBatchJobEntity>> = tokenBatchRunner.observeActiveAndPausedJobs()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val latestFinishedJob: StateFlow<TokenBatchJobEntity?> = tokenBatchRunner.observeLatestFinishedJob()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val latestJob: StateFlow<TokenBatchJobEntity?> = tokenBatchRunner.observeLatestJob()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    @OptIn(ExperimentalCoroutinesApi::class)
    val summaryCounts: StateFlow<TokenSummaryCounts> = settings
        .flatMapLatest { s ->
            val threshold = System.currentTimeMillis() + s.leadDays * TokenRenewalPolicy.DAY_MS
            database.accountDao().observeTokenSummaryCounts(threshold)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), TokenSummaryCounts())

    @OptIn(ExperimentalCoroutinesApi::class)
    val pagedAccounts: Flow<PagingData<AccountEntity>> = combine(_filter, _search, settings) { f, q, s ->
        Triple(f, q.trim(), s.leadDays)
    }.distinctUntilChanged().flatMapLatest { (f, q, leadDays) ->
        val threshold = System.currentTimeMillis() + leadDays * TokenRenewalPolicy.DAY_MS
        Pager(PagingConfig(pageSize = 30, enablePlaceholders = false)) {
            database.accountDao().pagingTokenAccounts(f.sqlMode, threshold, q)
        }.flow
    }.cachedIn(viewModelScope)

    @OptIn(ExperimentalCoroutinesApi::class)
    val historyStats: StateFlow<TokenHistoryStats> = _historyRange
        .flatMapLatest { range ->
            val since = System.currentTimeMillis() - range.days * TokenRenewalPolicy.DAY_MS
            database.tokenRefreshHistoryDao().observeStatsSince(since)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), TokenHistoryStats())

    @OptIn(ExperimentalCoroutinesApi::class)
    val historyDailyTrend: StateFlow<List<TokenHistoryDailyBucket>> = _historyRange
        .flatMapLatest { range ->
            val now = System.currentTimeMillis()
            val since = now - range.days * TokenRenewalPolicy.DAY_MS
            val tzOffsetMs = ZoneId.systemDefault().rules.getOffset(java.time.Instant.ofEpochMilli(now)).totalSeconds * 1000L
            database.tokenRefreshHistoryDao().observeDailyTrendSince(since, tzOffsetMs)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    @OptIn(ExperimentalCoroutinesApi::class)
    val pagedHistory: Flow<PagingData<TokenHistoryListItem>> = combine(
        _historyRange,
        _historyFilter,
        _historySearch
    ) { range, filter, q ->
        Triple(range, filter, q.trim())
    }.distinctUntilChanged().flatMapLatest { (range, filter, q) ->
        val since = System.currentTimeMillis() - range.days * TokenRenewalPolicy.DAY_MS
        Pager(PagingConfig(pageSize = 30, enablePlaceholders = false)) {
            database.tokenRefreshHistoryDao().pagingHistory(since, filter.sqlMode, q)
        }.flow
    }.cachedIn(viewModelScope)

    init {
        viewModelScope.launch {
            runCatching { tokenBatchRunner.recoverInterruptedJobs() }
            runCatching { tokenRefreshCoordinator.pruneExpiredHistory() }
        }
    }

    fun observeAccountHistory(accountId: Long): Flow<List<TokenRefreshHistoryEntity>> =
        database.tokenRefreshHistoryDao().observeRecentForAccount(accountId, limit = 5)

    fun setFilter(filter: TokenAccountFilter) {
        _filter.value = filter
    }

    fun setSearch(query: String) {
        _search.value = query
    }

    fun setHistoryRange(range: TokenHistoryRange) {
        _historyRange.value = range
    }

    fun setHistoryFilter(filter: TokenHistoryOutcomeFilter) {
        _historyFilter.value = filter
    }

    fun setHistorySearch(query: String) {
        _historySearch.value = query
    }

    fun toggleSelectionMode() {
        val next = !_selectionMode.value
        _selectionMode.value = next
        if (!next) _selectedIds.value = emptySet()
    }

    fun toggleSelect(accountId: Long) {
        val cur = _selectedIds.value.toMutableSet()
        if (!cur.add(accountId)) cur.remove(accountId)
        _selectedIds.value = cur
        if (cur.isNotEmpty()) _selectionMode.value = true
    }

    fun clearSelection() {
        _selectedIds.value = emptySet()
        _selectionMode.value = false
    }

    fun toggleAutoRenew(accountId: Long, enabled: Boolean) {
        viewModelScope.launch {
            database.accountDao().setAutoRenew(accountId, enabled)
            tokenRefreshCoordinator.recalculateAccountSchedule(accountId)
            _message.value = if (enabled) "已开启自动续期" else "已关闭自动续期"
        }
    }

    fun batchSetAutoRenew(enabled: Boolean) {
        val ids = _selectedIds.value.toList()
        if (ids.isEmpty()) return
        viewModelScope.launch {
            var updated = 0
            ids.chunked(500).forEach { chunk ->
                updated += database.accountDao().batchSetAutoRenew(chunk, enabled)
            }
            tokenRefreshCoordinator.recalculateAllSchedules()
            clearSelection()
            _message.value = if (enabled) {
                "已为 $updated 个 Outlook 账号开启自动续期"
            } else {
                "已为 $updated 个 Outlook 账号关闭自动续期"
            }
        }
    }

    fun refreshSingle(accountId: Long) {
        if (accountId in _busySingleIds.value) return
        _busySingleIds.value = _busySingleIds.value + accountId
        viewModelScope.launch {
            try {
                val report = tokenRefreshCoordinator.refreshSingleAccount(
                    accountId = accountId,
                    origin = TokenRefreshSource.TOKEN_MANAGER,
                    trigger = TokenRefreshTrigger.MANUAL_SINGLE
                )
                _message.value = when {
                    !report.success -> "${report.email.ifBlank { "账号" }}：${report.outcomeCode.displayName}（${report.error ?: "请稍后重试"}）"
                    report.rotated -> "${report.email} 刷新成功，已轮换新 Refresh Token"
                    else -> "${report.email} 验证有效（未轮换，预计到期锚点保持不变）"
                }
            } finally {
                _busySingleIds.value = _busySingleIds.value - accountId
            }
        }
    }

    fun startBatchJob(
        context: Context,
        mode: TokenBatchRunMode,
        explicitIds: List<Long>? = null
    ) {
        val trigger = when (mode) {
            TokenBatchRunMode.ALL -> TokenRefreshTrigger.MANUAL_ALL
            TokenBatchRunMode.SELECTED -> TokenRefreshTrigger.MANUAL_SELECTED
            TokenBatchRunMode.EXPIRING -> TokenRefreshTrigger.MANUAL_EXPIRING
            TokenBatchRunMode.SINGLE -> TokenRefreshTrigger.MANUAL_SINGLE
            TokenBatchRunMode.RETRY_FAILED -> TokenRefreshTrigger.MANUAL_RETRY_FAILED
        }
        viewModelScope.launch {
            when (val res = tokenBatchRunner.createOrReuseJob(mode, trigger, explicitIds)) {
                is TokenBatchEnqueueResult.Created -> {
                    if (tokenBatchRunner.hasAnyRunningInProcess()) {
                        tokenBatchRunner.pauseJob(res.jobId)
                        _message.value = "已有任务运行中，新任务 #${res.jobId}（${res.total} 个）已保存为暂停，完成后可继续"
                    } else {
                        TokenRefreshForegroundService.startJob(context, res.jobId, TokenRefreshSource.TOKEN_MANAGER)
                        _message.value = "已启动${mode.displayName}（共 ${res.total} 个账号）"
                    }
                    if (mode == TokenBatchRunMode.SELECTED) clearSelection()
                }
                is TokenBatchEnqueueResult.Reused -> {
                    if (tokenBatchRunner.isJobRunningInProcess(res.jobId)) {
                        _message.value = "相同${mode.displayName}任务 #${res.jobId} 正在运行中（共 ${res.total} 个），请勿重复启动"
                    } else if (res.status == TokenBatchJobStatus.PAUSED.name) {
                        _message.value = "已有相同已暂停任务 #${res.jobId}（共 ${res.total} 个），请在任务卡片中点击「继续」或「取消」"
                    } else {
                        TokenRefreshForegroundService.startJob(context, res.jobId, TokenRefreshSource.TOKEN_MANAGER)
                        _message.value = "已继续${mode.displayName}任务 #${res.jobId}（共 ${res.total} 个）"
                    }
                    if (mode == TokenBatchRunMode.SELECTED) clearSelection()
                }
                TokenBatchEnqueueResult.Empty -> {
                    _message.value = when (mode) {
                        TokenBatchRunMode.EXPIRING -> "当前没有符合临期/未知规则的候选账号"
                        TokenBatchRunMode.RETRY_FAILED -> "当前没有需要重试的失败账号"
                        TokenBatchRunMode.SELECTED -> "请先选择要续期的账号"
                        else -> "当前没有可续期的 Outlook 账号"
                    }
                }
            }
        }
    }

    fun pauseJob(context: Context, jobId: Long) {
        viewModelScope.launch {
            TokenRefreshForegroundService.pause(context, jobId)
            tokenBatchRunner.pauseJob(jobId)
            _message.value = "已暂停批量续期任务"
        }
    }

    fun resumeJob(context: Context, jobId: Long) {
        viewModelScope.launch {
            if (tokenBatchRunner.hasAnyRunningInProcess() && !tokenBatchRunner.isJobRunningInProcess(jobId)) {
                _message.value = "当前已有另一批量任务运行中，请先暂停或等待完成"
                return@launch
            }
            val resumed = tokenBatchRunner.prepareResumeJob(jobId)
            if (resumed) {
                TokenRefreshForegroundService.startJob(context, jobId, TokenRefreshSource.TOKEN_MANAGER)
                _message.value = "已继续执行剩余账号"
            } else {
                _message.value = "任务无法恢复或没有待处理的剩余账号"
            }
        }
    }

    fun cancelJob(context: Context, jobId: Long) {
        viewModelScope.launch {
            TokenRefreshForegroundService.cancel(context, jobId)
            tokenBatchRunner.cancelJob(jobId)
            _message.value = "已取消批量续期任务"
        }
    }

    fun saveSettings(newSettings: TokenRenewalSettings) {
        viewModelScope.launch {
            val norm = newSettings.normalized()
            appPreferences.saveTokenRenewalSettings(norm)
            tokenRefreshCoordinator.recalculateAllSchedules(norm)
            _message.value = "已保存 Token 续期策略并重新计算计划时间"
        }
    }

    fun pruneHistoryNow() {
        viewModelScope.launch {
            val removed = tokenRefreshCoordinator.pruneExpiredHistory()
            _message.value = if (removed > 0) "已清理 $removed 条超过 180 天的历史记录" else "没有超过 180 天的旧记录"
        }
    }

    fun consumeMessage() {
        _message.value = null
    }
}
