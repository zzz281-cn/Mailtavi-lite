package com.zmail.feature.inbox

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.cachedIn
import androidx.room.withTransaction
import com.zmail.core.model.FolderRole
import com.zmail.core.storage.AccountEntity
import com.zmail.core.storage.CjkFtsTokenizer
import com.zmail.core.storage.FolderEntity
import com.zmail.core.storage.GroupEntity
import com.zmail.core.storage.GroupWithCount
import com.zmail.core.storage.MessageListItem
import com.zmail.core.storage.ZmailDatabase
import com.zmail.core.sync.TieredSyncCoordinator
import com.zmail.core.sync.WritebackCoordinator
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class HomeTierFilter(val displayName: String) {
    ALL("全部"),
    PRIMARY("主要邮箱"),
    ACTIVE("活跃邮箱");

    val tierNames: List<String>
        get() = when (this) {
            ALL -> listOf("P0_PINNED", "P1_ACTIVE")
            PRIMARY -> listOf("P0_PINNED")
            ACTIVE -> listOf("P1_ACTIVE")
        }
}

enum class P0QuickFilter(val displayName: String) {
    INBOX("全部"),
    UNREAD("未读"),
    OTP("验证码"),
    STARRED("星标")
}

sealed interface InboxScope {
    data object UnifiedP0 : InboxScope
    data class Group(val groupId: Long, val groupName: String) : InboxScope
    data class Account(val accountId: Long, val email: String, val folderId: Long, val folderName: String,
        val fromLibrary: Boolean = false
    ) : InboxScope
}

internal enum class InboxBackTarget { LIBRARY, UNIFIED }

internal fun InboxScope.backTarget(): InboxBackTarget? = when (this) {
    InboxScope.UnifiedP0 -> null
    is InboxScope.Group -> InboxBackTarget.UNIFIED
    is InboxScope.Account -> if (fromLibrary) InboxBackTarget.LIBRARY else InboxBackTarget.UNIFIED
}

