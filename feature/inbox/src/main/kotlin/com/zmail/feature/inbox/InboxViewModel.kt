package com.zmail.feature.inbox

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.Pager
import androidx.room.withTransaction
import com.zmail.core.model.FolderRole
import com.zmail.core.storage.DrawerMailbox
import com.zmail.core.storage.FolderEntity
import com.zmail.core.storage.GroupEntity
import com.zmail.core.storage.GroupWithCount
import com.zmail.core.storage.InboxOverview
import com.zmail.core.storage.PendingDelete
import com.zmail.core.storage.ZmailDatabase
import com.zmail.core.storage.cachedPagesByQuery
import com.zmail.core.sync.TieredSyncCoordinator
import com.zmail.core.sync.WritebackCoordinator
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableSharedFlow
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
import kotlinx.coroutines.flow.map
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

enum class MailboxFilter(val label: String) {
    ALL("全部"), UNREAD("未读邮件"), STARRED("星标邮件"), JUNK("垃圾邮件")
}

sealed interface InboxScope {
    data object UnifiedP0 : InboxScope
    data class Group(val groupId: Long, val groupName: String) : InboxScope
    data class Account(val accountId: Long, val email: String, val folderId: Long, val folderName: String,
        val fromLibrary: Boolean = false, val filter: MailboxFilter = MailboxFilter.ALL
    ) : InboxScope
}

internal enum class InboxBackTarget { LIBRARY, UNIFIED }

internal fun InboxScope.backTarget(): InboxBackTarget? = when (this) {
    InboxScope.UnifiedP0 -> null
    is InboxScope.Group -> InboxBackTarget.UNIFIED
    is InboxScope.Account -> if (fromLibrary) InboxBackTarget.LIBRARY else InboxBackTarget.UNIFIED
}

