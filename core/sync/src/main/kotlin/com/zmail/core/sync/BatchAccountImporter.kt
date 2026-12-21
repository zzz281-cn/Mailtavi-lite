package com.zmail.core.sync

import androidx.room.withTransaction
import com.zmail.core.model.AccountStatus
import com.zmail.core.model.BatchImportParser
import com.zmail.core.model.FolderRole
import com.zmail.core.model.ImportLineError
import com.zmail.core.model.SecretType
import com.zmail.core.model.SyncTier
import com.zmail.core.storage.AccountEntity
import com.zmail.core.storage.FolderEntity
import com.zmail.core.storage.SecretRepository
import com.zmail.core.storage.ZmailDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

data class BatchImportSummary(
    val importedCount: Int,
    val skippedDuplicateCount: Int,
    val errors: List<ImportLineError>
)

@Singleton
class BatchAccountImporter @Inject constructor(
    private val database: ZmailDatabase,
    private val secretRepository: SecretRepository
) {
    suspend fun importLines(
        rawText: String,
        targetGroupId: Long,
        defaultTier: SyncTier,
        proxyUrlOverride: String?,
        delimiter: String = "----"
    ): BatchImportSummary = withContext(Dispatchers.IO) {
        val parseResult = BatchImportParser.parse(rawText, delimiter)
        val cleanProxy = proxyUrlOverride?.trim()?.takeIf { it.isNotEmpty() }
        var imported = 0
        var duplicates = 0

        val accountDao = database.accountDao()
        val folderDao = database.folderDao()

        // Chunked short transactions keep imports of 500-1000 accounts under ~1s without stalling readers
        parseResult.parsed.chunked(100).forEach { chunk ->
            database.withTransaction {
                for (draft in chunk) {
                    val entity = AccountEntity(
                        groupId = targetGroupId,
                        email = draft.email.lowercase(),
                        displayName = draft.email.substringBefore('@'),
                        providerPreset = draft.preset.id,
                        protocol = draft.protocol.name,
                        syncTier = defaultTier.name,
                        status = AccountStatus.ACTIVE.name,
                        proxyUrlOverride = cleanProxy,
                        imapHost = draft.imapHost,
                        imapPort = draft.imapPort,
                        imapUseTls = draft.imapUseTls,
                        smtpHost = draft.smtpHost,
                        smtpPort = draft.smtpPort,
                        smtpUseTls = draft.smtpUseTls,
                        clientId = draft.clientId
                    )
                    val rowId = accountDao.insertIgnore(entity)
                    if (rowId <= 0L) {
                        duplicates++
                        continue
                    }

                    draft.password?.let { secretRepository.putSecret(rowId, SecretType.PASSWORD, it) }
                    draft.refreshToken?.let { secretRepository.putSecret(rowId, SecretType.REFRESH_TOKEN, it) }

                    folderDao.insertIgnore(
                        FolderEntity(
                            accountId = rowId,
                            remoteName = "INBOX",
                            displayName = "收件箱",
                            role = FolderRole.INBOX.name
                        )
                    )
                    imported++
                }
            }
        }

        BatchImportSummary(
            importedCount = imported,
            skippedDuplicateCount = duplicates,
            errors = parseResult.errors
        )
    }
}
