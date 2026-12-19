package com.zmail.core.sync

import androidx.room.withTransaction
import com.zmail.core.graph.OAuthInvalidGrantException
import com.zmail.core.graph.RoutedOkHttpFactory
import com.zmail.core.imap.ImapAuthException
import com.zmail.core.model.AccountCredentials
import com.zmail.core.model.AccountStatus
import com.zmail.core.model.BodyState
import com.zmail.core.model.ConnectionTestResult
import com.zmail.core.model.FolderRole
import com.zmail.core.model.MailAccount
import com.zmail.core.model.MailBackend
import com.zmail.core.model.MailProtocol
import com.zmail.core.model.ProxyConfig
import com.zmail.core.model.RemoteImagePolicy
import com.zmail.core.model.SyncTier
import com.zmail.core.network.BucketedRateLimiter
import com.zmail.core.network.ProxyTemplateResolver
import com.zmail.core.otp.OtpExtractor
import com.zmail.core.security.BodyResourceBinding
import com.zmail.core.security.BodyTokenStore
import com.zmail.core.security.HtmlSanitizer
import com.zmail.core.storage.AccountEntity
import com.zmail.core.storage.AppPreferences
import com.zmail.core.storage.AttachmentEntity
import com.zmail.core.storage.BlobStore
import com.zmail.core.storage.CjkFtsTokenizer
import com.zmail.core.storage.DraftAttachmentRefs
import com.zmail.core.storage.FolderEntity
import com.zmail.core.storage.GroupEntity
import com.zmail.core.storage.MessageEntity
import com.zmail.core.storage.SecretRepository
import com.zmail.core.storage.ZmailDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.Request
import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

data class AccountSyncReport(
    val accountId: Long,
    val email: String,
    val success: Boolean,
    val newMessages: Int = 0,
    val newlyArrivedUnread: List<MessageEntity> = emptyList(),
    val error: String? = null
)

data class BatchSyncProgress(
    val total: Int,
    val completed: Int,
    val succeeded: Int,
    val failed: Int,
    val lastEmail: String? = null
)

data class LoadedReaderPayload(
    val message: MessageEntity,
    val accountEmail: String,
    val bodyToken: String,
    val hasBlockedRemoteImages: Boolean,
    val attachments: List<AttachmentEntity>,
    val isSenderTrustedForImages: Boolean = false
)

object ConversationThreadNormalizer {
    private val prefixRegex = Regex("^(?:\\s*(?:re|fw|fwd|回复|答复|转发)\\s*[:：]\\s*)+", RegexOption.IGNORE_CASE)

    fun normalizeConversationId(
        references: String?,
        inReplyTo: String?,
        messageId: String?,
        subject: String
    ): String {
        val firstRef = references
            ?.split(Regex("\\s+"))
            ?.map { it.trim().trim('<', '>') }
            ?.firstOrNull { it.isNotBlank() }
        if (!firstRef.isNullOrBlank()) return firstRef

        val reply = inReplyTo?.trim()?.trim('<', '>')?.takeIf { it.isNotBlank() }
        if (reply != null) return reply

        val mid = messageId?.trim()?.trim('<', '>')?.takeIf { it.isNotBlank() }
        if (mid != null) return mid

        val cleanSubj = subject.replace(prefixRegex, "").trim().lowercase()
        return if (cleanSubj.isNotBlank()) "subj:$cleanSubj" else "subj:empty"
    }
}

