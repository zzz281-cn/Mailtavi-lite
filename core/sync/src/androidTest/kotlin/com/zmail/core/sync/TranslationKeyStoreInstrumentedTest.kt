package com.zmail.core.sync

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.zmail.core.security.TinkCredentialVault
import com.zmail.core.sync.translation.TranslationApiKeyStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TranslationKeyStoreInstrumentedTest {
    @Test
    fun realTinkEncryptsTranslationApiKeyBoundToExactNormalizedEndpoint() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val vault = TinkCredentialVault(
            context = context,
            keysetName = "zmail_test_trans_keyset",
            prefFileName = "zmail_test_trans_keyset_prefs",
            masterKeyUri = "android-keystore://zmail_test_trans_master_key"
        )
        val store = TranslationApiKeyStore(vault)
        val fakeKey = "sk-test-fixture-0000-ABCD"
        val endpoint = "https://a.example.invalid/v1/chat/completions"

        val (cipherB64, hint) = store.encrypt(fakeKey, endpoint)
        assertFalse(cipherB64.contains(fakeKey))
        assertEquals("••••ABCD", hint)
        assertEquals(fakeKey, store.decrypt(cipherB64, endpoint))

        // Different host, port, or path MUST fail decryption cryptographically.
        assertNull(store.decrypt(cipherB64, "https://b.example.invalid/v1/chat/completions"))
        assertNull(store.decrypt(cipherB64, "https://a.example.invalid:8443/v1/chat/completions"))
        assertNull(store.decrypt(cipherB64, "https://a.example.invalid/v2/chat/completions"))

        // Cross-purpose AAD transplant must fail safely.
        val rawCipher = java.util.Base64.getDecoder().decode(cipherB64)
        val transplantFailed = runCatching {
            vault.decryptString(rawCipher, "1:PASSWORD")
        }.isFailure
        assertEquals(true, transplantFailed)
        assertNull(store.decrypt("not-valid-base64!!!", endpoint))
    }
}
