package com.zmail.core.sync

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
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
import androidx.work.workDataOf
import com.zmail.core.model.TokenBatchJobStatus
import com.zmail.core.model.TokenBatchRunMode
import com.zmail.core.model.TokenRefreshSource
import com.zmail.core.model.TokenRefreshTrigger
import com.zmail.core.model.TokenRenewalMode
import com.zmail.core.model.TokenRenewalPolicy
import com.zmail.core.model.TokenRenewalSettings
import com.zmail.core.storage.AppPreferences
import com.zmail.core.storage.MessageEntity
import com.zmail.core.storage.ZmailDatabase
import com.zmail.core.storage.toTokenCandidateSnapshot
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

@EntryPoint
@InstallIn(SingletonComponent::class)
interface SyncWorkerEntryPoint {
    fun syncCoordinator(): TieredSyncCoordinator
    fun writebackCoordinator(): WritebackCoordinator
    fun outboxCoordinator(): OutboxCoordinator
    fun tokenRefreshCoordinator(): TokenRefreshCoordinator
    fun tokenBatchRunner(): TokenBatchRunner
    fun database(): ZmailDatabase
    fun preferences(): AppPreferences
}

// Reserve positive IDs for foreground services. Different mail must not share a PendingIntent.
internal fun mailNotificationId(id: Long): Int = id.hashCode() or Int.MIN_VALUE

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
            description = "P0 主要账号新邮件到达与验证码快捷复制通知"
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
        val notifId = mailNotificationId(message.id)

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
        Toast.makeText(context, "已复制验证码", Toast.LENGTH_SHORT).show()

        if (intent.hasExtra(ZmailNotifications.EXTRA_NOTIFICATION_ID)) {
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

internal fun hasWifiTransport(context: Context): Boolean {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
    val network = cm.activeNetwork ?: return false
    val caps = cm.getNetworkCapabilities(network) ?: return false
    return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
}

class MailboxRenewWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val entry = EntryPointAccessors.fromApplication(applicationContext, SyncWorkerEntryPoint::class.java)
        val coordinator = entry.tokenRefreshCoordinator()
        val settings = entry.preferences().snapshot().toTokenRenewalSettings()
        coordinator.pruneExpiredHistory()

        if (!settings.globalAutoRenewEnabled || settings.mode == TokenRenewalMode.MANUAL_ONLY) {
            return Result.success()
        }

        val now = System.currentTimeMillis()
        // Strict Wi-Fi check: UNMETERED alone can match Ethernet or VPN.
        if (!TokenRenewalPolicy.allowsNetworkTransport(settings.requireWifi, hasWifiTransport(applicationContext))) {
            scheduleEarliestNext(entry, settings, now, fallbackDelayMs = TimeUnit.HOURS.toMillis(1))
            return Result.success()
        }

        // If WorkManager woke up outside the configured window, schedule the next window start instead of waiting 24h.
        if (!TokenRenewalPolicy.isInTimeWindow(now, settings.windowStartHour, settings.windowEndHour)) {
            val nextStart = TokenRenewalPolicy.nextWindowStartMs(now, settings.windowStartHour, settings.windowEndHour)
            BackgroundScheduler.scheduleMailboxRenewWakeup(
                applicationContext,
                (nextStart - now).coerceAtLeast(TokenRenewalPolicy.MINUTE_MS),
                settings
            )
            return Result.success()
        }

        val candidateIds = coordinator.getAutoRenewCandidateIds(settings = settings, nowMs = now)
        if (candidateIds.isEmpty()) {
            coordinator.recalculateAllSchedules(settings = settings, nowMs = now)
            scheduleEarliestNext(entry, settings, now)
            return Result.success()
        }

        val runner = entry.tokenBatchRunner()
        val enqueued = runner.createOrReuseJob(
            mode = TokenBatchRunMode.SELECTED,
            trigger = TokenRefreshTrigger.BACKGROUND_AUTO,
            explicitAccountIds = candidateIds
        )
        val jobId = when (enqueued) {
            is TokenBatchEnqueueResult.Created -> enqueued.jobId
            is TokenBatchEnqueueResult.Reused -> {
                // Never silently resume a user-paused batch from background worker.
                if (enqueued.status == TokenBatchJobStatus.PAUSED.name || runner.isJobRunningInProcess(enqueued.jobId)) {
                    scheduleEarliestNext(entry, settings, now, fallbackDelayMs = TimeUnit.HOURS.toMillis(6))
                    return Result.success()
                }
                enqueued.jobId
            }
            TokenBatchEnqueueResult.Empty -> {
                scheduleEarliestNext(entry, settings, now)
                return Result.success()
            }
        }

        val finalJob = try {
            runner.executeJob(jobId, origin = TokenRefreshSource.BACKGROUND_WORKER)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return if (runAttemptCount < 2) Result.retry() else Result.success()
        }

        val doneAt = System.currentTimeMillis()
        coordinator.recalculateAllSchedules(settings = settings, nowMs = doneAt)
        scheduleEarliestNext(entry, settings, doneAt)

        if (finalJob != null && finalJob.completedCount > 0) {
            ZmailNotifications.ensureChannels(applicationContext)
            val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val summary = "自动续期完成：轮换 ${finalJob.rotatedCount} · 有效 ${finalJob.validUnrotatedCount} · 失败 ${finalJob.failedCount}" +
                if (finalJob.needsAuthCount > 0) " · 需重授权 ${finalJob.needsAuthCount}" else ""
            val notif = NotificationCompat.Builder(applicationContext, ZmailNotifications.CHANNEL_MAINTENANCE)
                .setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
                .setContentTitle("Mailtavi lite 自动续期")
                .setContentText(summary)
                .setAutoCancel(true)
                .build()
            runCatching { nm.notify(TokenRefreshForegroundService.NOTIF_ID_AUTO_DONE, notif) }
        }
        return Result.success()
    }

    private suspend fun scheduleEarliestNext(
        entry: SyncWorkerEntryPoint,
        settings: TokenRenewalSettings,
        nowMs: Long,
        fallbackDelayMs: Long? = null
    ) {
        val candidates = entry.database().accountDao().getAllOutlookAccounts()
            .map { it.toTokenCandidateSnapshot() }
        val delayMs = TokenRenewalPolicy.computeEarliestWakeupDelayMs(
            candidates = candidates,
            settings = settings,
            nowMs = nowMs
        ) ?: fallbackDelayMs
        if (delayMs != null) {
            BackgroundScheduler.scheduleMailboxRenewWakeup(applicationContext, delayMs, settings)
        } else {
            BackgroundScheduler.cancelMailboxRenewWakeup(applicationContext)
        }
    }
}

