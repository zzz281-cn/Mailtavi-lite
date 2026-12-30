package com.zmail.feature.accounts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.room.withTransaction
import com.zmail.core.model.AccountCredentials
import com.zmail.core.model.AccountStatus
import com.zmail.core.model.ConnectionTestResult
import com.zmail.core.model.FolderRole
import com.zmail.core.model.MailAccount
import com.zmail.core.model.MailProtocol
import com.zmail.core.model.PreferredChannel
import com.zmail.core.model.ProviderPreset
import com.zmail.core.model.SecretType
import com.zmail.core.model.SyncTier
import com.zmail.core.model.TokenBatchJobStatus
import com.zmail.core.model.TokenBatchRunMode
import com.zmail.core.model.TokenHealthState
import com.zmail.core.model.TokenRefreshSource
import com.zmail.core.model.TokenRefreshTrigger
import com.zmail.core.model.TokenRenewalPolicy
import com.zmail.core.network.ProxyTemplateResolver
import com.zmail.core.storage.AccountAliasEntity
import com.zmail.core.storage.AccountCategoryCounts
import com.zmail.core.storage.AccountEntity
import com.zmail.core.storage.AccountTagCrossRef
import com.zmail.core.storage.AppPreferences
import com.zmail.core.storage.FolderEntity
import com.zmail.core.storage.GroupEntity
import com.zmail.core.storage.GroupWithCount
import com.zmail.core.storage.ProviderCountItem
import com.zmail.core.storage.QueryPages
import com.zmail.core.storage.SecretRepository
import com.zmail.core.storage.TagEntity
import com.zmail.core.storage.TagWithCount
import com.zmail.core.storage.ZmailDatabase
import com.zmail.core.storage.cachedPagesByQuery
import com.zmail.core.sync.BackupCoordinator
import com.zmail.core.sync.BatchAccountImporter
import com.zmail.core.sync.BatchImportSummary
import com.zmail.core.sync.BatchSyncProgress
import com.zmail.core.sync.HybridMailBackend
import com.zmail.core.sync.MailServerProbeResult
import com.zmail.core.sync.TieredSyncCoordinator
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class AddAccountRequest(
    val email: String,
    val displayName: String = "",
    val password: String = "",
    val preset: ProviderPreset,
    val protocol: MailProtocol = if (preset == ProviderPreset.OUTLOOK) MailProtocol.OUTLOOK_GRAPH else MailProtocol.IMAP_SMTP,
    val imapHost: String = preset.imapHost,
    val imapPort: Int = preset.imapPort,
    val imapUseTls: Boolean = preset.imapUseTls,
    val smtpHost: String = preset.smtpHost,
    val smtpPort: Int = preset.smtpPort,
    val smtpUseTls: Boolean = preset.smtpUseTls,
    val groupId: Long = 1L,
    val tier: SyncTier = SyncTier.P0_PINNED,
    val proxyOverride: String? = null,
    val clientId: String = "",
    val refreshToken: String = "",
    val preferredChannel: PreferredChannel = PreferredChannel.AUTO
)

data class EditLoginRequest(
    val groupId: Long,
    val sortOrder: Int,
    val disabled: Boolean,
    val alerts: Boolean,
    val tagIds: Set<Long>,
    val remarks: String,
    val aliases: String,
    val scopeMode: String,
    val accountId: Long,
    val email: String,
    val displayName: String,
    val preset: ProviderPreset,
    val protocol: MailProtocol,
    val newPassword: String = "",
    val newRefreshToken: String = "",
    val clientId: String = "",
    val preferredChannel: PreferredChannel = PreferredChannel.AUTO,
    val imapHost: String,
    val imapPort: Int,
    val imapUseTls: Boolean,
    val smtpHost: String,
    val smtpPort: Int,
    val smtpUseTls: Boolean,
    val proxyOverride: String? = null
)

enum class AccountStatusFilter(val displayName: String, val sqlMode: String?) {
    ALL("全部状态", null),
    ACTIVE("正常", "ACTIVE"),
    ISSUES("全部异常", "ISSUES"),
    AUTH_EXPIRED("授权失效", "AUTH_EXPIRED"),
    NEEDS_AUTH("需重新授权", "NEEDS_AUTH"),
    ERROR("连接异常", "ERROR"),
    EXPIRING("Token 临期≤7天", "EXPIRING"),
    UNKNOWN_EXPIRY("到期未知", "UNKNOWN_EXPIRY"),
    DISABLED("已停用", "DISABLED")
}

enum class ProxyFilter(val displayName: String, val sqlMode: String?) {
    ALL("全部路由", null),
    CUSTOM("独立代理", "CUSTOM"),
    DEFAULT("默认/继承", "DEFAULT")
}

enum class AccountSortMode(val displayName: String, val sqlMode: String) {
    CUSTOM("自定义排序", "CUSTOM"),
    TIER("层级优先", "TIER"),
    UNREAD("未读优先", "UNREAD"),
    LAST_SYNC("最近同步", "LAST_SYNC"),
    EXPIRING("临期优先", "EXPIRING"),
    EMAIL("邮箱 A-Z", "EMAIL")
}

data class AccountsFilter(
    val groupId: Long? = null,
    val tier: SyncTier? = null,
    val statusFilter: AccountStatusFilter = AccountStatusFilter.ALL,
    val providerPreset: String? = null,
    val proxyFilter: ProxyFilter = ProxyFilter.ALL,
    val tagId: Long? = null,
    val search: String = "",
    val sortMode: AccountSortMode = AccountSortMode.TIER
) {
    val advancedFilterCount: Int
        get() = listOfNotNull(
            groupId,
            tagId,
            providerPreset,
            proxyFilter.takeIf { it != ProxyFilter.ALL },
            tier.takeIf { it == SyncTier.P2_DORMANT },
            statusFilter.takeIf { it != AccountStatusFilter.ALL && it != AccountStatusFilter.ISSUES }
        ).size

    val hasAnyFilter: Boolean
        get() = search.isNotBlank() ||
            groupId != null ||
            tier != null ||
            statusFilter != AccountStatusFilter.ALL ||
            providerPreset != null ||
            proxyFilter != ProxyFilter.ALL ||
            tagId != null
}

