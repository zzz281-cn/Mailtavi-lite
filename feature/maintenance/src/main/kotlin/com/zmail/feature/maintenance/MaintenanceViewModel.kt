package com.zmail.feature.maintenance

import android.content.Context
import androidx.core.net.toUri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zmail.core.graph.OutlookOAuthClient
import com.zmail.core.graph.PkcePair
import com.zmail.core.model.SyncTier
import com.zmail.core.model.TokenBatchRunMode
import com.zmail.core.model.TokenRefreshSource
import com.zmail.core.model.TokenRefreshTrigger
import com.zmail.core.storage.AccountEntity
import com.zmail.core.storage.OutboxItemView
import com.zmail.core.storage.ZmailDatabase
import com.zmail.core.sync.OutboxActionResult
import com.zmail.core.sync.OutboxCoordinator
import com.zmail.core.sync.TokenBatchEnqueueResult
import com.zmail.core.sync.TokenBatchRunner
import com.zmail.core.sync.TokenRefreshCoordinator
import com.zmail.core.sync.TokenRefreshForegroundService
import com.zmail.core.sync.WritebackCoordinator
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

data class PendingOAuthSession(
    val emailHint: String,
    val clientId: String,
    val redirectUri: String,
    val pkce: PkcePair,
    val state: String,
    val imapScopeMode: Boolean
)

