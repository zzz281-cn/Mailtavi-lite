package com.zmail.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class TranslationEngine(val displayName: String, val shortName: String) {
    MLKIT_OFFLINE("本机离线（ML Kit）", "离线"),
    AI_HTTPS("AI 在线（HTTPS）", "AI")
}

@Serializable
enum class TranslationDisplayMode(val displayName: String) {
    ORIGINAL("原文"),
    TRANSLATED("译文"),
    BILINGUAL("双语")
}

/**
 * Language codes aligned with BCP-47 / ML Kit TranslateLanguage values.
 * `AUTO` is valid only for source language selection.
 */
data class TranslationLanguage(
    val code: String,
    val displayName: String,
    val englishName: String,
    val mlKitSupported: Boolean = true
)

object TranslationLanguages {
    const val AUTO_CODE = "auto"
    const val DEFAULT_TARGET_CODE = "zh"
    const val UNDETERMINED_CODE = "und"

    val AUTO = TranslationLanguage(AUTO_CODE, "自动识别", "Auto-detect", mlKitSupported = false)

    /** Curated commonly used email languages (all supported by ML Kit On-Device Translation 17.x). */
    val SUPPORTED: List<TranslationLanguage> = listOf(
        TranslationLanguage("zh", "简体中文", "Chinese"),
        TranslationLanguage("en", "英语", "English"),
        TranslationLanguage("ja", "日语", "Japanese"),
        TranslationLanguage("ko", "韩语", "Korean"),
        TranslationLanguage("fr", "法语", "French"),
        TranslationLanguage("de", "德语", "German"),
        TranslationLanguage("es", "西班牙语", "Spanish"),
        TranslationLanguage("pt", "葡萄牙语", "Portuguese"),
        TranslationLanguage("ru", "俄语", "Russian"),
        TranslationLanguage("it", "意大利语", "Italian"),
        TranslationLanguage("ar", "阿拉伯语", "Arabic"),
        TranslationLanguage("nl", "荷兰语", "Dutch"),
        TranslationLanguage("pl", "波兰语", "Polish"),
        TranslationLanguage("tr", "土耳其语", "Turkish"),
        TranslationLanguage("vi", "越南语", "Vietnamese"),
        TranslationLanguage("th", "泰语", "Thai"),
        TranslationLanguage("id", "印尼语", "Indonesian"),
        TranslationLanguage("ms", "马来语", "Malay"),
        TranslationLanguage("hi", "印地语", "Hindi"),
        TranslationLanguage("uk", "乌克兰语", "Ukrainian"),
        TranslationLanguage("sv", "瑞典语", "Swedish"),
        TranslationLanguage("cs", "捷克语", "Czech"),
        TranslationLanguage("da", "丹麦语", "Danish"),
        TranslationLanguage("fi", "芬兰语", "Finnish"),
        TranslationLanguage("no", "挪威语", "Norwegian"),
        TranslationLanguage("he", "希伯来语", "Hebrew"),
        TranslationLanguage("el", "希腊语", "Greek"),
        TranslationLanguage("ro", "罗马尼亚语", "Romanian"),
        TranslationLanguage("hu", "匈牙利语", "Hungarian")
    )

    private val byCode = SUPPORTED.associateBy { it.code }

    fun normalizeCode(raw: String?): String {
        val clean = raw?.trim()?.lowercase()?.replace('_', '-').orEmpty()
        if (clean.isEmpty() || clean == AUTO_CODE || clean == UNDETERMINED_CODE) return clean
        // Map common regional tags (e.g. zh-cn, zh-hans, en-us, ja-jp) to base code supported by ML Kit.
        val base = clean.substringBefore('-')
        return when {
            base == "iw" -> "he"
            base == "in" -> "id"
            base == "nb" || base == "nn" -> "no"
            base == "fil" -> "tl"
            else -> base
        }
    }

    fun find(code: String?): TranslationLanguage? {
        val norm = normalizeCode(code)
        if (norm == AUTO_CODE) return AUTO
        return byCode[norm]
    }

    fun displayName(code: String?): String {
        val norm = normalizeCode(code)
        if (norm.isBlank() || norm == AUTO_CODE) return AUTO.displayName
        if (norm == UNDETERMINED_CODE) return "未识别"
        return byCode[norm]?.displayName ?: norm.uppercase()
    }

    fun isMlKitSupported(code: String?): Boolean {
        val norm = normalizeCode(code)
        return norm.isNotBlank() && norm != AUTO_CODE && norm != UNDETERMINED_CODE && byCode[norm]?.mlKitSupported == true
    }
}

