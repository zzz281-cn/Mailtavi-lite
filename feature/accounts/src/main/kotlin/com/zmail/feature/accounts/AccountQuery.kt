package com.zmail.feature.accounts

import androidx.paging.LoadState
import com.zmail.core.storage.GroupWithCount
import com.zmail.core.storage.descendantGroupIds
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map

/** Group labels, sort order in the group tree and unread counts do not affect membership. */
internal data class AccountQuery(val filter: AccountsFilter, val groupIds: List<Long>)

internal fun AccountsFilter.query(groups: List<GroupWithCount>): AccountQuery {
    val text = search.trim()
    val normalized = if (search == text) this else copy(search = text)
    return AccountQuery(normalized, groupId?.let { groups.descendantGroupIds(it).sorted() }.orEmpty())
}

// A change to a non-search filter must neither restart the typing delay nor submit
// a new group with the previous search term while the user is still typing.
@OptIn(FlowPreview::class)
internal fun accountQueries(
    filters: Flow<AccountsFilter>,
    groups: Flow<List<GroupWithCount>>
): Flow<AccountQuery> {
    val search = filters.map { it.search.trim() }.distinctUntilChanged()
        .debounce { if (it.isEmpty()) 0L else 250L }
    return combine(filters, search, groups) { filter, appliedSearch, allGroups ->
        if (filter.search.trim() == appliedSearch) filter.query(allGroups) else null
    }.filterNotNull().distinctUntilChanged()
}

// Header rows are not mailbox rows. Keep a stable key across sorting changes,
// with the original data position as a fallback if that mailbox disappeared.
internal data class LibraryPosition(
    val query: AccountQuery, val firstId: Long?, val row: Int, val offset: Int
) {
    fun indexFor(ids: List<Long>, headers: Int): Int {
        if (row < 0) return (headers + row).coerceAtLeast(0)
        val found = firstId?.let { ids.indexOf(it) } ?: -1
        return headers + if (found >= 0) found else row.coerceAtMost(ids.lastIndex.coerceAtLeast(0))
    }
}

internal data class AccountMatches(val query: AccountQuery, val ids: Set<Long>) {
    fun selectableIds(requested: AccountQuery, state: AccountListState): Set<Long> =
        if (query == requested && state == AccountListState.CONTENT) ids else emptySet()
}

internal enum class AccountListState { LOADING, ERROR, EMPTY, NO_MATCH, CONTENT }

internal fun accountListState(
    requested: AccountQuery,
    applied: AccountQuery?,
    total: Int?,
    itemCount: Int,
    refresh: LoadState
): AccountListState = when {
    requested != applied -> AccountListState.LOADING
    itemCount > 0 -> AccountListState.CONTENT
    refresh is LoadState.Error -> AccountListState.ERROR
    refresh is LoadState.Loading || total == null -> AccountListState.LOADING
    total == 0 -> AccountListState.EMPTY
    requested.filter.hasAnyFilter -> AccountListState.NO_MATCH
    // A database invalidation can deliver the changed count and rows in either order.
    else -> AccountListState.LOADING
}

internal fun Int?.countLabel(): String = this?.toString() ?: "—"
