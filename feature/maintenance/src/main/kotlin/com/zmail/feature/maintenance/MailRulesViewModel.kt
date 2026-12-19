package com.zmail.feature.maintenance

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zmail.core.storage.AccountEntity
import com.zmail.core.storage.MailRuleEntity
import com.zmail.core.storage.ZmailDatabase
import com.zmail.core.sync.MailRuleAction
import com.zmail.core.sync.MailRuleEngine
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class MailRulesViewModel @Inject constructor(
    private val database: ZmailDatabase,
    private val ruleEngine: MailRuleEngine
) : ViewModel() {

    val rules: StateFlow<List<MailRuleEntity>> = database.mailRuleDao()
        .observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val accounts: StateFlow<List<AccountEntity>> = database.accountDao()
        .observeAllActiveAccounts()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    fun createRule(
        name: String,
        accountId: Long?,
        senderContains: String,
        subjectContains: String,
        requireOtpOnly: Boolean,
        action: MailRuleAction,
        target: String,
        secret: String
    ) {
        val cleanName = name.trim().ifBlank { "${action.displayName} 规则" }
        val cleanTarget = target.trim()
        if (cleanTarget.isBlank()) {
            _message.value = "请填写推送目标或转发邮箱"
            return
        }
        viewModelScope.launch {
            val cipher = runCatching { ruleEngine.encryptSecret(secret) }.getOrNull()
            database.mailRuleDao().insert(
                MailRuleEntity(
                    name = cleanName,
                    enabled = true,
                    accountId = accountId,
                    senderContains = senderContains.trim(),
                    subjectContains = subjectContains.trim(),
                    requireOtpOnly = requireOtpOnly,
                    actionType = action.name,
                    target = cleanTarget,
                    encryptedSecret = cipher
                )
            )
            _message.value = "已创建规则：$cleanName"
        }
    }

    fun toggleRule(id: Long, enabled: Boolean) {
        viewModelScope.launch {
            database.mailRuleDao().setEnabled(id, enabled)
        }
    }

    fun testRule(rule: MailRuleEntity) {
        viewModelScope.launch {
            val res = ruleEngine.testRule(rule)
            _message.value = res.fold(
                onSuccess = { it },
                onFailure = { "测试失败：${it.message}" }
            )
        }
    }

    fun deleteRule(id: Long) {
        viewModelScope.launch {
            database.mailRuleDao().deleteById(id)
            _message.value = "已删除规则"
        }
    }

    fun consumeMessage() {
        _message.value = null
    }
}