data class TranslationConfig(
    val engine: TranslationEngine = TranslationEngine.MLKIT_OFFLINE,
    val defaultDisplayMode: TranslationDisplayMode = TranslationDisplayMode.BILINGUAL,
    val targetLanguage: String = TranslationLanguages.DEFAULT_TARGET_CODE,
    val translateSubject: Boolean = true,
    val showTranslationBar: Boolean = true,
    val autoTranslateOffline: Boolean = false,
    val ignoredLanguages: Set<String> = emptySet(),
    val aiBaseUrl: String = "",
    val aiModel: String = "",
    val aiConfirmedHost: String = "",
    val aiConfirmedEndpoint: String = "",
    val aiConfirmedIncludeSubject: Boolean = false,
    val aiConfirmedScope: String = "",
    val aiKeyBoundEndpoint: String = "",
    val hasAiApiKey: Boolean = false,
    val aiApiKeyHint: String = "",
    val cloudBlockedAccountIds: Set<Long> = emptySet()
) {
    /**
     * Stable non-secret fingerprint isolating cache entries across engine/provider/port/path/model/subject settings.
     * Never includes API keys.
     */
    fun cacheFingerprint(
        engineOverride: TranslationEngine = engine,
        includeSubject: Boolean = translateSubject,
        normalizedAiEndpoint: String? = null
    ): String {
        val normTarget = TranslationLanguages.normalizeCode(targetLanguage)
        return if (engineOverride == TranslationEngine.AI_HTTPS) {
            val endpointId = normalizedAiEndpoint?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
                ?: aiBaseUrl.trim().lowercase()
            "ai|$endpointId|${aiModel.trim()}|subj=$includeSubject|tgt=$normTarget"
        } else {
            "mlkit|subj=$includeSubject|tgt=$normTarget"
        }
    }

    /**
     * Strict persistent AI authorization check:
     * - Exact normalized endpoint (scheme + host + port + path) must match.
     * - Scope description must be present.
     * - Body-only consent (`aiConfirmedIncludeSubject = false`) NEVER authorizes `includeSubject = true`.
     */
    fun isAiAuthorizedFor(normalizedEndpoint: String, includeSubject: Boolean): Boolean {
        val clean = normalizedEndpoint.trim()
        if (clean.isEmpty()) return false
        if (aiConfirmedEndpoint.isBlank() || aiConfirmedEndpoint != clean) return false
        if (aiConfirmedScope.isBlank()) return false
        return !includeSubject || aiConfirmedIncludeSubject
    }

    fun isCloudBlockedFor(accountId: Long): Boolean = accountId in cloudBlockedAccountIds
}

/**
 * Ephemeral in-memory single-email AI consent (never persisted to disk).
 */
data class AiOnceConsent(
    val messageId: Long,
    val contentHash: String,
    val normalizedEndpoint: String,
    val includeSubject: Boolean
) {
    fun matches(
        targetMessageId: Long,
        targetContentHash: String,
        targetEndpoint: String,
        targetIncludeSubject: Boolean
    ): Boolean =
        messageId == targetMessageId &&
            contentHash == targetContentHash &&
            normalizedEndpoint == targetEndpoint &&
            (!targetIncludeSubject || includeSubject)
}

/**
 * Visible text extracted strictly from the sanitized email document (no HTML, no hidden nodes,
 * no attachments, no headers/metadata).
 */
data class TranslationSourceText(
    val subject: String,
    val paragraphs: List<String>,
    val contentHash: String,
    val isPartial: Boolean = false
) {
    val isEmpty: Boolean
        get() = subject.isBlank() && paragraphs.all { it.isBlank() }

    fun sampleForDetection(maxChars: Int = 1200): String {
        val sb = StringBuilder()
        if (subject.isNotBlank()) {
            sb.append(subject.trim())
        }
        for (p in paragraphs) {
            val t = p.trim()
            if (t.isEmpty()) continue
            if (sb.isNotEmpty()) sb.append('\n')
            sb.append(t)
            if (sb.length >= maxChars) break
        }
        return sb.toString().take(maxChars)
    }

    companion object {
        val EMPTY = TranslationSourceText(subject = "", paragraphs = emptyList(), contentHash = "empty", isPartial = false)
    }
}

data class TranslatedParagraph(
    val original: String,
    val translated: String,
    val placeholderWarning: Boolean = false
)

data class TranslationResult(
    val messageId: Long,
    val contentHash: String,
    val engine: TranslationEngine,
    val sourceLanguage: String,
    val targetLanguage: String,
    val originalSubject: String,
    val translatedSubject: String?,
    val paragraphs: List<TranslatedParagraph>,
    val isPartialBody: Boolean = false,
    val fromCache: Boolean = false,
    val warningMessage: String? = null,
    val attribution: String = if (engine == TranslationEngine.MLKIT_OFFLINE) {
        MLKIT_ATTRIBUTION
    } else {
        AI_ATTRIBUTION_PREFIX
    }
) {
    companion object {
        const val MLKIT_ATTRIBUTION = "由 Google 翻译提供支持 · ML Kit 本机离线模型"
        const val AI_ATTRIBUTION_PREFIX = "由你选择的 HTTPS AI 服务翻译"
    }
}

data class LanguagePackInfo(
    val language: TranslationLanguage,
    val downloaded: Boolean,
    val busy: Boolean = false,
    val error: String? = null
)

sealed interface TranslationFailure {
    data object EmptyContent : TranslationFailure
    data class UnsupportedLanguage(val languageCode: String) : TranslationFailure
    data class SameLanguage(val languageCode: String) : TranslationFailure
    data class IgnoredLanguage(val languageCode: String) : TranslationFailure
    data class MissingModelPack(val missingLanguages: List<String>) : TranslationFailure
    data class CloudBlockedForAccount(val accountId: Long) : TranslationFailure
    data class AiConsentRequired(
        val host: String,
        val normalizedEndpoint: String,
        val includeSubject: Boolean,
        val scopeSummary: String
    ) : TranslationFailure
    data class AiConfigInvalid(val reason: String) : TranslationFailure
    data class PlaceholderCorrupted(val detail: String) : TranslationFailure
    data class NetworkOrServiceError(val detail: String, val canRetry: Boolean = true) : TranslationFailure
}
