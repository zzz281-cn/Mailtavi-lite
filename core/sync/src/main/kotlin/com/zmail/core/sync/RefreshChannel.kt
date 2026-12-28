package com.zmail.core.sync

import com.zmail.core.graph.OAuthInvalidGrantException
import com.zmail.core.model.PreferredChannel
import com.zmail.core.storage.AccountEntity

internal fun AccountEntity.effectivePreference(): String =
    if (scopeMode == "READ") PreferredChannel.GRAPH.name else preferredChannel

internal suspend fun <T> refreshChannel(
    preference: String,
    cachedScope: String,
    request: suspend (Boolean) -> T
): Pair<String, T> {
    val auto = preference == PreferredChannel.AUTO.name
    val imap = preference == PreferredChannel.IMAP.name || (auto && cachedScope == "IMAP")
    suspend fun attempt(useImap: Boolean) = (if (useImap) "IMAP" else "GRAPH") to request(useImap)
    return try {
        attempt(imap)
    } catch (error: OAuthInvalidGrantException) {
        if (!auto || !error.scopeDenied) throw error
        attempt(!imap)
    }
}

// A browser may already be signed in to a different mailbox than login_hint.
internal fun resolveAuthorizedEmail(hint: String, returnedEmail: String?, imap: Boolean): String {
    val expected = hint.trim().lowercase()
    val actual = returnedEmail?.trim()?.lowercase()?.takeIf { '@' in it }
    if (actual == null) {
        require(imap && '@' in expected) { "无法确认微软登录账号，请检查权限后重试" }
        return expected
    }
    require(expected.isBlank() || expected == actual) {
        "微软返回的邮箱与所选账号不一致，未覆盖原授权。请核对邮箱或切换登录账号"
    }
    return actual
}

internal suspend fun <T> requestGraphScope(mode: String, last: String, request: suspend (String?) -> T): Pair<String,T> {
    val modes = when (mode) {
        "AUTO" -> (listOf(last) + listOf("FULL", "READ", "DEFAULT")).distinct()
        else -> listOf(mode)
    }
    for ((index, choice) in modes.withIndex()) {
        val scopes = when (choice) {
            "READ" -> "offline_access Mail.Read"
            "DEFAULT" -> "https://graph.microsoft.com/.default"
            else -> null
        }
        try {
            return choice to request(scopes)
        } catch (e: OAuthInvalidGrantException) {
            if (!e.scopeDenied || index == modes.lastIndex) throw e
        }
    }
    error("没有可用的授权范围")
}
