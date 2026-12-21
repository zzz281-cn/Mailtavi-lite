package com.zmail.feature.inbox

import com.zmail.core.storage.GroupWithCount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SidebarGroupTreeHelperTest {

    private fun group(
        id: Long,
        parentId: Long? = null,
        name: String,
        sortOrder: Int = 0,
        accounts: Int = 0,
        unread: Int = 0
    ) = GroupWithCount(
        id = id,
        parentId = parentId,
        name = name,
        sortOrder = sortOrder,
        proxyUrl = null,
        defaultSyncTier = "P1_ACTIVE",
        accountCount = accounts,
        unreadCount = unread
    )

    @Test
    fun buildVisibleNodesRollsUpCountsAcrossThreeLevels() {
        val groups = listOf(
            group(1, null, "默认分组", 0, accounts = 1, unread = 2),
            group(2, null, "工作", 1, accounts = 0, unread = 0),
            group(3, 2, "研发", 0, accounts = 2, unread = 5),
            group(4, 3, "GitHub", 0, accounts = 1, unread = 3)
        )
        val nodes = SidebarGroupTreeHelper.buildVisibleNodes(groups, collapsedIds = emptySet())
        assertEquals(listOf("默认分组", "工作", "研发", "GitHub"), nodes.map { it.group.name })
        assertEquals(listOf(0, 0, 1, 2), nodes.map { it.depth })

        val work = nodes[1]
        assertTrue(work.hasChildren)
        assertEquals(3, work.totalAccountCount)
        assertEquals(8, work.totalUnreadCount)
        assertEquals(1, work.siblingIndex)
        assertEquals(2, work.siblingCount)

        val rd = nodes[2]
        assertEquals(3, rd.totalAccountCount)
        assertEquals(8, rd.totalUnreadCount)
    }

    @Test
    fun collapsingParentHidesDescendantsWhileKeepingRollup() {
        val groups = listOf(
            group(2, null, "工作", 0, accounts = 0, unread = 0),
            group(3, 2, "研发", 0, accounts = 2, unread = 7)
        )
        val nodes = SidebarGroupTreeHelper.buildVisibleNodes(groups, collapsedIds = setOf(2L))
        assertEquals(1, nodes.size)
        assertEquals("工作", nodes[0].group.name)
        assertTrue(nodes[0].hasChildren)
        assertFalse(nodes[0].isExpanded)
        assertEquals(2, nodes[0].totalAccountCount)
        assertEquals(7, nodes[0].totalUnreadCount)
    }

    @Test
    fun searchAutoExpandsCollapsedAncestors() {
        val groups = listOf(
            group(1, null, "默认分组", 0),
            group(2, null, "工作", 1),
            group(3, 2, "财务报销", 0, accounts = 1, unread = 4)
        )
        val nodes = SidebarGroupTreeHelper.buildVisibleNodes(
            groups = groups,
            collapsedIds = setOf(2L),
            query = "报销"
        )
        assertEquals(listOf("工作", "财务报销"), nodes.map { it.group.name })
        assertTrue(nodes[0].isExpanded)
    }

    @Test
    fun handlesCyclesSafelyWithoutInfiniteLoop() {
        val groups = listOf(
            group(10, 11, "A", accounts = 1, unread = 2),
            group(11, 10, "B", accounts = 2, unread = 3)
        )
        val nodes = SidebarGroupTreeHelper.buildVisibleNodes(groups, collapsedIds = emptySet())
        assertEquals(2, nodes.size)
        assertEquals(setOf(10L, 11L), SidebarGroupTreeHelper.expandDescendantIds(10L, groups).toSet())
        assertEquals(1, SidebarGroupTreeHelper.depthOf(10L, groups))
    }
}