@Singleton
class TieredSyncCoordinator @Inject constructor(
    private val database: ZmailDatabase,
    private val secretRepository: SecretRepository,
    private val mailBackend: MailBackend,
    private val hybridBackend: HybridMailBackend,
    private val rateLimiter: BucketedRateLimiter,
    private val blobStore: BlobStore,
    private val bodyTokenStore: BodyTokenStore,
    private val appPreferences: AppPreferences,
    private val writebackCoordinator: WritebackCoordinator,
    private val mailRuleEngine: MailRuleEngine
) {
    private val activeSyncCount = AtomicInteger(0)
    private val _isSyncing = MutableStateFlow(false)
    val isSyncing: StateFlow<Boolean> = _isSyncing.asStateFlow()

    private val json = Json { ignoreUnknownKeys = true }

    private suspend inline fun <T> withSyncIndicator(block: () -> T): T {
        activeSyncCount.incrementAndGet()
        _isSyncing.value = true
        return try {
            block()
        } finally {
            if (activeSyncCount.decrementAndGet() <= 0) {
                activeSyncCount.set(0)
                _isSyncing.value = false
            }
        }
    }

    suspend fun syncPinnedAccounts(): List<AccountSyncReport> = withContext(Dispatchers.IO) {
        applyConcurrencySettings()
        val pinned = database.accountDao().getActiveByTier(SyncTier.P0_PINNED.name)
        if (pinned.isEmpty()) return@withContext emptyList()
        val cachedGroups = database.groupDao().getAll().associateBy { it.id }
        val cachedGlobalProxy = appPreferences.snapshot().globalProxyUrl
        withSyncIndicator {
            coroutineScope {
                pinned.map { account ->
                    async { syncAccountInternal(account, cachedGroups = cachedGroups, cachedGlobalProxy = cachedGlobalProxy) }
                }.awaitAll()
            }
        }
    }

    suspend fun syncAccount(accountId: Long, folderId: Long? = null): AccountSyncReport =
        withContext(Dispatchers.IO) {
            applyConcurrencySettings()
            val account = database.accountDao().getById(accountId)
                ?: return@withContext AccountSyncReport(accountId, "", false, error = "账号不存在")
            withSyncIndicator {
                syncAccountInternal(account, folderId)
            }
        }

    fun syncAccountsBatch(accountIds: List<Long>): Flow<BatchSyncProgress> = flow {
        applyConcurrencySettings()
        val total = accountIds.size
        var completed = 0
        var succeeded = 0
        var failed = 0
        emit(BatchSyncProgress(total, 0, 0, 0))
        val cachedGroups = database.groupDao().getAll().associateBy { it.id }
        val cachedGlobalProxy = appPreferences.snapshot().globalProxyUrl

        for (chunk in accountIds.chunked(8)) {
            val reports = coroutineScope {
                chunk.map { id ->
                    async(Dispatchers.IO) {
                        val acc = database.accountDao().getById(id)
                        if (acc == null) AccountSyncReport(id, "", false, error = "账号不存在")
                        else syncAccountInternal(acc, cachedGroups = cachedGroups, cachedGlobalProxy = cachedGlobalProxy)
                    }
                }.awaitAll()
            }
            for (r in reports) {
                completed++
                if (r.success) succeeded++ else failed++
                emit(BatchSyncProgress(total, completed, succeeded, failed, r.email))
            }
        }
    }

    suspend fun testConnection(
        account: MailAccount,
        credentials: AccountCredentials,
        groupId: Long
    ): ConnectionTestResult = withContext(Dispatchers.IO) {
        applyConcurrencySettings()
        val proxy = resolveProxyFor(account.email, account.proxyUrlOverride, groupId)
        mailBackend.testConnection(account, credentials, proxy)
    }

    suspend fun loadMessageForReader(
        messageId: Long,
        forceAllowRemoteImages: Boolean = false
    ): LoadedReaderPayload = withContext(Dispatchers.IO) {
        val msgDao = database.messageDao()
        val msg = msgDao.getById(messageId) ?: error("邮件不存在")
        val account = database.accountDao().getById(msg.accountId) ?: error("关联账号不存在")
        val folder = database.folderDao().getById(msg.folderId) ?: error("关联文件夹不存在")
        val settings = appPreferences.snapshot()
        val senderLower = msg.fromAddr.trim().lowercase()
        val senderDomain = senderLower.substringAfter('@', "")
        val isSenderTrusted = senderLower.isNotBlank() &&
            database.trustedImageSenderDao().isTrusted(senderLower, senderDomain)
        val allowRemote = forceAllowRemoteImages ||
            isSenderTrusted ||
            settings.remoteImagePolicy == RemoteImagePolicy.ALLOW

        var updatedMsg = msg
        val cachedHtml = blobStore.read(msg.bodyHtmlBlob)?.toString(StandardCharsets.UTF_8)
        val cachedPlain = blobStore.read(msg.bodyPlainBlob)?.toString(StandardCharsets.UTF_8)

        val token = bodyTokenStore.generateToken()
        val sanitized = if (msg.bodyState == BodyState.READY.name && (cachedHtml != null || cachedPlain != null)) {
            if (!cachedHtml.isNullOrBlank()) {
                HtmlSanitizer.sanitize(cachedHtml, token, allowRemote, msg.subject)
            } else {
                HtmlSanitizer.renderPlainTextToHtml(cachedPlain.orEmpty(), token)
            }
        } else {
            applyConcurrencySettings()
            val credentials = secretRepository.loadCredentials(account)
            val proxy = resolveProxyFor(account.email, account.proxyUrlOverride, account.groupId)
            val fetched = hybridBackend.fetchMessageBodyWithRemoteId(
                account = account.toDomain(),
                credentials = credentials,
                effectiveProxy = proxy,
                folderRemoteName = folder.remoteName,
                uid = msg.uid,
                remoteId = msg.remoteId
            )

            val htmlBlobKey = fetched.htmlBody?.let {
                blobStore.write(it.toByteArray(StandardCharsets.UTF_8), "html")
            }
            val plainForIndex = fetched.plainText.ifBlank {
                fetched.htmlBody?.let { HtmlSanitizer.sanitize(it, token, false, msg.subject).plainText }.orEmpty()
            }
            val plainBlobKey = blobStore.write(plainForIndex.toByteArray(StandardCharsets.UTF_8), "txt")
            val otp = msg.extractedOtp ?: OtpExtractor.extract(msg.subject, plainForIndex)
            val preview = msg.previewText.ifBlank {
                plainForIndex.replace(Regex("\\s+"), " ").trim().take(160)
            }

            val savedAttachments = fetched.attachments.map { part ->
                val blobKey = blobStore.write(part.bytes, if (part.isInline) "cid" else "att")
                AttachmentEntity(
                    messageId = msg.id,
                    partId = part.partId,
                    filename = part.filename,
                    mimeType = part.mimeType,
                    sizeBytes = part.sizeBytes,
                    contentId = part.contentId,
                    isInline = part.isInline,
                    blobKey = blobKey
                )
            }

            updatedMsg = msg.copy(
                bodyState = BodyState.READY.name,
                bodyHtmlBlob = htmlBlobKey,
                bodyPlainBlob = plainBlobKey,
                previewText = preview,
                extractedOtp = otp,
                hasAttachments = savedAttachments.any { !it.isInline } || msg.hasAttachments
            )

            val ftsTokens = CjkFtsTokenizer.tokenizeForIndex(
                updatedMsg.subject,
                updatedMsg.fromName,
                updatedMsg.fromAddr,
                plainForIndex,
                savedAttachments.joinToString(" ") { it.filename }
            )
            database.withTransaction {
                msgDao.update(updatedMsg)
                database.attachmentDao().deleteForMessage(msg.id)
                if (savedAttachments.isNotEmpty()) {
                    database.attachmentDao().insertAll(savedAttachments)
                }
                database.upsertMessageFts(msg.id, ftsTokens)
            }

            // Enforce blob quota softly after saving
            enforceBlobQuota()

            if (!fetched.htmlBody.isNullOrBlank()) {
                HtmlSanitizer.sanitize(fetched.htmlBody!!, token, allowRemote, updatedMsg.subject)
            } else {
                HtmlSanitizer.renderPlainTextToHtml(plainForIndex, token)
            }
        }

        val attachments = database.attachmentDao().getForMessage(msg.id)
        val cidMap = mutableMapOf<String, Pair<String, ByteArray>>()
        attachments.filter { it.isInline && !it.contentId.isNullOrBlank() }.forEach { att ->
            val bytes = blobStore.read(att.blobKey) ?: return@forEach
            cidMap[att.contentId!!.trim('<', '>').lowercase()] = att.mimeType to bytes
        }

        bodyTokenStore.put(
            BodyResourceBinding(
                token = token,
                messageId = updatedMsg.id,
                htmlBytes = sanitized.html.toByteArray(StandardCharsets.UTF_8),
                allowedLinks = sanitized.allowedLinks,
                cidResources = cidMap,
                remoteImageUrls = sanitized.remoteImageUrls
            )
        )

        LoadedReaderPayload(
            message = updatedMsg,
            accountEmail = account.email,
            bodyToken = token,
            hasBlockedRemoteImages = sanitized.hasBlockedRemoteImages,
            attachments = attachments.filter { !it.isInline },
            isSenderTrustedForImages = isSenderTrusted
        )
    }

    suspend fun trustImageSender(pattern: String, matchType: String) = withContext(Dispatchers.IO) {
        val clean = pattern.trim().lowercase().trimStart('@')
        if (clean.isBlank()) return@withContext
        database.trustedImageSenderDao().insertIgnore(
            com.zmail.core.storage.TrustedImageSenderEntity(
                pattern = clean,
                matchType = if (matchType.equals("DOMAIN", ignoreCase = true)) "DOMAIN" else "SENDER"
            )
        )
    }

    suspend fun clearNonP0BodyCache(): Long = withContext(Dispatchers.IO) {
        val protected = buildProtectedBlobKeys()
        val freed = blobStore.deleteUnprotected(protected)
        database.messageDao().clearNonP0BodyReferences()
        freed
    }

    suspend fun enforceBlobQuota(): Long = withContext(Dispatchers.IO) {
        val quotaMb = appPreferences.snapshot().blobCacheQuotaMb
        val maxBytes = quotaMb.toLong() * 1024L * 1024L
        if (blobStore.totalBytes() <= maxBytes) return@withContext 0L
        val protected = buildProtectedBlobKeys()
        val result = blobStore.enforceQuotaWithKeys(maxBytes, protected)
        if (result.evictedKeys.isNotEmpty()) {
            result.evictedKeys.chunked(500).forEach { chunk ->
                val affectedMsgIds = database.attachmentDao().getMessageIdsForBlobKeys(chunk).distinct()
                database.attachmentDao().clearBlobKeys(chunk)
                database.messageDao().clearBodyReferencesForKeys(chunk)
                if (affectedMsgIds.isNotEmpty()) {
                    affectedMsgIds.chunked(500).forEach { msgChunk ->
                        database.messageDao().resetBodyStateForIds(msgChunk)
                    }
                }
            }
        }
        result.freedBytes
    }

    suspend fun deleteAccountsWithCleanup(accountIds: List<Long>) = withContext(Dispatchers.IO) {
        if (accountIds.isEmpty()) return@withContext
        val blobsToDelete = mutableSetOf<String>()
        database.withTransaction {
            accountIds.chunked(500).forEach { chunk ->
                blobsToDelete.addAll(database.messageDao().getHtmlBlobKeysForAccounts(chunk))
                blobsToDelete.addAll(database.messageDao().getPlainBlobKeysForAccounts(chunk))
                blobsToDelete.addAll(database.attachmentDao().getAttachmentBlobKeysForAccounts(chunk))
                blobsToDelete.addAll(database.outboxDao().getBlobKeysForAccounts(chunk))
                database.draftDao().getAttachmentJsonsForAccounts(chunk).forEach { rawJson ->
                    blobsToDelete.addAll(DraftAttachmentRefs.extractBlobKeys(rawJson))
                }
                database.outboxDao().deleteForAccounts(chunk)
                database.writebackDao().deleteForAccounts(chunk)
                database.draftDao().deleteForAccounts(chunk)
                database.accountDao().deleteByIds(chunk)
            }
        }
        blobsToDelete.forEach { blobStore.delete(it) }
    }

    suspend fun fetchRemoteImageForAccount(accountId: Long, url: String): Pair<String, ByteArray>? =
        withContext(Dispatchers.IO) {
            if (!url.startsWith("https://", ignoreCase = true) && !url.startsWith("http://", ignoreCase = true)) {
                return@withContext null
            }
            val account = database.accountDao().getById(accountId) ?: return@withContext null
            val host = runCatching { URI(url).host }.getOrNull()?.takeIf { it.isNotBlank() } ?: return@withContext null
            val proxy = resolveProxyFor(account.email, account.proxyUrlOverride, account.groupId)
            runCatching {
                rateLimiter.withPermit(proxy.bucketIdentity, host) {
                    val client = RoutedOkHttpFactory.getOrCreate(proxy)
                    val req = Request.Builder()
                        .url(url)
                        .header("User-Agent", "Mozilla/5.0")
                        .get()
                        .build()
                    client.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) return@withPermit null
                        val contentType = resp.header("Content-Type")?.substringBefore(';')?.trim()?.lowercase().orEmpty()
                        if (contentType.isNotEmpty() && !contentType.startsWith("image/") && contentType != "application/octet-stream") {
                            return@withPermit null
                        }
                        val body = resp.body ?: return@withPermit null
                        val source = body.source()
                        val maxBytes = 10L * 1024 * 1024
                        source.request(maxBytes + 1)
                        val len = source.buffer.size
                        if (len <= 0L || len > maxBytes) return@withPermit null
                        val bytes = source.readByteArray()
                        val mime = if (contentType.startsWith("image/")) contentType else "image/*"
                        mime to bytes
                    }
                }
            }.getOrNull()
        }

    private suspend fun buildProtectedBlobKeys(): Set<String> = buildSet {
        addAll(database.messageDao().getP0HtmlBlobKeys())
        addAll(database.messageDao().getP0PlainBlobKeys())
        addAll(database.attachmentDao().getP0AttachmentBlobKeys())
        addAll(database.outboxDao().getActiveBlobKeys())
        database.draftDao().getAllAttachmentJsons().forEach { rawJson ->
            addAll(DraftAttachmentRefs.extractBlobKeys(rawJson))
        }
    }

    private suspend fun syncAccountInternal(
        account: AccountEntity,
        targetFolderId: Long? = null,
        cachedGroups: Map<Long, GroupEntity>? = null,
        cachedGlobalProxy: String? = null
    ): AccountSyncReport {
        val now = System.currentTimeMillis()
        return try {
            // Flush due local mutations first so server pull doesn't overwrite just-changed flags
            try {
                writebackCoordinator.drainDueWritebacks()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {}

            val credentials = secretRepository.loadCredentials(account)
            val proxy = resolveProxyFor(account.email, account.proxyUrlOverride, account.groupId, cachedGroups, cachedGlobalProxy)
            val tier = runCatching { SyncTier.valueOf(account.syncTier) }.getOrDefault(SyncTier.P1_ACTIVE)
            val domainAccount = account.toDomain()

            val folderDao = database.folderDao()
            val targetFolder = if (targetFolderId != null) {
                folderDao.getById(targetFolderId)
            } else {
                // Sync remote folder list when only placeholder INBOX exists, or daily for P0
                if (folderDao.countForAccount(account.id) <= 1 ||
                    (tier == SyncTier.P0_PINNED && now - (account.lastSyncAt ?: 0L) > 24L * 60 * 60 * 1000L)
                ) {
                    val discovered = try {
                        mailBackend.listFolders(domainAccount, credentials, proxy)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                    discovered
                        ?.filter { it.selectable }
                        ?.forEach { remote ->
                            folderDao.insertIgnore(
                                FolderEntity(
                                    accountId = account.id,
                                    remoteName = remote.remoteName,
                                    displayName = remote.displayName,
                                    role = remote.role.name
                                )
                            )
                        }
                }
                folderDao.getInboxForAccount(account.id) ?: run {
                    val id = folderDao.insertIgnore(
                        FolderEntity(
                            accountId = account.id,
                            remoteName = "INBOX",
                            displayName = "收件箱",
                            role = FolderRole.INBOX.name
                        )
                    )
                    if (id > 0) folderDao.getById(id) else folderDao.getByRemoteName(account.id, "INBOX")
                }
            } ?: return AccountSyncReport(account.id, account.email, false, error = "未找到收件箱目录")

            val outcome = mailBackend.syncFolderHeaders(
                account = domainAccount,
                credentials = credentials,
                effectiveProxy = proxy,
                folderRemoteName = targetFolder.remoteName,
                cachedUidValidity = targetFolder.uidValidity,
                cachedUidNext = targetFolder.uidNext,
                cachedTotalCount = targetFolder.totalCount,
                cachedUnreadCount = targetFolder.unreadCount,
                lastFullSyncAt = targetFolder.lastFullSyncAt,
                maxMessages = tier.defaultHeaderRetention
            )

            var insertedCount = 0
            val newlyArrivedUnread = mutableListOf<MessageEntity>()
            val insertedPreviewCandidates = mutableListOf<Pair<Long, Long>>()
            val isFirstSync = targetFolder.lastSyncAt == 0L
            val msgDao = database.messageDao()
            database.withTransaction {
                folderDao.update(targetFolder.afterSync(outcome, now))
                if (outcome.coversWindow()) {
                    val validityChanged = targetFolder.uidValidity > 0L && outcome.uidValidity > 0L &&
                        outcome.uidValidity != targetFolder.uidValidity
                    if (validityChanged || (outcome.headers.isEmpty() && outcome.totalCount == 0)) {
                        msgDao.deleteForFolder(account.id, targetFolder.id)
                    } else if (outcome.headers.isNotEmpty()) {
                        val local = msgDao.getSyncRefsForFolder(account.id, targetFolder.id)
                        outcome.vanishedIds(local).chunked(500).forEach { msgDao.deleteByIds(it) }
                    }
                }

                // Bulk lookup existing UIDs to eliminate N+1 queries during sync
                val existingByUid = mutableMapOf<Long, MessageEntity>()
                outcome.headers.map { it.uid }.distinct().chunked(500).forEach { uidChunk ->
                    msgDao.getByUids(account.id, targetFolder.id, uidChunk).forEach { row ->
                        existingByUid[row.uid] = row
                    }
                }

                for (h in outcome.headers) {
                    val existing = existingByUid[h.uid]
                    if (existing != null) {
                        val previewUpdate = if (existing.previewText.isBlank() && h.previewText.isNotBlank()) h.previewText else existing.previewText
                        if (existing.isSeen != h.isSeen || existing.isStarred != h.isStarred || previewUpdate != existing.previewText) {
                            msgDao.update(existing.copy(isSeen = h.isSeen, isStarred = h.isStarred, previewText = previewUpdate))
                        }
                        continue
                    }

                    val otp = OtpExtractor.extract(h.subject, h.previewText.ifBlank { null })
                    val convId = ConversationThreadNormalizer.normalizeConversationId(
                        references = h.references,
                        inReplyTo = h.inReplyTo,
                        messageId = h.messageId,
                        subject = h.subject
                    )
                    val entity = MessageEntity(
                        accountId = account.id,
                        folderId = targetFolder.id,
                        uid = h.uid,
                        uidValidity = h.uidValidity,
                        messageId = h.messageId,
                        conversationId = convId,
                        fromAddr = h.fromAddr,
                        fromName = h.fromName,
                        toJson = json.encodeToString(h.to),
                        ccJson = json.encodeToString(h.cc),
                        subject = h.subject,
                        previewText = h.previewText,
                        dateUtc = h.dateUtc,
                        sizeBytes = h.sizeBytes,
                        hasAttachments = h.hasAttachments,
                        isSeen = h.isSeen,
                        isStarred = h.isStarred,
                        extractedOtp = otp,
                        remoteId = h.remoteId
                    )
                    val msgRowId = msgDao.insertIgnore(entity)
                    if (msgRowId > 0L) {
                        insertedCount++
                        if (h.previewText.isBlank()) {
                            insertedPreviewCandidates += msgRowId to h.uid
                        }
                        if (!isFirstSync && !h.isSeen && targetFolder.role == FolderRole.INBOX.name) {
                            newlyArrivedUnread += entity.copy(id = msgRowId)
                        }
                        val tokens = CjkFtsTokenizer.tokenizeForIndex(h.subject, h.fromName, h.fromAddr)
                        database.upsertMessageFts(msgRowId, tokens)
                    }
                }

                if (targetFolder.role == FolderRole.INBOX.name) {
                    database.accountDao().updateSyncResult(
                        accountId = account.id,
                        unread = outcome.unreadCount,
                        syncAt = now,
                        error = null,
                        status = AccountStatus.ACTIVE.name
                    )
                } else {
                    database.accountDao().updateSyncStatusOnly(
                        accountId = account.id,
                        syncAt = now,
                        error = null,
                        status = AccountStatus.ACTIVE.name
                    )
                }
            }

            // Best-effort IMAP snippet preview & OTP enrichment for newly arrived messages
            if (domainAccount.protocol == MailProtocol.IMAP_SMTP && insertedPreviewCandidates.isNotEmpty()) {
                val targetUids = insertedPreviewCandidates.take(10).map { it.second }
                val previews = try {
                    mailBackend.fetchPreviews(domainAccount, credentials, proxy, targetFolder.remoteName, targetUids)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    emptyMap()
                }
                if (previews.isNotEmpty()) {
                    val rowIdByUid = insertedPreviewCandidates.toMap().entries.associate { (k, v) -> v to k }
                    database.withTransaction {
                        previews.forEach { (uid, preview) ->
                            val rowId = rowIdByUid[uid] ?: return@forEach
                            val existing = msgDao.getById(rowId) ?: return@forEach
                            val enrichedOtp = existing.extractedOtp ?: OtpExtractor.extract(existing.subject, preview)
                            msgDao.update(existing.copy(previewText = preview, extractedOtp = enrichedOtp))
                            val tokens = CjkFtsTokenizer.tokenizeForIndex(existing.subject, existing.fromName, existing.fromAddr, preview)
                            database.upsertMessageFts(rowId, tokens)
                        }
                    }
                    // Refresh OTP on notification payloads
                    for (i in newlyArrivedUnread.indices) {
                        val m = newlyArrivedUnread[i]
                        val pv = previews[m.uid]
                        if (!pv.isNullOrBlank()) {
                            newlyArrivedUnread[i] = m.copy(
                                previewText = pv,
                                extractedOtp = m.extractedOtp ?: OtpExtractor.extract(m.subject, pv)
                            )
                        }
                    }
                }
            }

            // Trigger user-defined pure-rule notifications/forwarding (never fails mail sync)
            if (newlyArrivedUnread.isNotEmpty()) {
                runCatching { mailRuleEngine.processNewMessages(account, newlyArrivedUnread) }
            }

            AccountSyncReport(account.id, account.email, true, newMessages = insertedCount, newlyArrivedUnread = newlyArrivedUnread)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val isAuthError = e is OAuthInvalidGrantException ||
                e is ImapAuthException ||
                e.message?.contains("登录失败") == true ||
                e.message?.contains("授权失效") == true ||
                e.message?.contains("授权已失效") == true ||
                e.message?.contains("AUTH") == true
            val newStatus = if (isAuthError) AccountStatus.AUTH_EXPIRED.name else AccountStatus.ERROR.name
            database.accountDao().updateSyncResult(
                accountId = account.id,
                unread = account.unreadCount,
                syncAt = now,
                error = e.message?.take(200) ?: "同步失败",
                status = newStatus
            )
            AccountSyncReport(account.id, account.email, false, error = e.message)
        }
    }

    private suspend fun resolveProxyFor(
        email: String,
        accountOverride: String?,
        groupId: Long,
        cachedGroups: Map<Long, GroupEntity>? = null,
        cachedGlobalProxy: String? = null
    ): ProxyConfig {
        val groups = cachedGroups ?: database.groupDao().getAll().associateBy { it.id }
        val chain = buildList {
            var current: GroupEntity? = groups[groupId]
            var depth = 0
            while (current != null && depth < 4) {
                add(current.proxyUrl)
                current = current.parentId?.let { groups[it] }
                depth++
            }
        }
        val globalProxy = cachedGlobalProxy ?: appPreferences.snapshot().globalProxyUrl
        return ProxyTemplateResolver.resolveProxyUrl(
            email = email,
            accountProxyOverride = accountOverride,
            groupChainUrls = chain,
            globalDefaultProxy = globalProxy
        )
    }

    private suspend fun applyConcurrencySettings() {
        val snapshot = appPreferences.snapshot()
        rateLimiter.maxGlobalConcurrency = snapshot.maxGlobalConcurrency
        rateLimiter.maxPerBucketConcurrency = snapshot.maxPerBucketConcurrency
    }

    private fun AccountEntity.toDomain(): MailAccount = MailAccount(
        id = id,
        groupId = groupId,
        email = email,
        displayName = displayName,
        providerPreset = providerPreset,
        protocol = runCatching { MailProtocol.valueOf(protocol) }.getOrDefault(MailProtocol.IMAP_SMTP),
        syncTier = runCatching { SyncTier.valueOf(syncTier) }.getOrDefault(SyncTier.P1_ACTIVE),
        status = runCatching { AccountStatus.valueOf(status) }.getOrDefault(AccountStatus.ACTIVE),
        proxyUrlOverride = proxyUrlOverride,
        imapHost = imapHost,
        imapPort = imapPort,
        imapUseTls = imapUseTls,
        smtpHost = smtpHost,
        smtpPort = smtpPort,
        smtpUseTls = smtpUseTls,
        clientId = clientId,
        remarks = remarks,
        unreadCount = unreadCount,
        lastSyncError = lastSyncError,
        rtExpiresAt = rtExpiresAt
    )
}
