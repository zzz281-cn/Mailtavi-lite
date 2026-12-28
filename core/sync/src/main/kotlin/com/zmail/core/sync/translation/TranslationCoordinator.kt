package com.zmail.core.sync.translation

import com.zmail.core.model.ProxyConfig
import com.zmail.core.model.TranslatedParagraph
import com.zmail.core.model.TranslationEngine
import com.zmail.core.model.TranslationFailure
import com.zmail.core.model.TranslationLanguages
import com.zmail.core.model.TranslationResult
import com.zmail.core.network.ProxyTemplateResolver
import com.zmail.core.security.TranslationChunker
import com.zmail.core.storage.AppPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Coordinates hybrid mail translation with strict privacy invariants:
 * 1. Offline ML Kit is the default, protects sensitive tokens via segment splitting,
 *    and NEVER auto-downloads or falls back to cloud.
 * 2. AI HTTPS strictly rejects auto-triggered calls, enforces single-snapshot endpoint-bound
 *    API keys (never reusing a key across host/port/path changes), enforces strict endpoint+scope
 *    consent (body-only consent never authorizes subject), supports ephemeral single-email consent,
 *    and re-checks account block + consent + endpoint + key before EVERY chunk.
 * 3. Bounded in-memory cache is isolated by messageId, contentHash, source, target, engine, and endpoint fingerprint.
 * 4. Never logs email content, subjects, or API keys.
 */
