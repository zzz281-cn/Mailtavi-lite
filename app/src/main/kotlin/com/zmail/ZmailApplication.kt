package com.zmail

import android.app.Application
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.zmail.core.storage.ZmailDatabase
import com.zmail.core.sync.BackgroundScheduler
import com.zmail.core.sync.OutboxCoordinator
import com.zmail.core.sync.TempMailClient
import com.zmail.core.sync.ZmailNotifications
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltAndroidApp
class ZmailApplication : Application() {
    @Inject lateinit var database: ZmailDatabase
    @Inject lateinit var outboxCoordinator: OutboxCoordinator
    @Inject lateinit var tempMailClient: TempMailClient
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
            runCatching { outboxCoordinator.recoverStaleSendingOnStartup() }
            runCatching { tempMailClient.migrateLegacyPlaintextTokensIfNeeded() }
        }
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStop(owner: LifecycleOwner) {
                appScope.launch {
                    val now = System.currentTimeMillis()
                    val hasDueOutbox = database.outboxDao().countDueQueued(now) > 0
                    val hasPendingWriteback = database.writebackDao().countPending() > 0
                    if (hasDueOutbox || hasPendingWriteback) {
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
