package com.zmail.feature.accounts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.cachedIn
import androidx.room.withTransaction
import com.zmail.core.model.AccountCredentials
import com.zmail.core.model.AccountStatus
import com.zmail.core.model.ConnectionTestResult
import com.zmail.core.model.FolderRole
import com.zmail.core.model.MailAccount
import com.zmail.core.model.MailProtocol
import com.zmail.core.model.ProviderPreset
import com.zmail.core.model.SecretType
import com.zmail.core.model.SyncTier
import com.zmail.core.network.ProxyTemplateResolver
import com.zmail.core.storage.AccountAliasEntity
import com.zmail.core.storage.AccountCategoryCounts
import com.zmail.core.storage.AccountEntity
import com.zmail.core.storage.AccountTagCrossRef
import com.zmail.core.storage.FolderEntity
import com.zmail.core.storage.GroupEntity
import com.zmail.core.storage.GroupWithCount
import com.zmail.core.storage.ProviderCountItem
import com.zmail.core.storage.SecretRepository
import com.zmail.core.storage.TagEntity
import com.zmail.core.storage.TagWithCount
import com.zmail.core.storage.ZmailDatabase
import com.zmail.core.sync.BackupCoordinator
import com.zmail.core.sync.BatchAccountImporter
import com.zmail.core.sync.BatchImportSummary
import com.zmail.core.sync.BatchSyncProgress
import com.zmail.core.sync.TieredSyncCoordinator
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class AccountStatusFilter(val displayName: String, val sqlMode: String?) {
    ALL("全部状态", null),
    ACTIVE("正常", "ACTIVE"),
    ISSUES("全部异常", "ISSUES"),
    AUTH_EXPIRED("授权失效", "AUTH_EXPIRED"),
    ERROR("连接异常", "ERROR"),
    EXPIRING("Token 临期≤7天", "EXPIRING"),
    DISABLED("已停用", "DISABLED")
}

enum class ProxyFilter(val displayName: String, val sqlMode: String?) {
    ALL("全部路由", null),
    CUSTOM("独立代理", "CUSTOM"),
    DEFAULT("默认/继承", "DEFAULT")
}

