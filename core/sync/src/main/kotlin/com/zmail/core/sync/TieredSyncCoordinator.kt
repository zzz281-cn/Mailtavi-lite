package com.zmail.core.sync

import androidx.room.withTransaction
import com.zmail.core.graph.OAuthInvalidGrantException
import com.zmail.core.graph.RoutedOkHttpFactory
import com.zmail.core.imap.ImapAuthException
import com.zmail.core.model.mailPreview
import com.zmail.core.model.AccountCredentials
import com.zmail.core.model.AccountStatus
import com.zmail.core.model.BodyState
import com.zmail.core.model.ConnectionTestResult
import com.zmail.core.model.FolderRole
import com.zmail.core.model.LoginErrorDiagnostics
import com.zmail.core.model.MailAccount
import com.zmail.core.model.MailBackend
import com.zmail.core.model.MailProtocol
import com.zmail.core.model.ProviderPreset
import com.zmail.core.model.ProxyConfig
import com.zmail.core.model.RemoteImagePolicy
import com.zmail.core.model.SyncTier
import com.zmail.core.network.BucketedRateLimiter
import com.zmail.core.network.RoutedSocketFactory
import com.zmail.core.security.BodyResourceBinding
import com.zmail.core.security.BodyTokenStore
import com.zmail.core.security.HtmlSanitizer
import com.zmail.core.smtp.SmtpClient
import com.zmail.core.storage.AccountEntity
import com.zmail.core.storage.AppPreferences
import com.zmail.core.storage.AttachmentEntity
import com.zmail.core.storage.BlobStore
import com.zmail.core.storage.DraftAttachmentRefs
import com.zmail.core.storage.FolderEntity
import com.zmail.core.storage.GroupEntity
import com.zmail.core.storage.MessageEntity
import com.zmail.core.storage.SecretRepository
import com.zmail.core.storage.ZmailDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.single
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.net.URI
import java.nio.charset.StandardCharsets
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
    val lastEmail: String? = null,
    val newMessages: Int = 0
) {
    fun summary(label: String): String = when {
        total == 0 -> "当前没有可同步的$label"
        completed < total -> "正在同步$label（$completed/$total）"
        succeeded == 0 -> "$label 同步失败（$failed 个），请到邮箱库查看原因"
        failed > 0 -> "$label 已同步 $succeeded/$total 个，失败 $failed 个，新增 $newMessages 封"
        newMessages == 0 -> "$label 已同步 $succeeded 个，暂无新邮件"
        else -> "$label 已同步 $succeeded 个，新增 $newMessages 封邮件"
    }
}

data class LoadedReaderPayload(
    val message: MessageEntity,
    val accountEmail: String,
    val bodyToken: String,
    val hasBlockedRemoteImages: Boolean,
    val attachments: List<AttachmentEntity>,
    val isSenderTrustedForImages: Boolean = false,
    val translationSource: com.zmail.core.model.TranslationSourceText = com.zmail.core.model.TranslationSourceText.EMPTY
)

