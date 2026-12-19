package com.zmail.feature.composer

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test

class ComposerTasksTest {
    @Test fun lateAttachmentReadCannotOverwriteNewDraftOrEnableSend() = runTest {
        val tasks = ComposerTasks(this) { throw it }
        val first = CompletableDeferred<String>()
        val second = CompletableDeferred<String>()
        val events = mutableListOf<String>()
        tasks.load({ withContext(NonCancellable) { first.await() } }) { events += it }
        yield()
        tasks.load({ second.await() }) { events += it }
        first.complete("old")
        yield()
        tasks.start { events += "sent" }
        tasks.start { events += "saved" }
        yield()
        assertTrue(tasks.busy.value)
        assertTrue(events.isEmpty())
        second.complete("new")
        yield()
        assertEquals(listOf("new"), events)
        assertFalse(tasks.busy.value)
        tasks.start { events += "sent" }
        yield()
        assertEquals(listOf("new", "sent"), events)
    }

    @Test fun failedReadDoesNotApplyPartialDraft() = runTest {
        var error: String? = null
        val tasks = ComposerTasks(this) { error = it.message }
        tasks.load<String>({ throw IllegalStateException("missing") }) { fail() }
        yield()
        assertEquals("missing", error)
        assertFalse(tasks.busy.value)
    }
}
