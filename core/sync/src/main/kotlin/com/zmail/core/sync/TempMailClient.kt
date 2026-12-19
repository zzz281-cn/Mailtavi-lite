package com.zmail.core.sync

import com.zmail.core.graph.RoutedOkHttpFactory
import com.zmail.core.model.ProxyConfig
import com.zmail.core.network.ProxyTemplateResolver
import com.zmail.core.otp.OtpExtractor
import com.zmail.core.security.HtmlSanitizer
import com.zmail.core.storage.AppPreferences
import com.zmail.core.storage.TempMailboxEntity
import com.zmail.core.storage.TempMessageEntity
import com.zmail.core.storage.ZmailDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

enum class TempMailProvider(val displayName: String, val defaultBaseUrl: String) {
    GPTMAIL("GPTMail", "https://mail.chatgpt.org.uk"),
    DUCKMAIL("DuckMail", "https://api.duckmail.sbs"),
    CLOUDFLARE("Cloudflare", "");

    companion object {
        fun fromName(raw: String?): TempMailProvider =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: GPTMAIL
    }
}

@Serializable
private data class DuckDomainList(@SerialName("hydra:member") val member: List<DuckDomain> = emptyList())

@Serializable
private data class DuckDomain(val domain: String = "", val isActive: Boolean = true)

@Serializable
private data class DuckTokenResp(val token: String = "")

/**
 * Built-in local-first temporary mailbox client supporting GPTMail, DuckMail, and self-hosted
 * Cloudflare Temp Email workers. Strictly routed through Fail-Closed global proxy config.
 */