data class MailServerProbeResult(
    val found: Boolean,
    val imapHost: String = "",
    val imapPort: Int = 993,
    val imapUseTls: Boolean = true,
    val smtpHost: String = "",
    val smtpPort: Int = 465,
    val smtpUseTls: Boolean = true,
    val message: String = ""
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
    private val proxyResolver: ProxyResolverHelper,
    private val mailRuleEngine: MailRuleEngine,
    private val smtpClient: SmtpClient,
    private val socketFactory: RoutedSocketFactory
) {
    private val sharedRefresh = SharedRefresh<Triple<Long, Long?, Boolean>, AccountSyncReport>()
    private var activeSyncCount = 0
    private val _isSyncing = MutableStateFlow(false)
    val isSyncing: StateFlow<Boolean> = _isSyncing.asStateFlow()

    private val headerStore = FolderHeaderStore(database, blobStore)
    private val messageBodies = MessageBodyStore(database, blobStore)
    private val cache = MessageCache(database, blobStore)
    private val bodyLoads = SharedRefresh<Long, StoredBody>()

    @Synchronized
    private fun changeSyncCount(delta: Int) {
        activeSyncCount += delta
        _isSyncing.value = activeSyncCount > 0
    }

    private suspend fun <T> withSyncIndicator(block: suspend () -> T): T {
        changeSyncCount(1)
        return try {
            block()
        } finally {
            changeSyncCount(-1)
        }
    }

    internal fun pinnedReports(): Flow<AccountSyncReport> = flow {
        val ids = database.accountDao().getIdsForSync(listOf(SyncTier.P0_PINNED.name))
        refreshReports(ids).collect { emit(it) }
    }

    suspend fun syncPinnedAccounts(): List<AccountSyncReport> = pinnedReports().toList()

    suspend fun syncJunk(accountId: Long): AccountSyncReport {
        val folder = database.folderDao().getByRole(accountId, FolderRole.JUNK.name)
        return refreshReports(listOf(accountId), folder?.id, discoverJunk = folder == null).single()
    }

    suspend fun syncAccount(accountId: Long, folderId: Long? = null): AccountSyncReport {
        // Explicit and unified inbox requests refer to the same work.
        val target = folderId?.takeUnless { database.folderDao().getInboxForAccount(accountId)?.id == it }
        return refreshReports(listOf(accountId), target).single()
    }

    suspend fun syncAccounts(accountIds: List<Long>): List<AccountSyncReport> {
        val ids = accountIds.distinct()
        val results = mutableMapOf<Long, AccountSyncReport>()
        refreshReports(ids).collect { report ->
            results[report.accountId] = report
        }
        return ids.map { results.getValue(it) }
    }

    fun syncAccountsBatch(accountIds: List<Long>): Flow<BatchSyncProgress> = flow {
        val ids = accountIds.distinct()
        var succeeded = 0
        var failed = 0
        var newMessages = 0
        emit(BatchSyncProgress(ids.size, 0, 0, 0))
        refreshReports(ids).collect { report ->
            if (report.success) {
                succeeded++
                newMessages += report.newMessages
            } else {
                failed++
            }
            emit(BatchSyncProgress(ids.size, succeeded + failed, succeeded, failed, report.email, newMessages))
        }
    }

    private fun refreshReports(ids: List<Long>, folderId: Long? = null, discoverJunk: Boolean = false): Flow<AccountSyncReport> = channelFlow {
        if (ids.isEmpty()) return@channelFlow
        withSyncIndicator {
            val settings = appPreferences.snapshot()
            rateLimiter.maxGlobalConcurrency = settings.maxGlobalConcurrency
            rateLimiter.maxPerBucketConcurrency = settings.maxPerBucketConcurrency
            val groups = database.groupDao().getAll().associateBy { it.id }
            runRefreshQueue(ids, settings.maxGlobalConcurrency) { id ->
                val report = sharedRefresh.run(Triple(id, folderId, discoverJunk)) {
                    try {
                        writebackCoordinator.mailboxLocks.withLock(id) {
                            val account = database.accountDao().getById(id)
                            when {
                                account == null -> AccountSyncReport(id, "", false, error = "账号不存在")
                                account.status == "DISABLED" -> AccountSyncReport(id, account.email, false, error = "邮箱已停用")
                                else -> syncAccountInternal(account, folderId, groups, settings.globalProxyUrl, discoverJunk)
                            }
                        }
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        AccountSyncReport(id, "", false, error = "邮箱同步失败，请稍后重试")
                    }
                }
                send(report)
            }
        }
    }.buffer(4).flowOn(Dispatchers.IO)

    suspend fun testConnection(
        account: MailAccount,
        credentials: AccountCredentials,
        groupId: Long
    ): ConnectionTestResult = withContext(Dispatchers.IO) {
        applyConcurrencySettings()
        val preset = ProviderPreset.fromId(account.providerPreset)
        val proxy = proxyResolver.resolveFor(account.email, account.proxyUrlOverride, groupId)
        val imapRes = mailBackend.testConnection(account, credentials, proxy)
        if (!imapRes.success) {
            return@withContext imapRes.copy(
                message = LoginErrorDiagnostics.diagnose(imapRes.message, preset, isSmtp = false)
            )
        }
        if (account.protocol == MailProtocol.IMAP_SMTP && account.smtpHost.isNotBlank()) {
            val smtpRes = smtpClient.verifyAuth(account, credentials, proxy)
            return@withContext if (smtpRes.isSuccess) {
                imapRes.copy(message = "收信 IMAP 正常（${imapRes.folderCount} 个文件夹）· 发信 SMTP 正常")
            } else {
                ConnectionTestResult(
                    success = false,
                    message = "收信 IMAP 正常，但发信 SMTP 失败：${LoginErrorDiagnostics.diagnose(smtpRes.exceptionOrNull()?.message, preset, isSmtp = true)}",
                    folderCount = imapRes.folderCount,
                    latencyMs = imapRes.latencyMs
                )
            }
        }
        imapRes
    }

    suspend fun probeCustomMailServer(
        email: String,
        proxyOverride: String?,
        groupId: Long
    ): MailServerProbeResult = withContext(Dispatchers.IO) {
        val cleanEmail = email.trim().lowercase()
        val domain = cleanEmail.substringAfter('@', "")
        if ('.' !in domain || domain.isBlank()) {
            return@withContext MailServerProbeResult(false, message = "请先输入完整邮箱地址")
        }
        val proxy = proxyResolver.resolveFor(cleanEmail, proxyOverride, groupId)
        val imapCandidates = listOf(
            Triple("imap.$domain", 993, true),
            Triple("mail.$domain", 993, true),
            Triple("imap.$domain", 143, false),
            Triple("mail.$domain", 143, false)
        )
        val smtpCandidates = listOf(
            Triple("smtp.$domain", 465, true),
            Triple("smtp.$domain", 587, false),
            Triple("mail.$domain", 465, true),
            Triple("mail.$domain", 587, false)
        )

        var matchedImap: Triple<String, Int, Boolean>? = null
        for (cand in imapCandidates) {
            if (probeGreeting(cand.first, cand.second, cand.third, proxy, listOf("* OK", "* PREAUTH"))) {
                matchedImap = cand
                break
            }
        }
        if (matchedImap == null) {
            return@withContext MailServerProbeResult(
                found = false,
                message = "未自动探测到 $domain 的邮件服务器，请向管理员确认 IMAP/SMTP 地址"
            )
        }

        var matchedSmtp: Triple<String, Int, Boolean>? = null
        for (cand in smtpCandidates) {
            if (probeGreeting(cand.first, cand.second, cand.third, proxy, listOf("220"))) {
                matchedSmtp = cand
                break
            }
        }
        val smtpHost = matchedSmtp?.first ?: matchedImap.first.replaceFirst("imap.", "smtp.")
        val smtpPort = matchedSmtp?.second ?: 465
        val smtpTls = matchedSmtp?.third ?: true
        val smtpLabel = if (matchedSmtp != null) "SMTP $smtpHost:$smtpPort" else "未探测到 SMTP，已按惯例填入 $smtpHost:$smtpPort"
        MailServerProbeResult(
            found = true,
            imapHost = matchedImap.first,
            imapPort = matchedImap.second,
            imapUseTls = matchedImap.third,
            smtpHost = smtpHost,
            smtpPort = smtpPort,
            smtpUseTls = smtpTls,
            message = "已探测到 IMAP ${matchedImap.first}:${matchedImap.second} · $smtpLabel"
        )
    }

    private fun probeGreeting(
        host: String,
        port: Int,
        useTls: Boolean,
        proxy: ProxyConfig,
        expectedPrefixes: List<String>
    ): Boolean {
        var stream: com.zmail.core.network.RoutedStream? = null
        return try {
            val opened = socketFactory.openTcp(
                targetHost = host,
                targetPort = port,
                proxy = proxy,
                useImplicitTls = useTls,
                connectTimeoutOverrideMs = 4_000
            )
            stream = opened
            opened.socket.soTimeout = 4_000
            val greeting = opened.source.readUtf8LineStrict(4096)
            expectedPrefixes.any { prefix -> greeting.startsWith(prefix, ignoreCase = true) }
        } catch (_: Exception) {
            false
        } finally {
            stream?.closeQuietly()
        }
    }

    suspend fun loadMessageForReader(
        messageId: Long,
        forceAllowRemoteImages: Boolean = false,
        retryAttachments: Boolean = false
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
        // Older quota cleanup could mark an intact body NONE after evicting one attachment.
        // The files themselves determine offline availability. Only an explicit retry bypasses them.
        val useCache = !retryAttachments
        val cachedHtml = if (useCache) blobStore.read(msg.bodyHtmlBlob)?.decodeToString() else null
        val cachedPlain = if (useCache && cachedHtml.isNullOrBlank()) {
            blobStore.read(msg.bodyPlainBlob)?.decodeToString()
        } else null

        var rawSourceHtml: String? = null
        var rawSourcePlain: String? = null
        val token = bodyTokenStore.generateToken()
        val sanitized = if (!cachedHtml.isNullOrBlank() || cachedPlain != null) {
            // Repair legacy IMAP previews without decoding an entire second copy of an HTML mail.
            val plainKey = msg.bodyPlainBlob
            if (msg.remoteId == null && plainKey != null) {
                val preview = cachedPlain?.let { mailPreview(it) }
                    ?: blobStore.withTextReader(plainKey) { mailPreview(it) }
                if (preview != null && preview != msg.previewText &&
                    msgDao.updatePreview(msg.id, plainKey, preview) == 1) {
                    updatedMsg = updatedMsg.copy(previewText = preview)
                }
            }
            // Repair legacy cached OTPs from the full cached body so detail, list, and OTP filter agree.
            val recomputedOtp = if (!cachedHtml.isNullOrBlank()) {
                val fallbackPlain = cachedPlain ?: blobStore.readHeadAndTailText(msg.bodyPlainBlob, 32_768, 32_768)
                com.zmail.core.otp.OtpExtractor.extractFromHtml(updatedMsg.subject, cachedHtml, fallbackPlain)
            } else {
                com.zmail.core.otp.OtpExtractor.extract(updatedMsg.subject, cachedPlain)
            }
            if (recomputedOtp != updatedMsg.extractedOtp) {
                val changed = msgDao.updateOtpIfUnchanged(
                    id = updatedMsg.id,
                    newOtp = recomputedOtp,
                    expectedSubject = updatedMsg.subject,
                    expectedPreview = updatedMsg.previewText,
                    expectedPlainBlob = updatedMsg.bodyPlainBlob,
                    expectedHtmlBlob = updatedMsg.bodyHtmlBlob,
                    expectedOtp = updatedMsg.extractedOtp
                )
                if (changed == 1) {
                    updatedMsg = updatedMsg.copy(extractedOtp = recomputedOtp)
                }
            }
            if (!cachedHtml.isNullOrBlank()) {
                rawSourceHtml = cachedHtml
                HtmlSanitizer.sanitize(cachedHtml, token, allowRemote, msg.subject)
            } else {
                rawSourcePlain = cachedPlain.orEmpty()
                HtmlSanitizer.renderPlainTextToHtml(cachedPlain.orEmpty(), token)
            }
        } else {
            check(account.status != AccountStatus.DISABLED.name) { "邮箱已停用，无法下载邮件" }
            val body = bodyLoads.run(messageId) {
                applyConcurrencySettings()
                val credentials = secretRepository.loadCredentials(account)
                val proxy = proxyResolver.resolveFor(account.email, account.proxyUrlOverride, account.groupId)
                val fetched = hybridBackend.fetchMessageBodyWithRemoteId(
                    account = account.toDomainAccount(),
                    credentials = credentials,
                    effectiveProxy = proxy,
                    folderRemoteName = folder.remoteName,
                    uid = msg.uid,
                    remoteId = msg.remoteId,
                    expectedUidValidity = msg.uidValidity
                )
                val plainForIndex = fetched.plainText.ifBlank {
                    fetched.htmlBody?.let { HtmlSanitizer.sanitize(it, token, false, msg.subject).plainText }.orEmpty()
                }
                currentCoroutineContext().ensureActive()
                messageBodies.save(msg, fetched, plainForIndex).also {
                    // A maintenance failure must not turn a committed download into a reader error.
                    try {
                        enforceBlobQuota(msg.id)
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (failure: Exception) {
                        android.util.Log.w("MessageCache", "Quota check failed: ${failure.javaClass.simpleName}")
                    }
                }
            }
            updatedMsg = body.message
            if (!body.html.isNullOrBlank()) {
                rawSourceHtml = body.html
                HtmlSanitizer.sanitize(body.html, token, allowRemote, updatedMsg.subject)
            } else {
                rawSourcePlain = body.plain
                HtmlSanitizer.renderPlainTextToHtml(body.plain, token)
            }
        }

        val attachments = mutableListOf<AttachmentEntity>()
        val cidMap = mutableMapOf<String, Pair<String, ByteArray>>()
        var missingPart = false
        for (att in database.attachmentDao().getForMessage(msg.id)) {
            if (att.isInline) {
                val contentId = att.contentId?.trim('<', '>')?.lowercase().orEmpty()
                if (contentId.isBlank()) continue
                val bytes = blobStore.read(att.blobKey)
                if (bytes == null) missingPart = true else cidMap[contentId] = att.mimeType to bytes
            } else if (att.blobKey?.let(blobStore::fileFor) != null) {
                attachments += att
            } else {
                missingPart = true
            }
        }
        if (missingPart) updatedMsg = updatedMsg.copy(bodyState = BodyState.PARTIAL.name)
        val isPartialBody = missingPart || updatedMsg.bodyState == BodyState.PARTIAL.name
        val translationSource = try {
            if (!rawSourceHtml.isNullOrBlank()) {
                com.zmail.core.security.TranslationTextExtractor.extractFromHtml(
                    rawHtml = rawSourceHtml!!,
                    subject = updatedMsg.subject,
                    isPartialSource = isPartialBody
                )
            } else {
                com.zmail.core.security.TranslationTextExtractor.extractFromPlainText(
                    plainText = rawSourcePlain.orEmpty(),
                    subject = updatedMsg.subject,
                    isPartialSource = isPartialBody
                )
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            // Translation extraction must never block normal email reading.
            com.zmail.core.model.TranslationSourceText.EMPTY
        }
        currentCoroutineContext().ensureActive()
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
            attachments = attachments,
            isSenderTrustedForImages = isSenderTrusted,
            translationSource = translationSource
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

    suspend fun clearNonP0BodyCache(): Long = cache.clearNonPrimary()

    suspend fun enforceBlobQuota(activeMessageId: Long? = null): Long {
        val quota = appPreferences.snapshot().blobCacheQuotaMb.toLong() * 1024L * 1024L
        return cache.enforce(quota, activeMessageId)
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
                database.tokenRefreshHistoryDao().deleteForAccounts(chunk)
                database.tokenBatchJobDao().deleteItemsForAccounts(chunk)
                database.accountDao().deleteByIds(chunk)
            }
        }
        blobsToDelete.forEach { blobStore.delete(it) }
        appPreferences.removeCloudTranslationBlockedAccounts(accountIds)
    }

    suspend fun fetchRemoteImageForAccount(accountId: Long, url: String): Pair<String, ByteArray>? =
        withContext(Dispatchers.IO) {
            if (!url.startsWith("https://", ignoreCase = true) && !url.startsWith("http://", ignoreCase = true)) {
                return@withContext null
            }
            val account = database.accountDao().getById(accountId) ?: return@withContext null
            val host = runCatching { URI(url).host }.getOrNull()?.takeIf { it.isNotBlank() } ?: return@withContext null
            val proxy = proxyResolver.resolveFor(account.email, account.proxyUrlOverride, account.groupId)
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

    private suspend fun syncAccountInternal(
        account: AccountEntity,
        targetFolderId: Long? = null,
        cachedGroups: Map<Long, GroupEntity>? = null,
        cachedGlobalProxy: String? = null,
        discoverJunk: Boolean = false
    ): AccountSyncReport {
        val now = System.currentTimeMillis()
        return try {
            val credentials = secretRepository.loadCredentials(account)
            val proxy = proxyResolver.resolveFor(account.email, account.proxyUrlOverride, account.groupId, cachedGroups, cachedGlobalProxy)
            val tier = runCatching { SyncTier.valueOf(account.syncTier) }.getOrDefault(SyncTier.P1_ACTIVE)
            val domainAccount = account.toDomainAccount()

            val folderDao = database.folderDao()
            val targetFolder = if (targetFolderId != null) {
                folderDao.getById(targetFolderId)?.takeIf { it.accountId == account.id }
            } else {
                // A mailbox with only INBOX should not need another LIST on every pull.
                val inbox = folderDao.getInboxForAccount(account.id)
                val lastPull = inbox?.lastSyncAt ?: 0L
                if (discoverJunk || shouldDiscoverFolders(lastPull, now)) {
                    val discovered = try {
                        mailBackend.listFolders(domainAccount, credentials, proxy)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (discoverJunk || e is OAuthInvalidGrantException || e is ImapAuthException || e is StaleAuthorizationException) throw e
                        null
                    }
                    val folders = discovered.orEmpty().filter { it.selectable }.map { remote ->
                        FolderEntity(
                            accountId = account.id,
                            remoteName = remote.remoteName,
                            displayName = remote.displayName,
                            role = remote.role.name
                        )
                    }
                    if (folders.isNotEmpty()) folderDao.insertAllIgnore(folders)
                    // Older clients may have persisted a localized spam folder as CUSTOM.
                    for (folder in folders.filter { it.role == FolderRole.JUNK.name }) {
                        folderDao.recognizeJunk(account.id, folder.remoteName)
                    }
                }
                if (discoverJunk) {
                    folderDao.getByRole(account.id, FolderRole.JUNK.name)
                        ?: return AccountSyncReport(account.id, account.email, false, error = "服务商未返回垃圾邮件目录")
                } else inbox ?: folderDao.getInboxForAccount(account.id) ?: run {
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

            val (insertedCount, newlyArrivedUnread) = headerStore.apply(account, targetFolder, outcome, now)

            // Trigger user-defined pure-rule notifications/forwarding (never fails mail sync)
            if (newlyArrivedUnread.isNotEmpty()) {
                try {
                    mailRuleEngine.processNewMessages(account, newlyArrivedUnread)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                }
            }

            AccountSyncReport(account.id, account.email, true, newMessages = insertedCount, newlyArrivedUnread = newlyArrivedUnread)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e is StaleAuthorizationException) return AccountSyncReport(account.id, account.email, false, error = e.message)
            val isAuthError = e is OAuthInvalidGrantException || e is ImapAuthException
            val newStatus = if (isAuthError) AccountStatus.AUTH_EXPIRED.name else AccountStatus.ERROR.name
            val diagnosed = if (e is OAuthInvalidGrantException) e.message ?: "请重新登录"
                else LoginErrorDiagnostics.diagnose(e.message, ProviderPreset.fromId(account.providerPreset))
            database.accountDao().updateSyncStatusOnly(
                accountId = account.id,
                syncAt = now,
                error = diagnosed.take(200),
                status = newStatus
            )
            AccountSyncReport(account.id, account.email, false, error = diagnosed)
        }
    }

    private suspend fun applyConcurrencySettings() {
        val snapshot = appPreferences.snapshot()
        rateLimiter.maxGlobalConcurrency = snapshot.maxGlobalConcurrency
        rateLimiter.maxPerBucketConcurrency = snapshot.maxPerBucketConcurrency
    }
}
