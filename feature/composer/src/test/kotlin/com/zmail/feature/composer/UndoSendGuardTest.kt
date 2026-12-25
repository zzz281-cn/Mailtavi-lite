package com.zmail.feature.composer

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UndoSendGuardTest {

    @Test
    fun exitWhilePersistDraftSuspendedCancelsAndNeverEntersCountdownEvenIfReturnedToForeground() = runBlocking {
        val guard = UndoSendGuard()
        val persistStarted = CompletableDeferred<Unit>()
        val allowPersistFinish = CompletableDeferred<Long>()
        var countdownStarted = 0
        var enqueueCount = 0
        var retainedDraftId: Long? = null

        val token = guard.beginPrepare()!!
        assertTrue(guard.isPreparing.value)

        val prepJob = async {
            guard.runPreparation(
                token = token,
                readWindowSeconds = { 5 },
                persistDraft = {
                    persistStarted.complete(Unit)
                    allowPersistFinish.await()
                }
            )
        }

        // Deterministically pause right inside persistDraftSnapshot while undoSendState would still be null.
        persistStarted.await()

        // Simulate ON_STOP (background) happening before persist completes.
        assertTrue(guard.cancelPending())
        assertFalse(guard.isPreparing.value)
        assertEquals(UndoSendPhase.IDLE, guard.currentPhase())

        // Even if the user immediately returns to the foreground before persistDraft finishes,
        // the cancelled generation MUST stay invalidated.
        allowPersistFinish.complete(42L)
        val outcome = prepJob.await()

        assertTrue(outcome is PrepareOutcome.CancelledAfterPersist)
        retainedDraftId = (outcome as PrepareOutcome.CancelledAfterPersist).saved
        if (outcome is PrepareOutcome.EnterCountdown<*>) {
            countdownStarted++
            enqueueCount++
        }

        assertEquals(42L, retainedDraftId)
        assertEquals(0, countdownStarted)
        assertEquals(0, enqueueCount)
        assertFalse(guard.claimCommit())
    }

    @Test
    fun exitWhileReadingSettingsSuspendedSkipsPersistAndNeverSends() = runBlocking {
        val guard = UndoSendGuard()
        val readStarted = CompletableDeferred<Unit>()
        val allowReadFinish = CompletableDeferred<Int>()
        var persistCalled = false

        val token = guard.beginPrepare()!!
        val prepJob = async {
            guard.runPreparation(
                token = token,
                readWindowSeconds = {
                    readStarted.complete(Unit)
                    allowReadFinish.await()
                },
                persistDraft = {
                    persistCalled = true
                    99L
                }
            )
        }

        readStarted.await()
        assertTrue(guard.cancelPending())
        allowReadFinish.complete(10)

        assertEquals(PrepareOutcome.CancelledBeforePersist, prepJob.await())
        assertFalse(persistCalled)
        assertFalse(guard.isPreparing.value)
    }

    @Test
    fun rotationDuringPersistAllowsCountdownToStartNormally() = runBlocking {
        val guard = UndoSendGuard()
        val persistStarted = CompletableDeferred<Unit>()
        val allowPersistFinish = CompletableDeferred<Long>()

        val token = guard.beginPrepare()!!
        // Double-tap send while preparing must be rejected synchronously.
        assertNull(guard.beginPrepare())

        val prepJob = async {
            guard.runPreparation(
                token = token,
                readWindowSeconds = { 5 },
                persistDraft = {
                    persistStarted.complete(Unit)
                    allowPersistFinish.await()
                }
            )
        }

        persistStarted.await()
        // Rotation (isChangingConfigurations == true) does NOT call cancelPending().
        allowPersistFinish.complete(7L)

        val outcome = prepJob.await()
        assertEquals(PrepareOutcome.EnterCountdown(5, 7L), outcome)
        assertEquals(UndoSendPhase.COUNTDOWN, guard.currentPhase())
        assertFalse(guard.isPreparing.value)

        // Single commit guarantee across Send Now vs timer expiry.
        assertTrue(guard.claimCommit())
        assertFalse(guard.claimCommit())
        assertFalse(guard.cancelPending())
        guard.finishCommit()
        assertEquals(UndoSendPhase.IDLE, guard.currentPhase())
    }

    @Test
    fun disabledWindowReleasesPreparationForLegacyImmediateSend() = runBlocking {
        val guard = UndoSendGuard()
        var persistCalled = false

        val token = guard.beginPrepare()!!
        val outcome = guard.runPreparation(
            token = token,
            readWindowSeconds = { 0 },
            persistDraft = {
                persistCalled = true
                1L
            }
        )

        assertEquals(PrepareOutcome.SendImmediately(0), outcome)
        assertFalse(persistCalled)
        assertEquals(UndoSendPhase.IDLE, guard.currentPhase())
        assertFalse(guard.cancelPending())
    }

    @Test
    fun persistFailureResetsGuardAndAllowsRetry() = runBlocking {
        val guard = UndoSendGuard()
        val token = guard.beginPrepare()!!
        val outcome = guard.runPreparation<Long>(
            token = token,
            readWindowSeconds = { 5 },
            persistDraft = { throw IllegalStateException("disk full") }
        )

        assertTrue(outcome is PrepareOutcome.PersistFailed)
        assertEquals(UndoSendPhase.IDLE, guard.currentPhase())
        assertFalse(guard.isPreparing.value)
        // Guard is clean for a subsequent attempt.
        assertTrue(guard.beginPrepare() != null)
    }

    @Test
    fun staleCachedZeroWhenSettingsEnabledStillCancelsDuringAsyncRead() = runBlocking {
        // Mirrors unified send(): beginPrepare() is ALWAYS invoked synchronously before reading settings.
        val guard = UndoSendGuard()
        val settingsReadStarted = CompletableDeferred<Unit>()
        val allowSettingsReadFinish = CompletableDeferred<Int>()
        var persistCalled = false
        var immediateSendCalled = false
        var countdownStarted = false

        val token = guard.beginPrepare()!!
        val prepJob = async {
            guard.runPreparation(
                token = token,
                readWindowSeconds = {
                    settingsReadStarted.complete(Unit)
                    allowSettingsReadFinish.await()
                },
                persistDraft = {
                    persistCalled = true
                    123L
                }
            )
        }

        settingsReadStarted.await()
        // User backgrounds/exits BEFORE async settings read returns 5s (previously missed when cache was 0).
        assertTrue(guard.cancelPending())
        allowSettingsReadFinish.complete(5)

        val outcome = prepJob.await()
        if (outcome is PrepareOutcome.SendImmediately) immediateSendCalled = true
        if (outcome is PrepareOutcome.EnterCountdown<*>) countdownStarted = true

        assertEquals(PrepareOutcome.CancelledBeforePersist, outcome)
        assertFalse(persistCalled)
        assertFalse(immediateSendCalled)
        assertFalse(countdownStarted)
        assertEquals(UndoSendPhase.IDLE, guard.currentPhase())
    }
}
