package com.zmail.feature.composer

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal enum class UndoSendPhase {
    IDLE,
    PREPARING,
    COUNTDOWN,
    COMMITTING
}

internal sealed interface PrepareOutcome<out T> {
    data class EnterCountdown<T>(val windowSeconds: Int, val saved: T) : PrepareOutcome<T>
    data class SendImmediately(val windowSeconds: Int) : PrepareOutcome<Nothing>
    data class CancelledAfterPersist<T>(val saved: T) : PrepareOutcome<T>
    data object CancelledBeforePersist : PrepareOutcome<Nothing>
    data class PersistFailed(val error: Exception) : PrepareOutcome<Nothing>
}

/**
 * Thread-safe synchronous generation guard covering both undo-send preparation
 * (reading settings + persisting draft/attachments) and the active countdown.
 *
 * Ensures that Back / Close / ON_STOP (non-configuration-change) / onCleared()
 * occurring while draft persistence is still suspended synchronously invalidates
 * the in-flight send generation so that completion — even after immediately
 * returning to the foreground — can never start the countdown or enqueue a send.
 */
internal class UndoSendGuard {
    private val lock = Any()
    private var epoch = 0L
    private var phase = UndoSendPhase.IDLE
    private var commitClaimed = false

    private val _isPreparing = MutableStateFlow(false)
    val isPreparing: StateFlow<Boolean> = _isPreparing.asStateFlow()

    fun currentPhase(): UndoSendPhase = synchronized(lock) { phase }

    fun isActiveOrPreparing(): Boolean = synchronized(lock) {
        phase == UndoSendPhase.PREPARING || phase == UndoSendPhase.COUNTDOWN
    }

    /** Synchronously begins an undo-send preparation generation on the caller thread. */
    fun beginPrepare(): Long? = synchronized(lock) {
        if (phase != UndoSendPhase.IDLE) return null
        commitClaimed = false
        phase = UndoSendPhase.PREPARING
        _isPreparing.value = true
        epoch += 1L
        epoch
    }

    fun isPrepareCurrent(token: Long): Boolean = synchronized(lock) {
        epoch == token && phase == UndoSendPhase.PREPARING
    }

    /** Releases preparation when the user explicitly disabled the undo window (0s). */
    fun releaseForImmediateSend(token: Long): Boolean = synchronized(lock) {
        if (epoch != token || phase != UndoSendPhase.PREPARING) return false
        phase = UndoSendPhase.IDLE
        _isPreparing.value = false
        true
    }

    /** Transitions PREPARING -> COUNTDOWN only if [token] has not been cancelled. */
    fun enterCountdown(token: Long): Boolean = synchronized(lock) {
        if (epoch != token || phase != UndoSendPhase.PREPARING) {
            if (phase != UndoSendPhase.PREPARING) _isPreparing.value = false
            return false
        }
        phase = UndoSendPhase.COUNTDOWN
        _isPreparing.value = false
        true
    }

    fun abortPrepareIfCurrent(token: Long): Boolean = synchronized(lock) {
        if (epoch != token || phase != UndoSendPhase.PREPARING) return false
        epoch += 1L
        commitClaimed = true
        phase = UndoSendPhase.IDLE
        _isPreparing.value = false
        true
    }

    /**
     * Synchronously cancels either an in-flight preparation or an active countdown.
     * Returns true when a pending send was actually cancelled.
     */
    fun cancelPending(): Boolean = synchronized(lock) {
        when (phase) {
            UndoSendPhase.PREPARING -> {
                epoch += 1L
                commitClaimed = true
                phase = UndoSendPhase.IDLE
                _isPreparing.value = false
                true
            }
            UndoSendPhase.COUNTDOWN -> {
                if (commitClaimed) return false
                commitClaimed = true
                epoch += 1L
                phase = UndoSendPhase.IDLE
                _isPreparing.value = false
                true
            }
            UndoSendPhase.IDLE, UndoSendPhase.COMMITTING -> false
        }
    }

    /** Claims the single allowed commit transition from COUNTDOWN. */
    fun claimCommit(): Boolean = synchronized(lock) {
        if (phase != UndoSendPhase.COUNTDOWN || commitClaimed) return false
        commitClaimed = true
        phase = UndoSendPhase.COMMITTING
        _isPreparing.value = false
        true
    }

    fun finishCommit() = synchronized(lock) {
        if (phase == UndoSendPhase.COMMITTING) {
            phase = UndoSendPhase.IDLE
        }
        _isPreparing.value = false
    }

    /** Runs the exact suspendable preparation sequence protected by [token]. */
    suspend fun <T> runPreparation(
        token: Long,
        readWindowSeconds: suspend () -> Int,
        persistDraft: suspend () -> T
    ): PrepareOutcome<T> {
        val windowSeconds = readWindowSeconds()
        if (windowSeconds <= 0) {
            return if (releaseForImmediateSend(token)) {
                PrepareOutcome.SendImmediately(windowSeconds)
            } else {
                PrepareOutcome.CancelledBeforePersist
            }
        }
        if (!isPrepareCurrent(token)) {
            return PrepareOutcome.CancelledBeforePersist
        }
        val saved = try {
            persistDraft()
        } catch (e: Exception) {
            return if (abortPrepareIfCurrent(token)) {
                PrepareOutcome.PersistFailed(e)
            } else {
                PrepareOutcome.CancelledBeforePersist
            }
        }
        return if (enterCountdown(token)) {
            PrepareOutcome.EnterCountdown(windowSeconds, saved)
        } else {
            PrepareOutcome.CancelledAfterPersist(saved)
        }
    }
}
