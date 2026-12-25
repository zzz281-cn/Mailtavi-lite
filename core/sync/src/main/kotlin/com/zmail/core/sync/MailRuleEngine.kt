package com.zmail.core.sync

import com.zmail.core.graph.RoutedOkHttpFactory
import com.zmail.core.model.MailAddress
import com.zmail.core.model.OutgoingMessage
import com.zmail.core.model.ProxyConfig
import com.zmail.core.network.ProxyTemplateResolver
import com.zmail.core.security.CredentialVault
import com.zmail.core.storage.AccountEntity
import com.zmail.core.storage.AppPreferences
import com.zmail.core.storage.MailRuleEntity
import com.zmail.core.storage.MessageEntity
import com.zmail.core.storage.ZmailDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

enum class MailRuleAction(val displayName: String) {
    TELEGRAM("Telegram"),
    WEBHOOK("Webhook"),
    FORWARD("自动转发");

    companion object {
        fun fromName(raw: String?): MailRuleAction =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: WEBHOOK
    }
}

/**
 * Pure rule-based notification & forwarding engine (zero AI).
 * Supports Telegram Bot API, generic JSON Webhook (Feishu / DingTalk / WeCom / Slack / custom),
 * and loop-safe auto-forward via OutboxCoordinator.
 * Rule secrets (Bot Token / Webhook Secret) are encrypted at rest with Tink AEAD.
 */