@HiltViewModel
class AccountsViewModel @Inject constructor(
    private val database: ZmailDatabase,
    private val secretRepository: SecretRepository,
    private val refreshCoordinator: com.zmail.core.sync.TokenRefreshCoordinator,
    private val tokenBatchRunner: com.zmail.core.sync.TokenBatchRunner,
    private val batchImporter: BatchAccountImporter,
    private val syncCoordinator: TieredSyncCoordinator,
    private val backupCoordinator: BackupCoordinator,
    private val appPreferences: AppPreferences
) : ViewModel() {

    val requiresPinForSecretExport: StateFlow<Boolean> = appPreferences.settingsFlow
        .map { it.appLockEnabled }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(0, 0), true)

    val cloudTranslationBlockedIds: StateFlow<Set<Long>> = appPreferences.settingsFlow
        .map { it.translationCloudBlockedAccountIds }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    fun setAccountCloudTranslationBlocked(accountId: Long, blocked: Boolean) {
        viewModelScope.launch {
            appPreferences.setAccountCloudTranslationBlocked(accountId, blocked)
            _message.value = if (blocked) "已禁止该账号使用云端 AI 翻译" else "已允许该账号在确认后使用云端 AI 翻译"
        }
    }

    private val _filter = MutableStateFlow(AccountsFilter())
    val filter: StateFlow<AccountsFilter> = _filter.asStateFlow()

    private val _selectedIds = MutableStateFlow<Set<Long>>(emptySet())
    val selectedIds: StateFlow<Set<Long>> = _selectedIds.asStateFlow()

    private val _selectionMode = MutableStateFlow(false)
    val selectionMode: StateFlow<Boolean> = _selectionMode.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    val tags: StateFlow<List<TagEntity>> = database.tagDao()
        .observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val accountTagsByAccountId: StateFlow<Map<Long, List<TagEntity>>> = combine(
        tags,
        database.tagDao().observeAllCrossRefs()
    ) { allTags, refs ->
        val tagMap = allTags.associateBy { it.id }
        refs.groupBy { it.accountId }
            .mapValues { (_, list) ->
                list.mapNotNull { tagMap[it.tagId] }.sortedBy { it.name.lowercase() }
            }
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    private val _batchProgress = MutableStateFlow<BatchSyncProgress?>(null)
    val batchProgress: StateFlow<BatchSyncProgress?> = _batchProgress.asStateFlow()

    private val _testResult = MutableStateFlow<ConnectionTestResult?>(null)
    val testResult: StateFlow<ConnectionTestResult?> = _testResult.asStateFlow()

    private val _isTestingConnection = MutableStateFlow(false)
    val isTestingConnection: StateFlow<Boolean> = _isTestingConnection.asStateFlow()

    private val _isProbingServer = MutableStateFlow(false)
    val isProbingServer: StateFlow<Boolean> = _isProbingServer.asStateFlow()

    val groups: StateFlow<List<GroupWithCount>> = database.groupDao()
        .observeGroupsWithCounts()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val tagsWithCounts: StateFlow<List<TagWithCount>> = database.tagDao()
        .observeAllWithCounts()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val categoryCounts: StateFlow<AccountCategoryCounts?> = database.accountDao()
        .observeCategoryCounts()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val providerCounts: StateFlow<List<ProviderCountItem>> = database.accountDao()
        .observeProviderCounts()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // Calculate the cutoff when opening the filter, even if the app has been running for days.
    val expiringCount: Flow<Int> = flow {
        emitAll(database.accountDao().observeExpiringOutlookCount(System.currentTimeMillis() + EXPIRING_WINDOW_MS))
    }

    val needsReauthCount: Flow<Int> = database.accountDao().observeNeedsReauthCount()

    internal var returnPosition: LibraryPosition? = null

    internal val accountPages = accountQueries(_filter, groups)
        .cachedPagesByQuery { (f, expandedIds) ->
            Pager(PagingConfig(pageSize = 40, enablePlaceholders = false)) {
                database.accountDao().pagingAccounts(
                    hasGroupFilter = f.groupId != null,
                    groupIds = expandedIds.ifEmpty { listOf(-1L) },
                    syncTier = f.tier?.name,
                    statusMode = f.statusFilter.sqlMode,
                    expiringBeforeUtc = System.currentTimeMillis() + EXPIRING_WINDOW_MS,
                    providerPreset = f.providerPreset,
                    proxyFilter = f.proxyFilter.sqlMode,
                    tagId = f.tagId,
                    search = f.search,
                    sortMode = f.sortMode.sqlMode
                )
            }.flow
        }
        .stateIn(viewModelScope, SharingStarted.Lazily, QueryPages())

    // Only read the full set of matching IDs while the bulk toolbar is active.
    @OptIn(ExperimentalCoroutinesApi::class)
    internal val selectionCandidates = combine(_selectionMode, accountPages) { selecting, pages ->
        pages.query.takeIf { selecting }
    }.distinctUntilChanged().flatMapLatest { request ->
        if (request == null) return@flatMapLatest flowOf(null)
        val (f, groupIds) = request
        database.accountDao().observeMatchingIds(
            hasGroupFilter = f.groupId != null,
            groupIds = groupIds.ifEmpty { listOf(-1L) },
            syncTier = f.tier?.name,
            statusMode = f.statusFilter.sqlMode,
            expiringBeforeUtc = System.currentTimeMillis() + EXPIRING_WINDOW_MS,
            providerPreset = f.providerPreset,
            proxyFilter = f.proxyFilter.sqlMode,
            tagId = f.tagId,
            search = f.search
        ).map { AccountMatches(request, it.toSet()) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(0, 0), null)

    fun validateProxyTemplate(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        return runCatching {
            ProxyTemplateResolver.resolveProxyUrl("test@example.com", trimmed, emptyList(), null)
        }.exceptionOrNull()?.message
    }

    fun selectQuickViewAll() {
        _filter.value = _filter.value.copy(tier = null, statusFilter = AccountStatusFilter.ALL)
        clearSelection()
    }

    fun selectQuickViewTier(tier: SyncTier) {
        val cur = _filter.value
        val nextTier = if (cur.tier == tier && cur.statusFilter == AccountStatusFilter.ALL) null else tier
        _filter.value = cur.copy(tier = nextTier, statusFilter = AccountStatusFilter.ALL)
        clearSelection()
    }

    fun selectQuickViewIssues() {
        val cur = _filter.value
        val nextStatus = if (cur.statusFilter == AccountStatusFilter.ISSUES && cur.tier == null) {
            AccountStatusFilter.ALL
        } else {
            AccountStatusFilter.ISSUES
        }
        _filter.value = cur.copy(tier = null, statusFilter = nextStatus)
        clearSelection()
    }

    fun setGroupFilter(groupId: Long?) {
        _filter.value = _filter.value.copy(groupId = groupId)
        clearSelection()
    }

    fun setTierFilter(tier: SyncTier?) {
        _filter.value = _filter.value.copy(tier = tier)
        clearSelection()
    }

    fun setStatusFilter(statusFilter: AccountStatusFilter) {
        _filter.value = _filter.value.copy(statusFilter = statusFilter)
        clearSelection()
    }

    fun setProviderFilter(providerPreset: String?) {
        _filter.value = _filter.value.copy(providerPreset = providerPreset)
        clearSelection()
    }

    fun setProxyFilter(proxyFilter: ProxyFilter) {
        _filter.value = _filter.value.copy(proxyFilter = proxyFilter)
        clearSelection()
    }

    fun setSortMode(sortMode: AccountSortMode) {
        _filter.value = _filter.value.copy(sortMode = sortMode)
    }

    fun setTagFilter(tagId: Long?) {
        _filter.value = _filter.value.copy(tagId = tagId)
        clearSelection()
    }

    fun resetAllFilters() {
        _filter.value = AccountsFilter(sortMode = _filter.value.sortMode)
        clearSelection()
    }

    fun createTag(name: String, colorHex: String = "#2563EB") {
        val clean = name.trim()
        if (clean.isEmpty()) return
        val normalizedColor = colorHex.trim().ifBlank { "#2563EB" }
        viewModelScope.launch {
            val id = database.tagDao().insertIgnore(TagEntity(name = clean, colorHex = normalizedColor))
            _message.value = if (id == -1L) "标签已存在：$clean" else "已创建标签：$clean"
        }
    }

    fun updateTag(tagId: Long, name: String, colorHex: String) {
        val clean = name.trim()
        if (clean.isEmpty()) return
        val normalizedColor = colorHex.trim().ifBlank { "#2563EB" }
        viewModelScope.launch {
            val existing = database.tagDao().getByName(clean)
            if (existing != null && existing.id != tagId) {
                _message.value = "标签已存在：$clean"
                return@launch
            }
            database.tagDao().updateTag(tagId, clean, normalizedColor)
            _message.value = "已更新标签：$clean"
        }
    }

    fun deleteTag(tagId: Long) {
        viewModelScope.launch {
            database.tagDao().deleteById(tagId)
            if (_filter.value.tagId == tagId) _filter.value = _filter.value.copy(tagId = null)
            _message.value = "已删除标签"
        }
    }

    fun batchApplyTag(tagId: Long, add: Boolean) {
        val ids = _selectedIds.value.toList()
        if (ids.isEmpty()) return
        viewModelScope.launch {
            val tagDao = database.tagDao()
            database.withTransaction {
                for (accId in ids) {
                    if (add) tagDao.addAccountTag(AccountTagCrossRef(accId, tagId))
                    else tagDao.removeAccountTag(accId, tagId)
                }
            }
            _message.value = if (add) "已为 ${ids.size} 个账号添加标签" else "已移除 ${ids.size} 个账号的标签"
            clearSelection()
        }
    }

    suspend fun loadAccountAliasesAndRemarks(accountId: Long): Pair<String, List<String>> {
        val acc = database.accountDao().getById(accountId)
        val aliases = database.aliasDao().getForAccount(accountId).map { it.aliasEmail }
        return (acc?.remarks.orEmpty()) to aliases
    }

    fun saveAccountAliasesAndRemarks(
        accountId: Long,
        remarks: String,
        aliasesMultiline: String,
        groupId: Long? = null,
        selectedTagIds: Set<Long>? = null
    ) {
        viewModelScope.launch {
            val acc = database.accountDao().getById(accountId) ?: return@launch
            database.withTransaction {
                val targetGroupId = if (groupId != null && database.groupDao().getById(groupId) != null) groupId else acc.groupId
                database.accountDao().update(
                    acc.copy(
                        groupId = targetGroupId,
                        remarks = remarks.trim(),
                        updatedAt = System.currentTimeMillis()
                    )
                )
                val aliasDao = database.aliasDao()
                aliasDao.deleteForAccount(accountId)
                AccountAliases.normalize(aliasesMultiline)
                    .forEach { alias ->
                        aliasDao.insertIgnore(AccountAliasEntity(accountId = accountId, aliasEmail = alias))
                    }
                if (selectedTagIds != null) {
                    val tagDao = database.tagDao()
                    val previous = tagDao.getTagIdsForAccount(accountId).toSet()
                    (previous - selectedTagIds).forEach { tagDao.removeAccountTag(accountId, it) }
                    (selectedTagIds - previous).forEach { tagDao.addAccountTag(AccountTagCrossRef(accountId, it)) }
                }
            }
            _message.value = "已保存别名、标签与备注"
        }
    }

    suspend fun exportSelectedText(includeSecrets: Boolean, pin: String? = null): BackupCoordinator.AccountTextExportResult {
        val ids = _selectedIds.value.toList()
        check(ids.isNotEmpty()) { "请先选择邮箱" }
        return backupCoordinator.exportAccountsAsTextDetailed(ids, includeSecrets, pin)
    }

    suspend fun shareSummary(id: Long): String {
        val email = database.accountDao().getById(id)?.email ?: return ""
        return database.messageDao().recentInbox(id).joinToString("\n", prefix = "$email\n") {
            "${it.fromAddr} · ${it.subject}"
        }
    }

    fun history(id: Long) = database.outboxDao().forwardHistory(id)
    suspend fun tagIds(id: Long) = database.tagDao().getTagIdsForAccount(id).toSet()

    fun toggleRenewal(id: Long, enable: Boolean) {
        viewModelScope.launch {
            database.accountDao().setAutoRenew(id, enable)
            refreshCoordinator.recalculateAccountSchedule(id)
            _message.value = if (enable) "已加入自动续期，需本人确认的授权仍需重新登录" else "已移出自动续期"
        }
    }

    fun batchSetAutoRenew(enable: Boolean) {
        val ids = _selectedIds.value.toList()
        if (ids.isEmpty()) return
        viewModelScope.launch {
            var count = 0
            ids.chunked(500).forEach { chunk ->
                count += database.accountDao().batchSetAutoRenew(chunk, enable)
            }
            refreshCoordinator.recalculateAllSchedules()
            clearSelection()
            _message.value = if (count == 0) {
                "所选账号中没有 Outlook OAuth 账号"
            } else if (enable) {
                "已为 $count 个 Outlook 账号开启自动续期"
            } else {
                "已为 $count 个 Outlook 账号关闭自动续期"
            }
        }
    }

    fun batchRefreshSelectedTokens(context: android.content.Context) {
        val ids = _selectedIds.value.toList()
        if (ids.isEmpty()) return
        clearSelection()
        viewModelScope.launch {
            val outlookIds = ids.chunked(500).flatMap { chunk ->
                database.accountDao().getByIds(chunk)
                    .filter { it.protocol == MailProtocol.OUTLOOK_GRAPH.name && it.status != AccountStatus.DISABLED.name }
                    .map { it.id }
            }
            if (outlookIds.isEmpty()) {
                _message.value = "所选账号中没有可续期的 Outlook 账号"
                return@launch
            }
            when (
                val res = tokenBatchRunner.createOrReuseJob(
                    mode = TokenBatchRunMode.SELECTED,
                    trigger = TokenRefreshTrigger.MANUAL_SELECTED,
                    explicitAccountIds = outlookIds
                )
            ) {
                is com.zmail.core.sync.TokenBatchEnqueueResult.Created -> {
                    if (tokenBatchRunner.hasAnyRunningInProcess()) {
                        tokenBatchRunner.pauseJob(res.jobId)
                        _message.value = "已有批量任务运行中，新任务 #${res.jobId} 已保存为暂停，请在维护 → Token 管理中继续"
                    } else {
                        com.zmail.core.sync.TokenRefreshForegroundService.startJob(
                            context, res.jobId, TokenRefreshSource.ACCOUNTS_LIBRARY
                        )
                        _message.value = "已启动批量续期 ${res.total} 个 Outlook Token"
                    }
                }
                is com.zmail.core.sync.TokenBatchEnqueueResult.Reused -> {
                    if (tokenBatchRunner.isJobRunningInProcess(res.jobId)) {
                        _message.value = "相同批量任务 #${res.jobId} 正在运行中"
                    } else if (res.status == TokenBatchJobStatus.PAUSED.name) {
                        _message.value = "已有相同已暂停任务 #${res.jobId}，请在维护 → Token 管理中继续或取消"
                    } else {
                        com.zmail.core.sync.TokenRefreshForegroundService.startJob(
                            context, res.jobId, TokenRefreshSource.ACCOUNTS_LIBRARY
                        )
                        _message.value = "已继续批量续期任务 #${res.jobId}（共 ${res.total} 个）"
                    }
                }
                com.zmail.core.sync.TokenBatchEnqueueResult.Empty -> {
                    _message.value = "没有可续期的 Outlook 账号"
                }
            }
        }
    }

    fun refreshSingleToken(accountId: Long) {
        viewModelScope.launch {
            val report = refreshCoordinator.refreshSingleAccount(
                accountId = accountId,
                origin = TokenRefreshSource.ACCOUNTS_LIBRARY,
                trigger = TokenRefreshTrigger.MANUAL_SINGLE
            )
            _message.value = when {
                !report.success -> "${report.email.ifBlank { "账号" }} 续期失败：${report.outcomeCode.displayName}"
                report.rotated -> "${report.email} 续期成功（已轮换新 RT）"
                else -> "${report.email} 验证有效（未轮换）"
            }
        }
    }

    fun changeEnabled(id: Long, enable: Boolean) {
        viewModelScope.launch {
            database.accountDao().batchUpdateStatus(listOf(id), if (enable) "ACTIVE" else "DISABLED")
            _message.value = if (enable) "邮箱已启用" else "邮箱已停用"
        }
    }

    fun deleteOne(id: Long) {
        viewModelScope.launch {
            syncCoordinator.deleteAccountsWithCleanup(listOf(id))
            clearSelection()
            _message.value = "已删除本地邮箱"
        }
    }

    fun setSearch(query: String) {
        if (query.trim() != _filter.value.search.trim()) clearSelection()
        _filter.value = _filter.value.copy(search = query)
    }

    fun toggleSelectionMode() {
        val next = !_selectionMode.value
        _selectionMode.value = next
        if (!next) _selectedIds.value = emptySet()
    }

    fun toggleSelect(id: Long) {
        val cur = _selectedIds.value.toMutableSet()
        if (!cur.add(id)) cur.remove(id)
        _selectedIds.value = cur
        if (cur.isNotEmpty()) _selectionMode.value = true
    }

    fun selectAll(ids: Collection<Long>) {
        if (ids.isEmpty()) return
        _selectedIds.value = ids.toSet()
        _selectionMode.value = true
    }

    fun clearSelection() {
        _selectedIds.value = emptySet()
        _selectionMode.value = false
    }

    fun batchUpdateTier(tier: SyncTier) {
        val ids = _selectedIds.value.toList()
        if (ids.isEmpty()) return
        viewModelScope.launch {
            ids.chunked(500).forEach { chunk ->
                database.accountDao().batchUpdateTier(chunk, tier.name)
            }
            _message.value = "已将 ${ids.size} 个账号切换为 ${tier.displayName}"
            clearSelection()
        }
    }

    fun batchMoveToGroup(groupId: Long) {
        val ids = _selectedIds.value.toList()
        if (ids.isEmpty()) return
        viewModelScope.launch {
            ids.chunked(500).forEach { chunk ->
                database.accountDao().batchUpdateGroup(chunk, groupId)
            }
            _message.value = "已移动 ${ids.size} 个账号"
            clearSelection()
        }
    }

    fun batchSetProxy(proxyUrl: String?) {
        val ids = _selectedIds.value.toList()
        if (ids.isEmpty()) return
        val err = validateProxyTemplate(proxyUrl)
        if (err != null) {
            _message.value = "代理格式无效：$err"
            return
        }
        viewModelScope.launch {
            val normalized = proxyUrl?.trim()?.takeIf { it.isNotEmpty() }
            ids.chunked(500).forEach { chunk ->
                database.accountDao().batchUpdateProxy(chunk, normalized)
            }
            _message.value = if (normalized == null) {
                "已清除 ${ids.size} 个账号的独立代理"
            } else {
                "已更新 ${ids.size} 个账号的代理"
            }
            clearSelection()
        }
    }

    fun batchSetStatus(status: AccountStatus) {
        val ids = _selectedIds.value.toList()
        if (ids.isEmpty()) return
        viewModelScope.launch {
            ids.chunked(500).forEach { chunk ->
                database.accountDao().batchUpdateStatus(chunk, status.name)
            }
            _message.value = "已更新 ${ids.size} 个账号状态为 ${status.displayName}"
            clearSelection()
        }
    }

    fun batchDelete() {
        val ids = _selectedIds.value.toList()
        if (ids.isEmpty()) return
        viewModelScope.launch {
            syncCoordinator.deleteAccountsWithCleanup(ids)
            _message.value = "已删除 ${ids.size} 个账号"
            clearSelection()
        }
    }

    private var batchSyncJob: Job? = null

    fun batchSyncSelected() {
        val ids = _selectedIds.value.toList()
        if (ids.isEmpty()) return
        clearSelection()
        batchSyncJob?.cancel()
        batchSyncJob = viewModelScope.launch {
            try {
                syncCoordinator.syncAccountsBatch(ids).collect { progress ->
                    _batchProgress.value = progress
                    if (progress.completed == progress.total) _message.value = progress.summary("已选邮箱")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _batchProgress.value = null
                _message.value = "批量同步中断，请稍后重试"
            }
        }
    }

    fun cancelBatchSync() {
        batchSyncJob?.cancel()
        batchSyncJob = null
        _batchProgress.value = null
        _message.value = "已取消批量拉信"
    }

    fun syncSingleAccount(accountId: Long) {
        viewModelScope.launch {
            val report = syncCoordinator.syncAccount(accountId)
            _message.value = if (report.success) {
                "${report.email} 同步成功（新增 ${report.newMessages} 封）"
            } else {
                "${report.email} 同步失败：${report.error ?: "未知错误"}"
            }
        }
    }

    fun validateAddRequest(req: AddAccountRequest): String? {
        val cleanEmail = req.email.trim().lowercase()
        val domain = cleanEmail.substringAfter('@', "")
        if (cleanEmail.isEmpty() || '@' !in cleanEmail || '.' !in domain || ' ' in cleanEmail) {
            return "请输入有效的邮箱地址"
        }
        val proxyErr = validateProxyTemplate(req.proxyOverride)
        if (proxyErr != null) {
            return "代理格式无效：$proxyErr"
        }
        if (req.protocol == MailProtocol.OUTLOOK_GRAPH) {
            if (req.refreshToken.trim().isEmpty()) {
                return "请输入 Outlook Refresh Token，或切换至「浏览器 OAuth 授权」"
            }
        } else {
            val cleanPw = req.preset.normalizeCredential(req.password)
            if (cleanPw.isEmpty()) {
                return "请输入${req.preset.credentialLabel}"
            }
            if (req.imapHost.trim().isEmpty()) {
                return "请填写 IMAP 服务器地址"
            }
            if (req.imapPort !in 1..65535) {
                return "IMAP 端口需在 1–65535 范围内"
            }
            if (req.smtpPort !in 1..65535) {
                return "SMTP 端口需在 1–65535 范围内"
            }
        }
        return null
    }

    fun testSingleConnection(req: AddAccountRequest) {
        if (_isTestingConnection.value) return
        val validationErr = validateAddRequest(req)
        if (validationErr != null) {
            _testResult.value = ConnectionTestResult(false, validationErr)
            return
        }
        _testResult.value = null
        _isTestingConnection.value = true
        viewModelScope.launch {
            val cleanEmail = req.email.trim().lowercase()
            val isOutlook = req.protocol == MailProtocol.OUTLOOK_GRAPH
            val cleanPassword = if (isOutlook) req.password.trim().ifEmpty { null } else req.preset.normalizeCredential(req.password)
            val resolvedClientId = if (isOutlook) req.clientId.trim().ifBlank { DEFAULT_OUTLOOK_CLIENT_ID } else null
            val resolvedRt = if (isOutlook) req.refreshToken.trim() else null
            val resolvedSmtpHost = req.smtpHost.trim().ifBlank {
                if (req.imapHost.isNotBlank()) req.imapHost.trim().replaceFirst("imap.", "smtp.") else req.preset.smtpHost
            }
            val draftAccount = MailAccount(
                id = 0L,
                groupId = req.groupId,
                email = cleanEmail,
                displayName = req.displayName.trim().ifBlank { cleanEmail.substringBefore('@') },
                providerPreset = req.preset.id,
                protocol = req.protocol,
                syncTier = req.tier,
                status = AccountStatus.ACTIVE,
                proxyUrlOverride = req.proxyOverride?.trim()?.takeIf { it.isNotEmpty() },
                imapHost = if (isOutlook) ProviderPreset.OUTLOOK.imapHost else req.imapHost.trim(),
                imapPort = if (isOutlook) ProviderPreset.OUTLOOK.imapPort else req.imapPort,
                imapUseTls = if (isOutlook) ProviderPreset.OUTLOOK.imapUseTls else req.imapUseTls,
                smtpHost = if (isOutlook) ProviderPreset.OUTLOOK.smtpHost else resolvedSmtpHost,
                smtpPort = if (isOutlook) ProviderPreset.OUTLOOK.smtpPort else req.smtpPort,
                smtpUseTls = if (isOutlook) ProviderPreset.OUTLOOK.smtpUseTls else req.smtpUseTls,
                clientId = resolvedClientId,
                preferredChannel = req.preferredChannel
            )
            try {
                val result = syncCoordinator.testConnection(
                    account = draftAccount,
                    credentials = AccountCredentials(
                        email = cleanEmail,
                        password = cleanPassword,
                        refreshToken = resolvedRt,
                        clientId = resolvedClientId
                    ),
                    groupId = req.groupId
                )
                _testResult.value = result
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _testResult.value = ConnectionTestResult(false, e.message ?: "连接测试失败")
            } finally {
                _isTestingConnection.value = false
            }
        }
    }

    fun clearTestResult() {
        _testResult.value = null
    }

    fun probeServer(
        email: String,
        proxyOverride: String?,
        groupId: Long,
        onResult: (MailServerProbeResult) -> Unit
    ) {
        if (_isProbingServer.value) return
        val proxyErr = validateProxyTemplate(proxyOverride)
        if (proxyErr != null) {
            onResult(MailServerProbeResult(false, message = "代理格式无效：$proxyErr"))
            return
        }
        _isProbingServer.value = true
        viewModelScope.launch {
            try {
                val res = syncCoordinator.probeCustomMailServer(
                    email = email,
                    proxyOverride = proxyOverride?.trim()?.takeIf { it.isNotEmpty() },
                    groupId = groupId
                )
                onResult(res)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onResult(MailServerProbeResult(false, message = e.message ?: "自动探测失败"))
            } finally {
                _isProbingServer.value = false
            }
        }
    }

    suspend fun loadAccountForLoginEdit(accountId: Long): AccountEntity? =
        database.accountDao().getById(accountId)

    suspend fun loadAccountSecretsForEdit(accountId: Long): Pair<String, String> {
        val pw = runCatching { secretRepository.getSecret(accountId, SecretType.PASSWORD).orEmpty() }.getOrDefault("")
        val rt = runCatching { secretRepository.getSecret(accountId, SecretType.REFRESH_TOKEN).orEmpty() }.getOrDefault("")
        return pw to rt
    }

    private fun validateEditLoginRequest(req: EditLoginRequest): String? {
        if (req.sortOrder < 0) return "排序值必须是非负整数"
        AccountAliases.invalidLine(req.aliases)?.let { return "第 ${it} 行别名格式有误" }
        val proxyErr = validateProxyTemplate(req.proxyOverride)
        if (proxyErr != null) return "代理格式无效：$proxyErr"
        if (req.protocol != MailProtocol.OUTLOOK_GRAPH) {
            if (req.imapHost.trim().isEmpty()) return "请填写 IMAP 服务器地址"
            if (req.imapPort !in 1..65535) return "IMAP 端口需在 1–65535 范围内"
            if (req.smtpPort !in 1..65535) return "SMTP 端口需在 1–65535 范围内"
        }
        return null
    }

    fun testExistingAccountLogin(req: EditLoginRequest) {
        if (_isTestingConnection.value) return
        val validationErr = validateEditLoginRequest(req)
        if (validationErr != null) {
            _testResult.value = ConnectionTestResult(false, validationErr)
            return
        }
        _testResult.value = null
        _isTestingConnection.value = true
        viewModelScope.launch {
            try {
                val existing = database.accountDao().getById(req.accountId)
                if (existing == null) {
                    _testResult.value = ConnectionTestResult(false, "账号不存在")
                    return@launch
                }
                val savedCreds = secretRepository.loadCredentials(existing)
                val isOutlook = req.protocol == MailProtocol.OUTLOOK_GRAPH
                val resolvedClientId = if (isOutlook) {
                    req.clientId.trim().ifBlank { existing.clientId ?: DEFAULT_OUTLOOK_CLIENT_ID }
                } else null
                val resolvedRt = if (isOutlook) {
                    req.newRefreshToken.trim().ifEmpty { savedCreds.refreshToken.orEmpty() }
                } else null
                val resolvedPw = if (isOutlook) {
                    req.newPassword.trim().ifEmpty { savedCreds.password }
                } else {
                    if (req.newPassword.isNotBlank()) req.preset.normalizeCredential(req.newPassword)
                    else savedCreds.password
                }
                val resolvedSmtpHost = req.smtpHost.trim().ifBlank {
                    if (req.imapHost.isNotBlank()) req.imapHost.trim().replaceFirst("imap.", "smtp.") else req.preset.smtpHost
                }
                val draftAccount = MailAccount(
                    id = 0L, // Use req.preferredChannel directly without reading stale DB column
                    groupId = req.groupId,
                    email = existing.email,
                    displayName = req.displayName.trim().ifBlank { existing.displayName },
                    providerPreset = req.preset.id,
                    protocol = req.protocol,
                    syncTier = runCatching { SyncTier.valueOf(existing.syncTier) }.getOrDefault(SyncTier.P1_ACTIVE),
                    status = AccountStatus.ACTIVE,
                    proxyUrlOverride = req.proxyOverride?.trim()?.takeIf { it.isNotEmpty() },
                    imapHost = if (isOutlook) ProviderPreset.OUTLOOK.imapHost else req.imapHost.trim(),
                    imapPort = if (isOutlook) ProviderPreset.OUTLOOK.imapPort else req.imapPort,
                    imapUseTls = if (isOutlook) ProviderPreset.OUTLOOK.imapUseTls else req.imapUseTls,
                    smtpHost = if (isOutlook) ProviderPreset.OUTLOOK.smtpHost else resolvedSmtpHost,
                    smtpPort = if (isOutlook) ProviderPreset.OUTLOOK.smtpPort else req.smtpPort,
                    smtpUseTls = if (isOutlook) ProviderPreset.OUTLOOK.smtpUseTls else req.smtpUseTls,
                    clientId = resolvedClientId,
                    preferredChannel = req.preferredChannel,
                    scopeMode = req.scopeMode
                )
                val result = syncCoordinator.testConnection(
                    account = draftAccount,
                    credentials = AccountCredentials(
                        email = existing.email,
                        password = resolvedPw,
                        refreshToken = resolvedRt,
                        clientId = resolvedClientId,
                        accessToken = if (isOutlook && req.newRefreshToken.isBlank()) savedCreds.accessToken else null
                    ),
                    groupId = req.groupId
                )
                _testResult.value = result
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _testResult.value = ConnectionTestResult(false, e.message ?: "连接测试失败")
            } finally {
                _isTestingConnection.value = false
            }
        }
    }

    fun updateAccountLogin(
        req: EditLoginRequest,
        onSuccess: () -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        val validationErr = validateEditLoginRequest(req)
        if (validationErr != null) {
            onError(validationErr)
            return
        }
        viewModelScope.launch {
            val existing = database.accountDao().getById(req.accountId)
            if (existing == null) {
                onError("账号不存在")
                return@launch
            }
            val now = System.currentTimeMillis()
            val isOutlook = req.protocol == MailProtocol.OUTLOOK_GRAPH
            val resolvedClientId = if (isOutlook) {
                req.clientId.trim().ifBlank { existing.clientId ?: DEFAULT_OUTLOOK_CLIENT_ID }
            } else existing.clientId
            val resolvedImapHost = if (isOutlook) existing.imapHost else req.imapHost.trim()
            val resolvedSmtpHost = if (isOutlook) existing.smtpHost else req.smtpHost.trim().ifBlank {
                if (resolvedImapHost.isNotBlank()) resolvedImapHost.replaceFirst("imap.", "smtp.") else req.preset.smtpHost
            }
            val existingRt = if (isOutlook) {
                runCatching { secretRepository.getSecret(existing.id, SecretType.REFRESH_TOKEN).orEmpty() }.getOrDefault("")
            } else ""
            val existingPw = runCatching { secretRepository.getSecret(existing.id, SecretType.PASSWORD).orEmpty() }.getOrDefault("")
            val newRtProvided = isOutlook && req.newRefreshToken.trim().let { it.isNotEmpty() && it != existingRt }
            val newPwProvided = req.newPassword.trim().let { it.isNotEmpty() && it != existingPw }
            val reset = newRtProvided || newPwProvided || req.scopeMode != existing.scopeMode ||
                resolvedClientId != existing.clientId || req.preferredChannel.name != existing.preferredChannel
            val saved = try {
                database.withTransaction {
                    val current = database.accountDao().getById(req.accountId) ?: return@withTransaction false
                    if (database.groupDao().getById(req.groupId) == null) return@withTransaction false
                    database.accountDao().update(
                        current.copy(
                            groupId = req.groupId,
                            sortOrder = req.sortOrder,
                            mailAlerts = req.alerts,
                            remarks = req.remarks.trim(),
                            scopeMode = req.scopeMode,
                            lastScopeMode = if (reset) "FULL" else current.lastScopeMode,
                            displayName = req.displayName.trim().ifBlank { existing.displayName },
                            imapHost = resolvedImapHost,
                            imapPort = if (isOutlook) existing.imapPort else req.imapPort,
                            imapUseTls = if (isOutlook) existing.imapUseTls else req.imapUseTls,
                            smtpHost = resolvedSmtpHost,
                            smtpPort = if (isOutlook) existing.smtpPort else req.smtpPort,
                            smtpUseTls = if (isOutlook) existing.smtpUseTls else req.smtpUseTls,
                            proxyUrlOverride = req.proxyOverride?.trim()?.takeIf { it.isNotEmpty() },
                            clientId = resolvedClientId,
                            preferredChannel = if (isOutlook) req.preferredChannel.name else existing.preferredChannel,
                            status = when {
                                req.disabled -> AccountStatus.DISABLED.name
                                current.status == "DISABLED" || reset -> "ACTIVE"
                                else -> current.status
                            },
                            lastSyncError = if (reset) null else current.lastSyncError,
                            rtExpiresAt = if (newRtProvided) now + HybridMailBackend.DEFAULT_RT_LIFETIME_MS else current.rtExpiresAt,
                            accessTokenExpiresAt = if (reset) null else current.accessTokenExpiresAt,
                            needsReauth = if (newRtProvided) false else current.needsReauth,
                            consecutiveFailures = if (newRtProvided) 0 else current.consecutiveFailures,
                            nextRetryAt = if (newRtProvided) null else current.nextRetryAt,
                            lastRefreshOutcome = if (newRtProvided) null else current.lastRefreshOutcome,
                            updatedAt = now
                        )
                    )
                    val tagDao = database.tagDao()
                    val previous = tagDao.getTagIdsForAccount(req.accountId).toSet()
                    (previous - req.tagIds).forEach { tagDao.removeAccountTag(req.accountId, it) }
                    (req.tagIds - previous).forEach { tagDao.addAccountTag(AccountTagCrossRef(req.accountId, it)) }
                    database.aliasDao().deleteForAccount(req.accountId)
                    AccountAliases.normalize(req.aliases).forEach {
                        database.aliasDao().insertIgnore(AccountAliasEntity(accountId = req.accountId, aliasEmail = it))
                    }
                    if (isOutlook) {
                        if (newRtProvided) {
                            secretRepository.putSecret(existing.id, SecretType.REFRESH_TOKEN, req.newRefreshToken.trim())
                        }
                        if (newPwProvided) {
                            secretRepository.putSecret(existing.id, SecretType.PASSWORD, req.newPassword.trim())
                        }
                    } else if (newPwProvided) {
                        secretRepository.putSecret(
                            existing.id,
                            SecretType.PASSWORD,
                            req.preset.normalizeCredential(req.newPassword)
                        )
                    }
                    true
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                onError("未能保存更改，请检查分组与标签后重试")
                return@launch
            }
            if (!saved) {
                onError("邮箱或分组已变化，请重新打开编辑页")
                return@launch
            }
            if (req.sortOrder != existing.sortOrder) setSortMode(AccountSortMode.CUSTOM)
            if (req.disabled) clearSelection()
            onSuccess()
            _message.value = if (isOutlook && newRtProvided && !req.disabled) {
                val result = refreshCoordinator.refreshSingleAccount(req.accountId)
                if (result.success) "已保存，授权验证通过" else "已保存，授权验证失败，请检查登录设置"
            } else "邮箱设置已保存"
        }
    }

    fun addSingleAccount(
        req: AddAccountRequest,
        onSuccess: () -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        val validationErr = validateAddRequest(req)
        if (validationErr != null) {
            onError(validationErr)
            return
        }
        viewModelScope.launch {
            val cleanEmail = req.email.trim().lowercase()
            val isOutlook = req.protocol == MailProtocol.OUTLOOK_GRAPH
            val now = System.currentTimeMillis()
            val resolvedClientId = if (isOutlook) req.clientId.trim().ifBlank { DEFAULT_OUTLOOK_CLIENT_ID } else null
            val resolvedImapHost = if (isOutlook) ProviderPreset.OUTLOOK.imapHost else req.imapHost.trim()
            val resolvedImapPort = if (isOutlook) ProviderPreset.OUTLOOK.imapPort else req.imapPort
            val resolvedImapUseTls = if (isOutlook) ProviderPreset.OUTLOOK.imapUseTls else req.imapUseTls
            val resolvedSmtpHost = if (isOutlook) ProviderPreset.OUTLOOK.smtpHost else req.smtpHost.trim().ifBlank {
                if (resolvedImapHost.isNotBlank()) resolvedImapHost.replaceFirst("imap.", "smtp.") else req.preset.smtpHost
            }
            val resolvedSmtpPort = if (isOutlook) ProviderPreset.OUTLOOK.smtpPort else req.smtpPort
            val resolvedSmtpUseTls = if (isOutlook) ProviderPreset.OUTLOOK.smtpUseTls else req.smtpUseTls

            val entity = AccountEntity(
                groupId = req.groupId,
                email = cleanEmail,
                displayName = req.displayName.trim().ifBlank { cleanEmail.substringBefore('@') },
                providerPreset = req.preset.id,
                protocol = req.protocol.name,
                syncTier = req.tier.name,
                status = AccountStatus.ACTIVE.name,
                proxyUrlOverride = req.proxyOverride?.trim()?.takeIf { it.isNotEmpty() },
                imapHost = resolvedImapHost,
                imapPort = resolvedImapPort,
                imapUseTls = resolvedImapUseTls,
                smtpHost = resolvedSmtpHost,
                smtpPort = resolvedSmtpPort,
                smtpUseTls = resolvedSmtpUseTls,
                clientId = resolvedClientId,
                preferredChannel = if (isOutlook) req.preferredChannel.name else PreferredChannel.AUTO.name,
                rtExpiresAt = if (isOutlook) now + HybridMailBackend.DEFAULT_RT_LIFETIME_MS else null
            )
            val added = try {
                database.withTransaction {
                    val id = database.accountDao().insertIgnore(entity)
                    if (id <= 0L) return@withTransaction false
                    if (isOutlook) {
                        secretRepository.putSecret(id, SecretType.REFRESH_TOKEN, req.refreshToken.trim())
                        val optionalPw = req.password.trim()
                        if (optionalPw.isNotEmpty()) {
                            secretRepository.putSecret(id, SecretType.PASSWORD, optionalPw)
                        }
                    } else {
                        secretRepository.putSecret(id, SecretType.PASSWORD, req.preset.normalizeCredential(req.password))
                    }
                    database.folderDao().insertIgnore(
                        FolderEntity(
                            accountId = id,
                            remoteName = "INBOX",
                            displayName = "收件箱",
                            role = FolderRole.INBOX.name
                        )
                    )
                    true
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                onError("无法保存邮箱，请检查分组和设备存储后重试")
                return@launch
            }
            if (!added) {
                onError("该邮箱已存在：$cleanEmail")
                return@launch
            }
            _message.value = "已添加账号：$cleanEmail"
            onSuccess()
        }
    }

    fun importBatch(
        rawText: String,
        groupId: Long,
        tier: SyncTier,
        proxyOverride: String?,
        delimiter: String = "----",
        onDone: (BatchImportSummary) -> Unit
    ) {
        if (rawText.isBlank()) {
            _message.value = "请先粘贴账号列表或选择导入文件"
            return
        }
        val proxyErr = validateProxyTemplate(proxyOverride)
        if (proxyErr != null) {
            _message.value = "代理格式无效：$proxyErr"
            return
        }
        viewModelScope.launch {
            val summary = batchImporter.importLines(rawText, groupId, tier, proxyOverride, delimiter)
            _message.value = "导入成功 ${summary.importedCount}，重复跳过 ${summary.skippedDuplicateCount}，格式错误 ${summary.errors.size}"
            onDone(summary)
        }
    }

    fun createGroup(name: String, parentId: Long?, proxyUrl: String?) {
        val clean = name.trim()
        if (clean.isEmpty()) return
        val proxyErr = validateProxyTemplate(proxyUrl)
        if (proxyErr != null) {
            _message.value = "分组代理格式无效：$proxyErr"
            return
        }
        viewModelScope.launch {
            database.groupDao().insert(
                GroupEntity(
                    parentId = parentId,
                    name = clean,
                    proxyUrl = proxyUrl?.trim()?.takeIf { it.isNotEmpty() }
                )
            )
            _message.value = "已创建分组：$clean"
        }
    }

    fun groupMembers(groupId: Long) = database.accountDao().observeGroupMembers(groupId)

    fun moveMembers(sourceId: Long, destinationId: Long, ids: Set<Long>) {
        if (sourceId == destinationId || ids.isEmpty()) return
        viewModelScope.launch {
            val moved = database.withTransaction {
                if (database.groupDao().getById(destinationId) == null) return@withTransaction 0
                ids.chunked(500).sumOf { database.accountDao().moveGroupMembers(sourceId, destinationId, it) }
            }
            clearSelection()
            _message.value = if (moved == ids.size) "已移动 $moved 个邮箱" else "分组已变化，实际移动 $moved 个邮箱"
        }
    }

    fun updateGroup(groupId: Long, name: String, proxyUrl: String?) {
        val proxyErr = validateProxyTemplate(proxyUrl)
        if (proxyErr != null) {
            _message.value = "分组代理格式无效：$proxyErr"
            return
        }
        viewModelScope.launch {
            val existing = database.groupDao().getById(groupId) ?: return@launch
            val clean = proxyUrl?.trim()?.takeIf { it.isNotEmpty() }
            database.groupDao().update(existing.copy(name = name.trim(), proxyUrl = clean))
            _message.value = "已更新分组「${name.trim()}」"
        }
    }

    fun deleteGroup(groupId: Long) {
        if (groupId == 1L) return
        viewModelScope.launch {
            database.withTransaction {
                database.groupDao().detachChildren(groupId)
                database.groupDao().deleteNonDefault(groupId)
            }
            if (_filter.value.groupId == groupId) {
                _filter.value = _filter.value.copy(groupId = null)
            }
            _message.value = "已删除分组（所属账号移回默认分组，子分组提升为顶层）"
        }
    }

    fun dismissBatchProgress() {
        _batchProgress.value = null
    }

    fun consumeMessage() {
        _message.value = null
    }

    companion object {
        const val EXPIRING_WINDOW_MS = 7L * 24 * 60 * 60 * 1000L
        const val DEFAULT_OUTLOOK_CLIENT_ID = "24d9a0ed-8787-4584-883c-2fd79308940a"
    }
}
