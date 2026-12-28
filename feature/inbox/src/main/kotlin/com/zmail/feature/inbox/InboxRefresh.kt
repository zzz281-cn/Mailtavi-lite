package com.zmail.feature.inbox

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class RefreshProgress(val total: Int = 0, val done: Int = 0)

internal class InboxRefresh {
    private val current = MutableStateFlow<RefreshProgress?>(null)
    val progress = current.asStateFlow()

    suspend fun runOnce(action: suspend () -> Unit) {
        if (!current.compareAndSet(null, RefreshProgress())) return
        try {
            action()
        } finally {
            current.value = null
        }
    }

    fun update(total: Int, done: Int) {
        current.value = RefreshProgress(total, done)
    }
}