@Singleton
class MailRuleEngine @Inject constructor(
    private val database: ZmailDatabase,
    private val credentialVault: CredentialVault,
    private val outboxCoordinator: OutboxCoordinator,
    private val appPreferences: AppPreferences
) {
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    fun encryptSecret(raw: String): ByteArray? {
        val clean = raw.trim()
        if (clean.isEmpty()) return null
        return credentialVault.encryptString(clean, SECRET_AAD)
    }

    fun decryptSecret(cipher: ByteArray?): String {
        if (cipher == null || cipher.isEmpty()) return ""
        return runCatching { credentialVault.decryptString(cipher, SECRET_AAD) }.getOrDefault("")
    }

    suspend fun processNewMessages(account: AccountEntity, messages: List<MessageEntity>) =
        withContext(Dispatchers.IO) {
            if (messages.isEmpty()) return@withContext
            val rules = database.mailRuleDao().getEnabledRules()
            if (rules.isEmpty()) return@withContext
            val proxy = resolveGlobalProxy()

            for (msg in messages) {
                for (rule in rules) {
                    if (!matchesRule(rule, account.id, msg)) continue
                    val ok = try {
                        withTimeoutOrNull(RULE_TIMEOUT_MS) {
                            executeRuleAction(rule, account, msg, proxy)
                            true
                        } ?: false
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        false
                    }
                    if (ok) {
                        database.mailRuleDao().recordTriggered(rule.id)
                    }
                }
            }
        }

    suspend fun testRule(rule: MailRuleEntity): Result<String> = withContext(Dispatchers.IO) {
        try {
            val proxy = resolveGlobalProxy()
            val sample = MessageEntity(
                accountId = rule.accountId ?: 0L,
                folderId = 0L,
                uid = 0L,
                uidValidity = 0L,
                fromAddr = "noreply@github.com",
                fromName = "GitHub",
                subject = "Mailtavi lite 规则测试验证码 123456",
                previewText = "这是一条来自 Mailtavi lite 规则引擎的测试消息",
                dateUtc = System.currentTimeMillis(),
                extractedOtp = "123456"
            )
            val msg = when (MailRuleAction.fromName(rule.actionType)) {
                MailRuleAction.TELEGRAM -> {
                    sendTelegram(rule, "test@zmail.local", sample, proxy)
                    "Telegram 测试推送已发送"
                }
                MailRuleAction.WEBHOOK -> {
                    sendWebhook(rule, "test@zmail.local", sample, proxy)
                    "Webhook 测试推送已发送"
                }
                MailRuleAction.FORWARD -> {
                    require('@' in rule.target) { "转发目标邮箱格式无效" }
                    "转发规则配置有效（新邮件到达时自动入队转发至 ${rule.target}）"
                }
            }
            Result.success(msg)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Result.failure(e)
        }
    }

    private suspend fun executeRuleAction(
        rule: MailRuleEntity,
        account: AccountEntity,
        msg: MessageEntity,
        proxy: ProxyConfig
    ) {
        when (MailRuleAction.fromName(rule.actionType)) {
            MailRuleAction.TELEGRAM -> sendTelegram(rule, account.email, msg, proxy)
            MailRuleAction.WEBHOOK -> sendWebhook(rule, account.email, msg, proxy)
            MailRuleAction.FORWARD -> {
                val dest = rule.target.trim()
                if (!shouldForward(account.email, msg, dest)) return
                val body = buildString {
                    append("【Mailtavi lite 自动转发】\n")
                    append("原账号: ").append(account.email).append('\n')
                    append("发件人: ").append(msg.fromName.ifBlank { msg.fromAddr }).append(" <").append(msg.fromAddr).append(">\n")
                    if (!msg.extractedOtp.isNullOrBlank()) {
                        append("验证码: ").append(msg.extractedOtp).append('\n')
                    }
                    append("主题: ").append(msg.subject).append("\n\n")
                    append(msg.previewText)
                }
                val outgoing = OutgoingMessage(
                    from = MailAddress(account.displayName, account.email),
                    to = listOf(MailAddress("", dest)),
                    subject = "[Fwd] ${msg.subject}",
                    plainBody = body
                )
                outboxCoordinator.enqueueSend(account.id, outgoing, forwardRule = rule.name)
            }
        }
    }

    private fun sendTelegram(rule: MailRuleEntity, accountEmail: String, msg: MessageEntity, proxy: ProxyConfig) {
        val botToken = decryptSecret(rule.encryptedSecret)
        require(botToken.isNotBlank()) { "缺少 Telegram Bot Token" }
        val chatId = rule.target.trim()
        require(chatId.isNotBlank()) { "缺少 Telegram Chat ID" }
        val text = buildSummaryText(accountEmail, msg)
        val payload = buildJsonObject {
            put("chat_id", chatId)
            put("text", text)
            put("disable_web_page_preview", true)
        }.toString()
        val client = RoutedOkHttpFactory.getOrCreate(proxy)
        val req = Request.Builder()
            .url("https://api.telegram.org/bot$botToken/sendMessage")
            .post(payload.toRequestBody(jsonMedia))
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("Telegram 推送失败 (HTTP ${resp.code})")
        }
    }

    private fun sendWebhook(rule: MailRuleEntity, accountEmail: String, msg: MessageEntity, proxy: ProxyConfig) {
        sendWebhookRequest(
            url = rule.target.trim(),
            secretHeader = decryptSecret(rule.encryptedSecret),
            accountEmail = accountEmail,
            msg = msg,
            proxy = proxy
        )
    }

    private fun buildSummaryText(accountEmail: String, msg: MessageEntity): String = buildString {
        append("📧 新邮件 · ").append(accountEmail).append('\n')
        append("发件：").append(msg.fromName.ifBlank { msg.fromAddr }).append('\n')
        append("主题：").append(msg.subject.ifBlank { "(无主题)" })
        if (!msg.extractedOtp.isNullOrBlank()) {
            append("\n🔑 验证码：").append(msg.extractedOtp)
        }
        if (msg.previewText.isNotBlank()) {
            append("\n摘要：").append(msg.previewText.take(140))
        }
    }

    private suspend fun resolveGlobalProxy(): ProxyConfig {
        val global = appPreferences.snapshot().globalProxyUrl
        return ProxyTemplateResolver.resolveProxyUrl(
            email = "rules@local",
            accountProxyOverride = null,
            groupChainUrls = emptyList(),
            globalDefaultProxy = global
        )
    }

    companion object {
        private const val SECRET_AAD = "zmail_mail_rule_secret_v1"
        private const val RULE_TIMEOUT_MS = 15_000L
        private val webhookJsonMedia = "application/json; charset=utf-8".toMediaType()

        internal fun shouldForward(accountEmail: String, msg: MessageEntity, dest: String): Boolean {
            if ('@' !in dest) return false
            // Loop guard: never forward to self, from the destination itself, or already forwarded
            if (dest.equals(accountEmail, ignoreCase = true)) return false
            if (msg.fromAddr.equals(dest, ignoreCase = true)) return false
            if (msg.subject.startsWith("[Fwd]", ignoreCase = true)) return false
            return true
        }

        internal fun sendWebhookRequest(
            url: String,
            secretHeader: String,
            accountEmail: String,
            msg: MessageEntity,
            proxy: ProxyConfig
        ) {
            require(url.startsWith("https://") || url.startsWith("http://")) { "Webhook URL 必须以 http(s):// 开头" }
            val text = buildString {
                append("📧 新邮件 · ").append(accountEmail).append('\n')
                append("发件：").append(msg.fromName.ifBlank { msg.fromAddr }).append('\n')
                append("主题：").append(msg.subject.ifBlank { "(无主题)" })
                if (!msg.extractedOtp.isNullOrBlank()) {
                    append("\n🔑 验证码：").append(msg.extractedOtp)
                }
                if (msg.previewText.isNotBlank()) {
                    append("\n摘要：").append(msg.previewText.take(140))
                }
            }
            // Compatible with Feishu/Lark (msg_type/content), DingTalk/WeCom (text), and generic JSON receivers
            val payload = buildJsonObject {
                put("msg_type", "text")
                put("msgtype", "text")
                put("content", buildJsonObject { put("text", text) })
                put("text", buildJsonObject { put("content", text) })
                put("account", accountEmail)
                put("from", msg.fromAddr)
                put("subject", msg.subject)
                msg.extractedOtp?.let { put("otp", it) }
            }.toString()
            val client = RoutedOkHttpFactory.getOrCreate(proxy)
            val reqBuilder = Request.Builder().url(url).post(payload.toRequestBody(webhookJsonMedia))
            if (secretHeader.isNotBlank()) {
                reqBuilder.header("Authorization", "Bearer $secretHeader")
            }
            client.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) throw IOException("Webhook 推送失败 (HTTP ${resp.code})")
            }
        }

        fun matchesRule(rule: MailRuleEntity, accountId: Long, msg: MessageEntity): Boolean {
            if (!rule.enabled) return false
            if (rule.accountId != null && rule.accountId != accountId) return false
            if (rule.requireOtpOnly && msg.extractedOtp.isNullOrBlank()) return false
            val senderKw = rule.senderContains.trim()
            if (senderKw.isNotEmpty()) {
                val haystack = "${msg.fromAddr} ${msg.fromName}"
                if (!haystack.contains(senderKw, ignoreCase = true)) return false
            }
            val subjectKw = rule.subjectContains.trim()
            if (subjectKw.isNotEmpty() && !msg.subject.contains(subjectKw, ignoreCase = true)) {
                return false
            }
            return true
        }
    }
}