@HiltViewModel
class MaintenanceViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val database: ZmailDatabase,
    private val oauthClient: OutlookOAuthClient,
    private val tokenRefreshCoordinator: TokenRefreshCoordinator,
    private val tokenBatchRunner: TokenBatchRunner,
    private val outboxCoordinator: OutboxCoordinator,
    private val writebackCoordinator: WritebackCoordinator
) : ViewModel() {

    val outlookAccounts: StateFlow<List<AccountEntity>> = database.accountDao()
        .observeOutlookAccounts()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val outboxItems: StateFlow<List<OutboxItemView>> = database.outboxDao()
        .observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val pendingWritebacks: StateFlow<Int> = database.writebackDao()
        .observePendingCount()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    val failedWritebacks: StateFlow<Int> = database.writebackDao()
        .observeFailedCount()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private fun savePendingOAuth(session: PendingOAuthSession?) {
        if (session == null) {
            savedStateHandle.remove<String>(KEY_OAUTH_EMAIL)
            savedStateHandle.remove<String>(KEY_OAUTH_CLIENT_ID)
            savedStateHandle.remove<String>(KEY_OAUTH_REDIRECT)
            savedStateHandle.remove<String>(KEY_OAUTH_VERIFIER)
            savedStateHandle.remove<String>(KEY_OAUTH_CHALLENGE)
            savedStateHandle.remove<String>(KEY_OAUTH_STATE)
            savedStateHandle.remove<Boolean>(KEY_OAUTH_IMAP)
            return
        }
        savedStateHandle[KEY_OAUTH_EMAIL] = session.emailHint
        savedStateHandle[KEY_OAUTH_CLIENT_ID] = session.clientId
        savedStateHandle[KEY_OAUTH_REDIRECT] = session.redirectUri
        savedStateHandle[KEY_OAUTH_VERIFIER] = session.pkce.codeVerifier
        savedStateHandle[KEY_OAUTH_CHALLENGE] = session.pkce.codeChallenge
        savedStateHandle[KEY_OAUTH_STATE] = session.state
        savedStateHandle[KEY_OAUTH_IMAP] = session.imapScopeMode
    }

    private fun loadPendingOAuth(): PendingOAuthSession? {
        val email = savedStateHandle.get<String>(KEY_OAUTH_EMAIL) ?: return null
        val clientId = savedStateHandle.get<String>(KEY_OAUTH_CLIENT_ID) ?: return null
        val redirect = savedStateHandle.get<String>(KEY_OAUTH_REDIRECT) ?: return null
        val verifier = savedStateHandle.get<String>(KEY_OAUTH_VERIFIER) ?: return null
        val challenge = savedStateHandle.get<String>(KEY_OAUTH_CHALLENGE) ?: return null
        val state = savedStateHandle.get<String>(KEY_OAUTH_STATE) ?: return null
        val imapMode = savedStateHandle.get<Boolean>(KEY_OAUTH_IMAP) ?: false
        return PendingOAuthSession(email, clientId, redirect, PkcePair(verifier, challenge), state, imapMode)
    }

    fun startExpiringRefreshService(context: Context) {
        viewModelScope.launch {
            when (val res = tokenBatchRunner.createOrReuseJob(TokenBatchRunMode.EXPIRING, TokenRefreshTrigger.MANUAL_EXPIRING)) {
                is TokenBatchEnqueueResult.Created -> {
                    if (tokenBatchRunner.hasAnyRunningInProcess()) {
                        tokenBatchRunner.pauseJob(res.jobId)
                        _message.value = "已有任务运行中，新任务 #${res.jobId} 已保存为暂停，请在 Token 管理中继续"
                    } else {
                        TokenRefreshForegroundService.startJob(context, res.jobId, TokenRefreshSource.TOKEN_MANAGER)
                        _message.value = "已启动批量续期 ${res.total} 个临期/未知账号（可查看通知栏进度）"
                    }
                }
                is TokenBatchEnqueueResult.Reused -> {
                    if (tokenBatchRunner.isJobRunningInProcess(res.jobId)) {
                        _message.value = "相同批量续期任务 #${res.jobId} 正在运行中"
                    } else if (res.status == com.zmail.core.model.TokenBatchJobStatus.PAUSED.name) {
                        _message.value = "已有相同已暂停任务 #${res.jobId}，请在 Token 管理中继续或取消"
                    } else {
                        TokenRefreshForegroundService.startJob(context, res.jobId, TokenRefreshSource.TOKEN_MANAGER)
                        _message.value = "已继续批量续期任务 #${res.jobId}（共 ${res.total} 个）"
                    }
                }
                TokenBatchEnqueueResult.Empty -> {
                    _message.value = "当前没有符合临期/未知规则的 Outlook 账号"
                }
            }
        }
    }

    fun refreshSingleToken(accountId: Long) {
        viewModelScope.launch {
            val report = tokenRefreshCoordinator.refreshSingleAccount(
                accountId = accountId,
                origin = TokenRefreshSource.MANUAL_SINGLE,
                trigger = TokenRefreshTrigger.MANUAL_SINGLE
            )
            _message.value = when {
                !report.success -> com.zmail.core.model.OutlookGrant.displayError(
                    report.error ?: "刷新失败，请稍后重试"
                ).take(60)
                report.rotated -> "${report.email} 刷新成功（已轮换新 Refresh Token）"
                else -> "${report.email} 验证有效（微软未轮换，保留原到期锚点）"
            }
        }
    }

    fun prepareOAuthAuthorizeUrl(
        emailHint: String,
        clientId: String,
        imapScopeMode: Boolean
    ): String {
        val cid = clientId.trim().ifBlank { OutlookOAuthClient.DEFAULT_CLIENT_ID }
        val pkce = oauthClient.generatePkce()
        val state = UUID.randomUUID().toString()
        val redirect = OutlookOAuthClient.DEFAULT_REDIRECT_URI
        savePendingOAuth(PendingOAuthSession(emailHint.trim(), cid, redirect, pkce, state, imapScopeMode))
        return oauthClient.buildAuthorizeUrl(
            clientId = cid,
            redirectUri = redirect,
            codeChallenge = pkce.codeChallenge,
            state = state,
            imapScopeMode = imapScopeMode,
            loginHint = emailHint.trim().takeIf { '@' in it }
        )
    }

    fun completeOAuthFromCallbackUrl(callbackUrl: String) {
        val session = loadPendingOAuth()
        if (session == null) {
            _message.value = "没有待完成的 OAuth 授权会话"
            return
        }
        val uri = runCatching { callbackUrl.trim().toUri() }.getOrNull()
        val returnedState = uri?.getQueryParameter("state")
        if (returnedState.isNullOrBlank() || returnedState != session.state) {
            savePendingOAuth(null)
            _message.value = "OAuth 安全校验失败 (state 不匹配)，请重新发起授权"
            return
        }
        val code = uri.getQueryParameter("code")
        val error = uri.getQueryParameter("error")
        if (!error.isNullOrBlank()) {
            savePendingOAuth(null)
            _message.value = "授权被拒绝：$error"
            return
        }
        if (code.isNullOrBlank()) {
            _message.value = "回调地址中未找到 code 参数"
            return
        }
        viewModelScope.launch {
            val res = tokenRefreshCoordinator.completeOAuthLogin(
                emailHint = session.emailHint,
                clientId = session.clientId,
                authCode = code,
                codeVerifier = session.pkce.codeVerifier,
                redirectUri = session.redirectUri,
                groupId = 1L,
                tier = SyncTier.P1_ACTIVE,
                imapScopeMode = session.imapScopeMode
            )
            savePendingOAuth(null)
            _message.value = res.fold(
                onSuccess = { "Outlook OAuth 授权成功！" },
                onFailure = { "换取 Token 失败：${it.message}" }
            )
        }
    }

    fun drainWritebacksNow() {
        viewModelScope.launch {
            val count = writebackCoordinator.drainDueWritebacks()
            _message.value = "已执行 $count 条写回任务"
        }
    }

    fun drainOutboxNow() {
        viewModelScope.launch {
            val count = outboxCoordinator.drainOutbox()
            _message.value = "发件队列处理完成，成功送出 $count 封"
        }
    }

    private val _busyOutboxIds = MutableStateFlow<Set<Long>>(emptySet())
    val busyOutboxIds: StateFlow<Set<Long>> = _busyOutboxIds.asStateFlow()

    fun retryOutboxItem(outboxId: Long, allowUnknown: Boolean = false) {
        if (outboxId in _busyOutboxIds.value) return
        _busyOutboxIds.value = _busyOutboxIds.value + outboxId
        viewModelScope.launch {
            try {
                _message.value = when (outboxCoordinator.retryManually(outboxId, allowUnknown = allowUnknown)) {
                    OutboxActionResult.OK -> "已重新提交发送"
                    OutboxActionResult.MISSING_BLOB -> "发件缓存已丢失，请重新编辑发送"
                    OutboxActionResult.INVALID_STATE -> "任务状态已变化或正在发送，无法重发"
                    OutboxActionResult.NOT_FOUND -> "未找到该发件记录"
                }
            } finally {
                _busyOutboxIds.value = _busyOutboxIds.value - outboxId
            }
        }
    }

    fun retryFailedWritebacks() {
        viewModelScope.launch {
            val count = writebackCoordinator.retryFailedWritebacks()
            _message.value = if (count > 0) "已重新提交 $count 条失败回写任务" else "没有需要重试的回写任务"
        }
    }

    fun clearFailedWritebacks() {
        viewModelScope.launch {
            val count = writebackCoordinator.clearFailedWritebacks()
            _message.value = if (count > 0) "已忽略 $count 条失败回写任务" else "没有失败的回写任务"
        }
    }

    fun resolveOutboxItem(outboxId: Long) {
        if (outboxId in _busyOutboxIds.value) return
        _busyOutboxIds.value = _busyOutboxIds.value + outboxId
        viewModelScope.launch {
            try {
                _message.value = when (outboxCoordinator.markResolvedOrRemove(outboxId)) {
                    OutboxActionResult.OK -> "已标记完成并移除"
                    OutboxActionResult.INVALID_STATE -> "任务正在发送或等待重试，暂不可移除"
                    OutboxActionResult.NOT_FOUND -> "未找到该发件记录"
                    OutboxActionResult.MISSING_BLOB -> "已移除"
                }
            } finally {
                _busyOutboxIds.value = _busyOutboxIds.value - outboxId
            }
        }
    }

    fun clearAcceptedOutbox() {
        viewModelScope.launch {
            val count = outboxCoordinator.clearAccepted()
            _message.value = if (count > 0) "已清空 $count 条已送达记录" else "没有可清空的已送达记录"
        }
    }

    fun consumeMessage() { _message.value = null }

    companion object {
        private const val KEY_OAUTH_EMAIL = "oauth_email"
        private const val KEY_OAUTH_CLIENT_ID = "oauth_client_id"
        private const val KEY_OAUTH_REDIRECT = "oauth_redirect"
        private const val KEY_OAUTH_VERIFIER = "oauth_verifier"
        private const val KEY_OAUTH_CHALLENGE = "oauth_challenge"
        private const val KEY_OAUTH_STATE = "oauth_state"
        private const val KEY_OAUTH_IMAP = "oauth_imap"
    }
}
