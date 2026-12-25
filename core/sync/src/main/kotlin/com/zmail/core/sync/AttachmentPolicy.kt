package com.zmail.core.sync

import com.zmail.core.graph.OutlookGraphClient
import com.zmail.core.model.MailProtocol
import com.zmail.core.model.PreferredChannel
import com.zmail.core.smtp.MimeBuilder
import com.zmail.core.storage.AccountEntity

enum class AttachmentPolicy(val maxBytes: Long) {
    GRAPH(OutlookGraphClient.MAX_GRAPH_INLINE_ATTACHMENT_BYTES),
    SMTP(MimeBuilder.MAX_TOTAL_ATTACHMENTS_BYTES);

    val limitMessage get() = "附件总大小不能超过 ${maxBytes / 1024 / 1024} MB"

    fun validate(totalBytes: Long) {
        require(totalBytes <= maxBytes) { limitMessage }
    }

    companion object {
        fun forAccount(account: AccountEntity): AttachmentPolicy =
            if (account.protocol == MailProtocol.OUTLOOK_GRAPH.name &&
                account.preferredChannel != PreferredChannel.IMAP.name &&
                !(account.preferredChannel == PreferredChannel.AUTO.name && account.tokenScopePref == "IMAP")
            ) GRAPH else SMTP
    }
}
