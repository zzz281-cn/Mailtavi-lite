package com.zmail.core.security

import java.nio.charset.StandardCharsets

interface CredentialVault {
    fun encrypt(plain: ByteArray, associatedData: ByteArray): ByteArray
    fun decrypt(cipher: ByteArray, associatedData: ByteArray): ByteArray

    fun encryptString(plain: String, aad: String): ByteArray =
        encrypt(plain.toByteArray(StandardCharsets.UTF_8), aad.toByteArray(StandardCharsets.UTF_8))

    fun decryptString(cipher: ByteArray, aad: String): String =
        String(decrypt(cipher, aad.toByteArray(StandardCharsets.UTF_8)), StandardCharsets.UTF_8)
}