@HiltViewModel
class InboxViewModel @Inject constructor(
    private val database: ZmailDatabase,
    private val syncCoordinator: TieredSyncCoordinator,
    private val writebackCoordinator: WritebackCoordinator
) : ViewModel() {

    private val _scope = MutableStateFlow<InboxScope>(InboxScope.UnifiedP0)
    val scope: StateFlow<InboxScope> = _scope.asStateFlow()

    private val _homeTier = MutableStateFlow(HomeTierFilter.ALL)
    val homeTier: StateFlow<HomeTierFilter> = _homeTier.asStateFlow()

    private val _p0Filter = MutableStateFlow(P0QuickFilter.INBOX)
    val p0Filter: StateFlow<P0QuickFilter> = _p0Filter.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _syncMessage = MutableStateFlow<String?>(null)
    val syncMessage: StateFlow<String?> = _syncMessage.asStateFlow()

    val isSyncing: StateFlow<Boolean> = syncCoordinator.isSyncing

    val pinnedAccounts: StateFlow<List<AccountEntity>> = database.accountDao()
        .observePinnedAccounts()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val activeTierAccounts: StateFlow<List<AccountEntity>> = database.accountDao()
        .observeActiveTierAccounts()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val groups: StateFlow<List<GroupWithCount>> = database.groupDao()
        .observeGroupsWithCounts()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val totalAccounts: StateFlow<Int> = database.accountDao()
        .observeTotalCount()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    @OptIn(ExperimentalCoroutinesApi::class)
    val p0UnreadCount: StateFlow<Int> = _homeTier
        .flatMapLatest { tier -> database.messageDao().observeUnreadCountByTiers(tier.tierNames) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    @OptIn(ExperimentalCoroutinesApi::class)
    val activeAccountFolders: StateFlow<List<FolderEntity>> = _scope
        .flatMapLatest { s ->
            if (s is InboxScope.Account) database.folderDao().observeForAccount(s.accountId)
            else flowOf(emptyList())
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    @OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
    val messages: Flow<PagingData<MessageListItem>> = combine(
        _scope,
        _homeTier,
        _p0Filter,
        _searchQuery.debounce { if (it.isBlank()) 0L else 300L }.distinctUntilChanged(),
        groups
    ) { currentScope, tierFilter, quickFilter, query, allGroups ->
        val expandedGroupIds = if (currentScope is InboxScope.Group) {
            SidebarGroupTreeHelper.expandDescendantIds(currentScope.groupId, allGroups)
        } else emptyList()
        Triple(Triple(currentScope, quickFilter, query), expandedGroupIds, tierFilter)
    }
        .distinctUntilChanged()
        .flatMapLatest { (triple, expandedGroupIds, tierFilter) ->
            val (currentScope, quickFilter, query) = triple
            Pager(PagingConfig(pageSize = 30, enablePlaceholders = false)) {
                val trimmed = query.trim()
                if (trimmed.isNotEmpty()) {
                    val fts = CjkFtsTokenizer.buildFtsQuery(trimmed)
                    if (fts != null) database.messageDao().pagingSearchFts(fts)
                    else database.messageDao().pagingSearchFallback(trimmed)
                } else {
                    when (currentScope) {
                        InboxScope.UnifiedP0 -> when (quickFilter) {
                            P0QuickFilter.INBOX -> database.messageDao().pagingUnifiedInboxByTiers(tierFilter.tierNames)
                            P0QuickFilter.UNREAD -> database.messageDao().pagingUnreadInboxByTiers(tierFilter.tierNames)
                            P0QuickFilter.OTP -> database.messageDao().pagingOtpInboxByTiers(tierFilter.tierNames)
                            P0QuickFilter.STARRED -> database.messageDao().pagingStarredMessages()
                        }
                        is InboxScope.Group -> database.messageDao().pagingGroupInbox(
                            expandedGroupIds.ifEmpty { listOf(currentScope.groupId) }
                        )
                        is InboxScope.Account -> database.messageDao().pagingAccountFolder(
                            currentScope.accountId,
                            currentScope.folderId
                        )
                    }
                }
            }.flow
        }
        .cachedIn(viewModelScope)

    fun selectHomeTier(tier: HomeTierFilter) {
        _homeTier.value = tier
    }

    fun selectP0Filter(filter: P0QuickFilter) {
        _p0Filter.value = filter
    }

    fun selectFolder(folder: FolderEntity) {
        val current = _scope.value as? InboxScope.Account ?: return
        _scope.value = current.copy(folderId = folder.id, folderName = folder.displayName)
    }

    private var openingAccount: kotlinx.coroutines.Job? = null

    fun selectUnifiedP0() {
        openingAccount?.cancel()
        _searchQuery.value = ""
        _scope.value = InboxScope.UnifiedP0
    }

    fun updateGroupTitle(id: Long, name: String) {
        val current = _scope.value as? InboxScope.Group ?: return
        if (current.groupId == id) _scope.value = current.copy(groupName = name)
    }

    fun selectGroup(groupId: Long, groupName: String) {
        openingAccount?.cancel()
        _searchQuery.value = ""
        _scope.value = InboxScope.Group(groupId, groupName)
    }

    fun selectAccount(accountId: Long, email: String, fromLibrary: Boolean = false) {
        openingAccount?.cancel()
        _searchQuery.value = ""
        openingAccount = viewModelScope.launch {
            val folderDao = database.folderDao()
            val inbox = folderDao.getInboxForAccount(accountId)
                ?: folderDao.observeForAccount(accountId).first().firstOrNull()
                ?: run {
                    val id = folderDao.insertIgnore(
                        FolderEntity(
                            accountId = accountId,
                            remoteName = "INBOX",
                            displayName = "收件箱",
                            role = FolderRole.INBOX.name
                        )
                    )
                    if (id > 0L) folderDao.getById(id) else folderDao.getByRemoteName(accountId, "INBOX")
                }
                ?: return@launch
            _scope.value = InboxScope.Account(accountId, email, inbox.id, inbox.displayName, fromLibrary)
        }
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun refresh() {
        viewModelScope.launch {
            when (val current = _scope.value) {
                InboxScope.UnifiedP0 -> {
                    val tier = _homeTier.value
                    val targetIds = when (tier) {
                        HomeTierFilter.PRIMARY -> pinnedAccounts.value.map { it.id }
                        HomeTierFilter.ACTIVE -> activeTierAccounts.value.map { it.id }
                        HomeTierFilter.ALL -> (pinnedAccounts.value + activeTierAccounts.value).map { it.id }
                    }
                    val tierName = when (tier) {
                        HomeTierFilter.PRIMARY -> "主要"
                        HomeTierFilter.ACTIVE -> "活跃"
                        HomeTierFilter.ALL -> "主要/活跃"
                    }
                    val reports = if (targetIds.isEmpty()) emptyList() else syncCoordinator.syncAccounts(targetIds)
                    val ok = reports.count { it.success }
                    val newCount = reports.sumOf { it.newMessages }
                    _syncMessage.value = when {
                        reports.isEmpty() -> "当前没有可同步的${tierName}邮箱"
                        ok == 0 -> "同步失败：0/${reports.size} 个${tierName}邮箱成功"
                        ok < reports.size -> "已同步 $ok/${reports.size} 个${tierName}邮箱（${reports.size - ok} 个失败），新增 $newCount 封邮件"
                        else -> "已同步 $ok/${reports.size} 个${tierName}邮箱，新增 $newCount 封邮件"
                    }
                }
                is InboxScope.Account -> {
                    val report = syncCoordinator.syncAccount(current.accountId, current.folderId)
                    _syncMessage.value = if (report.success) {
                        "已同步 ${report.email}，新增 ${report.newMessages} 封邮件"
                    } else {
                        "同步失败: ${report.error ?: "未知错误"}"
                    }
                }
                is InboxScope.Group -> {
                    syncGroupInternal(current.groupId, current.groupName)
                }
            }
        }
    }

    fun syncGroup(groupId: Long, groupName: String) {
        viewModelScope.launch {
            syncGroupInternal(groupId, groupName)
        }
    }

    private suspend fun syncGroupInternal(groupId: Long, groupName: String) {
        val expandedIds = SidebarGroupTreeHelper.expandDescendantIds(groupId, groups.value)
        val activeAccounts = database.accountDao()
            .getForGroupSync(expandedIds.ifEmpty { listOf(groupId) })
        if (activeAccounts.isEmpty()) {
            _syncMessage.value = "分组「$groupName」暂无活跃账号"
        } else {
            val reports = syncCoordinator.syncAccounts(activeAccounts.map { it.id })
            val ok = reports.count { it.success }
            val newCount = reports.sumOf { it.newMessages }
            _syncMessage.value = "已同步 $ok/${reports.size} 个分组账号，新增 $newCount 封邮件"
        }
    }

    fun createGroup(name: String, parentId: Long? = null) {
        val clean = name.trim()
        if (clean.isEmpty()) {
            _syncMessage.value = "请输入分组名称"
            return
        }
        if (parentId != null && SidebarGroupTreeHelper.depthOf(parentId, groups.value) >= 2) {
            _syncMessage.value = "最多支持三级分组"
            return
        }
        viewModelScope.launch {
            val nextSortOrder = groups.value
                .filter { it.parentId == parentId }
                .maxOfOrNull { it.sortOrder }
                ?.plus(1)
                ?: 0
            database.groupDao().insert(
                GroupEntity(
                    parentId = parentId,
                    name = clean,
                    sortOrder = nextSortOrder
                )
            )
            _syncMessage.value = "已创建分组：$clean"
        }
    }

    fun renameGroup(groupId: Long, newName: String) {
        val clean = newName.trim()
        if (clean.isEmpty()) {
            _syncMessage.value = "分组名称不能为空"
            return
        }
        viewModelScope.launch {
            database.groupDao().rename(groupId, clean)
            val current = _scope.value
            if (current is InboxScope.Group && current.groupId == groupId) {
                _scope.value = current.copy(groupName = clean)
            }
            _syncMessage.value = "已重命名为「$clean」"
        }
    }

    fun deleteGroup(groupId: Long) {
        if (groupId == 1L) return
        viewModelScope.launch {
            database.withTransaction {
                database.groupDao().detachChildren(groupId)
                database.groupDao().deleteNonDefault(groupId)
            }
            val current = _scope.value
            if (current is InboxScope.Group && current.groupId == groupId) {
                _scope.value = InboxScope.UnifiedP0
            }
            _syncMessage.value = "已删除分组（所属账号已移回默认分组）"
        }
    }

    fun moveGroup(groupId: Long, moveUp: Boolean) {
        viewModelScope.launch {
            val all = database.groupDao().getAll()
            val target = all.firstOrNull { it.id == groupId } ?: return@launch
            val siblings = all.filter { it.parentId == target.parentId }.toMutableList()
            val idx = siblings.indexOfFirst { it.id == groupId }
            val swapIdx = if (moveUp) idx - 1 else idx + 1
            if (idx < 0 || swapIdx !in siblings.indices) return@launch
            val tmp = siblings[idx]
            siblings[idx] = siblings[swapIdx]
            siblings[swapIdx] = tmp
            database.withTransaction {
                siblings.forEachIndexed { index, group ->
                    database.groupDao().updateSortOrder(group.id, index)
                }
            }
        }
    }

    fun toggleSeen(accountId: Long, messageId: Long, currentlySeen: Boolean) {
        viewModelScope.launch {
            writebackCoordinator.enqueueSetSeen(accountId, messageId, !currentlySeen)
        }
    }

    fun toggleStar(accountId: Long, messageId: Long, currentlyStarred: Boolean) {
        viewModelScope.launch {
            writebackCoordinator.enqueueSetStarred(accountId, messageId, !currentlyStarred)
        }
    }

    fun batchSetSeen(items: List<Pair<Long, Long>>, seen: Boolean) {
        if (items.isEmpty()) return
        viewModelScope.launch {
            writebackCoordinator.enqueueBatchSetSeen(items, seen)
            _syncMessage.value = if (seen) "已将 ${items.size} 封邮件标为已读" else "已将 ${items.size} 封邮件标为未读"
        }
    }

    fun batchSetStarred(items: List<Pair<Long, Long>>, starred: Boolean) {
        if (items.isEmpty()) return
        viewModelScope.launch {
            writebackCoordinator.enqueueBatchSetStarred(items, starred)
            _syncMessage.value = if (starred) "已星标 ${items.size} 封邮件" else "已取消 ${items.size} 封邮件的星标"
        }
    }

    fun batchDelete(items: List<Pair<Long, Long>>) {
        if (items.isEmpty()) return
        viewModelScope.launch {
            writebackCoordinator.enqueueBatchDelete(items)
        }
    }

    fun undoBatchDelete(messageIds: List<Long>) {
        if (messageIds.isEmpty()) return
        viewModelScope.launch {
            writebackCoordinator.cancelUndoableDeletes(messageIds)
        }
    }

    fun markCurrentScopeAllRead() {
        viewModelScope.launch {
            val pairs = when (val current = _scope.value) {
                InboxScope.UnifiedP0 -> database.messageDao().getUnreadMessagePairsByTiers(_homeTier.value.tierNames)
                is InboxScope.Group -> {
                    val expandedIds = SidebarGroupTreeHelper.expandDescendantIds(current.groupId, groups.value)
                    database.messageDao().getUnreadGroupMessagePairs(expandedIds.ifEmpty { listOf(current.groupId) })
                }
                is InboxScope.Account -> database.messageDao().getUnreadAccountFolderMessagePairs(
                    current.accountId,
                    current.folderId
                )
            }
            if (pairs.isEmpty()) {
                _syncMessage.value = "当前视图没有未读邮件"
            } else {
                writebackCoordinator.enqueueBatchSetSeen(pairs.map { it.accountId to it.id }, true)
                _syncMessage.value = "已将 ${pairs.size} 封邮件标为已读"
            }
        }
    }

    // Distinct attempts on the same message must have independent timers.
    class PendingDelete(val messageId: Long)
    private val _pendingDelete = MutableStateFlow<PendingDelete?>(null)
    val pendingDelete = _pendingDelete.asStateFlow()

    fun deleteMessage(accountId: Long, messageId: Long) {
        viewModelScope.launch {
            val attempt = PendingDelete(messageId)
            try {
                writebackCoordinator.enqueueDelete(accountId, messageId)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                _syncMessage.value = "删除邮件失败，请刷新后重试"
                return@launch
            }
            _pendingDelete.value = attempt
            kotlinx.coroutines.delay(WritebackCoordinator.UNDO_WINDOW_MS)
            _pendingDelete.compareAndSet(attempt, null)
        }
    }

    fun finishDelete(attempt: PendingDelete, undo: Boolean) {
        if (!_pendingDelete.compareAndSet(attempt, null) || !undo) return
        viewModelScope.launch {
            writebackCoordinator.cancelUndoableDelete(attempt.messageId)
        }
    }

    fun consumeSyncMessage() {
        _syncMessage.value = null
    }
}
