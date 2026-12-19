package com.zmail.feature.maintenance

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zmail.core.graph.OutlookOAuthClient
import com.zmail.core.graph.PkcePair
import com.zmail.core.model.SyncTier
import com.zmail.core.storage.AccountEntity
import com.zmail.core.storage.OutboxItemView
import com.zmail.core.storage.ZmailDatabase
import com.zmail.core.sync.OutboxCoordinator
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
    private val database: ZmailDatabase,
    private val oauthClient: OutlookOAuthClient,
    private val tokenRefreshCoordinator: TokenRefreshCoordinator,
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

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private var pendingOAuth: PendingOAuthSession? = null

    fun startExpiringRefreshService(context: Context) {
        viewModelScope.launch {
            val ids = tokenRefreshCoordinator.getExpiringCandidateIds(daysAhead = 7)
            if (ids.isEmpty()) {
                _message.value = "当前没有 7 天内临期或异常的 Outlook 账号"
                return@launch
            }
            TokenRefreshForegroundService.start(context, ids.toLongArray())
            _message.value = "已启动前台服务批量续期 ${ids.size} 个账号（可查看通知栏进度）"
        }
    }

    fun refreshSingleToken(accountId: Long) {
        viewModelScope.launch {
            val report = tokenRefreshCoordinator.refreshSingleAccount(accountId)
            _message.value = when {
                !report.success -> "${report.email} 刷新失败：${report.error}"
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
        pendingOAuth = PendingOAuthSession(emailHint.trim(), cid, redirect, pkce, state, imapScopeMode)
        return oauthClient.buildAuthorizeUrl(
            clientId = cid,
            redirectUri = redirect,
            codeChallenge = pkce.codeChallenge,
            state = state,
            imapScopeMode = imapScopeMode
        )
    }

    fun completeOAuthFromCallbackUrl(callbackUrl: String) {
        val session = pendingOAuth
        if (session == null) {
            _message.value = "没有待完成的 OAuth 授权会话"
            return
        }
        val uri = runCatching { Uri.parse(callbackUrl.trim()) }.getOrNull()
        val code = uri?.getQueryParameter("code")
        val error = uri?.getQueryParameter("error")
        if (!error.isNullOrBlank()) {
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
            pendingOAuth = null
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

    fun retryOutboxItem(outboxId: Long) {
        viewModelScope.launch {
            outboxCoordinator.retryManually(outboxId)
            _message.value = "已重新提交发送"
        }
    }

    fun resolveOutboxItem(outboxId: Long) {
        viewModelScope.launch {
            outboxCoordinator.markResolvedOrRemove(outboxId)
            _message.value = "已标记完成并移除"
        }
    }

    fun consumeMessage() { _message.value = null }
}
