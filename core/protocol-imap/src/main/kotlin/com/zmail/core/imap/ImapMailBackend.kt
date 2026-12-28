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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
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
                // A new UID can replace an expunged message while EXISTS stays unchanged.
                // Only use incremental search if growth accounts for every newly assigned UID.
                val growth = exists - cachedTotalCount
                val isIncremental = recentFullSync && cachedUidValidity == uidValidity &&
                    cachedUidNext > 0 && growth > 0 && uidNext - cachedUidNext == growth.toLong()
                val targetUids = latestUids(
                    if (isIncremental) client.uidSearchFrom(cachedUidNext) else client.uidSearchAll(),
                    if (isIncremental) growth else exists, uidNext, maxMessages
                )
                val unreadCount = statusInfo?.takeIf {
                    it.messages == exists && it.uidNext == uidNext && it.uidValidity == uidValidity
                }?.unseen ?: client.uidSearchUnseenCount()

                val headers = mutableListOf<MessageHeader>()
                targetUids.chunked(HEADER_BATCH_SIZE).forEach { batch ->
                    currentCoroutineContext().ensureActive()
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

                check(headers.size == targetUids.size && headers.map { it.uid }.toSet() == targetUids.toSet()) {
                    "IMAP 邮件头不完整，请重新同步"
                }
                // Reuse the authenticated, selected folder. Avoid another login and EXAMINE
                // for previews, and never submit Graph IDs to IMAP.
                currentCoroutineContext().ensureActive()
                val previewUids = targetUids.asSequence()
                    .filter { cachedUidValidity != uidValidity || it >= cachedUidNext }
                    .take(10).toList()
                val previews = try {
                    fetchPreviewsInSession(client, previewUids)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    // An optional preview failure must not discard a validated header snapshot.
                    client.close()
                    emptyMap()
                }
                client.logoutQuietly()
                FolderSyncOutcome(
                    window = if (isIncremental) SyncWindow.IMAP_INCREMENTAL else SyncWindow.IMAP_FULL,
                    folderRemoteName = folderRemoteName,
                    uidValidity = uidValidity,
                    uidNext = uidNext,
                    totalCount = exists,
                    coversEntireFolder = !isIncremental && headers.size == exists,
                    unreadCount = unreadCount,
                    headers = headers.map { header ->
                        previews[header.uid]?.let { header.copy(previewText = it) } ?: header
                    }
                )
            }
        }
    }

    private fun fetchPreviewsInSession(client: ImapClient, uids: List<Long>): Map<Long, String> =
        client.fetchMessagePrefixes(uids.take(MAX_PREVIEW_BATCH))
            .mapValues { (_, bytes) -> MimeParser.extractPreview(bytes) }
            .filterValues { it.isNotBlank() }

    override suspend fun fetchPreviews(
        account: MailAccount,
        credentials: AccountCredentials,
        effectiveProxy: ProxyConfig,
        folderRemoteName: String,
        uids: List<Long>,
        expectedUidValidity: Long
    ): Map<Long, String> = withContext(Dispatchers.IO) {
        if (uids.isEmpty()) return@withContext emptyMap()
        rateLimiter.withPermit(effectiveProxy.bucketIdentity, account.imapHost) {
            val preset = ProviderPreset.fromId(account.providerPreset)
            ImapClient(socketFactory).use { client ->
                client.connect(account.imapHost, account.imapPort, account.imapUseTls, effectiveProxy)
                client.login(credentials, preset)
                val (_, actual, _) = client.examine(folderRemoteName)
                verifyUidValidity(expectedUidValidity, actual, folderRemoteName)
                val previews = fetchPreviewsInSession(client, uids)
                client.logoutQuietly()
                previews
            }
        }
    }

    override suspend fun fetchMessageBody(
        account: MailAccount,
        credentials: AccountCredentials,
        effectiveProxy: ProxyConfig,
        folderRemoteName: String,
        uid: Long,
        expectedUidValidity: Long
    ): FetchedMessageBody = withContext(Dispatchers.IO) {
        rateLimiter.withPermit(effectiveProxy.bucketIdentity, account.imapHost) {
            val preset = ProviderPreset.fromId(account.providerPreset)
            ImapClient(socketFactory).use { client ->
                client.connect(account.imapHost, account.imapPort, account.imapUseTls, effectiveProxy)
                client.login(credentials, preset)
                val (_, actual, _) = client.examine(folderRemoteName)
                verifyUidValidity(expectedUidValidity, actual, folderRemoteName)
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
            throw UidValidityMismatchException("文件夹 $folder UIDVALIDITY 已变化 (expected=$expected, actual=$actual)，请刷新邮件列表")
        }
    }

    companion object {
        private const val HEADER_BATCH_SIZE = 50
        private const val MAX_PREVIEW_BATCH = 20
        private const val FULL_RECONCILE_INTERVAL_MS = 10 * 60 * 1000L

        /** Usually SEARCH is ascending. Only copy the newest slice in that common case. */
        internal fun latestUids(found: List<Long>, expected: Int, uidNext: Long, limit: Int): List<Long> {
            check(found.size == expected) { "IMAP 搜索结果不完整，请重新同步" }
            val ascending = if ((1 until found.size).all { found[it - 1] < found[it] }) found else found.sorted()
            check(ascending.isEmpty() || (ascending.first() > 0 &&
                (uidNext == 0L || ascending.last() < uidNext) &&
                (1 until ascending.size).none { ascending[it - 1] == ascending[it] })) {
                "IMAP 邮件标识异常，请重新同步"
            }
            return ascending.takeLast(limit.coerceAtLeast(1)).asReversed()
        }

        internal fun hasRecentFullSync(lastFullSyncAt: Long, now: Long) =
            lastFullSyncAt > 0 && now - lastFullSyncAt in 0L until FULL_RECONCILE_INTERVAL_MS
    }
}
