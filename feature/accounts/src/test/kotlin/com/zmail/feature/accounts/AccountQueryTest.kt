package com.zmail.feature.accounts

import androidx.paging.LoadState
import com.zmail.core.model.SyncTier
import com.zmail.core.storage.GroupWithCount
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AccountQueryTest {
    private val all = AccountsFilter().query(emptyList())
    private val primary = AccountsFilter(tier = SyncTier.P0_PINNED).query(emptyList())
    private val idle = LoadState.NotLoading(endOfPaginationReached = true)
    private val error = LoadState.Error(IllegalStateException("test"))

    @Test fun returnToSameMailboxWhenOrderOrHeaderChanges() {
        val saved = LibraryPosition(all, 21L, 2, 37)
        assertEquals(3, saved.indexFor(listOf(1L, 2L, 21L), 1))
        assertEquals(2, saved.indexFor(listOf(21L, 1L, 2L), 2))
        assertEquals(1, saved.indexFor(listOf(1L), 1))
        assertEquals(0, saved.copy(firstId = null, row = -1).indexFor(listOf(1L), 1))
    }

    @Test fun unknownCountsNeverDisplayZeroOrTheWelcomePrompt() {
        assertEquals("—", null.countLabel())
        assertEquals("0", 0.countLabel())
        assertEquals("6", 6.countLabel())
        assertEquals(AccountListState.LOADING, accountListState(all, null, 0, 0, idle))
        assertEquals(AccountListState.LOADING, accountListState(all, all, null, 0, idle))
        assertEquals(AccountListState.LOADING, accountListState(all, all, 6, 0, LoadState.Loading))
        assertEquals(AccountListState.CONTENT, accountListState(all, all, null, 6, idle))
    }

    @Test fun distinguishEmptyLibraryNoMatchAndFailedLoad() {
        assertEquals(AccountListState.EMPTY, accountListState(all, all, 0, 0, idle))
        assertEquals(AccountListState.NO_MATCH, accountListState(primary, primary, 6, 0, idle))
        assertEquals(AccountListState.ERROR, accountListState(all, all, null, 0, error))
        assertEquals(AccountListState.ERROR, accountListState(primary, primary, 6, 0, error))
    }

    @Test fun sameQueryKeepsRowsDuringRefreshButNeverReplaysThemIntoNewFilter() {
        assertEquals(AccountListState.CONTENT, accountListState(all, all, 6, 6, LoadState.Loading))
        assertEquals(AccountListState.CONTENT, accountListState(all, all, 6, 6, error))
        assertEquals(AccountListState.LOADING, accountListState(primary, all, 6, 6, idle))
        assertEquals(AccountListState.LOADING, accountListState(primary, all, 6, 0, error))
    }

    @Test fun selectAllRequiresRowsAndTheSameQueryEvenAfterSwitchingBack() {
        val ids = setOf(1L, 2L, 3L)
        val matches = AccountMatches(all, ids)
        assertTrue(matches.selectableIds(primary, AccountListState.CONTENT).isEmpty())
        assertTrue(matches.selectableIds(all, AccountListState.LOADING).isEmpty())
        assertTrue(matches.selectableIds(all, AccountListState.NO_MATCH).isEmpty())
        assertEquals(ids, matches.selectableIds(all, AccountListState.CONTENT))
    }

    @Test fun groupTreeUsesStableMembershipEvenWithCyclesAndReorderedChildren() {
        fun group(id: Long, parent: Long?) = GroupWithCount(id, parent, "team", 0, null, "P1_ACTIVE", 1)
        val groups = listOf(group(1, 3), group(2, 1), group(3, 2), group(4, 1), group(5, null))
        val filter = AccountsFilter(groupId = 1L, search = " demo ")
        val request = filter.query(groups)
        assertEquals(listOf(1L, 2L, 3L, 4L), request.groupIds)
        assertEquals("demo", request.filter.search)
        assertEquals(request, filter.query(groups.reversed().map { it.copy(accountCount = 9, name = "new") }))
        assertNotEquals(request, filter.query(groups + group(6, 1)))
        assertNotEquals(request, filter.copy(sortMode = AccountSortMode.EMAIL).query(groups))
    }

    @Test fun fastTypingAndGroupChangeNeverSubmitAMixedQuery() = runTest {
        val filter = MutableStateFlow(AccountsFilter())
        val groups = MutableStateFlow(emptyList<GroupWithCount>())
        val seen = mutableListOf<AccountQuery>()
        backgroundScope.launch { accountQueries(filter, groups).toList(seen) }
        runCurrent()
        assertEquals(listOf(all), seen)
        filter.value = AccountsFilter(search = "d")
        advanceTimeBy(100)
        filter.value = AccountsFilter(search = "demo")
        advanceTimeBy(180)
        filter.value = filter.value.copy(groupId = 7L)
        advanceTimeBy(69)
        runCurrent()
        assertEquals(listOf(all), seen)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(listOf(all, filter.value.query(emptyList())), seen)

        filter.value = filter.value.copy(search = " demo  ")
        advanceTimeBy(300)
        assertEquals(2, seen.size)
        filter.value = filter.value.copy(search = "demo0")
        advanceTimeBy(100)
        filter.value = AccountsFilter()
        runCurrent()
        assertEquals(all, seen.last())
        advanceTimeBy(500)
        assertEquals(3, seen.size)
    }
}
