package com.zmail.core.sync.translation

import com.google.android.gms.tasks.Task
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.languageid.LanguageIdentificationOptions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import com.zmail.core.model.TranslationLanguages
import com.zmail.core.security.SensitiveTokenProtector
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private suspend fun <T> Task<T>.awaitResult(): T = suspendCancellableCoroutine { cont ->
    addOnSuccessListener { result ->
        if (cont.isActive) cont.resume(result)
    }
    addOnFailureListener { ex ->
        if (cont.isActive) cont.resumeWithException(ex)
    }
    addOnCanceledListener {
        if (cont.isActive) cont.cancel()
    }
}

class MlKitLanguageDetector : LanguageDetector {
    private val identifier by lazy {
        LanguageIdentification.getClient(
            LanguageIdentificationOptions.Builder()
                .setConfidenceThreshold(0.35f)
                .build()
        )
    }

    override suspend fun identifyLanguage(text: String): String? {
        val sample = text.trim().take(1200)
        if (sample.length < 3) return null
        return try {
            val tag = identifier.identifyLanguage(sample).awaitResult()
            if (tag.isNullOrBlank() || tag == "und") null
            else TranslationLanguages.normalizeCode(tag).takeIf { it.isNotBlank() && it != TranslationLanguages.UNDETERMINED_CODE }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            null
        }
    }
}

