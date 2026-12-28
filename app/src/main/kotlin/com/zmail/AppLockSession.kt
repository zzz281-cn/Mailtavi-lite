package com.zmail

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel

/** Keep authentication across configuration changes, never in saved state after process death. */
internal class AppLockSession : ViewModel() {
    var locked by mutableStateOf(true)
        private set
    private var backgroundedAt: Long? = null

    fun unlock() {
        locked = false
        backgroundedAt = null
    }

    fun background(elapsedMs: Long, timeoutSeconds: Int) {
        if (backgroundedAt == null) backgroundedAt = elapsedMs
        if (timeoutSeconds <= 0) locked = true
    }

    fun foreground(elapsedMs: Long, timeoutSeconds: Int) {
        val stoppedAt = backgroundedAt ?: return
        backgroundedAt = null
        val elapsed = elapsedMs - stoppedAt
        if (elapsed < 0 || elapsed >= timeoutSeconds * 1_000L) locked = true
    }
}
