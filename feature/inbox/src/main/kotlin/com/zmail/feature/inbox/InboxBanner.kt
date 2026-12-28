package com.zmail.feature.inbox

import com.zmail.core.storage.InboxOverview

internal fun InboxOverview.unread(tier: HomeTierFilter): Int = when (tier) {
    HomeTierFilter.ALL -> primaryUnread + activeUnread
    HomeTierFilter.PRIMARY -> primaryUnread
    HomeTierFilter.ACTIVE -> activeUnread
}

internal data class InboxBanner(val title: String, val description: String, val action: String = "邮箱库")

internal fun inboxBanner(counts: InboxOverview?, tier: HomeTierFilter, compact: Boolean): InboxBanner {
    if (counts == null) return InboxBanner("未读邮件", "正在读取邮箱…")
    if (counts.totalAccounts == 0) return InboxBanner("欢迎使用 Mailtavi lite", "连接你的第一个邮箱", "添加账号")
    val description = if (compact) {
        "主要 ${counts.primaryAccounts} · 活跃 ${counts.activeAccounts}"
    } else {
        "${counts.primaryAccounts} 个主要邮箱 · ${counts.activeAccounts} 个活跃邮箱"
    }
    return InboxBanner("${counts.unread(tier)} 封未读", description)
}