@Singleton
class TempMailClient @Inject constructor(
    private val database: ZmailDatabase,
    private val appPreferences: AppPreferences
) {
    suspend fun createMailbox(
        provider: TempMailProvider,
        customBaseUrl: String = "",
        apiKeyOrAdminPassword: String = ""
    ): Result<TempMailboxEntity> = withContext(Dispatchers.IO) {
        runCatching {
            val proxy = resolveGlobalProxy()
            val base = customBaseUrl.trim().trimEnd('/').ifBlank { provider.defaultBaseUrl }
            val created = when (provider) {
                TempMailProvider.GPTMAIL -> createGptMailBox(base, apiKeyOrAdminPassword.trim(), proxy)
                TempMailProvider.DUCKMAIL -> createDuckMailBox(base, proxy)
                TempMailProvider.CLOUDFLARE -> {
                    require(base.startsWith("https://") || base.startsWith("http://")) {
                        "请填写 Cloudflare Temp Email Worker 地址（https://...）"
                    }
                    createCloudflareBox(base, apiKeyOrAdminPassword.trim(), proxy)
                }
            }
            val rowId = database.tempMailDao().insertMailbox(created)
            created.copy(id = rowId)
        }
    }

    suspend fun syncMailbox(mailboxId: Long): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val box = database.tempMailDao().getMailboxById(mailboxId) ?: error("临时邮箱不存在")
            val proxy = resolveGlobalProxy()
            val provider = TempMailProvider.fromName(box.provider)
            val fetched = when (provider) {
                TempMailProvider.GPTMAIL -> fetchGptMailMessages(box, proxy)
                TempMailProvider.DUCKMAIL -> fetchDuckMailMessages(box, proxy)
                TempMailProvider.CLOUDFLARE -> fetchCloudflareMessages(box, proxy)
            }
            var added = 0
            val dao = database.tempMailDao()
            for (msg in fetched) {
                if (dao.insertMessageIgnore(msg) > 0L) added++
            }
            dao.updateMailboxSyncAt(box.id, System.currentTimeMillis())
            added
        }
    }

    suspend fun deleteMailbox(mailboxId: Long) = withContext(Dispatchers.IO) {
        database.tempMailDao().deleteMailbox(mailboxId)
    }

    fun renderSafePreviewText(msg: TempMessageEntity): String {
        if (msg.bodyText.isNotBlank()) return msg.bodyText.trim()
        if (msg.bodyHtml.isBlank()) return ""
        return HtmlSanitizer.sanitize(msg.bodyHtml, "temp-${msg.id}", allowRemoteImages = false, subject = msg.subject).plainText
    }

    internal fun createGptMailBox(baseUrl: String, apiKey: String, proxy: ProxyConfig): TempMailboxEntity =
        companionCreateGptMailBox(baseUrl, apiKey, proxy)

    internal fun fetchGptMailMessages(box: TempMailboxEntity, proxy: ProxyConfig): List<TempMessageEntity> =
        companionFetchGptMailMessages(box, proxy)

    private fun createDuckMailBox(baseUrl: String, proxy: ProxyConfig): TempMailboxEntity {
        val client = RoutedOkHttpFactory.getOrCreate(proxy)
        val domainsReq = Request.Builder().url("$baseUrl/domains").get().build()
        val domain = client.newCall(domainsReq).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw IOException("DuckMail 获取域名失败 (HTTP ${resp.code})")
            val list = runCatching { json.decodeFromString<DuckDomainList>(raw).member }.getOrDefault(emptyList())
            list.firstOrNull { it.isActive && it.domain.isNotBlank() }?.domain
                ?: throw IOException("DuckMail 无可用域名")
        }
        val localPart = "zm" + randomHex(8)
        val address = "$localPart@$domain"
        val password = randomHex(14)
        val credsBody = buildJsonObject {
            put("address", address)
            put("password", password)
        }.toString()

        client.newCall(Request.Builder().url("$baseUrl/accounts").post(credsBody.toRequestBody(jsonMedia)).build()).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("DuckMail 注册邮箱失败 (HTTP ${resp.code})")
        }
        val token = client.newCall(Request.Builder().url("$baseUrl/token").post(credsBody.toRequestBody(jsonMedia)).build()).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw IOException("DuckMail 登录失败 (HTTP ${resp.code})")
            json.decodeFromString<DuckTokenResp>(raw).token
        }
        return TempMailboxEntity(
            provider = TempMailProvider.DUCKMAIL.name,
            address = address,
            baseUrl = baseUrl,
            authToken = token
        )
    }

    private fun fetchDuckMailMessages(box: TempMailboxEntity, proxy: ProxyConfig): List<TempMessageEntity> {
        val client = RoutedOkHttpFactory.getOrCreate(proxy)
        val listReq = Request.Builder()
            .url("${box.baseUrl}/messages")
            .header("Authorization", "Bearer ${box.authToken}")
            .get()
            .build()
        val ids = client.newCall(listReq).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw IOException("DuckMail 列表失败 (HTTP ${resp.code})")
            val obj = json.parseToJsonElement(raw).jsonObject
            obj["hydra:member"]?.jsonArray?.mapNotNull {
                (it as? JsonObject)?.get("id")?.jsonPrimitive?.contentOrNull
            }.orEmpty()
        }
        return ids.take(20).mapNotNull { id ->
            runCatching {
                val detailReq = Request.Builder()
                    .url("${box.baseUrl}/messages/$id")
                    .header("Authorization", "Bearer ${box.authToken}")
                    .get()
                    .build()
                client.newCall(detailReq).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val o = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                    val from = o["from"]?.jsonObject?.get("address")?.jsonPrimitive?.contentOrNull.orEmpty()
                    val subject = o["subject"]?.jsonPrimitive?.contentOrNull?.ifBlank { "(无主题)" } ?: "(无主题)"
                    val html = o["html"]?.jsonArray?.firstOrNull()?.jsonPrimitive?.contentOrNull
                        ?: o["html"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val text = o["text"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val plain = text.ifBlank {
                        if (html.isNotBlank()) HtmlSanitizer.sanitize(html, "tmp", false, subject).plainText else ""
                    }
                    TempMessageEntity(
                        mailboxId = box.id,
                        remoteId = id,
                        fromAddr = from,
                        subject = subject,
                        bodyHtml = html,
                        bodyText = plain,
                        extractedOtp = OtpExtractor.extract(subject, plain),
                        receivedAt = parseFlexibleTime(o["createdAt"]?.jsonPrimitive?.contentOrNull)
                    )
                }
            }.getOrNull()
        }
    }

    internal fun createCloudflareBox(baseUrl: String, adminPassword: String, proxy: ProxyConfig): TempMailboxEntity =
        companionCreateCloudflareBox(baseUrl, adminPassword, proxy)

    internal fun fetchCloudflareMessages(box: TempMailboxEntity, proxy: ProxyConfig): List<TempMessageEntity> =
        companionFetchCloudflareMessages(box, proxy)

    private suspend fun resolveGlobalProxy(): ProxyConfig {
        val global = appPreferences.snapshot().globalProxyUrl
        return ProxyTemplateResolver.resolveProxyUrl(
            email = "tempmail@local",
            accountProxyOverride = null,
            groupChainUrls = emptyList(),
            globalDefaultProxy = global
        )
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        private val jsonMedia = "application/json; charset=utf-8".toMediaType()
        private val random = SecureRandom()

        internal fun companionCreateGptMailBox(baseUrl: String, apiKey: String, proxy: ProxyConfig): TempMailboxEntity {
            val client = RoutedOkHttpFactory.getOrCreate(proxy)
            val reqBuilder = Request.Builder().url("$baseUrl/api/generate-email").get()
            if (apiKey.isNotBlank()) reqBuilder.header("X-API-Key", apiKey)
            client.newCall(reqBuilder.build()).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw IOException("GPTMail 创建失败 (HTTP ${resp.code}): ${raw.take(120)}")
                val obj = json.parseToJsonElement(raw).jsonObject
                val email = obj["data"]?.jsonObject?.get("email")?.jsonPrimitive?.contentOrNull
                    ?: obj["email"]?.jsonPrimitive?.contentOrNull
                    ?: throw IOException("GPTMail 返回缺少 email 字段")
                return TempMailboxEntity(
                    provider = TempMailProvider.GPTMAIL.name,
                    address = email.trim().lowercase(),
                    baseUrl = baseUrl,
                    authToken = apiKey
                )
            }
        }

        internal fun companionFetchGptMailMessages(box: TempMailboxEntity, proxy: ProxyConfig): List<TempMessageEntity> {
            val client = RoutedOkHttpFactory.getOrCreate(proxy)
            val encoded = URLEncoder.encode(box.address, StandardCharsets.UTF_8.name())
            val reqBuilder = Request.Builder().url("${box.baseUrl}/api/emails?email=$encoded").get()
            if (box.authToken.isNotBlank()) reqBuilder.header("X-API-Key", box.authToken)
            client.newCall(reqBuilder.build()).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw IOException("GPTMail 拉信失败 (HTTP ${resp.code})")
                val root = json.parseToJsonElement(raw).jsonObject
                val arr = root["data"]?.jsonObject?.get("emails")?.jsonArray
                    ?: root["emails"]?.jsonArray
                    ?: return emptyList()
                return arr.mapNotNull { el ->
                    val o = el as? JsonObject ?: return@mapNotNull null
                    val remoteId = o["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                    val from = o["from"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val subject = o["subject"]?.jsonPrimitive?.contentOrNull?.ifBlank { "(无主题)" } ?: "(无主题)"
                    val html = o["html_content"]?.jsonPrimitive?.contentOrNull
                        ?: o["html"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val text = o["content"]?.jsonPrimitive?.contentOrNull
                        ?: o["text"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val plain = text.ifBlank {
                        if (html.isNotBlank()) HtmlSanitizer.sanitize(html, "tmp", false, subject).plainText else ""
                    }
                    val otp = OtpExtractor.extract(subject, plain)
                    TempMessageEntity(
                        mailboxId = box.id,
                        remoteId = remoteId,
                        fromAddr = from,
                        subject = subject,
                        bodyHtml = html,
                        bodyText = plain,
                        extractedOtp = otp,
                        receivedAt = parseFlexibleTime(o["timestamp"]?.jsonPrimitive?.contentOrNull ?: o["created_at"]?.jsonPrimitive?.contentOrNull)
                    )
                }
            }
        }

        internal fun companionCreateCloudflareBox(baseUrl: String, adminPassword: String, proxy: ProxyConfig): TempMailboxEntity {
            val client = RoutedOkHttpFactory.getOrCreate(proxy)
            val endpoint = if (adminPassword.isNotBlank()) "$baseUrl/admin/new_address" else "$baseUrl/api/new_address"
            val bodyJson = buildJsonObject {
                put("name", "zm" + randomHex(6))
            }.toString()
            val reqBuilder = Request.Builder().url(endpoint).post(bodyJson.toRequestBody(jsonMedia))
            if (adminPassword.isNotBlank()) reqBuilder.header("x-admin-auth", adminPassword)
            client.newCall(reqBuilder.build()).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw IOException("Cloudflare 创建失败 (HTTP ${resp.code}): ${raw.take(120)}")
                val obj = json.parseToJsonElement(raw).jsonObject
                val address = obj["address"]?.jsonPrimitive?.contentOrNull
                    ?: throw IOException("Cloudflare 返回缺少 address 字段")
                val jwt = obj["jwt"]?.jsonPrimitive?.contentOrNull.orEmpty()
                return TempMailboxEntity(
                    provider = TempMailProvider.CLOUDFLARE.name,
                    address = address.trim().lowercase(),
                    baseUrl = baseUrl,
                    authToken = jwt
                )
            }
        }

        internal fun companionFetchCloudflareMessages(box: TempMailboxEntity, proxy: ProxyConfig): List<TempMessageEntity> {
            val client = RoutedOkHttpFactory.getOrCreate(proxy)
            val req = Request.Builder()
                .url("${box.baseUrl}/api/mails?limit=20&offset=0")
                .header("Authorization", "Bearer ${box.authToken}")
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw IOException("Cloudflare 拉信失败 (HTTP ${resp.code})")
                val root = json.parseToJsonElement(raw).jsonObject
                val arr = root["results"]?.jsonArray ?: return emptyList()
                return arr.mapNotNull { el ->
                    val o = el as? JsonObject ?: return@mapNotNull null
                    val remoteId = o["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                    val rawSource = o["raw"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val subject = Regex("(?im)^Subject:\\s*(.+)$").find(rawSource)?.groupValues?.get(1)?.trim()
                        ?: o["subject"]?.jsonPrimitive?.contentOrNull
                        ?: "(无主题)"
                    val from = o["source"]?.jsonPrimitive?.contentOrNull
                        ?: Regex("(?im)^From:\\s*(.+)$").find(rawSource)?.groupValues?.get(1)?.trim()
                        ?: ""
                    val bodyPart = rawSource.substringAfter("\r\n\r\n", rawSource.substringAfter("\n\n", rawSource))
                    val otp = OtpExtractor.extract(subject, bodyPart)
                    TempMessageEntity(
                        mailboxId = box.id,
                        remoteId = remoteId,
                        fromAddr = from,
                        subject = subject,
                        bodyHtml = "",
                        bodyText = bodyPart.take(8000),
                        extractedOtp = otp,
                        receivedAt = parseFlexibleTime(o["created_at"]?.jsonPrimitive?.contentOrNull)
                    )
                }
            }
        }

        private fun parseFlexibleTime(raw: String?): Long {
            if (raw.isNullOrBlank()) return System.currentTimeMillis()
            raw.toLongOrNull()?.let { num ->
                return if (num < 1_000_000_000_000L) num * 1000L else num
            }
            return runCatching { Instant.parse(raw).toEpochMilli() }.getOrDefault(System.currentTimeMillis())
        }

        private fun randomHex(byteCount: Int): String {
            val bytes = ByteArray(byteCount).also { random.nextBytes(it) }
            return bytes.joinToString("") { "%02x".format(it) }
        }
    }
}
