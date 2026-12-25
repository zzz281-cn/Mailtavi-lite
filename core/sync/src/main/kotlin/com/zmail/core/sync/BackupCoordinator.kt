package com.zmail.core.sync

import androidx.room.withTransaction
import com.zmail.core.backup.BackupAccount
import com.zmail.core.backup.BackupCrypto
import com.zmail.core.backup.BackupDraft
import com.zmail.core.backup.BackupGroup
import com.zmail.core.backup.BackupMailRule
import com.zmail.core.backup.BackupRestoreSummary
import com.zmail.core.backup.BackupTag
import com.zmail.core.backup.BackupTrustedSender
import com.zmail.core.backup.WebDavClient
import com.zmail.core.backup.WebDavTestResult
import com.zmail.core.backup.ZmailBackupPayload
import com.zmail.core.model.FolderRole
import com.zmail.core.model.MailProtocol
import com.zmail.core.model.ProxyConfig
import com.zmail.core.model.SecretType
import com.zmail.core.network.ProxyTemplateResolver
import com.zmail.core.security.CredentialVault
import com.zmail.core.storage.AccountAliasEntity
import com.zmail.core.storage.AccountEntity
import com.zmail.core.storage.AccountTagCrossRef
import com.zmail.core.storage.AppPreferences
import com.zmail.core.storage.DraftEntity
import com.zmail.core.storage.FolderEntity
import com.zmail.core.storage.GroupEntity
import com.zmail.core.storage.MailRuleEntity
import com.zmail.core.storage.SecretRepository
import com.zmail.core.storage.TagEntity
import com.zmail.core.storage.TrustedImageSenderEntity
import com.zmail.core.storage.ZmailDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Handles E2E encrypted `.zmailbak` exports/restores, WebDAV cloud backups,
 * and `outlookEmail`-compatible text export. Never exports mail bodies or drafts.
 */
