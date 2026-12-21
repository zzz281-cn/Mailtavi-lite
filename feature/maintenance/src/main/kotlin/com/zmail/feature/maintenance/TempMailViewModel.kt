package com.zmail.feature.maintenance

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zmail.core.storage.TempMailboxEntity
import com.zmail.core.storage.TempMessageEntity
import com.zmail.core.storage.ZmailDatabase
import com.zmail.core.sync.TempMailClient
import com.zmail.core.sync.TempMailProvider
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class TempMailViewModel @Inject constructor(
    private val database: ZmailDatabase,
    private val tempMailClient: TempMailClient
) : ViewModel() {

    val mailboxes: StateFlow<List<TempMailboxEntity>> = database.tempMailDao()
        .observeMailboxes()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _selectedMailboxId = MutableStateFlow<Long?>(null)
    val selectedMailboxId: StateFlow<Long?> = _selectedMailboxId.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    val messages: StateFlow<List<TempMessageEntity>> = _selectedMailboxId
        .flatMapLatest { id ->
            if (id != null && id > 0L) database.tempMailDao().observeMessages(id)
            else flowOf(emptyList())
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    fun selectMailbox(id: Long) {
        _selectedMailboxId.value = id
    }

    fun ensureSelection(list: List<TempMailboxEntity>) {
        if (list.isEmpty()) {
            _selectedMailboxId.value = null
        } else if (_selectedMailboxId.value == null || list.none { it.id == _selectedMailboxId.value }) {
            _selectedMailboxId.value = list.first().id
        }
    }

    fun createMailbox(
        provider: TempMailProvider,
        customBaseUrl: String,
        secret: String,
        onSuccess: () -> Unit = {}
    ) {
        if (_busy.value) return
        _busy.value = true
        viewModelScope.launch {
            try {
                val res = tempMailClient.createMailbox(provider, customBaseUrl, secret)
                res.fold(
                    onSuccess = { box ->
                        _selectedMailboxId.value = box.id
                        _statusMessage.value = "已创建临时邮箱：${box.address}"
                        onSuccess()
                    },
                    onFailure = { err ->
                        _statusMessage.value = "创建失败：${err.message}"
                    }
                )
            } finally {
                _busy.value = false
            }
        }
    }

    fun refreshSelected() {
        val id = _selectedMailboxId.value ?: return
        if (_busy.value) return
        _busy.value = true
        viewModelScope.launch {
            try {
                val res = tempMailClient.syncMailbox(id)
                res.fold(
                    onSuccess = { count ->
                        _statusMessage.value = if (count > 0) "收到 $count 封新邮件" else "暂无新邮件"
                    },
                    onFailure = { err ->
                        _statusMessage.value = "刷新失败：${err.message}"
                    }
                )
            } finally {
                _busy.value = false
            }
        }
    }

    fun deleteMailbox(id: Long) {
        viewModelScope.launch {
            tempMailClient.deleteMailbox(id)
            if (_selectedMailboxId.value == id) _selectedMailboxId.value = null
            _statusMessage.value = "已删除临时邮箱"
        }
    }

    fun safePreviewText(msg: TempMessageEntity): String = tempMailClient.renderSafePreviewText(msg)

    fun consumeMessage() {
        _statusMessage.value = null
    }
}
