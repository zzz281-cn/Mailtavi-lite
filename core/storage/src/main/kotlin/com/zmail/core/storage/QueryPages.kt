package com.zmail.core.storage

import androidx.paging.PagingData
import androidx.paging.cachedIn
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.transformLatest

/** A new query must never replay the old rows, even when the two lists share IDs. */
class QueryPages<Q : Any, T : Any>(
    val query: Q? = null,
    val rows: Flow<PagingData<T>> = emptyFlow()
)

/** Reuse pages when returning to a tab. Cancel the previous cache when its query changes. */
@OptIn(ExperimentalCoroutinesApi::class)
fun <Q : Any, T : Any> Flow<Q>.cachedPagesByQuery(
    load: (Q) -> Flow<PagingData<T>>
): Flow<QueryPages<Q, T>> = distinctUntilChanged().transformLatest { query ->
    coroutineScope {
        emit(QueryPages(query, load(query).cachedIn(this)))
        awaitCancellation()
    }
}
