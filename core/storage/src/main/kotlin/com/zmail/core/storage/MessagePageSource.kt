package com.zmail.core.storage

import androidx.paging.PagingSource
import androidx.paging.PagingState
import kotlinx.coroutines.CancellationException

data class MessageRowId(val id: Long)

/**
 * Let Room page and invalidate ordered IDs. Only load the visible page's columns and
 * conversation counts, keeping them out of the count query and the full sort.
 */
internal class MessagePageSource(
    private val ids: PagingSource<Int, MessageRowId>,
    private val loadRows: suspend (List<Long>) -> List<MessageListItem>
) : PagingSource<Int, MessageListItem>() {
    init {
        ids.registerInvalidatedCallback(::invalidate)
        registerInvalidatedCallback(ids::invalidate)
    }

    override val jumpingSupported get() = ids.jumpingSupported

    // Room's offset paging centers the next initial page on the current anchor.
    override fun getRefreshKey(state: PagingState<Int, MessageListItem>): Int? =
        state.anchorPosition?.let { (it - state.config.initialLoadSize / 2).coerceAtLeast(0) }

    override suspend fun load(params: LoadParams<Int>): LoadResult<Int, MessageListItem> {
        if (invalid) return LoadResult.Invalid()
        return try {
            when (val page = ids.load(params)) {
                is LoadResult.Invalid -> LoadResult.Invalid()
                is LoadResult.Error -> LoadResult.Error(page.throwable)
                is LoadResult.Page -> {
                    val byId = mutableMapOf<Long, MessageListItem>()
                    for (batch in page.data.chunked(500)) {
                        if (invalid) return LoadResult.Invalid()
                        loadRows(batch.map { it.id }).associateByTo(byId) { it.id }
                    }
                    // A delete or folder reset can commit between the two reads. Do not
                    // return a partial page with offsets from the previous snapshot.
                    if (invalid || byId.size != page.data.size) return LoadResult.Invalid()
                    LoadResult.Page(
                        data = page.data.map { byId.getValue(it.id) },
                        prevKey = page.prevKey, nextKey = page.nextKey,
                        itemsBefore = page.itemsBefore, itemsAfter = page.itemsAfter
                    )
                }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: Exception) {
            LoadResult.Error(failure)
        }
    }
}
