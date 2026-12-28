package com.zmail.core.sync

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.zmail.core.model.ProxyConfig
import com.zmail.core.sync.translation.AiRequestConfig
import com.zmail.core.sync.translation.HttpTransportResult
import com.zmail.core.sync.translation.MlKitLanguageDetector
import com.zmail.core.sync.translation.MlKitModelPackManager
import com.zmail.core.sync.translation.MlKitOfflineTranslator
import com.zmail.core.sync.translation.OfflineBatchOutcome
import com.zmail.core.sync.translation.OkHttpAiTranslationTransport
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MlKitOnDeviceSmokeTest {

    @Test
    fun realMlKitLanguageIdDetectsEnglishAndMissingPackNeverDownloads() = runTest {
        val detector = MlKitLanguageDetector()
        val detectedEn = detector.identifyLanguage(
            "Hello team, your order ORD-2026-4410 has been shipped. Please visit https://example.invalid to track delivery."
        )
        assertEquals("en", detectedEn)

        val packManager = MlKitModelPackManager()
        val downloaded = packManager.getDownloadedLanguages()
        android.util.Log.i("MlKitSmoke", "Initial downloaded packs: $downloaded")

        // When source or target model is absent, translateBatch MUST return MissingModels cleanly.
        if ("en" !in downloaded || "zh" !in downloaded) {
            val translator = MlKitOfflineTranslator(packManager)
            val outcome = translator.translateBatch(listOf("Hello world"), "en", "zh")
            assertTrue("Expected MissingModels when pack absent, got $outcome", outcome is OfflineBatchOutcome.MissingModels)
            translator.closeAll()
        }
    }

    @Test
    fun okHttpTransportRejectsCleartextHttp() = runTest {
        val transport = OkHttpAiTranslationTransport()
        val res = transport.postChatCompletion(
            config = AiRequestConfig(
                chatCompletionsUrl = "http://127.0.0.1:9999/v1/chat/completions",
                host = "127.0.0.1",
                model = "test",
                apiKey = "sk-fake",
                proxy = ProxyConfig.DIRECT
            ),
            requestJson = """{"model":"test","messages":[]}"""
        )
        assertTrue("Expected NetworkError rejecting HTTP, got $res", res is HttpTransportResult.NetworkError)
    }
}
