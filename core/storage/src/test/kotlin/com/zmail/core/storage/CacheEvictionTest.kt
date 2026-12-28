package com.zmail.core.storage

import org.junit.Assert.*
import org.junit.Test

class CacheEvictionTest {
    private val inventory = listOf(
        BlobEntry("p0", 50, 1), BlobEntry("txt1", 10, 2), BlobEntry("html1", 10, 20),
        BlobEntry("txt2", 10, 8), BlobEntry("att1", 20, 11), BlobEntry("att2", 20, 12)
    )
    private val bodies = listOf(CachedBodyKeys(1, "txt1", "html1"), CachedBodyKeys(2, "txt2", null))

    @Test fun attachmentsBeforeBodiesAndLinkedVariantsUseTheNewerAccessTime() {
        assertTrue(planEviction(inventory, bodies, setOf("p0"), 120).keys.isEmpty())
        val slight = planEviction(inventory, bodies, setOf("p0"), 110)
        assertEquals(listOf("att1"), slight.keys)
        assertTrue(slight.bodyIds.isEmpty())
        val medium = planEviction(inventory, bodies, setOf("p0"), 79)
        assertEquals(listOf("att1", "att2", "txt2"), medium.keys)
        assertEquals(listOf(2L), medium.bodyIds)
        val tight = planEviction(inventory, bodies, setOf("p0"), 69)
        assertEquals(setOf("att1", "att2", "txt2", "txt1", "html1"), tight.keys.toSet())
        assertEquals(listOf(2L, 1L), tight.bodyIds)
    }

    @Test fun emptyAttachmentsAreNotRemovedWhenTheyCannotFreeSpace() {
        val files = listOf(BlobEntry("empty", 0, 0), BlobEntry("regular", 50, 5))
        assertEquals(listOf("regular"), planEviction(files, emptyList(), emptySet(), 40L).keys)
    }

    @Test fun protectedBodiesAndAttachmentsMayExceedBudget() {
        val result = planEviction(inventory, bodies, setOf("p0", "txt1", "att2"), 0)
        assertEquals(listOf("att1", "txt2"), result.keys)
        assertEquals(listOf(2L), result.bodyIds)
    }
}