object BackgroundScheduler {
    fun updateMailboxRenewals(
        context: Context,
        hasAutoRenewAccounts: Boolean,
        settings: TokenRenewalSettings = TokenRenewalSettings()
    ) {
        val manager = WorkManager.getInstance(context.applicationContext)
        val norm = settings.normalized()
        if (!hasAutoRenewAccounts || !norm.globalAutoRenewEnabled || norm.mode == TokenRenewalMode.MANUAL_ONLY) {
            manager.cancelUniqueWork(WORK_AUTO_RENEW)
            manager.cancelUniqueWork(WORK_AUTO_RENEW_WAKEUP)
            return
        }
        val now = System.currentTimeMillis()
        val windowStart = TokenRenewalPolicy.nextWindowStartMs(
            fromMs = now,
            startHour = norm.windowStartHour,
            endHour = norm.windowEndHour,
            zoneId = ZoneId.systemDefault()
        )
        val initialDelayMs = (windowStart - now).coerceAtLeast(0L)
        val constraints = buildRenewalConstraints(norm)
        // PeriodicWorkRequest is a best-effort 24h safety net (OS Doze may defer exact execution).
        // Missed windows and short retry/429 backoffs are handled via `scheduleMailboxRenewWakeup`.
        val req = PeriodicWorkRequestBuilder<MailboxRenewWorker>(24, TimeUnit.HOURS)
            .setConstraints(constraints)
            .setInitialDelay(initialDelayMs, TimeUnit.MILLISECONDS)
            .build()
        manager.enqueueUniquePeriodicWork(
            WORK_AUTO_RENEW, ExistingPeriodicWorkPolicy.UPDATE, req
        )
    }