@Singleton
class BackupCoordinator @Inject constructor(
    private val database: ZmailDatabase,
    private val secretRepository: SecretRepository,
    private val credentialVault: CredentialVault,
    private val webDavClient: WebDavClient,
    private val appPreferences: AppPreferences
) {
    suspend fun exportEncryptedBackup(
        passphrase: String,
        includeSecrets: Boolean
    ): ByteArray = withContext(Dispatchers.IO) {
        val groups = database.groupDao().getAll()
        val tags = database.tagDao().getAll()
        val tagNameById = tags.associate { it.id to it.name }
        val aliasesByAccount = database.aliasDao().getAll().groupBy { it.accountId }
        val tagIdsByAccount = database.tagDao().getAllCrossRefs().groupBy({ it.accountId }, { it.tagId })
        val accounts = database.accountDao().getAll()
        val secretsByAccount = if (includeSecrets) secretRepository.getAllSecretsByAccount() else emptyMap()

        val backupAccounts = accounts.map { acc ->
            val secrets = secretsByAccount[acc.id]
            BackupAccount(
                email = acc.email,
                displayName = acc.displayName,
                oldGroupId = acc.groupId,
                providerPreset = acc.providerPreset,
                protocol = acc.protocol,
                syncTier = acc.syncTier,
                status = acc.status,
                proxyUrlOverride = acc.proxyUrlOverride,
                preferredChannel = acc.preferredChannel,
                imapHost = acc.imapHost,
                imapPort = acc.imapPort,
                imapUseTls = acc.imapUseTls,
                smtpHost = acc.smtpHost,
                smtpPort = acc.smtpPort,
                smtpUseTls = acc.smtpUseTls,
                clientId = acc.clientId,
                remarks = acc.remarks,
                aliases = aliasesByAccount[acc.id].orEmpty().map { it.aliasEmail },
                tagNames = tagIdsByAccount[acc.id].orEmpty().mapNotNull { tagNameById[it] },
                password = secrets?.get(SecretType.PASSWORD),
                refreshToken = secrets?.get(SecretType.REFRESH_TOKEN)
            )
        }

        val accountEmailById = accounts.associate { it.id to it.email }
        val trustedSenders = database.trustedImageSenderDao().getAll().map {
            BackupTrustedSender(pattern = it.pattern, matchType = it.matchType)
        }
        val mailRules = database.mailRuleDao().getAll().map { rule ->
            val plainSecret = if (includeSecrets && rule.encryptedSecret != null && rule.encryptedSecret!!.isNotEmpty()) {
                runCatching { credentialVault.decryptString(rule.encryptedSecret!!, MAIL_RULE_SECRET_AAD) }.getOrNull()
            } else null
            BackupMailRule(
                name = rule.name,
                enabled = rule.enabled,
                accountEmail = rule.accountId?.let { accountEmailById[it] },
                senderContains = rule.senderContains,
                subjectContains = rule.subjectContains,
                requireOtpOnly = rule.requireOtpOnly,
                actionType = rule.actionType,
                target = rule.target,
                secret = plainSecret
            )
        }
        // Text-only drafts (never exports draft attachment blobs).
        val drafts = database.draftDao().getAll().mapNotNull { draft ->
            val email = accountEmailById[draft.accountId] ?: return@mapNotNull null
            BackupDraft(
                accountEmail = email,
                mode = draft.mode,
                toJson = draft.toJson,
                ccJson = draft.ccJson,
                subject = draft.subject,
                bodyText = draft.bodyText,
                updatedAt = draft.updatedAt
            )
        }

        val payload = ZmailBackupPayload(
            version = 2,
            exportedAtUtc = System.currentTimeMillis(),
            groups = groups.map {
                BackupGroup(
                    oldId = it.id,
                    oldParentId = it.parentId,
                    name = it.name,
                    sortOrder = it.sortOrder,
                    proxyUrl = it.proxyUrl,
                    defaultSyncTier = it.defaultSyncTier
                )
            },
            tags = tags.map { BackupTag(name = it.name, colorHex = it.colorHex) },
            accounts = backupAccounts,
            trustedImageSenders = trustedSenders,
            mailRules = mailRules,
            drafts = drafts
        )
        BackupCrypto.encrypt(payload, passphrase)
    }

    suspend fun restoreEncryptedBackup(
        bytes: ByteArray,
        passphrase: String
    ): BackupRestoreSummary = withContext(Dispatchers.IO) {
        val payload = BackupCrypto.decrypt(bytes, passphrase)
        var groupsRestored = 0
        var tagsRestored = 0
        var accountsRestored = 0
        var aliasesRestored = 0
        var skippedDuplicates = 0
        var trustedSendersRestored = 0
        var rulesRestored = 0
        var draftsRestored = 0

        database.withTransaction {
            val groupDao = database.groupDao()
            val existingGroups = groupDao.getAll().associateBy { it.parentId to it.name }.toMutableMap()
            val oldToNewGroupId = mutableMapOf<Long, Long>(1L to 1L)

            val backupDefault = payload.groups.firstOrNull { it.oldId == 1L }
            if (backupDefault != null) {
                val curDefault = groupDao.getById(1L)
                if (curDefault != null) {
                    val restoredName = backupDefault.name.trim().takeIf { name ->
                        name.isNotEmpty() && curDefault.name == "默认分组" &&
                            existingGroups.values.none { it.id != 1L && it.parentId == null && it.name.equals(name, true) }
                    } ?: curDefault.name
                    val restored = curDefault.copy(
                        name = restoredName,
                        proxyUrl = curDefault.proxyUrl?.takeIf { it.isNotBlank() } ?: backupDefault.proxyUrl
                    )
                    groupDao.update(restored)
                    existingGroups.remove(null to curDefault.name)
                    existingGroups[null to restored.name] = restored
                }
            }

            // Topologically sort groups so parents are restored before children (up to 3+ levels)
            val pending = payload.groups.filter { it.oldId != 1L }.toMutableList()
            val sortedGroups = mutableListOf<BackupGroup>()
            val resolvedOldIds = mutableSetOf(1L)
            var progressed = true
            while (pending.isNotEmpty() && progressed) {
                progressed = false
                val iter = pending.iterator()
                while (iter.hasNext()) {
                    val g = iter.next()
                    if (g.oldParentId == null || g.oldParentId in resolvedOldIds) {
                        sortedGroups += g
                        resolvedOldIds += g.oldId
                        iter.remove()
                        progressed = true
                    }
                }
            }
            sortedGroups += pending

            for (bg in sortedGroups) {
                val mappedParent = bg.oldParentId?.let { oldToNewGroupId[it] }
                val existing = existingGroups[mappedParent to bg.name]
                if (existing != null) {
                    oldToNewGroupId[bg.oldId] = existing.id
                } else {
                    val newId = groupDao.insert(
                        GroupEntity(
                            parentId = mappedParent,
                            name = bg.name,
                            sortOrder = bg.sortOrder,
                            proxyUrl = bg.proxyUrl,
                            defaultSyncTier = bg.defaultSyncTier
                        )
                    )
                    oldToNewGroupId[bg.oldId] = newId
                    existingGroups[mappedParent to bg.name] = GroupEntity(id = newId, parentId = mappedParent, name = bg.name)
                    groupsRestored++
                }
            }

            val tagDao = database.tagDao()
            val tagIdByName = tagDao.getAll().associate { it.name to it.id }.toMutableMap()
            for (bt in payload.tags) {
                if (bt.name !in tagIdByName) {
                    val tid = tagDao.insertIgnore(TagEntity(name = bt.name, colorHex = bt.colorHex))
                    val resolvedId = if (tid > 0L) tid else tagDao.getByName(bt.name)?.id
                    if (resolvedId != null) {
                        tagIdByName[bt.name] = resolvedId
                        tagsRestored++
                    }
                }
            }

            val accountDao = database.accountDao()
            val folderDao = database.folderDao()
            val aliasDao = database.aliasDao()

            for (ba in payload.accounts) {
                val targetGroupId = oldToNewGroupId[ba.oldGroupId] ?: 1L
                val existing = accountDao.getByEmail(ba.email.lowercase())
                if (existing != null) {
                    skippedDuplicates++
                    continue
                }
                val newAccId = accountDao.insertIgnore(
                    AccountEntity(
                        groupId = targetGroupId,
                        email = ba.email.lowercase(),
                        displayName = ba.displayName,
                        providerPreset = ba.providerPreset,
                        protocol = ba.protocol,
                        syncTier = ba.syncTier,
                        status = ba.status,
                        proxyUrlOverride = ba.proxyUrlOverride,
                        preferredChannel = ba.preferredChannel,
                        imapHost = ba.imapHost,
                        imapPort = ba.imapPort,
                        imapUseTls = ba.imapUseTls,
                        smtpHost = ba.smtpHost,
                        smtpPort = ba.smtpPort,
                        smtpUseTls = ba.smtpUseTls,
                        clientId = ba.clientId,
                        remarks = ba.remarks
                    )
                )
                if (newAccId <= 0L) continue
                folderDao.insertIgnore(
                    FolderEntity(accountId = newAccId, remoteName = "INBOX", displayName = "收件箱", role = FolderRole.INBOX.name)
                )
                accountsRestored++
                val accountId = newAccId

                ba.password?.takeIf { it.isNotBlank() }?.let {
                    secretRepository.putSecret(accountId, SecretType.PASSWORD, it)
                }
                ba.refreshToken?.takeIf { it.isNotBlank() }?.let {
                    secretRepository.putSecret(accountId, SecretType.REFRESH_TOKEN, it)
                }
                for (alias in ba.aliases) {
                    val clean = alias.trim().lowercase()
                    if (clean.isNotEmpty()) {
                        val rowId = aliasDao.insertIgnore(AccountAliasEntity(accountId = accountId, aliasEmail = clean))
                        if (rowId > 0L) aliasesRestored++
                    }
                }
                for (tagName in ba.tagNames) {
                    val tid = tagIdByName[tagName] ?: continue
                    tagDao.addAccountTag(AccountTagCrossRef(accountId, tid))
                }
            }

            val trustedDao = database.trustedImageSenderDao()
            for (ts in payload.trustedImageSenders) {
                val pattern = ts.pattern.trim().lowercase()
                if (pattern.isNotEmpty()) {
                    val id = trustedDao.insertIgnore(
                        TrustedImageSenderEntity(pattern = pattern, matchType = ts.matchType)
                    )
                    if (id > 0L) trustedSendersRestored++
                }
            }

            val allAccountsByEmail = accountDao.getAll().associateBy { it.email.lowercase() }
            val ruleDao = database.mailRuleDao()
            val existingRuleKeys = ruleDao.getAll().map {
                Triple(it.name, it.actionType, it.target)
            }.toMutableSet()
            for (br in payload.mailRules) {
                val key = Triple(br.name, br.actionType, br.target)
                if (!existingRuleKeys.add(key)) continue
                val mappedAccId = br.accountEmail?.lowercase()?.let { allAccountsByEmail[it]?.id }
                val cipher = br.secret?.takeIf { it.isNotBlank() }?.let {
                    credentialVault.encryptString(it, MAIL_RULE_SECRET_AAD)
                }
                ruleDao.insert(
                    MailRuleEntity(
                        name = br.name,
                        enabled = br.enabled && (br.accountEmail == null || mappedAccId != null),
                        accountId = mappedAccId,
                        senderContains = br.senderContains,
                        subjectContains = br.subjectContains,
                        requireOtpOnly = br.requireOtpOnly,
                        actionType = br.actionType,
                        target = br.target,
                        encryptedSecret = cipher
                    )
                )
                rulesRestored++
            }

            val draftDao = database.draftDao()
            val existingDraftKeys = draftDao.getAll().map {
                Triple(it.accountId, it.subject, it.updatedAt)
            }.toMutableSet()
            for (bd in payload.drafts) {
                val acc = allAccountsByEmail[bd.accountEmail.lowercase()] ?: continue
                val key = Triple(acc.id, bd.subject, bd.updatedAt)
                if (!existingDraftKeys.add(key)) continue
                draftDao.upsert(
                    DraftEntity(
                        accountId = acc.id,
                        mode = bd.mode,
                        toJson = bd.toJson,
                        ccJson = bd.ccJson,
                        subject = bd.subject,
                        bodyText = bd.bodyText,
                        attachmentsJson = "[]",
                        updatedAt = bd.updatedAt
                    )
                )
                draftsRestored++
            }
        }

        BackupRestoreSummary(
            groupsRestored = groupsRestored,
            tagsRestored = tagsRestored,
            accountsRestored = accountsRestored,
            aliasesRestored = aliasesRestored,
            skippedDuplicates = skippedDuplicates,
            trustedSendersRestored = trustedSendersRestored,
            rulesRestored = rulesRestored,
            draftsRestored = draftsRestored
        )
    }

    data class AccountTextExportResult(val text: String, val skipped: List<String>)

    suspend fun exportAccountsAsText(
        accountIds: List<Long>,
        includeSecrets: Boolean
    ): String = exportAccountsAsTextDetailed(accountIds, includeSecrets).text

    suspend fun exportAccountsAsTextDetailed(
        accountIds: List<Long>,
        includeSecrets: Boolean
    ): AccountTextExportResult = withContext(Dispatchers.IO) {
        val accounts = accountIds.chunked(500).flatMap { database.accountDao().getByIds(it) }
        val aliasesByAcc = database.aliasDao().getAll().groupBy { it.accountId }
        val skipped = mutableListOf<String>()
        val text = buildString {
            for (acc in accounts) {
                if (!includeSecrets) {
                    val aliases = aliasesByAcc[acc.id].orEmpty().map { it.aliasEmail }
                    if (aliases.isEmpty()) appendLine(acc.email)
                    else appendLine("${acc.email} (别名: ${aliases.joinToString(", ")})")
                } else {
                    val pw = secretRepository.getSecret(acc.id, SecretType.PASSWORD).orEmpty()
                    val rt = secretRepository.getSecret(acc.id, SecretType.REFRESH_TOKEN)
                    when (val result = exportAccountSecretLine(acc, pw, rt)) {
                        is AccountTextExportLine.Exported -> appendLine(result.line)
                        is AccountTextExportLine.Skipped -> skipped += "${result.email}（${result.reason}）"
                    }
                }
            }
        }.trimEnd()
        AccountTextExportResult(text, skipped)
    }

    suspend fun saveWebDavConfig(url: String, username: String, rawPassword: String?) = withContext(Dispatchers.IO) {
        val cipherBase64 = rawPassword?.takeIf { it.isNotEmpty() }?.let { pw ->
            val cipher = credentialVault.encryptString(pw, WEBDAV_AAD)
            Base64.getEncoder().encodeToString(cipher)
        }
        appPreferences.setWebDavConfig(url, username, cipherBase64)
    }

    suspend fun testWebDav(url: String, username: String, rawPasswordOverride: String?): WebDavTestResult =
        withContext(Dispatchers.IO) {
            val pw = resolveWebDavPassword(rawPasswordOverride)
            val proxy = resolveGlobalProxy()
            webDavClient.testWritable(url, username, pw, proxy)
        }

    suspend fun uploadBackupToWebDav(passphrase: String, includeSecrets: Boolean): String =
        withContext(Dispatchers.IO) {
            val snap = appPreferences.snapshot()
            require(snap.webDavUrl.isNotBlank()) { "请先配置并保存 WebDAV 目录 URL" }
            val pw = resolveWebDavPassword(null)
            val proxy = resolveGlobalProxy()
            val bytes = exportEncryptedBackup(passphrase, includeSecrets)
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }.format(Date())
            val filename = "zmail_backup_${stamp}.zmailbak"
            webDavClient.upload(snap.webDavUrl, filename, bytes, snap.webDavUsername, pw, proxy)
            filename
        }

    suspend fun restoreLatestFromWebDav(passphrase: String): Pair<String, BackupRestoreSummary> =
        withContext(Dispatchers.IO) {
            val snap = appPreferences.snapshot()
            require(snap.webDavUrl.isNotBlank()) { "请先配置并保存 WebDAV 目录 URL" }
            val pw = resolveWebDavPassword(null)
            val proxy = resolveGlobalProxy()
            val files = webDavClient.listBackupFiles(snap.webDavUrl, snap.webDavUsername, pw, proxy)
            require(files.isNotEmpty()) { "WebDAV 目录中未找到 .zmailbak 备份文件" }
            val latest = files.first()
            val bytes = webDavClient.download(snap.webDavUrl, latest, snap.webDavUsername, pw, proxy)
            val summary = restoreEncryptedBackup(bytes, passphrase)
            latest to summary
        }

    private suspend fun resolveWebDavPassword(override: String?): String {
        if (!override.isNullOrEmpty()) return override
        val cipherB64 = appPreferences.snapshot().webDavPasswordCipherBase64
        if (cipherB64.isBlank()) return ""
        return runCatching {
            val cipher = Base64.getDecoder().decode(cipherB64)
            credentialVault.decryptString(cipher, WEBDAV_AAD)
        }.getOrDefault("")
    }

    private suspend fun resolveGlobalProxy(): ProxyConfig {
        val raw = appPreferences.snapshot().globalProxyUrl
        return if (raw.isBlank()) ProxyConfig.DIRECT
        else ProxyTemplateResolver.resolveProxyUrl("", null, emptyList(), raw)
    }

    companion object {
        private const val WEBDAV_AAD = "system:webdav_password"
        private const val MAIL_RULE_SECRET_AAD = "zmail_mail_rule_secret_v1"
    }
}
