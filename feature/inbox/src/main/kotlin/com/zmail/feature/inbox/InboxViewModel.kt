package com.zmail.feature.inbox

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.cachedIn
import com.zmail.core.model.FolderRole
import com.zmail.core.storage.AccountEntity
import com.zmail.core.storage.CjkFtsTokenizer
import com.zmail.core.storage.FolderEntity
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

enum class P0QuickFilter(val displayName: String) {
    INBOX("全部"),
    UNREAD("未读"),
    STARRED("星标")
}

sealed interface InboxScope {
    data object UnifiedP0 : InboxScope
    data class Group(val groupId: Long, val groupName: String) : InboxScope
    data class Account(val accountId: Long, val email: String, val folderId: Long, val folderName: String) : InboxScope
}

@HiltViewModel
class InboxViewModel @Inject constructor(
    private val database: ZmailDatabase,
    private val syncCoordinator: TieredSyncCoordinator,
    private val writebackCoordinator: WritebackCoordinator
) : ViewModel() {

    private val _scope = MutableStateFlow<InboxScope>(InboxScope.UnifiedP0)
    val scope: StateFlow<InboxScope> = _scope.asStateFlow()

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

    val groups: StateFlow<List<GroupWithCount>> = database.groupDao()
        .observeGroupsWithCounts()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val totalAccounts: StateFlow<Int> = database.accountDao()
        .observeTotalCount()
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
        _p0Filter,
        _searchQuery.debounce(300L).distinctUntilChanged(),
        groups
    ) { currentScope, quickFilter, query, allGroups ->
        val expandedGroupIds = if (currentScope is InboxScope.Group) {
            expandDescendantGroupIds(currentScope.groupId, allGroups)
        } else emptyList()
        Triple(Triple(currentScope, quickFilter, query), expandedGroupIds, Unit)
    }
        .flatMapLatest { (triple, expandedGroupIds, _) ->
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
                            P0QuickFilter.INBOX -> database.messageDao().pagingUnifiedP0Inbox()
                            P0QuickFilter.UNREAD -> database.messageDao().pagingUnreadP0Inbox()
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

    fun selectP0Filter(filter: P0QuickFilter) {
        _p0Filter.value = filter
    }

    fun selectFolder(folder: FolderEntity) {
        val current = _scope.value as? InboxScope.Account ?: return
        _scope.value = current.copy(folderId = folder.id, folderName = folder.displayName)
    }

    fun selectUnifiedP0() {
        _searchQuery.value = ""
        _scope.value = InboxScope.UnifiedP0
    }

    fun selectGroup(groupId: Long, groupName: String) {
        _searchQuery.value = ""
        _scope.value = InboxScope.Group(groupId, groupName)
    }

    fun selectAccount(accountId: Long, email: String) {
        _searchQuery.value = ""
        viewModelScope.launch {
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
            _scope.value = InboxScope.Account(accountId, email, inbox.id, inbox.displayName)
        }
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun refresh() {
        viewModelScope.launch {
            when (val current = _scope.value) {
                InboxScope.UnifiedP0 -> {
                    val reports = syncCoordinator.syncPinnedAccounts()
                    val ok = reports.count { it.success }
                    val newCount = reports.sumOf { it.newMessages }
                    _syncMessage.value = if (reports.isEmpty()) {
                        "当前没有 P0 主力账号"
                    } else {
                        "已同步 $ok/${reports.size} 个主力账号，新增 $newCount 封邮件"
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
                    _syncMessage.value = "请在账号库中勾选该分组账号并批量拉信"
                }
            }
        }
    }

    fun toggleSeen(accountId: Long, messageId: Long, currentlySeen: Boolean) {
        viewModelScope.launch {
            writebackCoordinator.enqueueSetSeen(accountId, messageId, !currentlySeen)
        }
    }

    fun deleteMessage(accountId: Long, messageId: Long) {
        viewModelScope.launch {
            writebackCoordinator.enqueueDelete(accountId, messageId)
        }
    }

    fun undoDelete(messageId: Long) {
        viewModelScope.launch {
            writebackCoordinator.cancelUndoableDelete(messageId)
        }
    }

    fun consumeSyncMessage() {
        _syncMessage.value = null
    }
}