class TranslationCoordinator(
    private val preferences: AppPreferences? = null,
    private val languageDetector: LanguageDetector,
    private val modelPackManager: ModelPackManager,
    private val offlineTranslator: OfflineTranslator,
    private val aiClient: OpenAiCompatibleClient,
    private val apiKeyStore: TranslationApiKeyStore,
    val cache: TranslationCache,
    private val proxyProvider: suspend (globalProxyUrl: String) -> ProxyConfig = { raw ->
        ProxyTemplateResolver.resolveProxyUrl("", null, emptyList(), raw)
    },
    private val snapshotProvider: suspend () -> TranslationRuntimeSnapshot = {
        val snap = requireNotNull(preferences) { "AppPreferences required" }.snapshot()
        TranslationRuntimeSnapshot(
            config = snap.toTranslationConfig(),
            apiKeyCipherBase64 = snap.translationAiApiKeyCipherBase64,
            globalProxyUrl = snap.globalProxyUrl
        )
    },
    private val aiMaxChunkChars: Int = TranslationChunker.DEFAULT_MAX_CHUNK_CHARS
) {
    suspend fun detectLanguage(sample: String): String? = withContext(Dispatchers.IO) {
        val clean = sample.trim()
        if (clean.length < 3) return@withContext null
        languageDetector.identifyLanguage(clean)
    }

    suspend fun getDownloadedPacks(): Set<String> = withContext(Dispatchers.IO) {
        modelPackManager.getDownloadedLanguages()
    }

    suspend fun downloadLanguagePack(languageCode: String): Result<Unit> = withContext(Dispatchers.IO) {
        modelPackManager.downloadLanguage(languageCode)
    }

    suspend fun deleteLanguagePack(languageCode: String): Result<Unit> = withContext(Dispatchers.IO) {
        val res = modelPackManager.deleteLanguage(languageCode)
        if (res.isSuccess) {
            offlineTranslator.closeAll()
        }
        res
    }

    fun clearCache() {
        cache.clear()
    }

    fun cacheStats(): TranslationCache.CacheStats = cache.stats()

    /**
     * Tests connectivity using ONLY a fixed benign sample ("Hello"), never any email data.
     * STRICT: Reads a single atomic snapshot and refuses to send any saved API key to a different
     * normalized endpoint (host, port, OR path).
     */
    suspend fun testAiConnection(
        rawBaseUrl: String,
        model: String,
        unsavedApiKey: String? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        val endpoint = AiEndpointPolicy.validateAndNormalize(rawBaseUrl).getOrElse {
            return@withContext Result.failure(it)
        }
        val snapshot = snapshotProvider()
        val key: String? = if (!unsavedApiKey.isNullOrBlank()) {
            unsavedApiKey.trim()
        } else if (snapshot.apiKeyCipherBase64.isBlank()) {
            null
        } else if (snapshot.config.aiKeyBoundEndpoint == endpoint.chatCompletionsUrl) {
            apiKeyStore.decrypt(snapshot.apiKeyCipherBase64, endpoint.chatCompletionsUrl)
        } else {
            return@withContext Result.failure(
                IllegalStateException("接口地址已变更，不会向新地址复用旧 API Key，请重新填写密钥")
            )
        }
        val proxy = proxyProvider(snapshot.globalProxyUrl)
        aiClient.testConnection(endpoint, model, key, proxy)
    }

    suspend fun translate(
        request: TranslationRequest,
        onProgress: (TranslationProgress) -> Unit = {}
    ): TranslationOutcome = withContext(Dispatchers.IO) {
        val sourceText = request.sourceText
        if (sourceText.isEmpty) {
            return@withContext TranslationOutcome.Failed(TranslationFailure.EmptyContent)
        }

        // Single atomic snapshot guarantees config, consent, endpoint, and API key match consistently.
        val snapshot = snapshotProvider()
        val config = snapshot.config
        val engine = request.engineOverride ?: config.engine
        val targetLang = TranslationLanguages.normalizeCode(request.targetLanguageOverride ?: config.targetLanguage)
            .ifBlank { TranslationLanguages.DEFAULT_TARGET_CODE }
        val includeSubject = request.translateSubjectOverride ?: config.translateSubject

        // Gate 0: AI cloud translation may NEVER be auto-triggered (guards against UI/state races too).
        if (engine == TranslationEngine.AI_HTTPS && request.autoTriggered) {
            return@withContext TranslationOutcome.Failed(
                TranslationFailure.NetworkOrServiceError("已阻止自动触发云端 AI 翻译", canRetry = false)
            )
        }

        // Gate 1: Cloud-specific privacy checks BEFORE any language detection or network call.
        var validatedAiEndpoint: ValidatedAiEndpoint? = null
        var boundApiKey: String? = null
        var usingOnceConsent = false
        if (engine == TranslationEngine.AI_HTTPS) {
            if (config.isCloudBlockedFor(request.accountId)) {
                return@withContext TranslationOutcome.Failed(
                    TranslationFailure.CloudBlockedForAccount(request.accountId)
                )
            }
            val endpoint = AiEndpointPolicy.validateAndNormalize(config.aiBaseUrl).getOrElse { ex ->
                return@withContext TranslationOutcome.Failed(
                    TranslationFailure.AiConfigInvalid(ex.message ?: "AI 接口地址无效")
                )
            }
            if (config.aiModel.isBlank()) {
                return@withContext TranslationOutcome.Failed(
                    TranslationFailure.AiConfigInvalid("请先在设置 → 语言与翻译中填写模型名称")
                )
            }
            val onceOk = request.onceConsent?.matches(
                targetMessageId = request.messageId,
                targetContentHash = sourceText.contentHash,
                targetEndpoint = endpoint.chatCompletionsUrl,
                targetIncludeSubject = includeSubject
            ) == true
            val persistentOk = config.isAiAuthorizedFor(endpoint.chatCompletionsUrl, includeSubject)
            if (!onceOk && !persistentOk) {
                return@withContext TranslationOutcome.Failed(
                    TranslationFailure.AiConsentRequired(
                        host = endpoint.host,
                        normalizedEndpoint = endpoint.chatCompletionsUrl,
                        includeSubject = includeSubject,
                        scopeSummary = AiEndpointPolicy.buildScopeSummary(includeSubject)
                    )
                )
            }
            usingOnceConsent = onceOk && !persistentOk
            boundApiKey = if (snapshot.apiKeyCipherBase64.isBlank()) {
                null
            } else if (config.aiKeyBoundEndpoint == endpoint.chatCompletionsUrl) {
                apiKeyStore.decrypt(snapshot.apiKeyCipherBase64, endpoint.chatCompletionsUrl)
            } else {
                return@withContext TranslationOutcome.Failed(
                    TranslationFailure.AiConfigInvalid("已保存的 API Key 与当前接口地址不匹配，请重新填写并保存")
                )
            }
            validatedAiEndpoint = endpoint
        }

        // Gate 2: Resolve source language (on-device ML Kit Language ID when auto).
        val requestedSource = TranslationLanguages.normalizeCode(request.sourceLanguageOverride)
        val sourceLang = if (requestedSource.isBlank() || requestedSource == TranslationLanguages.AUTO_CODE) {
            onProgress(TranslationProgress.IdentifyingLanguage)
            val detected = languageDetector.identifyLanguage(sourceText.sampleForDetection())
            if (detected.isNullOrBlank()) {
                return@withContext TranslationOutcome.Failed(
                    TranslationFailure.UnsupportedLanguage(TranslationLanguages.UNDETERMINED_CODE)
                )
            }
            detected
        } else {
            requestedSource
        }

        if (sourceLang == targetLang) {
            return@withContext TranslationOutcome.Failed(TranslationFailure.SameLanguage(sourceLang))
        }
        if (request.autoTriggered && sourceLang in config.ignoredLanguages) {
            return@withContext TranslationOutcome.Failed(TranslationFailure.IgnoredLanguage(sourceLang))
        }

        // Gate 3: Check bounded in-memory cache strictly isolated by message, content, langs, engine, and endpoint config.
        val fingerprint = config.cacheFingerprint(
            engineOverride = engine,
            includeSubject = includeSubject,
            normalizedAiEndpoint = validatedAiEndpoint?.chatCompletionsUrl
        )
        val cacheKey = TranslationCache.Key(
            messageId = request.messageId,
            contentHash = sourceText.contentHash,
            sourceLanguage = sourceLang,
            targetLanguage = targetLang,
            engine = engine,
            configFingerprint = fingerprint
        )
        cache.get(cacheKey)?.let { cached ->
            return@withContext TranslationOutcome.Success(cached)
        }

        // Gate 4: Prepare ordered visible items (optional subject + visible paragraphs).
        val hasSubject = includeSubject && sourceText.subject.isNotBlank()
        val items = ArrayList<String>(sourceText.paragraphs.size + if (hasSubject) 1 else 0)
        if (hasSubject) items += sourceText.subject
        items.addAll(sourceText.paragraphs)

        if (items.isEmpty()) {
            return@withContext TranslationOutcome.Failed(TranslationFailure.EmptyContent)
        }

        try {
            when (engine) {
                TranslationEngine.MLKIT_OFFLINE -> {
                    if (!TranslationLanguages.isMlKitSupported(sourceLang)) {
                        return@withContext TranslationOutcome.Failed(TranslationFailure.UnsupportedLanguage(sourceLang))
                    }
                    if (!TranslationLanguages.isMlKitSupported(targetLang)) {
                        return@withContext TranslationOutcome.Failed(TranslationFailure.UnsupportedLanguage(targetLang))
                    }
                    val outcome = offlineTranslator.translateBatch(
                        items = items,
                        sourceLanguage = sourceLang,
                        targetLanguage = targetLang,
                        explicitOtp = request.explicitOtp,
                        onProgress = { done, total -> onProgress(TranslationProgress.Translating(done, total)) }
                    )
                    when (outcome) {
                        is OfflineBatchOutcome.Success -> {
                            val translatedSubject = if (hasSubject) outcome.translatedItems.firstOrNull() else null
                            val bodyOffset = if (hasSubject) 1 else 0
                            val paragraphs = sourceText.paragraphs.mapIndexed { idx, original ->
                                TranslatedParagraph(
                                    original = original,
                                    translated = outcome.translatedItems.getOrElse(bodyOffset + idx) { original }
                                )
                            }
                            val result = TranslationResult(
                                messageId = request.messageId,
                                contentHash = sourceText.contentHash,
                                engine = TranslationEngine.MLKIT_OFFLINE,
                                sourceLanguage = sourceLang,
                                targetLanguage = targetLang,
                                originalSubject = sourceText.subject,
                                translatedSubject = translatedSubject,
                                paragraphs = paragraphs,
                                isPartialBody = sourceText.isPartial,
                                fromCache = false,
                                attribution = TranslationResult.MLKIT_ATTRIBUTION
                            )
                            cache.put(cacheKey, result)
                            TranslationOutcome.Success(result)
                        }
                        is OfflineBatchOutcome.MissingModels -> {
                            // STRICT: Offline failure NEVER auto-falls back to cloud!
                            TranslationOutcome.Failed(TranslationFailure.MissingModelPack(outcome.missingLanguages))
                        }
                        is OfflineBatchOutcome.Unsupported -> {
                            TranslationOutcome.Failed(TranslationFailure.UnsupportedLanguage(outcome.languageCode))
                        }
                        is OfflineBatchOutcome.Error -> {
                            TranslationOutcome.Failed(TranslationFailure.NetworkOrServiceError(outcome.detail, canRetry = true))
                        }
                    }
                }

                TranslationEngine.AI_HTTPS -> {
                    val endpoint = validatedAiEndpoint!!
                    val initialCipher = snapshot.apiKeyCipherBase64
                    val proxy = proxyProvider(snapshot.globalProxyUrl)
                    val outcome = aiClient.translateItems(
                        endpoint = endpoint,
                        model = config.aiModel,
                        apiKey = boundApiKey,
                        proxy = proxy,
                        items = items,
                        sourceLanguage = sourceLang,
                        targetLanguage = targetLang,
                        explicitOtp = request.explicitOtp,
                        maxChunkChars = aiMaxChunkChars,
                        beforeChunkCheck = {
                            val live = snapshotProvider()
                            val liveCfg = live.config
                            val liveEndpoint = AiEndpointPolicy.validateAndNormalize(liveCfg.aiBaseUrl).getOrNull()?.chatCompletionsUrl
                            val stillAuthorized = if (usingOnceConsent) {
                                request.onceConsent?.matches(
                                    targetMessageId = request.messageId,
                                    targetContentHash = sourceText.contentHash,
                                    targetEndpoint = endpoint.chatCompletionsUrl,
                                    targetIncludeSubject = includeSubject
                                ) == true
                            } else {
                                liveCfg.isAiAuthorizedFor(endpoint.chatCompletionsUrl, includeSubject)
                            }
                            when {
                                liveCfg.isCloudBlockedFor(request.accountId) ->
                                    "账号已禁止云端 AI 翻译，已中止后续分块上传"
                                liveEndpoint != endpoint.chatCompletionsUrl ->
                                    "AI 接口地址已变更，已中止后续分块上传"
                                !stillAuthorized ->
                                    "云端翻译授权已撤回或范围已变化，已中止后续分块上传"
                                live.apiKeyCipherBase64 != initialCipher ->
                                    "AI 密钥已变更或清除，已中止后续分块上传"
                                else -> null
                            }
                        },
                        onProgress = { done, total -> onProgress(TranslationProgress.Translating(done, total)) }
                    )
                    when (outcome) {
                        is AiBatchOutcome.Success -> {
                            val translatedSubject = if (hasSubject) outcome.items.firstOrNull() else null
                            val bodyOffset = if (hasSubject) 1 else 0
                            val paragraphs = sourceText.paragraphs.mapIndexed { idx, original ->
                                val outIdx = bodyOffset + idx
                                TranslatedParagraph(
                                    original = original,
                                    translated = outcome.items.getOrElse(outIdx) { original },
                                    placeholderWarning = outcome.warningFlags.getOrElse(outIdx) { false }
                                )
                            }
                            val result = TranslationResult(
                                messageId = request.messageId,
                                contentHash = sourceText.contentHash,
                                engine = TranslationEngine.AI_HTTPS,
                                sourceLanguage = sourceLang,
                                targetLanguage = targetLang,
                                originalSubject = sourceText.subject,
                                translatedSubject = translatedSubject,
                                paragraphs = paragraphs,
                                isPartialBody = sourceText.isPartial,
                                fromCache = false,
                                warningMessage = outcome.warningSummary,
                                attribution = "${TranslationResult.AI_ATTRIBUTION_PREFIX}（${endpoint.host}）"
                            )
                            cache.put(cacheKey, result)
                            TranslationOutcome.Success(result)
                        }
                        is AiBatchOutcome.Failure -> {
                            TranslationOutcome.Failed(
                                TranslationFailure.NetworkOrServiceError(outcome.detail, canRetry = outcome.canRetry)
                            )
                        }
                    }
                }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            TranslationOutcome.Failed(
                TranslationFailure.NetworkOrServiceError("翻译失败，请稍后重试", canRetry = true)
            )
        }
    }
}
