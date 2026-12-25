package com.zmail.core.security

import android.content.Context
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.integration.android.AndroidKeysetManager

/**
 * High-performance envelope encryption vault for thousands of account credentials.
 * Android Keystore hosts only ONE master key; all per-account secrets are encrypted in memory
 * using AES256-GCM AEAD and stored as compact BLOBs in Room (`account_secrets`), bound by AAD
 * (`accountId:secretType`) so ciphertexts cannot be transplanted between accounts.
 */
class TinkCredentialVault(
    context: Context,
    private val keysetName: String = DEFAULT_KEYSET_NAME,
    private val prefFileName: String = DEFAULT_PREF_FILE_NAME,
    private val masterKeyUri: String = DEFAULT_MASTER_KEY_URI
) : CredentialVault {
    constructor(context: Context) : this(
        context = context,
        keysetName = DEFAULT_KEYSET_NAME,
        prefFileName = DEFAULT_PREF_FILE_NAME,
        masterKeyUri = DEFAULT_MASTER_KEY_URI
    )

    private val aead: Aead by lazy {
        AeadConfig.register()
        AndroidKeysetManager.Builder()
            .withSharedPref(context.applicationContext, keysetName, prefFileName)
            .withKeyTemplate(KeyTemplates.get("AES256_GCM"))
            .withMasterKeyUri(masterKeyUri)
            .build()
            .keysetHandle
            .getPrimitive(RegistryConfiguration.get(), Aead::class.java)
    }

    override fun encrypt(plain: ByteArray, associatedData: ByteArray): ByteArray =
        aead.encrypt(plain, associatedData)

    override fun decrypt(cipher: ByteArray, associatedData: ByteArray): ByteArray =
        aead.decrypt(cipher, associatedData)

    companion object {
        const val DEFAULT_KEYSET_NAME = "zmail_aead_keyset"
        const val DEFAULT_PREF_FILE_NAME = "zmail_tink_keyset_prefs"
        const val DEFAULT_MASTER_KEY_URI = "android-keystore://zmail_master_key"
    }
}
