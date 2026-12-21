package com.zmail.feature.inbox

import com.zmail.core.storage.GroupWithCount

data class SidebarGroupNode(
    val group: GroupWithCount,
    val depth: Int,
    val hasChildren: Boolean,
    val isExpanded: Boolean,
    val totalAccountCount: Int,
    val totalUnreadCount: Int,
    val siblingIndex: Int,
    val siblingCount: Int
)

object SidebarGroupTreeHelper {

    fun expandDescendantIds(rootId: Long, groups: List<GroupWithCount>): List<Long> {
        val childrenByParent = groups.groupBy { it.parentId }
        val result = mutableListOf<Long>()
        val visited = mutableSetOf<Long>()
        val queue = ArrayDeque<Long>()
        queue.add(rootId)
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            if (!visited.add(current)) continue
            result += current
            childrenByParent[current]?.forEach { child ->
                if (child.id !in visited) queue.add(child.id)
            }
        }
        return result
    }

    fun collectAncestorIds(groupId: Long, groups: List<GroupWithCount>): Set<Long> {
        val byId = groups.associateBy { it.id }
        val ancestors = mutableSetOf<Long>()
        val visited = mutableSetOf(groupId)
        var current = byId[groupId]?.parentId
        while (current != null && visited.add(current)) {
            if (current in byId) {
                ancestors += current
                current = byId[current]?.parentId
            } else {
                break
            }
        }
        return ancestors
    }

    fun depthOf(groupId: Long, groups: List<GroupWithCount>): Int =
        collectAncestorIds(groupId, groups).size

    fun buildVisibleNodes(
        groups: List<GroupWithCount>,
        collapsedIds: Set<Long>,
        query: String = ""
    ): List<SidebarGroupNode> {
        if (groups.isEmpty()) return emptyList()

        val byId = groups.associateBy { it.id }
        val normalizedParent: (GroupWithCount) -> Long? = { g ->
            g.parentId?.takeIf { it in byId && it != g.id }
        }
        val childrenByParent = groups.groupBy(normalizedParent)

        val rollupCache = mutableMapOf<Long, Pair<Int, Int>>()
        fun computeRollup(id: Long, activePath: MutableSet<Long>): Pair<Int, Int> {
            rollupCache[id]?.let { return it }
            val node = byId[id] ?: return 0 to 0
            if (!activePath.add(id)) return 0 to 0
            var totalAcc = node.accountCount
            var totalUnread = node.unreadCount
            for (child in childrenByParent[id].orEmpty()) {
                if (child.id in activePath) continue
                val (cAcc, cUnread) = computeRollup(child.id, activePath)
                totalAcc += cAcc
                totalUnread += cUnread
            }
            activePath.remove(id)
            val result = totalAcc to totalUnread
            rollupCache[id] = result
            return result
        }
        groups.forEach { computeRollup(it.id, mutableSetOf()) }

        val trimmedQuery = query.trim()
        val isSearching = trimmedQuery.isNotEmpty()
        val visibleIds: Set<Long>? = if (isSearching) {
            val matched = mutableSetOf<Long>()
            for (g in groups) {
                if (g.name.contains(trimmedQuery, ignoreCase = true)) {
                    matched += g.id
                    matched += collectAncestorIds(g.id, groups)
                }
            }
            matched
        } else {
            null
        }

        val out = mutableListOf<SidebarGroupNode>()
        val emitted = mutableSetOf<Long>()
        val hiddenByCollapse = mutableSetOf<Long>()

        fun markDescendantsHidden(parentId: Long) {
            val stack = ArrayDeque<Long>()
            childrenByParent[parentId]?.forEach { stack.add(it.id) }
            while (stack.isNotEmpty()) {
                val id = stack.removeFirst()
                if (!hiddenByCollapse.add(id)) continue
                childrenByParent[id]?.forEach { child ->
                    if (child.id !in hiddenByCollapse) stack.add(child.id)
                }
            }
        }

        fun visit(g: GroupWithCount, depth: Int, siblings: List<GroupWithCount>) {
            if (!emitted.add(g.id)) return
            if (visibleIds != null && g.id !in visibleIds) return

            val allChildren = childrenByParent[g.id].orEmpty()
            val visibleChildren = if (visibleIds != null) {
                allChildren.filter { it.id in visibleIds }
            } else {
                allChildren
            }
            val hasChildren = visibleChildren.isNotEmpty()
            val isExpanded = isSearching || g.id !in collapsedIds
            val (totalAcc, totalUnread) = rollupCache[g.id] ?: (g.accountCount to g.unreadCount)
            val sibIdx = siblings.indexOfFirst { it.id == g.id }.coerceAtLeast(0)

            out += SidebarGroupNode(
                group = g,
                depth = depth,
                hasChildren = hasChildren,
                isExpanded = isExpanded,
                totalAccountCount = totalAcc,
                totalUnreadCount = totalUnread,
                siblingIndex = sibIdx,
                siblingCount = siblings.size
            )

            if (isExpanded) {
                for (child in visibleChildren) {
                    visit(child, depth + 1, allChildren)
                }
            } else {
                markDescendantsHidden(g.id)
            }
        }

        val roots = childrenByParent[null].orEmpty()
        for (root in roots) {
            visit(root, 0, roots)
        }
        // Fallback for disconnected cycles where every node has an in-map parentId.
        for (g in groups) {
            if (g.id !in emitted && g.id !in hiddenByCollapse) {
                val sibs = childrenByParent[normalizedParent(g)].orEmpty()
                visit(g, 0, sibs)
            }
        }
        return out
    }
}
