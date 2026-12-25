package com.zmail.core.sync

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.zmail.core.storage.MessageEntity
import com.zmail.core.storage.ZmailDatabase
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.TimeUnit

@EntryPoint
@InstallIn(SingletonComponent::class)
interface SyncWorkerEntryPoint {
    fun syncCoordinator(): TieredSyncCoordinator
    fun writebackCoordinator(): WritebackCoordinator
    fun outboxCoordinator(): OutboxCoordinator
    fun tokenRefreshCoordinator(): TokenRefreshCoordinator
    fun database(): ZmailDatabase
}

object ZmailNotifications {
    const val CHANNEL_NEW_MAIL = "zmail_new_mail"
    const val CHANNEL_MAINTENANCE = "zmail_maintenance"

    const val EXTRA_OTP = "extra_otp"
    const val EXTRA_MESSAGE_ID = "extra_message_id"
    const val EXTRA_ACCOUNT_ID = "extra_account_id"
    const val EXTRA_NOTIFICATION_ID = "extra_notification_id"

    fun ensureChannels(context: Context) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val mailChannel = NotificationChannel(
            CHANNEL_NEW_MAIL,
            "新邮件与验证码",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "P0 主力账号新邮件到达与验证码快捷复制通知"
        }
        val maintChannel = NotificationChannel(
            CHANNEL_MAINTENANCE,
            "后台维护任务",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "批量刷新 Outlook Token 与队列同步进度"
        }
        manager.createNotificationChannel(mailChannel)
        manager.createNotificationChannel(maintChannel)
    }

    fun showNewMailNotification(context: Context, email: String, message: MessageEntity) {
        ensureChannels(context)
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val notifId = (message.id and 0x7FFF_FFFF).toInt().coerceAtLeast(1000)

        val launchIntent = context.packageManager.getLaunchIntentForPackage(context.packageName)?.apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_MESSAGE_ID, message.id)
        }
        val contentPending = launchIntent?.let {
            PendingIntent.getActivity(
                context,
                notifId,
                it,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        val builder = NotificationCompat.Builder(context, CHANNEL_NEW_MAIL)
            .setSmallIcon(android.R.drawable.ic_dialog_email)
            .setContentTitle(message.fromName.ifBlank { message.fromAddr.ifBlank { email } })
            .setContentText(message.subject.ifBlank { "(无主题)" })
            .setSubText(email)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .apply { if (contentPending != null) setContentIntent(contentPending) }

        val otp = message.extractedOtp
        if (!otp.isNullOrBlank()) {
            val copyIntent = Intent(context, CopyOtpReceiver::class.java).apply {
                putExtra(EXTRA_OTP, otp)
                putExtra(EXTRA_MESSAGE_ID, message.id)
                putExtra(EXTRA_ACCOUNT_ID, message.accountId)
                putExtra(EXTRA_NOTIFICATION_ID, notifId)
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            val pending = PendingIntent.getBroadcast(context, notifId, copyIntent, flags)
            builder.addAction(android.R.drawable.ic_menu_save, "复制验证码 $otp", pending)
        }

        runCatching { manager.notify(notifId, builder.build()) }
    }
}

class CopyOtpReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val otp = intent.getStringExtra(ZmailNotifications.EXTRA_OTP) ?: return
        val messageId = intent.getLongExtra(ZmailNotifications.EXTRA_MESSAGE_ID, -1L)
        val accountId = intent.getLongExtra(ZmailNotifications.EXTRA_ACCOUNT_ID, -1L)
        val notifId = intent.getIntExtra(ZmailNotifications.EXTRA_NOTIFICATION_ID, -1)

        SensitiveClipboard.copy(context, "验证码", otp)
        Toast.makeText(context, "已复制验证码: $otp", Toast.LENGTH_SHORT).show()

        if (notifId > 0) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(notifId)
        }

        if (messageId > 0L && accountId > 0L) {
            val pendingResult = goAsync()
            val entry = EntryPointAccessors.fromApplication(context.applicationContext, SyncWorkerEntryPoint::class.java)
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    entry.writebackCoordinator().enqueueSetSeen(accountId, messageId, true)
                } finally {
                    pendingResult.finish()
                }
            }
        }
    }
}

class MailboxRenewWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val entry = EntryPointAccessors.fromApplication(applicationContext, SyncWorkerEntryPoint::class.java)
        val dao = entry.database().accountDao()
        val ids = dao.autoRenewCandidates(System.currentTimeMillis() - TimeUnit.DAYS.toMillis(1))
        for (id in ids) {
            val current = dao.getById(id) ?: continue
            if (current.autoRenew && current.status in setOf("ACTIVE", "ERROR")) {
                entry.tokenRefreshCoordinator().refreshSingleAccount(id)
            }
        }
        return Result.success()
    }
}

object BackgroundScheduler {
    fun ensureMailboxRenewals(context: Context) {
        val req = PeriodicWorkRequestBuilder<MailboxRenewWorker>(24, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
            "mailbox_auto_renew", ExistingPeriodicWorkPolicy.KEEP, req
        )
    }

    private const val WORK_PERIODIC_SYNC = "zmail_p0_periodic_sync"
    private const val WORK_DRAIN_NOW = "zmail_background_drain"
    private const val WORK_OUTBOX_WAKEUP = "zmail_outbox_retry_wakeup"

    fun updatePeriodicSync(context: Context, enabled: Boolean, intervalMinutes: Int) {
        val wm = WorkManager.getInstance(context.applicationContext)
        if (!enabled) {
            wm.cancelUniqueWork(WORK_PERIODIC_SYNC)
            return
        }
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .setRequiresBatteryNotLow(true)
            .build()
        val req = PeriodicWorkRequestBuilder<P0SyncWorker>(
            intervalMinutes.coerceAtLeast(15).toLong(),
            TimeUnit.MINUTES
        )
            .setConstraints(constraints)
            .build()
        wm.enqueueUniquePeriodicWork(WORK_PERIODIC_SYNC, ExistingPeriodicWorkPolicy.UPDATE, req)
    }

    fun enqueueExpeditedDrain(context: Context) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val req = OneTimeWorkRequestBuilder<P0SyncWorker>()
            .setConstraints(constraints)
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniqueWork(WORK_DRAIN_NOW, ExistingWorkPolicy.KEEP, req)
    }

    fun scheduleOutboxWakeup(context: Context, delayMs: Long) {
        val safeDelay = delayMs.coerceAtLeast(0L)
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val req = OneTimeWorkRequestBuilder<P0SyncWorker>()
            .setConstraints(constraints)
            .setInitialDelay(safeDelay, TimeUnit.MILLISECONDS)
            .build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniqueWork(WORK_OUTBOX_WAKEUP, ExistingWorkPolicy.REPLACE, req)
    }

    fun cancelOutboxWakeup(context: Context) {
        WorkManager.getInstance(context.applicationContext)
            .cancelUniqueWork(WORK_OUTBOX_WAKEUP)
    }
}

class P0SyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun getForegroundInfo(): ForegroundInfo {
        ZmailNotifications.ensureChannels(applicationContext)
        val notification = NotificationCompat.Builder(applicationContext, ZmailNotifications.CHANNEL_MAINTENANCE)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("Mailtavi lite 后台同步")
            .setContentText("正在处理邮件队列与主力收件箱")
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(FOREGROUND_NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(FOREGROUND_NOTIF_ID, notification)
        }
    }

    override suspend fun doWork(): Result {
        val entry = EntryPointAccessors.fromApplication(applicationContext, SyncWorkerEntryPoint::class.java)
        // Strict 25-second budget for lightweight background execution
        var shouldRetry = false
        val completed = withTimeoutOrNull(25_000L) {
            try {
                entry.outboxCoordinator().drainOutbox()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("P0SyncWorker", "Outbox drain failed in background", e)
                shouldRetry = true
            }
            try {
                entry.writebackCoordinator().drainDueWritebacks()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("P0SyncWorker", "Writeback drain failed in background", e)
                shouldRetry = true
            }
            val reports = try {
                entry.syncCoordinator().syncPinnedAccounts()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("P0SyncWorker", "Pinned account sync failed in background", e)
                shouldRetry = true
                emptyList()
            }
            if (reports.isNotEmpty() && reports.all { !it.success }) {
                shouldRetry = true
            }
            for (r in reports) {
                if (r.newlyArrivedUnread.isEmpty() || entry.database().accountDao().getById(r.accountId)?.mailAlerts != true) continue
                for (msg in r.newlyArrivedUnread) {
                    ZmailNotifications.showNewMailNotification(applicationContext, r.email, msg)
                }
            }
        }
        if (completed == null) {
            android.util.Log.w("P0SyncWorker", "Background sync timed out at 25s")
            shouldRetry = true
        }
        return if (shouldRetry && runAttemptCount < 3) Result.retry() else Result.success()
    }

    companion object {
        private const val FOREGROUND_NOTIF_ID = 4200
    }
}

