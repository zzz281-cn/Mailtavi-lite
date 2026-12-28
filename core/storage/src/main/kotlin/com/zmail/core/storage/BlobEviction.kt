package com.zmail.core.storage

data class EvictionPlan(val keys: List<String>, val bodyIds: List<Long>)

/** Prefer retaining readable text. Plain text and HTML are two views of the same body. */
fun planEviction(
    inventory: List<BlobEntry>,
    bodies: List<CachedBodyKeys>,
    protected: Set<String>,
    maxBytes: Long
): EvictionPlan {
    var excess = inventory.sumOf { it.bytes } - maxBytes
    if (excess <= 0L) return EvictionPlan(emptyList(), emptyList())
    val candidates = inventory.associateByTo(hashMapOf()) { it.key }
    val groups = bodies.mapNotNull { body ->
        val files = listOfNotNull(body.plain?.let(candidates::remove), body.html?.let(candidates::remove))
        if (files.none { it.bytes > 0 } || files.any { it.key in protected }) null else body.id to files
    }
    val keys = mutableListOf<String>()
    val ids = mutableListOf<Long>()
    // Evict attachments and abandoned files first, oldest first within each class.
    for (file in candidates.values.filter { it.bytes > 0 && it.key !in protected }.sortedBy { it.lastUse }) {
        if (excess <= 0L) break
        keys += file.key
        excess -= file.bytes
    }
    if (excess > 0L) {
        for ((id, files) in groups.sortedBy { (_, files) -> files.maxOf { it.lastUse } }) {
            if (excess <= 0L) break
            ids += id
            for (file in files) {
                keys += file.key
                excess -= file.bytes
            }
        }
    }
    return EvictionPlan(keys, ids)
}
