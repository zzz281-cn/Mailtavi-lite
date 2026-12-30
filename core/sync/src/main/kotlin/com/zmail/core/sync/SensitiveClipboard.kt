package com.zmail.core.sync

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Copies sensitive content (credentials, exported secrets, OTP codes) with
 * `android.content.extra.IS_SENSITIVE` (masks previews on Android 13+ / API 33+).
 * Optionally schedules an in-process best-effort clipboard clear that only wipes
 * the clipboard if it still holds the exact copied label and text.
 */
object SensitiveClipboard {
    private const val EXTRA_IS_SENSITIVE = "android.content.extra.IS_SENSITIVE"
    private val clearScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var scheduledClearJob: Job? = null

    fun copy(
        context: Context,
        label: String,
        text: String,
        autoClearAfterMs: Long = 0L
    ): Boolean {
        val cm = context.applicationContext.getSystemService(ClipboardManager::class.java) ?: return false
        val clip = ClipData.newPlainText(label, text).apply {
            description.extras = PersistableBundle().apply {
                putBoolean(EXTRA_IS_SENSITIVE, true)
            }
        }
        val copied = runCatching {
            cm.setPrimaryClip(clip)
            true
        }.getOrElse { false }
        if (!copied) return false
        if (autoClearAfterMs > 0L) {
            scheduleClear(context.applicationContext, label, text, autoClearAfterMs)
        }
        return true
    }

    private fun scheduleClear(
        appContext: Context,
        expectedLabel: String,
        expectedText: String,
        delayMs: Long
    ) {
        scheduledClearJob?.cancel()
        scheduledClearJob = clearScope.launch {
            delay(delayMs)
            runCatching {
                val cm = appContext.getSystemService(ClipboardManager::class.java) ?: return@launch
                val current = cm.primaryClip ?: return@launch
                if (current.itemCount <= 0) return@launch
                val curLabel = current.description?.label?.toString()
                val curText = current.getItemAt(0)?.text?.toString()
                if (curLabel == expectedLabel && curText == expectedText) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        cm.clearPrimaryClip()
                    } else {
                        cm.setPrimaryClip(ClipData.newPlainText("", ""))
                    }
                }
            }
        }
    }
}
