package com.zmail.feature.reader

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zmail.core.model.AiOnceConsent
import com.zmail.core.model.BodyState
import com.zmail.core.model.TranslationDisplayMode
import com.zmail.core.model.TranslationEngine
import com.zmail.core.model.TranslationFailure
import com.zmail.core.model.TranslationLanguages
import com.zmail.core.security.BodyTokenStore
import com.zmail.core.storage.AppPreferences
import com.zmail.core.storage.BlobStore
import com.zmail.core.storage.ConversationItem
import com.zmail.core.storage.ZmailDatabase
import com.zmail.core.sync.LoadedReaderPayload
import com.zmail.core.sync.TieredSyncCoordinator
import com.zmail.core.sync.WritebackCoordinator
import com.zmail.core.sync.translation.TranslationCoordinator
import com.zmail.core.sync.translation.TranslationOutcome
import com.zmail.core.sync.translation.TranslationProgress
import com.zmail.core.sync.translation.TranslationRequest
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject

sealed interface ReaderUiState {
    data object Loading : ReaderUiState
    data class Loaded(val payload: LoadedReaderPayload, val retryingAttachments: Boolean = false) : ReaderUiState
    data class Error(val message: String) : ReaderUiState
}

@HiltViewModel
class ReaderViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val database: ZmailDatabase,
    private val syncCoordinator: TieredSyncCoordinator,
    private val writebackCoordinator: WritebackCoordinator,
    val bodyTokenStore: BodyTokenStore,
    private val blobStore: BlobStore,
    private val appPreferences: AppPreferences,
    private val translationCoordinator: TranslationCoordinator
) : ViewModel() {

    private val initialMessageId: Long = savedStateHandle.get<Long>("messageId") ?: -1L
    private val activeMessageId = MutableStateFlow(initialMessageId)
    private var activeToken: String? = null
    private var loadJob: Job? = null
    private var threadJob: Job? = null
    private var detectJob: Job? = null
    private var translationJob: Job? = null
    private val translationSeq = AtomicLong(0L)
    private val cleared = AtomicBoolean(false)

    private val _state = MutableStateFlow<ReaderUiState>(ReaderUiState.Loading)
    val state: StateFlow<ReaderUiState> = _state.asStateFlow()

    private val _translationState = MutableStateFlow(ReaderTranslationUiState())
    val translationState: StateFlow<ReaderTranslationUiState> = _translationState.asStateFlow()

    private val _notice = MutableStateFlow<String?>(null)
    val notice = _notice.asStateFlow()

    fun consumeNotice() {
        _notice.value = null
    }

    private val _threadMessages = MutableStateFlow<List<ConversationItem>>(emptyList())
    val threadMessages: StateFlow<List<ConversationItem>> = _threadMessages.asStateFlow()

    val readerTextZoom: StateFlow<Int> = appPreferences.settingsFlow
        .map { it.readerTextZoom }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 100)

    init {
        load(forceAllowRemoteImages = false)
    }

    fun cycleTextZoom(): Int {
        val steps = listOf(85, 100, 115, 130)
        val current = readerTextZoom.value
        val next = steps.firstOrNull { it > current } ?: steps.first()
        viewModelScope.launch { appPreferences.setReaderTextZoom(next) }
        return next
    }

    fun switchToMessage(id: Long) {
        if (id <= 0L || id == activeMessageId.value) return
        threadJob?.cancel()
        resetTranslationForNewMessage()
        _threadMessages.value = emptyList()
        activeMessageId.value = id
        load(forceAllowRemoteImages = false)
    }

    private fun resetTranslationForNewMessage() {
        detectJob?.cancel()
        translationJob?.cancel()
        translationSeq.incrementAndGet()
        _translationState.value = ReaderTranslationUiState()
    }

    fun trustSenderForImages(domainLevel: Boolean, onDone: (String) -> Unit = {}) {
        val current = (_state.value as? ReaderUiState.Loaded)?.payload?.message ?: return
        val email = current.fromAddr.trim().lowercase()
        val pattern = if (domainLevel) email.substringAfter('@', "") else email
        if (pattern.isBlank()) return
        val matchType = if (domainLevel) "DOMAIN" else "SENDER"
        viewModelScope.launch {
            syncCoordinator.trustImageSender(pattern, matchType)
            if (activeMessageId.value != current.id) return@launch
            load(forceAllowRemoteImages = true)
            onDone(if (domainLevel) "已信任域名 @$pattern" else "已信任发件人 $pattern")
        }
    }

    fun load(
        forceAllowRemoteImages: Boolean,
        retryAttachments: Boolean = false
    ) {
        val targetId = activeMessageId.value
        if (targetId <= 0L) {
            _state.value = ReaderUiState.Error("无效邮件 ID")
            return
        }
        val previous = (_state.value as? ReaderUiState.Loaded)?.takeIf {
            retryAttachments && it.payload.message.id == targetId
        }
        if (previous?.retryingAttachments == true) return
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _state.value = previous?.copy(retryingAttachments = true) ?: ReaderUiState.Loading
            try {
                val payload = syncCoordinator.loadMessageForReader(targetId, forceAllowRemoteImages, retryAttachments)
                activeToken?.let { if (it != payload.bodyToken) bodyTokenStore.remove(it) }
                activeToken = payload.bodyToken
                _state.value = ReaderUiState.Loaded(payload)
                prepareTranslationForLoadedPayload(payload)
                if (retryAttachments) {
                    _notice.value = if (payload.message.bodyState == BodyState.PARTIAL.name)
                        "部分附件仍未下载，已保留可用内容" else "附件已重新加载"
                }
                val convId = payload.message.conversationId
                if (!convId.isNullOrBlank()) {
                    threadJob?.cancel()
                    threadJob = viewModelScope.launch {
                        database.messageDao()
                            .observeConversationMessages(payload.message.accountId, convId)
                            .distinctUntilChanged()
                            .collect { list ->
                                _threadMessages.value = list
                                // A split-pane list can change flags while this reader stays open.
                                val current = _state.value as? ReaderUiState.Loaded ?: return@collect
                                val message = current.payload.message
                                val row = list.firstOrNull { it.id == message.id } ?: return@collect
                                if (message.isStarred != row.isStarred) {
                                    _state.value = current.copy(payload = current.payload.copy(
                                        message = message.copy(isStarred = row.isStarred)
                                    ))
                                }
                            }
                    }
                } else {
                    threadJob?.cancel()
                    _threadMessages.value = emptyList()
                }
                // A failed local flag update must not hide a successfully loaded body.
                if (!payload.message.isSeen && !retryAttachments) {
                    saveFlag(targetId) {
                        writebackCoordinator.enqueueSetSeen(payload.message.accountId, targetId, true)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (previous != null) {
                    val current = _state.value as? ReaderUiState.Loaded
                    _state.value = current?.copy(retryingAttachments = false) ?: previous
                    _notice.value = "附件重试失败，已保留原有正文和附件"
                } else {
                    _state.value = ReaderUiState.Error(formatReaderLoadError(e.message))
                }
            }
        }
    }

    suspend fun saveAttachment(key: String, destination: () -> java.io.OutputStream?) =
        withContext(Dispatchers.IO) { blobStore.copyTo(key, destination) }

    private suspend fun saveFlag(messageId: Long, change: suspend () -> Int): Boolean {
        val result = try {
            change()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            null
        }
        if (activeMessageId.value != messageId) return false
        if (result == 1) return true
        _notice.value = if (result == 0) "邮件已移动或删除，请刷新列表" else "邮件标记未保存，请重试"
        return false
    }

    fun toggleStar() {
        val current = (_state.value as? ReaderUiState.Loaded)?.payload?.message ?: return
        viewModelScope.launch {
            val newStar = !current.isStarred
            val saved = saveFlag(current.id) {
                writebackCoordinator.enqueueSetStarred(current.accountId, current.id, newStar)
            }
            if (!saved) return@launch
            val loaded = _state.value as? ReaderUiState.Loaded ?: return@launch
            if (loaded.payload.message.id != current.id) return@launch
            val updated = loaded.payload.message.copy(isStarred = newStar)
            _state.value = loaded.copy(payload = loaded.payload.copy(message = updated))
        }
    }

    fun markUnread(onDone: () -> Unit) {
        val current = (_state.value as? ReaderUiState.Loaded)?.payload?.message ?: return
        viewModelScope.launch {
            val saved = saveFlag(current.id) {
                writebackCoordinator.enqueueSetSeen(current.accountId, current.id, false)
            }
            if (saved) onDone()
        }
    }

    /** Called strictly from WebView's background `shouldInterceptRequest` thread. */
    fun fetchRemoteImageBlocking(accountId: Long, url: String): Pair<String, ByteArray>? {
        if (cleared.get()) return null
        return runBlocking {
            withTimeoutOrNull(15_000L) {
                syncCoordinator.fetchRemoteImageForAccount(accountId, url)
            }
        }
    }

    private fun prepareTranslationForLoadedPayload(payload: LoadedReaderPayload) {
        val prev = _translationState.value
        val sameMessage = prev.messageId == payload.message.id &&
            prev.contentHash == payload.translationSource.contentHash
        if (sameMessage) return

        detectJob?.cancel()
        translationJob?.cancel()
        val seq = translationSeq.incrementAndGet()
        val msgId = payload.message.id
        val accountId = payload.message.accountId
        val sourceText = payload.translationSource

        viewModelScope.launch {
            val settings = appPreferences.snapshot()
            val config = settings.toTranslationConfig()
            if (activeMessageId.value != msgId || translationSeq.get() != seq) return@launch
            val preferredMode = if (config.defaultDisplayMode == TranslationDisplayMode.ORIGINAL) {
                TranslationDisplayMode.BILINGUAL
            } else {
                config.defaultDisplayMode
            }
            _translationState.value = ReaderTranslationUiState(
                messageId = msgId,
                contentHash = sourceText.contentHash,
                showBar = config.showTranslationBar,
                displayMode = TranslationDisplayMode.ORIGINAL,
                preferredResultMode = preferredMode,
                detectedSourceLanguage = null,
                sourceLanguageOverride = TranslationLanguages.AUTO_CODE,
                targetLanguage = config.targetLanguage,
                engine = config.engine,
                translateSubject = config.translateSubject,
                isPartialBody = sourceText.isPartial,
                isEmptyContent = sourceText.isEmpty,
                cloudBlockedForAccount = config.isCloudBlockedFor(accountId),
                phase = ReaderTranslationPhase.Idle
            )

            if (!config.showTranslationBar || sourceText.isEmpty) return@launch

            detectJob = viewModelScope.launch {
                val detected = translationCoordinator.detectLanguage(sourceText.sampleForDetection())
                if (activeMessageId.value != msgId || translationSeq.get() != seq) return@launch
                _translationState.value = _translationState.value.copy(detectedSourceLanguage = detected)

                // Optional offline auto-translate (DEFAULT OFF). Never auto-triggers AI/cloud.
                if (config.autoTranslateOffline &&
                    config.engine == TranslationEngine.MLKIT_OFFLINE &&
                    !detected.isNullOrBlank() &&
                    detected != config.targetLanguage &&
                    detected !in config.ignoredLanguages
                ) {
                    startTranslation(autoTriggered = true)
                }
            }
        }
    }

    fun selectTranslationSource(code: String) {
        val norm = TranslationLanguages.normalizeCode(code).ifBlank { TranslationLanguages.AUTO_CODE }
        val current = _translationState.value
        if (current.sourceLanguageOverride == norm) return
        translationJob?.cancel()
        translationSeq.incrementAndGet()
        _translationState.value = current.copy(
            sourceLanguageOverride = norm,
            displayMode = TranslationDisplayMode.ORIGINAL,
            phase = ReaderTranslationPhase.Idle,
            pendingConsent = null
        )
        if (current.phase is ReaderTranslationPhase.Ready && current.engine == TranslationEngine.MLKIT_OFFLINE) {
            startTranslation(autoTriggered = false)
        }
    }

    fun selectTranslationTarget(code: String) {
        val norm = TranslationLanguages.normalizeCode(code).ifBlank { TranslationLanguages.DEFAULT_TARGET_CODE }
        val current = _translationState.value
        if (current.targetLanguage == norm) return
        translationJob?.cancel()
        translationSeq.incrementAndGet()
        _translationState.value = current.copy(
            targetLanguage = norm,
            displayMode = TranslationDisplayMode.ORIGINAL,
            phase = ReaderTranslationPhase.Idle,
            pendingConsent = null
        )
        if (current.phase is ReaderTranslationPhase.Ready && current.engine == TranslationEngine.MLKIT_OFFLINE) {
            startTranslation(autoTriggered = false)
        }
    }

    fun selectTranslationEngine(engine: TranslationEngine) {
        val current = _translationState.value
        if (current.engine == engine) return
        translationJob?.cancel()
        translationSeq.incrementAndGet()
        _translationState.value = current.copy(
            engine = engine,
            displayMode = TranslationDisplayMode.ORIGINAL,
            phase = ReaderTranslationPhase.Idle,
            pendingConsent = null
        )
    }

    fun selectTranslationDisplayMode(mode: TranslationDisplayMode) {
        val current = _translationState.value
        val nextPreferred = if (mode != TranslationDisplayMode.ORIGINAL) mode else current.preferredResultMode
        _translationState.value = current.copy(
            displayMode = mode,
            preferredResultMode = nextPreferred
        )
    }

    fun requestAiConsentDialog(consent: TranslationFailure.AiConsentRequired) {
        _translationState.value = _translationState.value.copy(pendingConsent = consent)
    }

    fun dismissAiConsentDialog() {
        _translationState.value = _translationState.value.copy(pendingConsent = null)
    }

    fun confirmAiConsentAndTranslate(rememberForEndpoint: Boolean) {
        val consent = _translationState.value.pendingConsent ?: return
        val loaded = (_state.value as? ReaderUiState.Loaded)?.payload ?: return
        _translationState.value = _translationState.value.copy(pendingConsent = null)
        viewModelScope.launch {
            if (rememberForEndpoint) {
                appPreferences.confirmTranslationAiAuthorization(
                    normalizedEndpoint = consent.normalizedEndpoint,
                    host = consent.host,
                    includeSubject = consent.includeSubject,
                    scope = consent.scopeSummary
                )
                startTranslation(autoTriggered = false, onceConsent = null)
            } else {
                val once = AiOnceConsent(
                    messageId = loaded.message.id,
                    contentHash = loaded.translationSource.contentHash,
                    normalizedEndpoint = consent.normalizedEndpoint,
                    includeSubject = consent.includeSubject
                )
                startTranslation(autoTriggered = false, onceConsent = once)
            }
        }
    }

    fun cancelTranslation() {
        translationJob?.cancel()
        translationSeq.incrementAndGet()
        val current = _translationState.value
        if (current.phase is ReaderTranslationPhase.Translating ||
            current.phase is ReaderTranslationPhase.DownloadingPack
        ) {
            _translationState.value = current.copy(
                phase = ReaderTranslationPhase.Idle,
                displayMode = TranslationDisplayMode.ORIGINAL
            )
        }
    }

    fun downloadMissingLanguagePacks(languages: List<String>) {
        val loaded = (_state.value as? ReaderUiState.Loaded)?.payload ?: return
        val targetMsgId = loaded.message.id
        val cleanLangs = languages.map { TranslationLanguages.normalizeCode(it) }.filter { it.isNotBlank() }.distinct()
        if (cleanLangs.isEmpty()) return

        translationJob?.cancel()
        val seq = translationSeq.incrementAndGet()
        _translationState.value = _translationState.value.copy(
            phase = ReaderTranslationPhase.DownloadingPack(cleanLangs)
        )
        translationJob = viewModelScope.launch {
            var failedLang: String? = null
            for (lang in cleanLangs) {
                val res = translationCoordinator.downloadLanguagePack(lang)
                if (activeMessageId.value != targetMsgId || translationSeq.get() != seq) return@launch
                if (res.isFailure) {
                    failedLang = lang
                    break
                }
            }
            if (activeMessageId.value != targetMsgId || translationSeq.get() != seq) return@launch
            if (failedLang != null) {
                _translationState.value = _translationState.value.copy(
                    phase = ReaderTranslationPhase.Failed(
                        TranslationFailure.NetworkOrServiceError(
                            "语言包「${TranslationLanguages.displayName(failedLang)}」下载失败，请检查网络后重试",
                            canRetry = true
                        )
                    )
                )
            } else {
                startTranslation(autoTriggered = false)
            }
        }
    }

    fun startTranslation(autoTriggered: Boolean = false, onceConsent: AiOnceConsent? = null) {
        val loaded = (_state.value as? ReaderUiState.Loaded)?.payload ?: return
        val msg = loaded.message
        val sourceText = loaded.translationSource
        val current = _translationState.value

        translationJob?.cancel()
        val seq = translationSeq.incrementAndGet()
        val requestedEngine = current.engine
        val requestedSource = current.sourceLanguageOverride
        val requestedTarget = current.targetLanguage
        val includeSubject = current.translateSubject

        _translationState.value = current.copy(
            phase = ReaderTranslationPhase.Translating("正在准备翻译…")
        )

        translationJob = viewModelScope.launch {
            val outcome = translationCoordinator.translate(
                request = TranslationRequest(
                    messageId = msg.id,
                    accountId = msg.accountId,
                    sourceText = sourceText,
                    explicitOtp = msg.extractedOtp,
                    sourceLanguageOverride = requestedSource,
                    targetLanguageOverride = requestedTarget,
                    engineOverride = requestedEngine,
                    translateSubjectOverride = includeSubject,
                    autoTriggered = autoTriggered,
                    onceConsent = onceConsent
                ),
                onProgress = { progress ->
                    if (activeMessageId.value != msg.id || translationSeq.get() != seq) return@translate
                    val (label, done, total) = when (progress) {
                        TranslationProgress.IdentifyingLanguage -> Triple("正在识别语言…", 0, 0)
                        is TranslationProgress.Translating -> Triple(
                            if (progress.totalUnits > 0) "正在翻译 (${progress.doneUnits}/${progress.totalUnits})…" else "正在翻译…",
                            progress.doneUnits,
                            progress.totalUnits
                        )
                    }
                    _translationState.value = _translationState.value.copy(
                        phase = ReaderTranslationPhase.Translating(label, done, total)
                    )
                }
            )

            // Guard against fast message switching / rotation / engine/lang switches.
            if (activeMessageId.value != msg.id ||
                translationSeq.get() != seq ||
                _translationState.value.contentHash != sourceText.contentHash
            ) {
                return@launch
            }

            when (outcome) {
                is TranslationOutcome.Success -> {
                    val result = outcome.result
                    val cur = _translationState.value
                    val nextMode = if (cur.displayMode == TranslationDisplayMode.ORIGINAL) {
                        cur.preferredResultMode
                    } else {
                        cur.displayMode
                    }
                    _translationState.value = cur.copy(
                        detectedSourceLanguage = result.sourceLanguage,
                        displayMode = nextMode,
                        phase = ReaderTranslationPhase.Ready(result)
                    )
                }
                is TranslationOutcome.Failed -> {
                    val failure = outcome.failure
                    val pendingConsent = failure as? TranslationFailure.AiConsentRequired
                    _translationState.value = _translationState.value.copy(
                        displayMode = TranslationDisplayMode.ORIGINAL,
                        phase = ReaderTranslationPhase.Failed(failure),
                        pendingConsent = if (!autoTriggered) pendingConsent else null
                    )
                }
            }
        }
    }

    override fun onCleared() {
        cleared.set(true)
        detectJob?.cancel()
        translationJob?.cancel()
        activeToken?.let { bodyTokenStore.remove(it) }
        super.onCleared()
    }
}

internal fun formatReaderLoadError(rawError: String?): String {
    val raw = rawError?.trim().orEmpty()
    if (raw.isEmpty()) return "读取邮件正文失败，请检查网络或代理后重试"
    val lower = raw.lowercase()
    if (("limit=" in lower && "content=" in lower) ||
        "unexpected end of stream" in lower ||
        "unexpected eof" in lower ||
        "connection reset" in lower
    ) {
        return "读取正文时连接提前断开，请检查网络或代理后重试"
    }
    return com.zmail.core.model.LoginErrorDiagnostics.diagnose(
        rawError = raw,
        preset = com.zmail.core.model.ProviderPreset.CUSTOM_IMAP,
        isSmtp = false
    )
}