class MlKitModelPackManager(
    private val onModelChanged: () -> Unit = {}
) : ModelPackManager {
    private val modelManager: RemoteModelManager by lazy { RemoteModelManager.getInstance() }

    private fun toMlKitCode(code: String): String? {
        val norm = TranslationLanguages.normalizeCode(code)
        return TranslateLanguage.fromLanguageTag(norm)
    }

    override suspend fun getDownloadedLanguages(): Set<String> {
        return try {
            val models = modelManager.getDownloadedModels(TranslateRemoteModel::class.java).awaitResult()
            models.mapNotNull { model ->
                TranslationLanguages.normalizeCode(model.language).takeIf { it.isNotBlank() }
            }.toSet()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            emptySet()
        }
    }

    override suspend fun isDownloaded(languageCode: String): Boolean {
        val mlKit = toMlKitCode(languageCode) ?: return false
        return try {
            val model = TranslateRemoteModel.Builder(mlKit).build()
            modelManager.isModelDownloaded(model).awaitResult()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            false
        }
    }

    override suspend fun downloadLanguage(languageCode: String): Result<Unit> {
        val mlKit = toMlKitCode(languageCode)
            ?: return Result.failure(IllegalArgumentException("不支持该离线语言包：$languageCode"))
        return try {
            val model = TranslateRemoteModel.Builder(mlKit).build()
            val conditions = DownloadConditions.Builder().build()
            modelManager.download(model, conditions).awaitResult()
            onModelChanged()
            Result.success(Unit)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (ex: Exception) {
            Result.failure(ex)
        }
    }

    override suspend fun deleteLanguage(languageCode: String): Result<Unit> {
        val mlKit = toMlKitCode(languageCode)
            ?: return Result.failure(IllegalArgumentException("不支持该离线语言包：$languageCode"))
        return try {
            val model = TranslateRemoteModel.Builder(mlKit).build()
            modelManager.deleteDownloadedModel(model).awaitResult()
            onModelChanged()
            Result.success(Unit)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (ex: Exception) {
            Result.failure(ex)
        }
    }
}

/**
 * Pure on-device ML Kit translator.
 * - NEVER auto-downloads models and NEVER falls back to any cloud service.
 * - Splits each item around URLs, emails, OTPs, order/tracking numbers, and UUIDs so ML Kit
 *   NEVER sees or mutates them (preventing `https://` -> `https：//` punctuation rewriting).
 */
class MlKitOfflineTranslator(
    private val packManager: ModelPackManager,
    private val segmentTranslateOverride: (suspend (text: String, source: String, target: String) -> String)? = null
) : OfflineTranslator {
    private val lock = Any()
    private val translators = LinkedHashMap<Pair<String, String>, Translator>(4, 0.75f, true)

    private fun getTranslator(srcCode: String, tgtCode: String): Translator {
        val key = srcCode to tgtCode
        synchronized(lock) {
            translators[key]?.let { return it }
            val options = TranslatorOptions.Builder()
                .setSourceLanguage(srcCode)
                .setTargetLanguage(tgtCode)
                .build()
            val created = Translation.getClient(options)
            translators[key] = created
            while (translators.size > MAX_CACHED_TRANSLATORS) {
                val iter = translators.entries.iterator()
                val eldest = iter.next()
                runCatching { eldest.value.close() }
                iter.remove()
            }
            return created
        }
    }

    override suspend fun translateBatch(
        items: List<String>,
        sourceLanguage: String,
        targetLanguage: String,
        explicitOtp: String?,
        onProgress: (done: Int, total: Int) -> Unit
    ): OfflineBatchOutcome {
        val normSrc = TranslationLanguages.normalizeCode(sourceLanguage)
        val normTgt = TranslationLanguages.normalizeCode(targetLanguage)
        val mlSrc = TranslateLanguage.fromLanguageTag(normSrc)
            ?: return OfflineBatchOutcome.Unsupported(normSrc)
        val mlTgt = TranslateLanguage.fromLanguageTag(normTgt)
            ?: return OfflineBatchOutcome.Unsupported(normTgt)

        // Strict offline requirement: verify BOTH models are already downloaded before translating.
        val missing = mutableListOf<String>()
        if (!packManager.isDownloaded(normSrc)) missing += normSrc
        if (normTgt != normSrc && !packManager.isDownloaded(normTgt)) missing += normTgt
        if (missing.isNotEmpty()) {
            return OfflineBatchOutcome.MissingModels(missing)
        }

        val translator = if (segmentTranslateOverride == null) getTranslator(mlSrc, mlTgt) else null
        suspend fun translateNaturalSegment(raw: String): String {
            val leadLen = raw.indexOfFirst { !it.isWhitespace() }
            if (leadLen < 0) return raw
            val trailStart = raw.indexOfLast { !it.isWhitespace() } + 1
            val leading = raw.substring(0, leadLen)
            val core = raw.substring(leadLen, trailStart)
            val trailing = raw.substring(trailStart)
            // Skip pure punctuation/numbers-only fragments to avoid pointless rewriting.
            if (core.none { it.isLetter() }) return raw
            val translatedCore = if (segmentTranslateOverride != null) {
                segmentTranslateOverride.invoke(core, normSrc, normTgt)
            } else {
                translator!!.translate(core).awaitResult()
            }
            return leading + translatedCore + trailing
        }

        val output = ArrayList<String>(items.size)
        val total = items.size
        onProgress(0, total)
        return try {
            for ((idx, item) in items.withIndex()) {
                currentCoroutineContext().ensureActive()
                if (item.isBlank()) {
                    output += item
                } else {
                    val segments = SensitiveTokenProtector.splitPreservingTokens(item, explicitOtp = explicitOtp)
                    val sb = StringBuilder(item.length)
                    for (seg in segments) {
                        currentCoroutineContext().ensureActive()
                        if (seg.isProtected || seg.text.isEmpty()) {
                            sb.append(seg.text)
                        } else {
                            sb.append(translateNaturalSegment(seg.text))
                        }
                    }
                    output += sb.toString()
                }
                onProgress(idx + 1, total)
            }
            OfflineBatchOutcome.Success(output)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (ex: Exception) {
            val msg = ex.message.orEmpty().lowercase()
            if ("not downloaded" in msg || "model" in msg && "download" in msg) {
                OfflineBatchOutcome.MissingModels(listOf(normSrc, normTgt).distinct())
            } else {
                OfflineBatchOutcome.Error("本机离线翻译失败，请确认语言包完整后重试")
            }
        }
    }

    override fun closeAll() {
        synchronized(lock) {
            translators.values.forEach { runCatching { it.close() } }
            translators.clear()
        }
    }

    companion object {
        private const val MAX_CACHED_TRANSLATORS = 4
    }
}