class TokenRefreshForegroundService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var activeJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            activeJob?.cancel()
            stopSelf()
            return START_NOT_STICKY
        }

        ZmailNotifications.ensureChannels(this)
        val initialNotif = buildProgressNotification("正在准备续期 Outlook Token…", 0, 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, initialNotif, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIF_ID, initialNotif)
        }

        val targetIds = intent?.getLongArrayExtra(EXTRA_ACCOUNT_IDS)?.toList()
        val entry = EntryPointAccessors.fromApplication(applicationContext, SyncWorkerEntryPoint::class.java)
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        activeJob?.cancel()
        activeJob = serviceScope.launch {
            try {
                val ids = targetIds ?: entry.tokenRefreshCoordinator().getExpiringCandidateIds(daysAhead = 7)
                if (ids.isEmpty()) {
                    manager.notify(NOTIF_ID_DONE, buildDoneNotification("没有需要续期的临期 Outlook 账号"))
                    return@launch
                }
                entry.tokenRefreshCoordinator().refreshBatch(ids).collect { p ->
                    val text = "进度 ${p.completed}/${p.total} · 轮换 ${p.rotatedCount} · 有效 ${p.validUnrotatedCount} · 失败 ${p.failedCount}"
                    manager.notify(NOTIF_ID, buildProgressNotification(text, p.completed, p.total))
                    if (p.completed >= p.total) {
                        manager.notify(NOTIF_ID_DONE, buildDoneNotification("Token 续期完成：$text"))
                    }
                }
            } finally {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf(startId)
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun buildProgressNotification(text: String, progress: Int, max: Int) =
        NotificationCompat.Builder(this, ZmailNotifications.CHANNEL_MAINTENANCE)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("Mailtavi lite 批量刷新 Token")
            .setContentText(text)
            .setOngoing(true)
            .setProgress(max, progress, max == 0)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "取消",
                PendingIntent.getService(
                    this,
                    1,
                    Intent(this, TokenRefreshForegroundService::class.java).setAction(ACTION_CANCEL),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            )
            .build()

    private fun buildDoneNotification(text: String) =
        NotificationCompat.Builder(this, ZmailNotifications.CHANNEL_MAINTENANCE)
            .setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
            .setContentTitle("Mailtavi lite Token 续期")
            .setContentText(text)
            .setAutoCancel(true)
            .build()

    companion object {
        const val ACTION_START = "com.zmail.action.START_TOKEN_REFRESH"
        const val ACTION_CANCEL = "com.zmail.action.CANCEL_TOKEN_REFRESH"
        const val EXTRA_ACCOUNT_IDS = "extra_account_ids"
        private const val NOTIF_ID = 4100
        private const val NOTIF_ID_DONE = 4101

        fun start(context: Context, accountIds: LongArray? = null) {
            val intent = Intent(context, TokenRefreshForegroundService::class.java).apply {
                action = ACTION_START
                if (accountIds != null) putExtra(EXTRA_ACCOUNT_IDS, accountIds)
            }
            context.startForegroundService(intent)
        }
    }
}