    fun scheduleMailboxRenewWakeup(
        context: Context,
        delayMs: Long,
        settings: TokenRenewalSettings = TokenRenewalSettings()
    ) {
        val norm = settings.normalized()
        if (!norm.globalAutoRenewEnabled || norm.mode == TokenRenewalMode.MANUAL_ONLY) {
            cancelMailboxRenewWakeup(context)
            return
        }
        val safeDelay = delayMs.coerceIn(TokenRenewalPolicy.MINUTE_MS, TokenRenewalPolicy.DAY_MS)
        val req = OneTimeWorkRequestBuilder<MailboxRenewWorker>()
            .setConstraints(buildRenewalConstraints(norm))
            .setInitialDelay(safeDelay, TimeUnit.MILLISECONDS)
            .build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniqueWork(WORK_AUTO_RENEW_WAKEUP, ExistingWorkPolicy.REPLACE, req)
    }

    fun cancelMailboxRenewWakeup(context: Context) {
        WorkManager.getInstance(context.applicationContext)
            .cancelUniqueWork(WORK_AUTO_RENEW_WAKEUP)
    }

    private fun buildRenewalConstraints(settings: TokenRenewalSettings): Constraints =
        Constraints.Builder()
            .setRequiredNetworkType(if (settings.requireWifi) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .setRequiresCharging(settings.requireCharging)
            .build()

    private const val WORK_AUTO_RENEW = "mailbox_auto_renew"
    private const val WORK_AUTO_RENEW_WAKEUP = "mailbox_auto_renew_wakeup"
    private const val WORK_PERIODIC_SYNC = "zmail_p0_periodic_sync"
    private const val WORK_DRAIN_NOW = "zmail_background_drain"
    internal const val TASK = "mail_task"
    internal const val QUEUES = "queues"
    internal const val OUTBOX = "outbox"
    internal const val WRITEBACK = "writeback"
    private const val WORK_WRITEBACK_WAKEUP = "zmail_writeback_retry_wakeup"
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
            .setInputData(workDataOf(TASK to QUEUES))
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
            .setInputData(workDataOf(TASK to OUTBOX))
            .setInitialDelay(safeDelay, TimeUnit.MILLISECONDS)
            .build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniqueWork(WORK_OUTBOX_WAKEUP, ExistingWorkPolicy.REPLACE, req)
    }

    fun scheduleWritebackWakeup(context: Context, delayMs: Long) {
        val req = OneTimeWorkRequestBuilder<P0SyncWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInputData(workDataOf(TASK to WRITEBACK))
            .setInitialDelay(delayMs.coerceAtLeast(0L), TimeUnit.MILLISECONDS)
            .build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniqueWork(WORK_WRITEBACK_WAKEUP, ExistingWorkPolicy.REPLACE, req)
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
            .setContentText("正在处理邮件队列与主要收件箱")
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
        val task = inputData.getString(BackgroundScheduler.TASK)
        val completed = withTimeoutOrNull(25_000L) {
            // An unrelated slow delivery must not consume the entire polling budget.
            val outbox = async {
                task == BackgroundScheduler.WRITEBACK ||
                    attempt("Outbox") { entry.outboxCoordinator().drainOutbox() }
            }
            val writeback = async {
                task == BackgroundScheduler.OUTBOX ||
                    attempt("Writeback") { entry.writebackCoordinator().drainDueWritebacks() }
            }
            val inbox = async {
                task != null || attempt("Pinned sync") {
                    if (entry.preferences().snapshot().backgroundSyncEnabled) syncPinned(entry)
                }
            }
            awaitAll(outbox, writeback, inbox).all { it }
        }
        val shouldRetry = completed != true
        return if (shouldRetry && runAttemptCount < 3) Result.retry() else Result.success()
    }