enum class AccountSortMode(val displayName: String, val sqlMode: String) {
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
    private val batchImporter: BatchAccountImporter,
    private val syncCoordinator: TieredSyncCoordinator,
    private val backupCoordinator: BackupCoordinator
) : ViewModel() {

    private val _filter = MutableStateFlow(AccountsFilter())
    val filter: StateFlow<AccountsFilter> = _filter.asStateFlow()

    private val _selectedIds = MutableStateFlow<Set<Long>>(emptySet())
    val selectedIds: StateFlow<Set<Long>> = _selectedIds.asStateFlow()

    private val _selectionMode = MutableStateFlow(false)
    val selectionMode: StateFlow<Boolean> = _selectionMode.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private val _batchProgress = MutableStateFlow<BatchSyncProgress?>(null)
    val batchProgress: StateFlow<BatchSyncProgress?> = _batchProgress.asStateFlow()

    private val _testResult = MutableStateFlow<ConnectionTestResult?>(null)
    val testResult: StateFlow<ConnectionTestResult?> = _testResult.asStateFlow()

    val groups: StateFlow<List<GroupWithCount>> = database.groupDao()
        .observeGroupsWithCounts()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val tags: StateFlow<List<TagEntity>> = database.tagDao()
        .observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val tagsWithCounts: StateFlow<List<TagWithCount>> = database.tagDao()
        .observeAllWithCounts()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val categoryCounts: StateFlow<AccountCategoryCounts> = database.accountDao()
        .observeCategoryCounts()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AccountCategoryCounts())

    val providerCounts: StateFlow<List<ProviderCountItem>> = database.accountDao()
        .observeProviderCounts()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val expiringCount: StateFlow<Int> = database.accountDao()
        .observeExpiringOutlookCount(System.currentTimeMillis() + EXPIRING_WINDOW_MS)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    val totalCount: StateFlow<Int> = database.accountDao()
        .observeTotalCount()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    @OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
    val accountsPaging: Flow<PagingData<com.zmail.core.storage.AccountListItem>> = combine(
        _filter,
        _filter.map { it.search.trim() }.debounce(250L).distinctUntilChanged(),
        groups
    ) { f, debouncedSearch, allGroups ->
        val expandedIds = f.groupId?.let { expandDescendantGroupIds(it, allGroups) }.orEmpty()
        Triple(f.copy(search = debouncedSearch), f.groupId != null, expandedIds)
    }
        .distinctUntilChanged()
        .flatMapLatest { (f, hasGroupFilter, expandedIds) ->
            Pager(PagingConfig(pageSize = 40, enablePlaceholders = false)) {
                database.accountDao().pagingAccounts(
                    hasGroupFilter = hasGroupFilter,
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
        .cachedIn(viewModelScope)

    private fun validateProxyTemplate(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        return runCatching {
            ProxyTemplateResolver.resolveProxyUrl("test@example.com", trimmed, emptyList(), null)
        }.exceptionOrNull()?.message
    }

    private fun expandDescendantGroupIds(rootId: Long, allGroups: List<GroupWithCount>): List<Long> {
        val childrenByParent = allGroups.groupBy { it.parentId }
        val result = mutableListOf<Long>()
        val visited = mutableSetOf<Long>()
        val queue = ArrayDeque<Long>()
        queue.add(rootId)
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            if (!visited.add(current)) continue
            result += current
            childrenByParent[current]?.forEach { child ->
                if (child.id !in visited) queue.add(child.id)
            }
        }
        return result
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

    fun createTag(name: String) {
        val clean = name.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            database.tagDao().insertIgnore(TagEntity(name = clean))
            _message.value = "已创建标签：$clean"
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

    fun saveAccountAliasesAndRemarks(accountId: Long, remarks: String, aliasesMultiline: String) {
        viewModelScope.launch {
            val acc = database.accountDao().getById(accountId) ?: return@launch
            database.withTransaction {
                database.accountDao().update(acc.copy(remarks = remarks.trim(), updatedAt = System.currentTimeMillis()))
                val aliasDao = database.aliasDao()
                aliasDao.deleteForAccount(accountId)
                aliasesMultiline.lineSequence()
                    .map { it.trim().lowercase() }
                    .filter { '@' in it }
                    .distinct()
                    .forEach { alias ->
                        aliasDao.insertIgnore(AccountAliasEntity(accountId = accountId, aliasEmail = alias))
                    }
            }
            _message.value = "已更新别名与备注"
        }
    }

    fun exportSelectedText(includeSecrets: Boolean, onReady: (String) -> Unit) {
        val ids = _selectedIds.value.toList()
        if (ids.isEmpty()) return
        viewModelScope.launch {
            val text = backupCoordinator.exportAccountsAsText(ids, includeSecrets)
            onReady(text)
        }
    }

    fun setSearch(query: String) {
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
            syncCoordinator.syncAccountsBatch(ids).collect { progress ->
                _batchProgress.value = progress
                if (progress.completed >= progress.total) {
                    _message.value = "批量拉信完成：成功 ${progress.succeeded}，失败 ${progress.failed}"
                }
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

    fun testSingleConnection(
        email: String,
        password: String,
        preset: ProviderPreset,
        imapHost: String,
        imapPort: Int,
        useTls: Boolean,
        groupId: Long,
        proxyOverride: String?
    ) {
        _testResult.value = null
        viewModelScope.launch {
            val draftAccount = MailAccount(
                id = 0L,
                groupId = groupId,
                email = email.trim(),
                displayName = email.substringBefore('@'),
                providerPreset = preset.id,
                protocol = MailProtocol.IMAP_SMTP,
                syncTier = SyncTier.P1_ACTIVE,
                status = AccountStatus.ACTIVE,
                proxyUrlOverride = proxyOverride?.trim()?.takeIf { it.isNotEmpty() },
                imapHost = imapHost.trim(),
                imapPort = imapPort,
                imapUseTls = useTls
            )
            try {
                val result = syncCoordinator.testConnection(
                    account = draftAccount,
                    credentials = AccountCredentials(email = email.trim(), password = password),
                    groupId = groupId
                )
                _testResult.value = result
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _testResult.value = ConnectionTestResult(false, e.message ?: "连接测试失败")
            }
        }
    }

    fun clearTestResult() {
        _testResult.value = null
    }

    fun addSingleAccount(
        email: String,
        password: String,
        preset: ProviderPreset,
        imapHost: String,
        imapPort: Int,
        useTls: Boolean,
        groupId: Long,
        tier: SyncTier,
        proxyOverride: String?,
        smtpHost: String = preset.smtpHost,
        smtpPort: Int = preset.smtpPort,
        smtpUseTls: Boolean = preset.smtpUseTls
    ) {
        viewModelScope.launch {
            val cleanEmail = email.trim().lowercase()
            if (cleanEmail.isEmpty() || '@' !in cleanEmail) {
                _message.value = "请输入有效邮箱地址"
                return@launch
            }
            val proxyErr = validateProxyTemplate(proxyOverride)
            if (proxyErr != null) {
                _message.value = "代理格式无效：$proxyErr"
                return@launch
            }
            val resolvedSmtpHost = smtpHost.trim().ifBlank {
                if (imapHost.isNotBlank()) imapHost.trim().replaceFirst("imap.", "smtp.") else preset.smtpHost
            }
            val entity = AccountEntity(
                groupId = groupId,
                email = cleanEmail,
                displayName = cleanEmail.substringBefore('@'),
                providerPreset = preset.id,
                protocol = MailProtocol.IMAP_SMTP.name,
                syncTier = tier.name,
                status = AccountStatus.ACTIVE.name,
                proxyUrlOverride = proxyOverride?.trim()?.takeIf { it.isNotEmpty() },
                imapHost = imapHost.trim(),
                imapPort = imapPort,
                imapUseTls = useTls,
                smtpHost = resolvedSmtpHost,
                smtpPort = smtpPort,
                smtpUseTls = smtpUseTls
            )
            val id = database.accountDao().insertIgnore(entity)
            if (id <= 0L) {
                _message.value = "该邮箱已存在：$cleanEmail"
                return@launch
            }
            secretRepository.putSecret(id, SecretType.PASSWORD, password)
            database.folderDao().insertIgnore(
                FolderEntity(
                    accountId = id,
                    remoteName = "INBOX",
                    displayName = "收件箱",
                    role = FolderRole.INBOX.name
                )
            )
            _message.value = "已添加账号：$cleanEmail"
        }
    }

    fun importBatch(
        rawText: String,
        groupId: Long,
        tier: SyncTier,
        proxyOverride: String?,
        onDone: (BatchImportSummary) -> Unit
    ) {
        viewModelScope.launch {
            val summary = batchImporter.importLines(rawText, groupId, tier, proxyOverride)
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

    fun updateGroupProxy(groupId: Long, proxyUrl: String?) {
        val proxyErr = validateProxyTemplate(proxyUrl)
        if (proxyErr != null) {
            _message.value = "分组代理格式无效：$proxyErr"
            return
        }
        viewModelScope.launch {
            val existing = database.groupDao().getById(groupId) ?: return@launch
            val clean = proxyUrl?.trim()?.takeIf { it.isNotEmpty() }
            database.groupDao().update(existing.copy(proxyUrl = clean))
            _message.value = if (clean == null) "已清除分组「${existing.name}」代理" else "已更新分组「${existing.name}」代理"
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
    }
}
