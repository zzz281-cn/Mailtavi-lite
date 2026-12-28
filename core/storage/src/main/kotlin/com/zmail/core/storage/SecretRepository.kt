package com.zmail.core.storage

import com.zmail.core.model.AccountCredentials
import com.zmail.core.model.SecretType
import com.zmail.core.security.CredentialVault

/**
 * Encrypted credential repository using Tink AEAD bound to `accountId:secretType` AAD.
 */
class SecretRepository(
    private val secretDao: AccountSecretDao,
    private val vault: CredentialVault
) {
    suspend fun putSecret(accountId: Long, type: SecretType, plaintext: String) {
        val aad = "$accountId:${type.name}"
        val cipher = vault.encryptString(plaintext, aad)
        secretDao.upsert(AccountSecretEntity(accountId = accountId, secretType = type.name, ciphertextBlob = cipher))
    }

    suspend fun getSecret(accountId: Long, type: SecretType): String? {
        val entity = secretDao.get(accountId, type.name) ?: return null
        val aad = "$accountId:${type.name}"
        return runCatching { vault.decryptString(entity.ciphertextBlob, aad) }.getOrNull()
    }

    /** An unreadable stored secret must not silently turn into a successful but incomplete backup. */
    fun decodeForBackup(rows: List<AccountSecretEntity>): Map<Long, Map<SecretType, String>> =
        rows.groupBy { it.accountId }.mapValues { (id, secrets) ->
            secrets.associate { row ->
                val type = SecretType.valueOf(row.secretType)
                require(type == SecretType.PASSWORD || type == SecretType.REFRESH_TOKEN)
                type to vault.decryptString(row.ciphertextBlob, "$id:${type.name}")
            }
        }

    suspend fun loadCredentials(account: AccountEntity): AccountCredentials {
        val rows = secretDao.getForAccount(account.id).associateBy { it.secretType }
        fun read(type: SecretType): String? {
            val row = rows[type.name] ?: return null
            return runCatching {
                vault.decryptString(row.ciphertextBlob, "${account.id}:${type.name}")
            }.getOrNull()
        }
        return AccountCredentials(
            email = account.email,
            password = read(SecretType.PASSWORD),
            accessToken = read(SecretType.ACCESS_TOKEN),
            refreshToken = read(SecretType.REFRESH_TOKEN),
            clientId = account.clientId
        )
    }
}
