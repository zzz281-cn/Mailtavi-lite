package com.zmail

import android.app.Application
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.zmail.core.storage.ZmailDatabase
import com.zmail.core.sync.BackgroundScheduler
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
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        ZmailNotifications.ensureChannels(this)
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStop(owner: LifecycleOwner) {
                appScope.launch {
                    val hasPending = database.outboxDao().countPending() > 0 ||
                        database.writebackDao().countPending() > 0
                    if (hasPending) {
                        BackgroundScheduler.enqueueExpeditedDrain(applicationContext)
                    }
                }
            }
        })
    }
}
