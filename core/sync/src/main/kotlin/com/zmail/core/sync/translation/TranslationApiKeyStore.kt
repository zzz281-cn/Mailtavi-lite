package com.zmail.core.sync.translation

import com.zmail.core.security.CredentialVault
import java.util.Base64

/**
 * Encrypts and decrypts the optional AI translation API key using the existing Tink AES256-GCM
 * CredentialVault bound cryptographically to the exact normalized HTTPS endpoint URL
 * (scheme + host + port + normalized path). A ciphertext cannot be decrypted for a different endpoint.
 * Never logs key material.
 */
class TranslationApiKeyStore(
    private val vault: CredentialVault
) {
    fun encrypt(apiKey: String, normalizedEndpoint: String): Pair<String, String> {
        val clean = apiKey.trim()
        val endpoint = normalizedEndpoint.trim()
        require(clean.isNotEmpty()) { "API Key 不能为空" }
        require(endpoint.isNotEmpty()) { "必须绑定有效的 HTTPS 接口地址" }
        val cipher = vault.encryptString(clean, aadFor(endpoint))
        val encoded = Base64.getEncoder().encodeToString(cipher)
        return encoded to maskKey(clean)
    }

    fun decrypt(cipherBase64: String, normalizedEndpoint: String): String? {
        val endpoint = normalizedEndpoint.trim()
        if (cipherBase64.isBlank() || endpoint.isEmpty()) return null
        return runCatching {
            val bytes = Base64.getDecoder().decode(cipherBase64)
            vault.decryptString(bytes, aadFor(endpoint)).takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    companion object {
        const val AAD_PREFIX = "translation:ai_api_key:"

        fun aadFor(normalizedEndpoint: String): String = "$AAD_PREFIX${normalizedEndpoint.trim()}"

        fun maskKey(raw: String): String {
            val clean = raw.trim()
            if (clean.isEmpty()) return ""
            return when {
                clean.length <= 6 -> "••••••"
                else -> "••••${clean.takeLast(4)}"
            }
        }
    }
}
