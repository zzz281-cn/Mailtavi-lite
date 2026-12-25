package com.zmail.feature.accounts

import com.zmail.core.storage.GroupWithCount
import org.junit.Assert.assertEquals
import org.junit.Test

class CategoryGroupCountsTest {
    @Test fun defaultAndCustomGroupsCanBeRenamedWithoutSiblingCollisions() {
        val groups = listOf(group(1, null, 1).copy(name = "默认分组"), group(2, null, 2).copy(name = "Team"))
        assertEquals(null, groupNameError("个人", 1, null, groups))
        assertEquals(null, groupNameError("Team", 2, null, groups))
        assertEquals("同级分组已使用这个名称", groupNameError(" team ", 1, null, groups))
        assertEquals("请输入分组名称", groupNameError("  ", 2, null, groups))
    }

    private fun group(id: Long, parent: Long?, count: Int) =
        GroupWithCount(id, parent, "group", 0, null, "P1_ACTIVE", count)

    @Test fun includesNestedGroupsWithoutCountingSiblings() {
        val groups = listOf(group(3, 2, 2), group(1, null, 1), group(2, 1, 3), group(4, 1, 0))
        assertEquals(mapOf(1L to 6, 2L to 5, 3L to 2, 4L to 0), categoryGroupCounts(groups))
    }

    @Test fun brokenParentLinksNeverCountAnAccountTwice() {
        val groups = listOf(group(1, 2, 3), group(2, 1, 2), group(3, 99, 1))
        assertEquals(mapOf(1L to 5, 2L to 5, 3L to 1), categoryGroupCounts(groups))
    }
}