internal data class SyncFailureBanner(
    val query: InboxQuery,
    val message: String,
    val partial: Boolean = false
)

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

    private val _syncFailure = MutableStateFlow<SyncFailureBanner?>(null)
    internal val syncFailure: StateFlow<SyncFailureBanner?> = _syncFailure.asStateFlow()

    private val _openingAccountEmail = MutableStateFlow<String?>(null)
    val openingAccountEmail: StateFlow<String?> = _openingAccountEmail.asStateFlow()

    private val refreshSession = InboxRefresh()
    internal val refreshProgress = refreshSession.progress

    private fun launchRefresh(query: InboxQuery?, action: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                refreshSession.runOnce(query, action)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                if (query != null) {
                    _syncFailure.value = SyncFailureBanner(query, "刷新失败，请稍后重试")
                } else {
                    _syncMessage.value = "刷新失败，请稍后重试"
                }
            }
        }
    }

    private val startedRefresh = MutableSharedFlow<InboxPages>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    internal val refreshStarts: kotlinx.coroutines.flow.Flow<InboxPages> = startedRefresh

    private val completedRefresh = MutableSharedFlow<InboxPages>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    internal val refreshResults: kotlinx.coroutines.flow.Flow<InboxPages> = completedRefresh

    private suspend fun refreshAccounts(
        ids: List<Long>,
        label: String,
        originQuery: InboxQuery?
    ): Boolean {
        var succeeded = false
        // Consume counters as results arrive instead of holding the unread payloads for every mailbox.
        syncCoordinator.syncAccountsBatch(ids).collect { batch ->
            refreshSession.update(batch.total, batch.completed)
            if (batch.completed == batch.total) {
                val summary = batch.summary(label)
                if (originQuery != null && batch.total > 0 && batch.failed > 0) {
                    _syncFailure.value = SyncFailureBanner(
                        query = originQuery,
                        message = summary,
                        partial = batch.succeeded > 0
                    )
                } else {
                    if (originQuery != null && _syncFailure.value?.query == originQuery) {
                        _syncFailure.value = null
                    }
                    _syncMessage.value = summary
                }
                succeeded = batch.succeeded > 0
            }
        }
        return succeeded
    }

    internal val drawerMailboxes: StateFlow<List<DrawerMailbox>> = database.accountDao()
        .observeDrawerMailboxes()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val groups: StateFlow<List<GroupWithCount>> = database.groupDao()
        .observeGroupsWithCounts()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    internal val overview: StateFlow<InboxOverview?> = database.messageDao()
        .observeInboxOverview()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val unreadBadge = combine(overview, homeTier) { counts, tier -> counts?.unread(tier) ?: 0 }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    @OptIn(ExperimentalCoroutinesApi::class)
    val activeAccountFolders: StateFlow<List<FolderEntity>> = _scope
        .flatMapLatest { s ->
            if (s is InboxScope.Account) database.folderDao().observeForAccount(s.accountId)
            else flowOf(emptyList())
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    @OptIn(FlowPreview::class)
    internal val pages = combine(
        _scope,
        _homeTier,
        _p0Filter,
        _searchQuery.map { it.trim() }.distinctUntilChanged().debounce { if (it.isEmpty()) 0L else 300L },
        groups,
        ::inboxQuery
    ).cachedPagesByQuery { query -> Pager(inboxPaging) { query.source(database.messageDao()) }.flow }
        .stateIn(viewModelScope, SharingStarted.Lazily, InboxPages())

    fun selectHomeTier(tier: HomeTierFilter) {
        _homeTier.value = tier
    }

    fun selectP0Filter(filter: P0QuickFilter) {
        _p0Filter.value = filter
    }

    fun selectMailboxFilter(filter: MailboxFilter) {
        val current = _scope.value as? InboxScope.Account ?: return
        val inbox = activeAccountFolders.value.firstOrNull { it.accountId == current.accountId && it.role == "INBOX" }
        _scope.value = current.copy(folderId = inbox?.id ?: current.folderId, folderName = "收件箱", filter = filter)
        if (filter == MailboxFilter.JUNK && current.filter != filter && activeAccountFolders.value.none {
                it.accountId == current.accountId && it.role == FolderRole.JUNK.name && it.lastSyncAt > 0
            }) refresh()
    }

    fun selectFolder(folder: FolderEntity) {
        val current = _scope.value as? InboxScope.Account ?: return
        if (folder.accountId != current.accountId) return
        _scope.value = current.copy(folderId = folder.id, folderName = folder.displayName, filter = MailboxFilter.ALL)
    }

    private var openingAccount: kotlinx.coroutines.Job? = null

    fun selectUnifiedP0() {
        openingAccount?.cancel()
        _openingAccountEmail.value = null
        _searchQuery.value = ""
        _scope.value = InboxScope.UnifiedP0
    }

    fun updateGroupTitle(id: Long, name: String) {
        val current = _scope.value as? InboxScope.Group ?: return
        if (current.groupId == id) _scope.value = current.copy(groupName = name)
    }

    fun selectGroup(groupId: Long, groupName: String) {
        openingAccount?.cancel()
        _openingAccountEmail.value = null
        _searchQuery.value = ""
        _scope.value = InboxScope.Group(groupId, groupName)
    }

    fun selectAccount(accountId: Long, email: String, fromLibrary: Boolean = false) {
        openingAccount?.cancel()
        _openingAccountEmail.value = email
        _searchQuery.value = ""
        openingAccount = viewModelScope.launch {
            try {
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
                    ?: run {
                        _syncMessage.value = "未能打开邮箱，请稍后重试"
                        return@launch
                    }
                _scope.value = InboxScope.Account(accountId, email, inbox.id, inbox.displayName, fromLibrary)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                _syncMessage.value = "打开邮箱失败，请稍后重试"
            } finally {
                if (_openingAccountEmail.value == email) {
                    _openingAccountEmail.value = null
                }
            }
        }
    }

    fun dismissSyncFailure() {
        _syncFailure.value = null
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun refresh() {
        if (_openingAccountEmail.value != null) return
        val origin = pages.value
        val originQuery = origin.query
        if (refreshProgress.value == null) {
            startedRefresh.tryEmit(origin)
        }
        launchRefresh(originQuery) {
            val success = when (val current = _scope.value) {
                InboxScope.UnifiedP0 -> {
                    val tier = _homeTier.value
                    val targetIds = database.accountDao().getIdsForSync(tier.tierNames)
                    val tierName = when (tier) {
                        HomeTierFilter.PRIMARY -> "主要"
                        HomeTierFilter.ACTIVE -> "活跃"
                        HomeTierFilter.ALL -> "主要/活跃"
                    }
                    refreshAccounts(targetIds, "${tierName}邮箱", originQuery)
                }
                is InboxScope.Account -> {
                    val report = if (current.filter == MailboxFilter.JUNK) syncCoordinator.syncJunk(current.accountId)
                        else syncCoordinator.syncAccount(current.accountId, current.folderId)
                    if (report.success) {
                        if (originQuery != null && _syncFailure.value?.query == originQuery) {
                            _syncFailure.value = null
                        }
                        _syncMessage.value = if (report.newMessages == 0) {
                            "已同步，暂无新邮件"
                        } else {
                            "已同步，新增 ${report.newMessages} 封邮件"
                        }
                    } else {
                        val errMsg = "同步失败：${report.error ?: "未知错误"}"
                        if (originQuery != null) {
                            _syncFailure.value = SyncFailureBanner(originQuery, errMsg)
                        } else {
                            _syncMessage.value = errMsg
                        }
                    }
                    report.success
                }
                is InboxScope.Group -> syncGroupInternal(current.groupId, originQuery)
            }
            if (success && pages.value === origin) completedRefresh.tryEmit(origin)
        }
    }

    fun syncGroup(groupId: Long) {
        launchRefresh(null) {
            syncGroupInternal(groupId, null)
        }
    }

    private suspend fun syncGroupInternal(groupId: Long, originQuery: InboxQuery?): Boolean {
        val expandedIds = SidebarGroupTreeHelper.expandDescendantIds(groupId, groups.value)
        val ids = database.accountDao().getGroupSyncIds(expandedIds.ifEmpty { listOf(groupId) })
        return refreshAccounts(ids, "分组邮箱", originQuery)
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

    private fun launchMessageEdit(edit: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                edit()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                _syncMessage.value = "未能保存邮件操作，请重试"
            }
        }
    }

    private fun reportEdit(count: Int, success: (Int) -> String?) {
        val hint = if (count == 0) "邮件列表已变化，请刷新后重试" else success(count)
        if (hint != null) _syncMessage.value = hint
    }

    fun toggleSeen(accountId: Long, messageId: Long, currentlySeen: Boolean) = launchMessageEdit {
        reportEdit(writebackCoordinator.enqueueSetSeen(accountId, messageId, !currentlySeen)) {
            if (currentlySeen) "已标为未读" else "已标为已读"
        }
    }

    fun toggleStar(accountId: Long, messageId: Long, currentlyStarred: Boolean) = launchMessageEdit {
        reportEdit(writebackCoordinator.enqueueSetStarred(accountId, messageId, !currentlyStarred)) { null }
    }

    fun batchSetSeen(items: List<Pair<Long, Long>>, seen: Boolean) = launchMessageEdit {
        reportEdit(writebackCoordinator.enqueueBatchSetSeen(items, seen)) { count ->
            if (seen) "已将 $count 封邮件标为已读" else "已将 $count 封邮件标为未读"
        }
    }

    fun batchSetStarred(items: List<Pair<Long, Long>>, starred: Boolean) = launchMessageEdit {
        reportEdit(writebackCoordinator.enqueueBatchSetStarred(items, starred)) { count ->
            if (starred) "已星标 $count 封邮件" else "已取消 $count 封邮件的星标"
        }
    }

    fun markCurrentScopeAllRead() {
        launchMessageEdit {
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
                reportEdit(writebackCoordinator.enqueueBatchSetSeen(pairs.map { it.accountId to it.id }, true)) {
                    "已将 $it 封邮件标为已读"
                }
            }
        }
    }

    private val _pendingDelete = MutableStateFlow<PendingDelete?>(null)
    val pendingDelete = _pendingDelete.asStateFlow()

    fun deleteMessage(accountId: Long, messageId: Long) = batchDelete(listOf(accountId to messageId))

    fun batchDelete(items: List<Pair<Long, Long>>) = launchMessageEdit {
        val attempt = writebackCoordinator.enqueueBatchDelete(items)
        if (attempt == null) {
            _syncMessage.value = "邮件列表已变化，请刷新后重试"
            return@launchMessageEdit
        }
        _pendingDelete.value = attempt
        delay((attempt.expiresAt - System.currentTimeMillis()).coerceIn(0L, WritebackCoordinator.UNDO_WINDOW_MS))
        _pendingDelete.compareAndSet(attempt, null)
    }

    fun finishDelete(attempt: PendingDelete, undo: Boolean) {
        if (!_pendingDelete.compareAndSet(attempt, null) || !undo) return
        launchMessageEdit {
            val restored = writebackCoordinator.cancelUndoableDeletes(attempt)
            if (restored < attempt.messageIds.size) {
                _syncMessage.value = if (restored == 0) "已无法撤销，请检查已删除邮件"
                    else "已恢复 $restored 封，其余邮件已无法撤销"
            }
        }
    }

    fun consumeSyncMessage() {
        _syncMessage.value = null
    }
}
