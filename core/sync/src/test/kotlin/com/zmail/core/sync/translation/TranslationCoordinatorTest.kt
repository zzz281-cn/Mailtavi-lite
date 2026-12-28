package com.zmail.core.sync.translation

import com.zmail.core.model.AiOnceConsent
import com.zmail.core.model.ProxyConfig
import com.zmail.core.model.TranslatedParagraph
import com.zmail.core.model.TranslationConfig
import com.zmail.core.model.TranslationEngine
import com.zmail.core.model.TranslationFailure
import com.zmail.core.model.TranslationResult
import com.zmail.core.model.TranslationSourceText
import com.zmail.core.security.CredentialVault
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TranslationCoordinatorTest {

    private class FakeVault : CredentialVault {
        override fun encrypt(plain: ByteArray, associatedData: ByteArray): ByteArray {
            val tag = associatedData.toString(Charsets.UTF_8) + "::"
            return tag.toByteArray(Charsets.UTF_8) + plain.map { (it.toInt() xor 0x5A).toByte() }.toByteArray()
        }

        override fun decrypt(cipher: ByteArray, associatedData: ByteArray): ByteArray {
            val tag = (associatedData.toString(Charsets.UTF_8) + "::").toByteArray(Charsets.UTF_8)
            require(cipher.size >= tag.size && cipher.copyOfRange(0, tag.size).contentEquals(tag)) { "AAD mismatch" }
            return cipher.copyOfRange(tag.size, cipher.size).map { (it.toInt() xor 0x5A).toByte() }.toByteArray()
        }
    }

    private fun wrapChatChoice(items: List<String>): String {
        val inner = buildJsonObject {
            put("items", buildJsonArray { items.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } })
        }.toString()
        return buildJsonObject {
            put("choices", buildJsonArray {
                add(buildJsonObject {
                    put("message", buildJsonObject {
                        put("content", inner)
                    })
                })
            })
        }.toString()
    }

    @Test
    fun cacheIsolatesByMessageContentLangEngineAndEndpointAndEvictsLru() {
        val cache = TranslationCache(maxEntries = 2, maxChars = 10_000)
        fun sampleResult(msgId: Long, text: String) = TranslationResult(
            messageId = msgId,
            contentHash = "h$msgId",
            engine = TranslationEngine.MLKIT_OFFLINE,
            sourceLanguage = "en",
            targetLanguage = "zh",
            originalSubject = "S",
            translatedSubject = "题",
            paragraphs = listOf(TranslatedParagraph("a", text))
        )

        val k1 = TranslationCache.Key(1, "h1", "en", "zh", TranslationEngine.MLKIT_OFFLINE, "mlkit|subj=true|tgt=zh")
        val k1DiffHash = k1.copy(contentHash = "h1b")
        val k1DiffEngine = k1.copy(engine = TranslationEngine.AI_HTTPS, configFingerprint = "ai|https://a.test/v1/chat/completions|m")
        val k1DiffPort = k1.copy(engine = TranslationEngine.AI_HTTPS, configFingerprint = "ai|https://a.test:8443/v1/chat/completions|m")
        val k1DiffLang = k1.copy(targetLanguage = "ja")
        val k2 = TranslationCache.Key(2, "h2", "en", "zh", TranslationEngine.MLKIT_OFFLINE, "mlkit|subj=true|tgt=zh")
        val k3 = TranslationCache.Key(3, "h3", "en", "zh", TranslationEngine.MLKIT_OFFLINE, "mlkit|subj=true|tgt=zh")

        cache.put(k1, sampleResult(1, "一"))
        assertNotNull(cache.get(k1))
        assertTrue(cache.get(k1)!!.fromCache)
        assertNull(cache.get(k1DiffHash))
        assertNull(cache.get(k1DiffEngine))
        assertNull(cache.get(k1DiffPort))
        assertNull(cache.get(k1DiffLang))

        cache.put(k2, sampleResult(2, "二"))
        assertNotNull(cache.get(k1))
        cache.put(k3, sampleResult(3, "三"))
        assertEquals(2, cache.stats().entryCount)
        assertNotNull(cache.get(k1))
        assertNull(cache.get(k2))
        assertNotNull(cache.get(k3))
    }

    @Test
    fun apiKeyStoreBindsCryptographicallyToHostPortAndPath() {
        val store = TranslationApiKeyStore(FakeVault())
        val epA = "https://api.example.test/v1/chat/completions"
        val epPort = "https://api.example.test:8443/v1/chat/completions"
        val epPath = "https://api.example.test/v2/chat/completions"
        val epHost = "https://other.example.test/v1/chat/completions"

        val (cipher, hint) = store.encrypt("sk-test-secret-9876", epA)
        assertFalse(cipher.contains("sk-test-secret-9876"))
        assertEquals("••••9876", hint)
        assertEquals("sk-test-secret-9876", store.decrypt(cipher, epA))
        assertNull(store.decrypt(cipher, epPort))
        assertNull(store.decrypt(cipher, epPath))
        assertNull(store.decrypt(cipher, epHost))
        assertEquals("••••••", TranslationApiKeyStore.maskKey("123456"))
        assertEquals("", TranslationApiKeyStore.maskKey("   "))
    }

    @Test
    fun aiEndpointPolicyEnforcesHttpsAndNormalizesPath() {
        val ok1 = AiEndpointPolicy.validateAndNormalize("https://api.example.com/v1").getOrThrow()
        assertEquals("https://api.example.com/v1/chat/completions", ok1.chatCompletionsUrl)
        assertEquals("api.example.com", ok1.host)

        val okPort = AiEndpointPolicy.validateAndNormalize("https://api.example.com:8443/v1").getOrThrow()
        assertEquals("https://api.example.com:8443/v1/chat/completions", okPort.chatCompletionsUrl)
        assertFalse(okPort.chatCompletionsUrl == ok1.chatCompletionsUrl)

        val ok2 = AiEndpointPolicy.validateAndNormalize("https://llm.local.test").getOrThrow()
        assertEquals("https://llm.local.test/v1/chat/completions", ok2.chatCompletionsUrl)

        val ok3 = AiEndpointPolicy.validateAndNormalize("https://api.example.com/custom/chat/completions").getOrThrow()
        assertEquals("https://api.example.com/custom/chat/completions", ok3.chatCompletionsUrl)

        assertTrue(AiEndpointPolicy.validateAndNormalize("http://api.example.com/v1").isFailure)
        assertTrue(AiEndpointPolicy.validateAndNormalize("https://user:pass@api.example.com/v1").isFailure)
        assertTrue(AiEndpointPolicy.validateAndNormalize("https://api.example.com/v1?key=abc").isFailure)
        assertTrue(AiEndpointPolicy.validateAndNormalize("https://api.example.com/v1#frag").isFailure)
        assertTrue(AiEndpointPolicy.validateAndNormalize("").isFailure)
    }

    @Test
    fun testAiConnectionNeverReusesSavedKeyAcrossHostPortOrPath() = runTest {
        val vault = FakeVault()
        val keyStore = TranslationApiKeyStore(vault)
        val savedEndpoint = "https://mock.example.test/v1/chat/completions"
        val (cipherKey, hint) = keyStore.encrypt("sk-bound-1111", savedEndpoint)
        val capturedConfigs = mutableListOf<AiRequestConfig>()
        val transport = object : AiTranslationTransport {
            override suspend fun postChatCompletion(config: AiRequestConfig, requestJson: String): HttpTransportResult {
                capturedConfigs += config
                return HttpTransportResult.Ok(wrapChatChoice(listOf("你好")))
            }
        }
        val coordinator = TranslationCoordinator(
            preferences = null,
            languageDetector = object : LanguageDetector { override suspend fun identifyLanguage(text: String) = "en" },
            modelPackManager = object : ModelPackManager {
                override suspend fun getDownloadedLanguages(): Set<String> = emptySet()
                override suspend fun isDownloaded(languageCode: String): Boolean = false
                override suspend fun downloadLanguage(languageCode: String) = Result.success(Unit)
                override suspend fun deleteLanguage(languageCode: String) = Result.success(Unit)
            },
            offlineTranslator = object : OfflineTranslator {
                override suspend fun translateBatch(items: List<String>, sourceLanguage: String, targetLanguage: String, explicitOtp: String?, onProgress: (Int, Int) -> Unit) =
                    OfflineBatchOutcome.MissingModels(listOf("en"))
                override fun closeAll() = Unit
            },
            aiClient = OpenAiCompatibleClient(transport),
            apiKeyStore = keyStore,
            cache = TranslationCache(),
            proxyProvider = { ProxyConfig.DIRECT },
            snapshotProvider = {
                TranslationRuntimeSnapshot(
                    config = TranslationConfig(
                        aiBaseUrl = "https://mock.example.test/v1",
                        aiModel = "mock-model",
                        aiKeyBoundEndpoint = savedEndpoint,
                        hasAiApiKey = true,
                        aiApiKeyHint = hint
                    ),
                    apiKeyCipherBase64 = cipherKey
                )
            }
        )

        // Different host, different port, and different path must NOT receive the saved key (0 requests!).
        assertTrue(coordinator.testAiConnection("https://evil.example.test/v1", "mock-model", null).isFailure)
        assertTrue(coordinator.testAiConnection("https://mock.example.test:9443/v1", "mock-model", null).isFailure)
        assertTrue(coordinator.testAiConnection("https://mock.example.test/v2", "mock-model", null).isFailure)
        assertEquals(0, capturedConfigs.size)

        // Same normalized endpoint sends the bound key with fixed "Hello" sample only.
        val ok = coordinator.testAiConnection("https://mock.example.test/v1", "mock-model", null)
        assertTrue(ok.isSuccess)
        assertEquals(1, capturedConfigs.size)
        assertEquals("sk-bound-1111", capturedConfigs.single().apiKey)

        // New endpoint WITH explicitly provided new key sends ONLY the new key.
        val okNew = coordinator.testAiConnection("https://new.example.test/v1", "mock-model", "sk-new-2222")
        assertTrue(okNew.isSuccess)
        assertEquals(2, capturedConfigs.size)
        assertEquals("sk-new-2222", capturedConfigs.last().apiKey)
    }

    @Test
    fun consentBindingRejectsSubjectExpansionAndAutoTriggerAndAbortsChunksMidFlight() = runTest {
        val vault = FakeVault()
        val keyStore = TranslationApiKeyStore(vault)
        val endpointUrl = "https://mock.example.test/v1/chat/completions"
        val (cipherKey, hint) = keyStore.encrypt("sk-mock-0000-test", endpointUrl)
        var snapshot = TranslationRuntimeSnapshot(
            config = TranslationConfig(
                engine = TranslationEngine.AI_HTTPS,
                targetLanguage = "zh",
                translateSubject = true,
                aiBaseUrl = "https://mock.example.test/v1",
                aiModel = "mock-model",
                aiConfirmedHost = "mock.example.test",
                aiConfirmedEndpoint = endpointUrl,
                aiConfirmedIncludeSubject = false, // Body-ONLY consent!
                aiConfirmedScope = "仅正文",
                aiKeyBoundEndpoint = endpointUrl,
                hasAiApiKey = true,
                aiApiKeyHint = hint,
                cloudBlockedAccountIds = setOf(42L)
            ),
            apiKeyCipherBase64 = cipherKey
        )
        var aiCalls = 0
        var onAfterFirstChunk: (() -> Unit)? = null
        val transport = object : AiTranslationTransport {
            override suspend fun postChatCompletion(config: AiRequestConfig, requestJson: String): HttpTransportResult {
                aiCalls++
                onAfterFirstChunk?.invoke()
                val root = Json.parseToJsonElement(requestJson).jsonObject
                val userContent = root["messages"]!!.jsonArray[1].jsonObject["content"]!!.jsonPrimitive.content
                val items = Json.parseToJsonElement(userContent).jsonObject["items"]!!.jsonArray
                    .map { it.jsonPrimitive.content }
                return HttpTransportResult.Ok(wrapChatChoice(items.map { "AI:$it" }))
            }
        }
        val coordinator = TranslationCoordinator(
            preferences = null,
            languageDetector = object : LanguageDetector { override suspend fun identifyLanguage(text: String) = "en" },
            modelPackManager = object : ModelPackManager {
                override suspend fun getDownloadedLanguages(): Set<String> = emptySet()
                override suspend fun isDownloaded(languageCode: String): Boolean = false
                override suspend fun downloadLanguage(languageCode: String) = Result.success(Unit)
                override suspend fun deleteLanguage(languageCode: String) = Result.success(Unit)
            },
            offlineTranslator = object : OfflineTranslator {
                override suspend fun translateBatch(items: List<String>, sourceLanguage: String, targetLanguage: String, explicitOtp: String?, onProgress: (Int, Int) -> Unit) =
                    OfflineBatchOutcome.MissingModels(listOf("en"))
                override fun closeAll() = Unit
            },
            aiClient = OpenAiCompatibleClient(transport),
            apiKeyStore = keyStore,
            cache = TranslationCache(),
            proxyProvider = { ProxyConfig.DIRECT },
            snapshotProvider = { snapshot },
            aiMaxChunkChars = 140
        )
        val source = TranslationSourceText("Secret Subject", listOf("First paragraph with enough characters to fill one chunk cleanly and safely.", "Second paragraph forced into a separate chunk so mid-flight guard runs right before upload."), "hash-1")

        // 1. Body-only consent MUST NOT authorize subject translation (0 requests).
        val expanded = coordinator.translate(TranslationRequest(1, 1L, source, translateSubjectOverride = true))
        assertTrue(expanded is TranslationOutcome.Failed)
        assertTrue((expanded as TranslationOutcome.Failed).failure is TranslationFailure.AiConsentRequired)
        assertEquals(0, aiCalls)

        // 2. Body-only consent DOES allow body-only translation (subject excluded).
        val bodyOnlyOk = coordinator.translate(TranslationRequest(1, 1L, source, translateSubjectOverride = false))
        assertTrue(bodyOnlyOk is TranslationOutcome.Success)
        assertNull((bodyOnlyOk as TranslationOutcome.Success).result.translatedSubject)
        val callsAfterBody = aiCalls
        assertTrue(callsAfterBody >= 2)

        // 3. Single-email once consent works ONLY for exact message/hash/endpoint/scope.
        val wrongMsgOnce = AiOnceConsent(999L, "hash-1", endpointUrl, includeSubject = true)
        val deniedWrongMsg = coordinator.translate(TranslationRequest(2, 1L, source, translateSubjectOverride = true, onceConsent = wrongMsgOnce))
        assertTrue((deniedWrongMsg as TranslationOutcome.Failed).failure is TranslationFailure.AiConsentRequired)
        assertEquals(callsAfterBody, aiCalls)

        val validOnce = AiOnceConsent(2L, "hash-1", endpointUrl, includeSubject = true)
        val okOnce = coordinator.translate(TranslationRequest(2, 1L, source, translateSubjectOverride = true, onceConsent = validOnce))
        assertTrue(okOnce is TranslationOutcome.Success)
        assertNotNull((okOnce as TranslationOutcome.Success).result.translatedSubject)
        val callsAfterOnce = aiCalls

        // 4. autoTriggered = true MUST be rejected on AI even with persistent full consent (0 requests).
        snapshot = snapshot.copy(config = snapshot.config.copy(aiConfirmedIncludeSubject = true, aiConfirmedScope = "主题+正文"))
        val autoRejected = coordinator.translate(TranslationRequest(3, 1L, source, autoTriggered = true))
        assertTrue(autoRejected is TranslationOutcome.Failed)
        assertEquals(callsAfterOnce, aiCalls)

        // 5. Blocked account rejects immediately (0 requests).
        val blocked = coordinator.translate(TranslationRequest(3, 42L, source))
        assertTrue((blocked as TranslationOutcome.Failed).failure is TranslationFailure.CloudBlockedForAccount)
        assertEquals(callsAfterOnce, aiCalls)

        // 6. Mid-flight revocation stops chunk 2!
        onAfterFirstChunk = {
            snapshot = snapshot.copy(config = snapshot.config.copy(aiConfirmedEndpoint = "", aiConfirmedScope = ""))
        }
        val aborted = coordinator.translate(TranslationRequest(4, 1L, source))
        assertTrue(aborted is TranslationOutcome.Failed)
        assertTrue((aborted as TranslationOutcome.Failed).failure is TranslationFailure.NetworkOrServiceError)
        assertEquals(callsAfterOnce + 1, aiCalls)
        onAfterFirstChunk = null

        // 7. Mid-flight account block stops chunk 2!
        snapshot = snapshot.copy(config = snapshot.config.copy(aiConfirmedEndpoint = endpointUrl, aiConfirmedIncludeSubject = true, aiConfirmedScope = "主题+正文"))
        onAfterFirstChunk = {
            snapshot = snapshot.copy(config = snapshot.config.copy(cloudBlockedAccountIds = setOf(42L, 77L)))
        }
        val abortedBlock = coordinator.translate(TranslationRequest(5, 77L, source))
        assertTrue(abortedBlock is TranslationOutcome.Failed)
        assertEquals(callsAfterOnce + 2, aiCalls)
    }

    @Test
    fun offlineMlKitSegmentProtectionKeepsUrlsEmailsOtpsAndOrdersVerbatim() = runTest {
        val seenByModel = mutableListOf<String>()
        val packs = object : ModelPackManager {
            override suspend fun getDownloadedLanguages(): Set<String> = setOf("en", "zh")
            override suspend fun isDownloaded(languageCode: String): Boolean = true
            override suspend fun downloadLanguage(languageCode: String) = Result.success(Unit)
            override suspend fun deleteLanguage(languageCode: String) = Result.success(Unit)
        }
        val translator = MlKitOfflineTranslator(packs) { segment, _, _ ->
            seenByModel += segment
            // Simulate aggressive model punctuation rewriting on anything it DOES see.
            "译($segment)".replace(":", "：")
        }
        val input = "Code 482910 for order ORD-2026-8812. Track https://shop.example.invalid/track/8812 or contact support@example.invalid."
        val out = translator.translateBatch(listOf(input), "en", "zh", explicitOtp = "482910")
        assertTrue(out is OfflineBatchOutcome.Success)
        val translated = (out as OfflineBatchOutcome.Success).translatedItems.single()

        // ML Kit NEVER saw the sensitive tokens.
        assertTrue(seenByModel.none { it.contains("482910") })
        assertTrue(seenByModel.none { it.contains("ORD-2026-8812") })
        assertTrue(seenByModel.none { it.contains("https://shop.example.invalid/track/8812") })
        assertTrue(seenByModel.none { it.contains("support@example.invalid") })

        // Output preserves every token 100% verbatim (no full-width `https：//`!).
        assertTrue(translated.contains("482910"))
        assertTrue(translated.contains("ORD-2026-8812"))
        assertTrue(translated.contains("https://shop.example.invalid/track/8812"))
        assertFalse(translated.contains("https：//"))
        assertTrue(translated.contains("support@example.invalid"))
    }
}
