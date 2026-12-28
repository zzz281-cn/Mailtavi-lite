package com.zmail.core.sync.translation

import com.zmail.core.model.ProxyConfig
import com.zmail.core.model.TranslationFailure
import com.zmail.core.model.TranslationResult
import com.zmail.core.model.TranslationSourceText

sealed interface TranslationProgress {
    data object IdentifyingLanguage : TranslationProgress
    data class Translating(val doneUnits: Int, val totalUnits: Int) : TranslationProgress
}

sealed interface TranslationOutcome {
    data class Success(val result: TranslationResult) : TranslationOutcome
    data class Failed(val failure: TranslationFailure) : TranslationOutcome
}

interface LanguageDetector {
    /** Returns normalized BCP-47 language code (e.g. "en", "ja", "zh") or null if undetermined. */
    suspend fun identifyLanguage(text: String): String?
}

interface ModelPackManager {
    suspend fun getDownloadedLanguages(): Set<String>
    suspend fun isDownloaded(languageCode: String): Boolean
    suspend fun downloadLanguage(languageCode: String): Result<Unit>
    suspend fun deleteLanguage(languageCode: String): Result<Unit>
}

interface OfflineTranslator {
    suspend fun translateBatch(
        items: List<String>,
        sourceLanguage: String,
        targetLanguage: String,
        explicitOtp: String? = null,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }
    ): OfflineBatchOutcome

    fun closeAll()
}

sealed interface OfflineBatchOutcome {
    data class Success(val translatedItems: List<String>) : OfflineBatchOutcome
    data class MissingModels(val missingLanguages: List<String>) : OfflineBatchOutcome
    data class Unsupported(val languageCode: String) : OfflineBatchOutcome
    data class Error(val detail: String) : OfflineBatchOutcome
}

data class AiRequestConfig(
    val chatCompletionsUrl: String,
    val host: String,
    val model: String,
    val apiKey: String?,
    val proxy: ProxyConfig
)

interface AiTranslationTransport {
    /**
     * Executes a single HTTPS POST request to an OpenAI-compatible chat completions endpoint.
     * Implementations must disable redirects, enforce HTTPS, follow the configured proxy,
     * and never log headers/bodies/API keys.
     */
    suspend fun postChatCompletion(
        config: AiRequestConfig,
        requestJson: String
    ): HttpTransportResult
}

sealed interface HttpTransportResult {
    data class Ok(val body: String) : HttpTransportResult
    data class HttpError(val code: Int, val isRedirect: Boolean = false) : HttpTransportResult
    data class NetworkError(val detail: String) : HttpTransportResult
}

data class TranslationRuntimeSnapshot(
    val config: com.zmail.core.model.TranslationConfig,
    val apiKeyCipherBase64: String,
    val globalProxyUrl: String = ""
)

data class TranslationRequest(
    val messageId: Long,
    val accountId: Long,
    val sourceText: TranslationSourceText,
    val explicitOtp: String? = null,
    val sourceLanguageOverride: String? = null,
    val targetLanguageOverride: String? = null,
    val engineOverride: com.zmail.core.model.TranslationEngine? = null,
    val translateSubjectOverride: Boolean? = null,
    val autoTriggered: Boolean = false,
    val onceConsent: com.zmail.core.model.AiOnceConsent? = null
)
