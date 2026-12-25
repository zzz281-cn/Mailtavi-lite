package com.zmail.feature.accounts

import com.zmail.core.storage.GroupWithCount

/** The group filter includes accounts in every descendant group. */
internal fun categoryGroupCounts(groups: List<GroupWithCount>): Map<Long, Int> {
    val byId = groups.associateBy { it.id }
    val totals = mutableMapOf<Long, Int>()
    for (group in groups) {
        val visited = mutableSetOf<Long>()
        var current: GroupWithCount? = group
        while (current != null && visited.add(current.id)) {
            totals[current.id] = totals.getOrDefault(current.id, 0) + group.accountCount
            current = current.parentId?.let(byId::get)
        }
    }
    return totals
}

internal fun groupNameError(name: String, id: Long?, parent: Long?, groups: List<GroupWithCount>): String? {
    val clean = name.trim()
    if (clean.isEmpty()) return "请输入分组名称"
    if (groups.any { it.id != id && it.parentId == parent && it.name.equals(clean, true) }) {
        return "同级分组已使用这个名称"
    }
    return null
}
