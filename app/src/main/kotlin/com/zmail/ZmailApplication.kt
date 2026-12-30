package com.zmail

import android.app.Application
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.zmail.core.storage.AppPreferences
import com.zmail.core.storage.MailAttachmentProvider
import com.zmail.core.storage.ZmailDatabase
import com.zmail.core.sync.BackgroundScheduler
import com.zmail.core.sync.OutboxCoordinator
import com.zmail.core.sync.TempMailClient
import com.zmail.core.sync.TokenBatchRunner
import com.zmail.core.sync.TokenRefreshCoordinator
import com.zmail.core.sync.WritebackCoordinator
import com.zmail.core.sync.ZmailNotifications
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltAndroidApp
class ZmailApplication : Application() {
    @Inject lateinit var database: ZmailDatabase
    @Inject lateinit var appPreferences: AppPreferences
    @Inject lateinit var writebackCoordinator: WritebackCoordinator
    @Inject lateinit var outboxCoordinator: OutboxCoordinator
    @Inject lateinit var tempMailClient: TempMailClient
    @Inject lateinit var tokenRefreshCoordinator: TokenRefreshCoordinator
    @Inject lateinit var tokenBatchRunner: TokenBatchRunner
    @Inject lateinit var otpBackfillCoordinator: com.zmail.core.sync.OtpBackfillCoordinator
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        ZmailNotifications.ensureChannels(this)
        outboxCoordinator.onScheduleWakeup = { delayMs ->
            BackgroundScheduler.scheduleOutboxWakeup(applicationContext, delayMs)
        }
        outboxCoordinator.onCancelWakeup = {
            BackgroundScheduler.cancelOutboxWakeup(applicationContext)
        }
        appScope.launch {
            combine(
                database.accountDao().observeAutoRenewEnabled(),
                appPreferences.settingsFlow.map { it.toTokenRenewalSettings() }.distinctUntilChanged()
            ) { hasAccounts, settings -> hasAccounts to settings }
                .distinctUntilChanged()
                .collect { (hasAccounts, settings) ->
                    BackgroundScheduler.updateMailboxRenewals(applicationContext, hasAccounts, settings)
                    if (hasAccounts && settings.globalAutoRenewEnabled && settings.mode != com.zmail.core.model.TokenRenewalMode.MANUAL_ONLY) {
                        val candidates = database.accountDao().getAllOutlookAccounts()
                            .map { com.zmail.core.storage.TokenCandidateAdapter.from(it) }
                        val delayMs = com.zmail.core.model.TokenRenewalPolicy.computeEarliestWakeupDelayMs(
                            candidates = candidates,
                            settings = settings,
                            nowMs = System.currentTimeMillis()
                        )
                        if (delayMs != null) {
                            BackgroundScheduler.scheduleMailboxRenewWakeup(applicationContext, delayMs, settings)
                        } else {
                            BackgroundScheduler.cancelMailboxRenewWakeup(applicationContext)
                        }
                    } else {
                        BackgroundScheduler.cancelMailboxRenewWakeup(applicationContext)
                    }
                }
        }
        appScope.launch {
            writebackCoordinator.watchQueue { delayMs ->
                BackgroundScheduler.scheduleWritebackWakeup(applicationContext, delayMs)
            }
        }
        appScope.launch {
            runCatching { outboxCoordinator.recoverStaleSendingOnStartup() }
            runCatching { tokenBatchRunner.recoverInterruptedJobs() }
            runCatching { tokenRefreshCoordinator.pruneExpiredHistory() }
            runCatching { tempMailClient.migrateLegacyPlaintextTokensIfNeeded() }
            runCatching { otpBackfillCoordinator.runIfNeeded() }
            MailAttachmentProvider.removeLegacyCopies(cacheDir)
        }
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStop(owner: LifecycleOwner) {
                appScope.launch {
                    val now = System.currentTimeMillis()
                    val hasDueOutbox = database.outboxDao().countDueQueued(now) > 0
                    val writebackAt = database.writebackDao().nextDue()
                    if (writebackAt != null && writebackAt > now) {
                        BackgroundScheduler.scheduleWritebackWakeup(applicationContext, writebackAt - now)
                    }
                    if (hasDueOutbox || (writebackAt != null && writebackAt <= now)) {
                        BackgroundScheduler.enqueueExpeditedDrain(applicationContext)
                    } else {
                        val earliestNext = database.outboxDao().getNextQueuedTime()
                        if (earliestNext != null) {
                            BackgroundScheduler.scheduleOutboxWakeup(
                                applicationContext,
                                (earliestNext - now).coerceAtLeast(0L)
                            )
                        }
                    }
                }
            }
        })
    }
}
