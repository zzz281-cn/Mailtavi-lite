package com.zmail.core.storage

import androidx.paging.PagingConfig
import androidx.paging.PagingSource
import androidx.paging.PagingSource.LoadParams
import androidx.paging.PagingSource.LoadResult
import androidx.paging.PagingState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class MessagePageSourceTest {
    private class Ids(private val result: LoadResult<Int, MessageRowId>) : PagingSource<Int, MessageRowId>() {
        override fun getRefreshKey(state: PagingState<Int, MessageRowId>) = state.anchorPosition
        override suspend fun load(params: LoadParams<Int>): LoadResult<Int, MessageRowId> = result
    }

    private fun row(id: Long) = MessageListItem(id, 1, "box@example.invalid", 2, "", "", "", "",
        10, false, false, false, null)
    private val refresh = LoadParams.Refresh<Int>(null, 30, false)

    @Test fun pagesRespectSqliteLimitsAndPreserveOrderAndOffsets() = runTest {
        val keys = (1001L downTo 1L).toList()
        val ids = Ids(LoadResult.Page(keys.map(::MessageRowId), 27, 1058, 57, 70))
        val requests = mutableListOf<Int>()
        val source = MessagePageSource(ids) {
            requests += it.size
            it.reversed().map(::row)
        }
        val loaded = source.load(refresh) as LoadResult.Page
        assertEquals(listOf(500, 500, 1), requests)
        assertEquals(keys, loaded.data.map { it.id })
        assertEquals(27, loaded.prevKey)
        assertEquals(1058, loaded.nextKey)
        assertEquals(57, loaded.itemsBefore)
        assertEquals(70, loaded.itemsAfter)
        val config = PagingConfig(30, enablePlaceholders = false, initialLoadSize = 90)
        fun anchor(position: Int?) = source.getRefreshKey(PagingState(listOf(loaded), position, config, 0))
        assertNull(anchor(null))
        assertEquals(0, anchor(10))
        assertEquals(455, anchor(500))
        ids.invalidate()
        assertTrue(source.invalid)
    }

    @Test fun deletionOrInvalidationDuringSecondReadRejectsTheWholePage() = runTest {
        val ids = Ids(LoadResult.Page(listOf(MessageRowId(3), MessageRowId(7)), null, null))
        val missing = MessagePageSource(ids) { listOf(row(3)) }
        assertTrue(missing.load(refresh) is LoadResult.Invalid)
        val racing = MessagePageSource(ids) { ids.invalidate(); it.map(::row) }
        assertTrue(racing.load(refresh) is LoadResult.Invalid)
        assertTrue(missing.invalid)
    }

    @Test fun emptyPageSkipsRowReadAndCancellationIsPropagated() = runTest {
        val empty = Ids(LoadResult.Page(emptyList(), null, null))
        val source = MessagePageSource(empty) { error("Unexpected read") }
        assertTrue((source.load(refresh) as LoadResult.Page).data.isEmpty())
        source.invalidate()
        assertTrue(empty.invalid)
        val keys = Ids(LoadResult.Page(listOf(MessageRowId(1)), null, null))
        val cancelled = MessagePageSource(keys) { throw CancellationException("leaving") }
        assertTrue(runCatching { cancelled.load(refresh) }.exceptionOrNull() is CancellationException)
        val failure = MessagePageSource(keys) { error("read failure") }
        assertTrue(failure.load(refresh) is LoadResult.Error)
    }
}
