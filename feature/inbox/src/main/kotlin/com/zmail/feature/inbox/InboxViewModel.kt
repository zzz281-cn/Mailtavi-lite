package com.zmail.feature.inbox

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.cachedIn
import com.zmail.core.storage.AccountEntity
import com.zmail.core.storage.CjkFtsTokenizer
import com.zmail.core.storage.GroupWithCount
import com.zmail.core.storage.MessageListItem
import com.zmail.core.storage.ZmailDatabase
import com.zmail.core.sync.TieredSyncCoordinator
import com.zmail.core.sync.WritebackCoordinator
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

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
    val messages: Flow<PagingData<MessageListItem>> = _scope
        .flatMapLatest { currentScope ->
            _searchQuery.flatMapLatest { query ->
                Pager(PagingConfig(pageSize = 30, enablePlaceholders = false)) {
                    val trimmed = query.trim()
                    if (trimmed.isNotEmpty()) {
                        val fts = CjkFtsTokenizer.buildFtsQuery(trimmed)
                        if (fts != null) database.messageDao().pagingSearchFts(fts)
                        else database.messageDao().pagingSearchFallback(trimmed)
                    } else {
                        when (currentScope) {
                            InboxScope.UnifiedP0 -> database.messageDao().pagingUnifiedP0Inbox()
                            is InboxScope.Group -> database.messageDao().pagingGroupInbox(currentScope.groupId)
                            is InboxScope.Account -> database.messageDao().pagingAccountFolder(
                                currentScope.accountId,
                                currentScope.folderId
                            )
                        }
                    }
                }.flow
            }
        }
        .cachedIn(viewModelScope)

    fun selectUnifiedP0() {
        _scope.value = InboxScope.UnifiedP0
    }

    fun selectGroup(groupId: Long, groupName: String) {
        _scope.value = InboxScope.Group(groupId, groupName)
    }

    fun selectAccount(accountId: Long, email: String) {
        viewModelScope.launch {
            val inbox = database.folderDao().getInboxForAccount(accountId) ?: return@launch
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
