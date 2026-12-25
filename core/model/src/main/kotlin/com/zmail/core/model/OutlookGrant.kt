package com.zmail.core.model

/** AADSTS70000 alone is ambiguous. Only retry an explicit resource permission mismatch. */
object OutlookGrant {
    const val SCOPE_HINT = "邮件权限未获授权或已过期，请重新授权"
    const val LOGIN_HINT = "需要重新登录 Microsoft 账号"

    fun scopeDenied(detail: String): Boolean =
        detail.contains("scopes requested are unauthorized or expired", ignoreCase = true)

    fun displayError(detail: String): String = when {
        scopeDenied(detail) || SCOPE_HINT in detail -> SCOPE_HINT
        detail.contains("invalid_grant", true) || detail.contains("interaction_required", true) ||
            detail.contains("consent_required", true) -> LOGIN_HINT
        else -> detail
    }
}
