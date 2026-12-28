package com.zmail.core.sync

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Serialize remote changes with pulls for the same mailbox. Idle mailboxes retain no locks. */
internal class MailboxLocks {
    private class Entry(val mutex: Mutex = Mutex(), var users: Int = 0)
    private val entries = mutableMapOf<Long, Entry>()

    suspend fun <T> withLock(id: Long, action: suspend () -> T): T {
        val entry = synchronized(entries) {
            entries.getOrPut(id) { Entry() }.also { it.users++ }
        }
        try {
            return entry.mutex.withLock { action() }
        } finally {
            synchronized(entries) {
                if (--entry.users == 0) entries.remove(id)
            }
        }
    }
}
