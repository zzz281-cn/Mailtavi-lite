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

    suspend fun getAllSecretsByAccount(): Map<Long, Map<SecretType, String>> {
        val rows = secretDao.getAll()
        val result = mutableMapOf<Long, MutableMap<SecretType, String>>()
        for (row in rows) {
            val type = runCatching { SecretType.valueOf(row.secretType) }.getOrNull() ?: continue
            val aad = "${row.accountId}:${type.name}"
            val plaintext = runCatching { vault.decryptString(row.ciphertextBlob, aad) }.getOrNull() ?: continue
            result.getOrPut(row.accountId) { mutableMapOf() }[type] = plaintext
        }
        return result
    }

    suspend fun loadCredentials(account: AccountEntity): AccountCredentials = AccountCredentials(
        email = account.email,
        password = getSecret(account.id, SecretType.PASSWORD),
        accessToken = getSecret(account.id, SecretType.ACCESS_TOKEN),
        refreshToken = getSecret(account.id, SecretType.REFRESH_TOKEN),
        clientId = account.clientId
    )
}