    private suspend fun attempt(name: String, work: suspend () -> Unit): Boolean {
        return try {
            work()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("P0SyncWorker", "$name failed: ${e.javaClass.simpleName}")
            false
        }
    }

    private suspend fun syncPinned(entry: SyncWorkerEntryPoint) {
        var attempts = 0
        var successes = 0
        entry.syncCoordinator().pinnedReports().collect { report ->
            attempts++
            if (report.success) successes++
            if (report.newlyArrivedUnread.isEmpty()) return@collect
            val account = entry.database().accountDao().getById(report.accountId)
            if (account?.mailAlerts == true && account.status != "DISABLED") {
                for (message in report.newlyArrivedUnread) {
                    ZmailNotifications.showNewMailNotification(applicationContext, report.email, message)
                }
            }
        }
        check(attempts == 0 || successes > 0) { "本次收件箱同步均未成功" }
    }

    companion object {
        private const val FOREGROUND_NOTIF_ID = 4200
    }
}

class TokenRefreshForegroundService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val runningJobs = ConcurrentHashMap<Long, Job>()
    private val pendingStartIds = ConcurrentHashMap.newKeySet<Int>()
    private val latestStartId = java.util.concurrent.atomic.AtomicInteger(0)

    override fun onBind(intent: Intent?): IBinder? = null

    private fun finishStartIfIdle(startId: Int) {
        pendingStartIds.remove(startId)
        if (runningJobs.isEmpty() && pendingStartIds.isEmpty()) {
            if (stopSelfResult(latestStartId.get())) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStartId.updateAndGet { prev -> maxOf(prev, startId) }
        val entry = EntryPointAccessors.fromApplication(applicationContext, SyncWorkerEntryPoint::class.java)
        val runner = entry.tokenBatchRunner()
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        ZmailNotifications.ensureChannels(this)
        when (intent?.action) {
            ACTION_CANCEL -> {
                val targetId = intent.getLongExtra(EXTRA_JOB_ID, -1L)
                pendingStartIds.add(startId)
                serviceScope.launch {
                    try {
                        withContext(NonCancellable) {
                            if (targetId > 0L) {
                                runner.cancelJob(targetId)
                                runningJobs.remove(targetId)?.cancel()
                                manager.notify(NOTIF_ID_DONE, buildDoneNotification("已取消 Token 续期任务 #$targetId"))
                            }
                        }
                    } finally {
                        finishStartIfIdle(startId)
                    }
                }
                return START_NOT_STICKY
            }
            ACTION_PAUSE -> {
                val targetId = intent.getLongExtra(EXTRA_JOB_ID, -1L)
                pendingStartIds.add(startId)
                serviceScope.launch {
                    try {
                        withContext(NonCancellable) {
                            if (targetId > 0L) {
                                runner.pauseJob(targetId)
                                runningJobs.remove(targetId)?.cancel()
                                manager.notify(NOTIF_ID_DONE, buildDoneNotification("已暂停 Token 续期任务 #$targetId，可随时继续"))
                            }
                        }
                    } finally {
                        finishStartIfIdle(startId)
                    }
                }
                return START_NOT_STICKY
            }
        }

        val jobIdExtra = intent?.getLongExtra(EXTRA_JOB_ID, -1L) ?: -1L
        val modeExtra = intent?.getStringExtra(EXTRA_MODE)
            ?.let { runCatching { TokenBatchRunMode.valueOf(it) }.getOrNull() }
            ?: TokenBatchRunMode.EXPIRING
        val originExtra = intent?.getStringExtra(EXTRA_ORIGIN)
            ?.let { runCatching { TokenRefreshSource.valueOf(it) }.getOrNull() }
            ?: TokenRefreshSource.TOKEN_MANAGER

        if (runningJobs.isEmpty()) {
            val initialNotif = buildProgressNotification("正在准备续期 Outlook Token…", 0, 0, jobIdExtra)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIF_ID, initialNotif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(NOTIF_ID, initialNotif)
            }
        }

        // Deduplicate repeated starts for the same already-running job without cancelling anything.
        if (jobIdExtra > 0L && runningJobs[jobIdExtra]?.isActive == true) {
            return START_NOT_STICKY
        }

        pendingStartIds.add(startId)
        val launchJob = serviceScope.launch {
            var resolvedJobId = -1L
            try {
                val jobId = if (jobIdExtra > 0L) {
                    val live = runner.getJob(jobIdExtra)
                    when {
                        live == null -> return@launch
                        live.status == TokenBatchJobStatus.RUNNING.name && runner.isJobRunningInProcess(jobIdExtra) -> {
                            return@launch
                        }
                        live.status in setOf(TokenBatchJobStatus.PAUSED.name, TokenBatchJobStatus.FAILED.name) -> {
                            if (!runner.prepareResumeJob(jobIdExtra)) return@launch
                            jobIdExtra
                        }
                        live.status == TokenBatchJobStatus.RUNNING.name -> jobIdExtra
                        else -> return@launch
                    }
                } else {
                    val trigger = when (modeExtra) {
                        TokenBatchRunMode.ALL -> TokenRefreshTrigger.MANUAL_ALL
                        TokenBatchRunMode.SELECTED -> TokenRefreshTrigger.MANUAL_SELECTED
                        TokenBatchRunMode.EXPIRING -> TokenRefreshTrigger.MANUAL_EXPIRING
                        TokenBatchRunMode.SINGLE -> TokenRefreshTrigger.MANUAL_SINGLE
                        TokenBatchRunMode.RETRY_FAILED -> TokenRefreshTrigger.MANUAL_RETRY_FAILED
                    }
                    when (val res = runner.createOrReuseJob(modeExtra, trigger)) {
                        is TokenBatchEnqueueResult.Created -> res.jobId
                        is TokenBatchEnqueueResult.Reused -> {
                            if (runner.isJobRunningInProcess(res.jobId)) {
                                manager.notify(NOTIF_ID_DONE, buildDoneNotification("已有相同批量任务运行中，请等待完成"))
                                return@launch
                            }
                            if (res.status == TokenBatchJobStatus.PAUSED.name) {
                                manager.notify(NOTIF_ID_DONE, buildDoneNotification("已有相同已暂停任务 #${res.jobId}，请在 Token 管理中继续或取消"))
                                return@launch
                            }
                            res.jobId
                        }
                        TokenBatchEnqueueResult.Empty -> {
                            manager.notify(NOTIF_ID_DONE, buildDoneNotification("没有需要续期的 Outlook 账号"))
                            return@launch
                        }
                    }
                }

                // Never cancel an existing different running job; run it safely only if not already running.
                if (runningJobs.isNotEmpty() && !runningJobs.containsKey(jobId)) {
                    manager.notify(NOTIF_ID_DONE, buildDoneNotification("已有批量任务运行中，新任务 #$jobId 已加入列表，完成后可继续"))
                    withContext(NonCancellable) { runner.pauseJob(jobId) }
                    return@launch
                }

                resolvedJobId = jobId
                val self = coroutineContext[Job]
                if (self != null) runningJobs[jobId] = self

                var lastNotification = 0L
                val finalJob = runner.executeJob(jobId, origin = originExtra) { p ->
                    val now = android.os.SystemClock.elapsedRealtime()
                    if (p.completedCount < p.totalCount && now - lastNotification < 300L) return@executeJob
                    lastNotification = now
                    val text = "进度 ${p.completedCount}/${p.totalCount} · 轮换 ${p.rotatedCount} · 有效 ${p.validUnrotatedCount} · 失败 ${p.failedCount}" +
                        if (p.skippedCount > 0) " · 跳过 ${p.skippedCount}" else ""
                    manager.notify(NOTIF_ID, buildProgressNotification(text, p.completedCount, p.totalCount, jobId))
                }
                if (finalJob != null) {
                    val summary = when (finalJob.status) {
                        TokenBatchJobStatus.COMPLETED.name ->
                            "Token 续期完成：轮换 ${finalJob.rotatedCount} · 有效 ${finalJob.validUnrotatedCount} · 失败 ${finalJob.failedCount}" +
                                if (finalJob.needsAuthCount > 0) " · 需重授权 ${finalJob.needsAuthCount}" else ""
                        TokenBatchJobStatus.PAUSED.name ->
                            "Token 续期已暂停（${finalJob.completedCount}/${finalJob.totalCount}）"
                        TokenBatchJobStatus.CANCELLED.name ->
                            "Token 续期已取消（已完成 ${finalJob.completedCount}/${finalJob.totalCount}）"
                        TokenBatchJobStatus.FAILED.name ->
                            "Token 续期异常中断（已完成 ${finalJob.completedCount}/${finalJob.totalCount}），可在 Token 管理中继续"
                        else -> "Token 续期已结束（${finalJob.completedCount}/${finalJob.totalCount}）"
                    }
                    manager.notify(NOTIF_ID_DONE, buildDoneNotification(summary))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                runCatching { manager.notify(NOTIF_ID_DONE, buildDoneNotification("续期中断，可在 Token 管理中继续")) }
            } finally {
                if (resolvedJobId > 0L) runningJobs.remove(resolvedJobId)
                finishStartIfIdle(startId)
            }
        }
        if (jobIdExtra > 0L) {
            runningJobs.putIfAbsent(jobIdExtra, launchJob)
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        // Note: finishStartIfIdle waits for NonCancellable DB commits before stopSelfResult.
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun buildProgressNotification(text: String, progress: Int, max: Int, jobId: Long) =
        NotificationCompat.Builder(this, ZmailNotifications.CHANNEL_MAINTENANCE)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("Mailtavi lite 批量刷新 Token")
            .setContentText(text)
            .setOngoing(true)
            .setProgress(max, progress, max == 0)
            .addAction(
                android.R.drawable.ic_media_pause,
                "暂停",
                PendingIntent.getService(
                    this,
                    2,
                    Intent(this, TokenRefreshForegroundService::class.java)
                        .setAction(ACTION_PAUSE)
                        .putExtra(EXTRA_JOB_ID, jobId),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            )
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "取消",
                PendingIntent.getService(
                    this,
                    1,
                    Intent(this, TokenRefreshForegroundService::class.java)
                        .setAction(ACTION_CANCEL)
                        .putExtra(EXTRA_JOB_ID, jobId),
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
        const val ACTION_PAUSE = "com.zmail.action.PAUSE_TOKEN_REFRESH"
        const val ACTION_CANCEL = "com.zmail.action.CANCEL_TOKEN_REFRESH"
        const val EXTRA_JOB_ID = "extra_job_id"
        const val EXTRA_MODE = "extra_mode"
        const val EXTRA_ORIGIN = "extra_origin"
        private const val NOTIF_ID = 4100
        private const val NOTIF_ID_DONE = 4101
        internal const val NOTIF_ID_AUTO_DONE = 4102

        fun startJob(
            context: Context,
            jobId: Long,
            origin: TokenRefreshSource = TokenRefreshSource.TOKEN_MANAGER
        ) {
            val intent = Intent(context, TokenRefreshForegroundService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_JOB_ID, jobId)
                putExtra(EXTRA_ORIGIN, origin.name)
            }
            context.startForegroundService(intent)
        }

        fun startMode(
            context: Context,
            mode: TokenBatchRunMode = TokenBatchRunMode.EXPIRING,
            origin: TokenRefreshSource = TokenRefreshSource.TOKEN_MANAGER
        ) {
            val intent = Intent(context, TokenRefreshForegroundService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_MODE, mode.name)
                putExtra(EXTRA_ORIGIN, origin.name)
            }
            context.startForegroundService(intent)
        }

        fun pause(context: Context, jobId: Long) {
            val intent = Intent(context, TokenRefreshForegroundService::class.java).apply {
                action = ACTION_PAUSE
                putExtra(EXTRA_JOB_ID, jobId)
            }
            runCatching { context.startService(intent) }
        }

        fun cancel(context: Context, jobId: Long) {
            val intent = Intent(context, TokenRefreshForegroundService::class.java).apply {
                action = ACTION_CANCEL
                putExtra(EXTRA_JOB_ID, jobId)
            }
            runCatching { context.startService(intent) }
        }
    }
}
