package com.zmail.core.sync

import com.zmail.core.otp.OtpExtractor
import com.zmail.core.storage.AppPreferences
import com.zmail.core.storage.BlobStore
import com.zmail.core.storage.MessageOtpSnapshot
import com.zmail.core.storage.ZmailDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import javax.inject.Inject
import javax.inject.Singleton

data class OtpBackfillSummary(
    val algorithmVersion: Int,
    val scannedMessages: Int = 0,
    val updatedMessages: Int = 0,
    val scannedTempMessages: Int = 0,
    val updatedTempMessages: Int = 0,
    val skippedConcurrent: Int = 0,
    val alreadyCompleted: Boolean = false
)

/**
 * Local-only, batched, resumable OTP backfill coordinator.
 *
 * - Never performs network requests.
 * - Never triggers notifications, auto-forwarding, rules, or IMAP/Graph writebacks.
 * - Never reads unbounded tables into memory or runs on the main thread.
 * - Uses conditional SQL updates so concurrent flag changes (`is_seen`/`is_starred`),
 *   preview updates, deletes, or full-body downloads are never overwritten.
 * - Persists versioned cursor checkpoints in `AppPreferences` so interruptions resume cleanly.
 */
@Singleton
class OtpBackfillCoordinator @Inject constructor(
    private val database: ZmailDatabase,
    private val blobStore: BlobStore,
    private val appPreferences: AppPreferences
) {
    private val mutex = Mutex()

    suspend fun runIfNeeded(batchSize: Int = DEFAULT_BATCH_SIZE): OtpBackfillSummary =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val targetVersion = OtpExtractor.ALGORITHM_VERSION
                val safeBatch = batchSize.coerceIn(1, MAX_BATCH_SIZE)
                val snap = appPreferences.snapshot()
                if (snap.otpBackfillVersion == targetVersion && snap.otpBackfillCompleted) {
                    return@withLock OtpBackfillSummary(
                        algorithmVersion = targetVersion,
                        alreadyCompleted = true
                    )
                }

                var msgCursor = if (snap.otpBackfillVersion == targetVersion) snap.otpBackfillMessageCursor else 0L
                var tempCursor = if (snap.otpBackfillVersion == targetVersion) snap.otpBackfillTempCursor else 0L

                var scannedMessages = 0
                var updatedMessages = 0
                var scannedTempMessages = 0
                var updatedTempMessages = 0
                var skippedConcurrent = 0

                val messageDao = database.messageDao()
                while (true) {
                    val batch = messageDao.getOtpBackfillBatch(msgCursor, safeBatch)
                    if (batch.isEmpty()) break
                    for (row in batch) {
                        val recomputed = computeMessageOtp(row)
                        scannedMessages++
                        if (recomputed != row.extractedOtp) {
                            val affected = messageDao.updateOtpIfUnchanged(
                                id = row.id,
                                newOtp = recomputed,
                                expectedSubject = row.subject,
                                expectedPreview = row.previewText,
                                expectedPlainBlob = row.bodyPlainBlob,
                                expectedHtmlBlob = row.bodyHtmlBlob,
                                expectedOtp = row.extractedOtp
                            )
                            if (affected == 1) updatedMessages++ else skippedConcurrent++
                        }
                        msgCursor = row.id
                    }
                    appPreferences.saveOtpBackfillCheckpoint(
                        version = targetVersion,
                        messageCursor = msgCursor,
                        tempCursor = tempCursor,
                        completed = false
                    )
                    yield()
                }

                val tempMailDao = database.tempMailDao()
                while (true) {
                    val batch = tempMailDao.getOtpBackfillBatch(tempCursor, safeBatch)
                    if (batch.isEmpty()) break
                    for (row in batch) {
                        val recomputed = if (row.bodyHtml.isNotBlank()) {
                            OtpExtractor.extractFromHtml(row.subject, row.bodyHtml, row.bodyText.ifBlank { null })
                        } else {
                            OtpExtractor.extract(row.subject, row.bodyText.ifBlank { null })
                        }
                        scannedTempMessages++
                        if (recomputed != row.extractedOtp) {
                            val affected = tempMailDao.updateTempOtpIfUnchanged(
                                id = row.id,
                                newOtp = recomputed,
                                expectedSubject = row.subject,
                                expectedHtml = row.bodyHtml,
                                expectedText = row.bodyText,
                                expectedOtp = row.extractedOtp
                            )
                            if (affected == 1) updatedTempMessages++ else skippedConcurrent++
                        }
                        tempCursor = row.id
                    }
                    appPreferences.saveOtpBackfillCheckpoint(
                        version = targetVersion,
                        messageCursor = msgCursor,
                        tempCursor = tempCursor,
                        completed = false
                    )
                    yield()
                }

                appPreferences.saveOtpBackfillCheckpoint(
                    version = targetVersion,
                    messageCursor = msgCursor,
                    tempCursor = tempCursor,
                    completed = true
                )

                OtpBackfillSummary(
                    algorithmVersion = targetVersion,
                    scannedMessages = scannedMessages,
                    updatedMessages = updatedMessages,
                    scannedTempMessages = scannedTempMessages,
                    updatedTempMessages = updatedTempMessages,
                    skippedConcurrent = skippedConcurrent,
                    alreadyCompleted = false
                )
            }
        }

    private fun computeMessageOtp(row: MessageOtpSnapshot): String? {
        return try {
            val html = row.bodyHtmlBlob?.let { blobStore.readHeadAndTailText(it, BLOB_HEAD_CHARS, BLOB_TAIL_CHARS) }
            if (!html.isNullOrBlank()) {
                val plainFallback = if (row.bodyPlainBlob != null) {
                    blobStore.readHeadAndTailText(row.bodyPlainBlob, BLOB_HEAD_CHARS, BLOB_TAIL_CHARS)
                } else null
                // Never pass previewText as fallback when an HTML body exists; extractFromHtml
                // also suppresses plainFallback whenever hidden HTML content was stripped.
                OtpExtractor.extractFromHtml(row.subject, html, plainFallback)
            } else {
                val plain = row.bodyPlainBlob?.let { blobStore.readHeadAndTailText(it, BLOB_HEAD_CHARS, BLOB_TAIL_CHARS) }
                if (!plain.isNullOrBlank()) {
                    OtpExtractor.extract(row.subject, plain)
                } else {
                    OtpExtractor.extract(row.subject, row.previewText.ifBlank { null })
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            OtpExtractor.extract(row.subject, row.previewText.ifBlank { null })
        }
    }

    companion object {
        const val DEFAULT_BATCH_SIZE = 50
        private const val MAX_BATCH_SIZE = 200
        private const val BLOB_HEAD_CHARS = 32_768
        private const val BLOB_TAIL_CHARS = 32_768
    }
}
