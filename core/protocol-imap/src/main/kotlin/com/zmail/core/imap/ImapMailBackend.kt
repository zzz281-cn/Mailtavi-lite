package com.zmail.core.imap

import com.zmail.core.model.AccountCredentials
import com.zmail.core.model.ConnectionTestResult
import com.zmail.core.model.FetchedMessageBody
import com.zmail.core.model.FolderSyncOutcome
import com.zmail.core.model.MailAccount
import com.zmail.core.model.MailBackend
import com.zmail.core.model.MessageHeader
import com.zmail.core.model.ProviderPreset
import com.zmail.core.model.ProxyConfig
import com.zmail.core.model.RemoteFolderInfo
import com.zmail.core.model.SyncWindow
import com.zmail.core.network.BucketedRateLimiter
import com.zmail.core.network.RoutedSocketFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * MailBackend implementation for standard IMAP servers (QQ, 163, 126, 139, Gmail, iCloud, custom IMAP).
 * Strictly enforces BucketedRateLimiter and fail-closed ProxyConfig routing.
 */
class ImapMailBackend(
    private val socketFactory: RoutedSocketFactory,
    private val rateLimiter: BucketedRateLimiter
) : MailBackend {

    override suspend fun testConnection(
        account: MailAccount,
        credentials: AccountCredentials,
        effectiveProxy: ProxyConfig
    ): ConnectionTestResult = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        try {
            rateLimiter.withPermit(effectiveProxy.bucketIdentity, account.imapHost) {
                val preset = ProviderPreset.fromId(account.providerPreset)
                ImapClient(socketFactory).use { client ->
                    client.connect(account.imapHost, account.imapPort, account.imapUseTls, effectiveProxy)
                    client.login(credentials, preset)
                    val folders = client.listFolders()
                    client.logoutQuietly()
                    ConnectionTestResult(
                        success = true,
                        message = "连接成功，发现 ${folders.size} 个文件夹",
                        folderCount = folders.size,
                        latencyMs = System.currentTimeMillis() - start
                    )
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            ConnectionTestResult(
                success = false,
                message = e.message ?: "连接失败",
                latencyMs = System.currentTimeMillis() - start
            )
        }
    }

    override suspend fun listFolders(
        account: MailAccount,
        credentials: AccountCredentials,
        effectiveProxy: ProxyConfig
    ): List<RemoteFolderInfo> = withContext(Dispatchers.IO) {
        rateLimiter.withPermit(effectiveProxy.bucketIdentity, account.imapHost) {
            val preset = ProviderPreset.fromId(account.providerPreset)
            ImapClient(socketFactory).use { client ->
                client.connect(account.imapHost, account.imapPort, account.imapUseTls, effectiveProxy)
                client.login(credentials, preset)
                val folders = client.listFolders()
                client.logoutQuietly()
                folders
            }
        }
    }

    override suspend fun syncFolderHeaders(
        account: MailAccount,
        credentials: AccountCredentials,
        effectiveProxy: ProxyConfig,
        folderRemoteName: String,
        cachedUidValidity: Long,
        cachedUidNext: Long,
        cachedTotalCount: Int,
        cachedUnreadCount: Int,
        lastFullSyncAt: Long,
        maxMessages: Int
    ): FolderSyncOutcome = withContext(Dispatchers.IO) {
        rateLimiter.withPermit(effectiveProxy.bucketIdentity, account.imapHost) {
            val preset = ProviderPreset.fromId(account.providerPreset)
            ImapClient(socketFactory).use { client ->
                client.connect(account.imapHost, account.imapPort, account.imapUseTls, effectiveProxy)
                client.login(credentials, preset)

                // Fast path: STATUS skip if unchanged within 10 minutes
                val statusInfo = client.status(folderRemoteName)
                val now = System.currentTimeMillis()
                val recentFullSync = hasRecentFullSync(lastFullSyncAt, now)
                if (statusInfo != null &&
                    statusInfo.uidNext > 0L &&
                    statusInfo.uidValidity == cachedUidValidity &&
                    statusInfo.uidNext == cachedUidNext &&
                    statusInfo.messages == cachedTotalCount &&
                    statusInfo.unseen == cachedUnreadCount &&
                    recentFullSync
                ) {
                    client.logoutQuietly()
                    return@withPermit FolderSyncOutcome(
                        folderRemoteName = folderRemoteName,
                        uidValidity = statusInfo.uidValidity,
                        uidNext = statusInfo.uidNext,
                        totalCount = statusInfo.messages,
                        unreadCount = statusInfo.unseen,
                        headers = emptyList(),
                        window = SyncWindow.STATUS_ONLY
                    )
                }

                val (exists, uidValidity, uidNext) = client.examine(folderRemoteName)
                val statusShowsMutation = statusInfo != null && (
                    statusInfo.messages < cachedTotalCount ||
                        (statusInfo.uidNext == cachedUidNext && statusInfo.unseen != cachedUnreadCount)
                )
                val isIncremental = !statusShowsMutation &&
                    cachedUidValidity == uidValidity &&
                    cachedUidNext > 1L &&
                    recentFullSync
                val targetUids = if (isIncremental) {
                    client.uidSearchFrom(cachedUidNext).sortedDescending().take(maxMessages.coerceAtLeast(1))
                } else {
                    client.uidSearchAll().sortedDescending().take(maxMessages.coerceAtLeast(1))
                }
                val unreadCount = statusInfo?.unseen ?: client.uidSearchUnseenCount()

                val headers = mutableListOf<MessageHeader>()
                targetUids.chunked(HEADER_BATCH_SIZE).forEach { batch ->
                    val items = client.fetchHeaders(batch)
                    for (item in items) {
                        val hBytes = item.headerBytes ?: continue
                        headers += MimeParser.parseHeaderBlock(
                            uid = item.uid,
                            uidValidity = uidValidity,
                            headerBytes = hBytes,
                            sizeBytes = item.sizeBytes,
                            flags = item.flags,
                            hasAttachmentsHint = item.hasAttachments
                        )
                    }
                }

                client.logoutQuietly()
                check(headers.map { it.uid }.toSet() == targetUids.toSet() && (isIncremental || exists == 0 || headers.isNotEmpty())) {
                    "IMAP 邮件头不完整，请重新同步"
                }
                FolderSyncOutcome(
                    window = if (isIncremental) SyncWindow.IMAP_INCREMENTAL else SyncWindow.IMAP_FULL,
                    folderRemoteName = folderRemoteName,
                    uidValidity = uidValidity,
                    uidNext = uidNext,
                    totalCount = exists,
                    unreadCount = unreadCount,
                    headers = headers
                )
            }
        }
    }

    override suspend fun fetchPreviews(
        account: MailAccount,
        credentials: AccountCredentials,
        effectiveProxy: ProxyConfig,
        folderRemoteName: String,
        uids: List<Long>
    ): Map<Long, String> = withContext(Dispatchers.IO) {
        if (uids.isEmpty()) return@withContext emptyMap()
        rateLimiter.withPermit(effectiveProxy.bucketIdentity, account.imapHost) {
            val preset = ProviderPreset.fromId(account.providerPreset)
            val result = mutableMapOf<Long, String>()
            ImapClient(socketFactory).use { client ->
                client.connect(account.imapHost, account.imapPort, account.imapUseTls, effectiveProxy)
                client.login(credentials, preset)
                client.examine(folderRemoteName)
                for (uid in uids.take(MAX_PREVIEW_BATCH)) {
                    val raw = client.fetchTextPreview(uid) ?: continue
                    val preview = MimeParser.extractPreviewFromRawText(raw)
                    if (preview.isNotBlank()) result[uid] = preview
                }
                client.logoutQuietly()
            }
            result
        }
    }

    override suspend fun fetchMessageBody(
        account: MailAccount,
        credentials: AccountCredentials,
        effectiveProxy: ProxyConfig,
        folderRemoteName: String,
        uid: Long
    ): FetchedMessageBody = withContext(Dispatchers.IO) {
        rateLimiter.withPermit(effectiveProxy.bucketIdentity, account.imapHost) {
            val preset = ProviderPreset.fromId(account.providerPreset)
            ImapClient(socketFactory).use { client ->
                client.connect(account.imapHost, account.imapPort, account.imapUseTls, effectiveProxy)
                client.login(credentials, preset)
                client.examine(folderRemoteName)
                val rawBytes = client.fetchFullMessage(uid)
                client.logoutQuietly()
                MimeParser.parseFullBody(rawBytes)
            }
        }
    }

    override suspend fun setMessageFlags(
        account: MailAccount,
        credentials: AccountCredentials,
        effectiveProxy: ProxyConfig,
        folderRemoteName: String,
        uid: Long,
        uidValidity: Long,
        seen: Boolean?,
        starred: Boolean?,
        remoteId: String?
    ) = withContext(Dispatchers.IO) {
        if (seen == null && starred == null) return@withContext
        rateLimiter.withPermit(effectiveProxy.bucketIdentity, account.imapHost) {
            val preset = ProviderPreset.fromId(account.providerPreset)
            ImapClient(socketFactory).use { client ->
                client.connect(account.imapHost, account.imapPort, account.imapUseTls, effectiveProxy)
                client.login(credentials, preset)
                val (_, serverUidValidity, _) = client.select(folderRemoteName)
                verifyUidValidity(uidValidity, serverUidValidity, folderRemoteName)

                val add = mutableSetOf<String>()
                val remove = mutableSetOf<String>()
                if (seen == true) add += "\\Seen" else if (seen == false) remove += "\\Seen"
                if (starred == true) add += "\\Flagged" else if (starred == false) remove += "\\Flagged"
                client.uidStoreFlags(uid, addFlags = add, removeFlags = remove)
                client.logoutQuietly()
            }
        }
    }

    override suspend fun deleteMessage(
        account: MailAccount,
        credentials: AccountCredentials,
        effectiveProxy: ProxyConfig,
        folderRemoteName: String,
        uid: Long,
        uidValidity: Long,
        trashFolderRemoteName: String?,
        remoteId: String?
    ) = withContext(Dispatchers.IO) {
        rateLimiter.withPermit(effectiveProxy.bucketIdentity, account.imapHost) {
            val preset = ProviderPreset.fromId(account.providerPreset)
            ImapClient(socketFactory).use { client ->
                client.connect(account.imapHost, account.imapPort, account.imapUseTls, effectiveProxy)
                client.login(credentials, preset)
                val (_, serverUidValidity, _) = client.select(folderRemoteName)
                verifyUidValidity(uidValidity, serverUidValidity, folderRemoteName)
                val target = if (trashFolderRemoteName != null && !trashFolderRemoteName.equals(folderRemoteName, ignoreCase = true)) {
                    trashFolderRemoteName
                } else {
                    null
                }
                client.uidMoveOrDelete(uid, target)
                client.logoutQuietly()
            }
        }
    }

    override suspend fun moveMessage(
        account: MailAccount,
        credentials: AccountCredentials,
        effectiveProxy: ProxyConfig,
        folderRemoteName: String,
        uid: Long,
        uidValidity: Long,
        targetFolderRemoteName: String,
        remoteId: String?
    ) = withContext(Dispatchers.IO) {
        rateLimiter.withPermit(effectiveProxy.bucketIdentity, account.imapHost) {
            val preset = ProviderPreset.fromId(account.providerPreset)
            ImapClient(socketFactory).use { client ->
                client.connect(account.imapHost, account.imapPort, account.imapUseTls, effectiveProxy)
                client.login(credentials, preset)
                val (_, serverUidValidity, _) = client.select(folderRemoteName)
                verifyUidValidity(uidValidity, serverUidValidity, folderRemoteName)
                client.uidMoveOrDelete(uid, targetFolderRemoteName)
                client.logoutQuietly()
            }
        }
    }

    private fun verifyUidValidity(expected: Long, actual: Long, folder: String) {
        if (expected > 0L && actual > 0L && expected != actual) {
            throw UidValidityMismatchException("文件夹 $folder UIDVALIDITY 已变化 (expected=$expected, actual=$actual)，跳过写回以防误操作")
        }
    }

    companion object {
        private const val HEADER_BATCH_SIZE = 50
        private const val MAX_PREVIEW_BATCH = 20
        private const val FULL_RECONCILE_INTERVAL_MS = 10 * 60 * 1000L

        internal fun hasRecentFullSync(lastFullSyncAt: Long, now: Long) =
            lastFullSyncAt > 0 && now - lastFullSyncAt in 0L until FULL_RECONCILE_INTERVAL_MS
    }
}
