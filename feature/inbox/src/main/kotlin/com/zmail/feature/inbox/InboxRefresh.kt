package com.zmail.feature.inbox

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class RefreshProgress(
    val total: Int = 0,
    val done: Int = 0,
    val query: InboxQuery? = null
)

internal class InboxRefresh {
    private val current = MutableStateFlow<RefreshProgress?>(null)
    val progress = current.asStateFlow()

    suspend fun runOnce(query: InboxQuery? = null, action: suspend () -> Unit) {
        if (!current.compareAndSet(null, RefreshProgress(query = query))) return
        try {
            action()
        } finally {
            current.value = null
        }
    }

    fun update(total: Int, done: Int) {
        val existing = current.value
        current.value = RefreshProgress(total = total, done = done, query = existing?.query)
    }
}
