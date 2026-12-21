package com.zmail.core.graph

import com.zmail.core.model.AttachmentPart
import com.zmail.core.model.FetchedMessageBody
import com.zmail.core.model.FolderRole
import com.zmail.core.model.MailAddress
import com.zmail.core.model.MessageHeader
import com.zmail.core.model.OutgoingMessage
import com.zmail.core.model.ProxyConfig
import com.zmail.core.model.RemoteFolderInfo
import com.zmail.core.model.SendOutcome
import com.zmail.core.network.BucketedRateLimiter
import com.zmail.core.network.RoutedSocketFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.util.Base64
import kotlin.math.abs

@Serializable
private data class GraphFolderList(val value: List<GraphFolder> = emptyList())

@Serializable
private data class GraphFolder(
    val id: String = "",
    val displayName: String = "",
    val totalItemCount: Int = 0,
    val unreadItemCount: Int = 0
)

@Serializable
private data class GraphMessageList(val value: List<GraphMessage> = emptyList())

@Serializable
private data class GraphEmailAddr(val name: String? = null, val address: String? = null)

@Serializable
private data class GraphRecipient(val emailAddress: GraphEmailAddr? = null)

@Serializable
private data class GraphBody(val contentType: String? = null, val content: String? = null)

@Serializable
private data class GraphMessage(
    val id: String = "",
    val internetMessageId: String? = null,
    val subject: String? = null,
    val bodyPreview: String? = null,
    val receivedDateTime: String? = null,
    val isRead: Boolean = false,
    val hasAttachments: Boolean = false,
    val from: GraphRecipient? = null,
    val toRecipients: List<GraphRecipient> = emptyList(),
    val ccRecipients: List<GraphRecipient> = emptyList(),
    val body: GraphBody? = null,
    val flag: GraphFlag? = null
)

@Serializable
private data class GraphFlag(val flagStatus: String? = null)

@Serializable
private data class GraphAttachmentList(val value: List<GraphAttachment> = emptyList())

@Serializable
private data class GraphAttachment(
    val id: String = "",
    val name: String = "attachment",
    val contentType: String = "application/octet-stream",
    val size: Long = 0L,
    val isInline: Boolean = false,
    val contentId: String? = null,
    val contentBytes: String? = null
)

/**
 * Microsoft Graph API v1.0 mail client (preferred channel for Outlook/Hotmail OAuth accounts).
 * Strictly honors ProxyConfig (Fail-Closed) and BucketedRateLimiter.
 */
class OutlookGraphClient(
    private val socketFactory: RoutedSocketFactory = RoutedSocketFactory(),
    private val rateLimiter: BucketedRateLimiter = BucketedRateLimiter(),
    private val graphBaseUrl: String = DEFAULT_GRAPH_BASE_URL
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val graphHost = "graph.microsoft.com"

    suspend fun fetchUserEmail(
        accessToken: String,
        proxy: ProxyConfig
    ): String? = withContext(Dispatchers.IO) {
        runCatching {
            rateLimiter.withPermit(proxy.bucketIdentity, graphHost) {
                val client = RoutedOkHttpFactory.getOrCreate(proxy, socketFactory)
                val req = Request.Builder()
                    .url("$graphBaseUrl/me?\$select=mail,userPrincipalName")
                    .header("Authorization", "Bearer $accessToken")
                    .get()
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@withPermit null
                    val body = resp.body?.string().orEmpty()
                    val obj = json.parseToJsonElement(body).jsonObject
                    val mail = obj["mail"]?.jsonPrimitive?.contentOrNull?.trim()
                    val upn = obj["userPrincipalName"]?.jsonPrimitive?.contentOrNull?.trim()
                    listOfNotNull(mail, upn)
                        .firstOrNull { '@' in it }
                        ?.lowercase()
                }
            }
        }.getOrNull()
    }

    suspend fun listFolders(
        accessToken: String,
        proxy: ProxyConfig
    ): List<RemoteFolderInfo> = withContext(Dispatchers.IO) {
        rateLimiter.withPermit(proxy.bucketIdentity, graphHost) {
            val client = RoutedOkHttpFactory.getOrCreate(proxy, socketFactory)
            val req = Request.Builder()
                .url("$graphBaseUrl/me/mailFolders?\$top=50")
                .header("Authorization", "Bearer $accessToken")
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.code == 429) recordRateLimitCooldown(proxy, resp)
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw IOException("Graph listFolders 失败: HTTP ${resp.code}")
                val parsed = json.decodeFromString<GraphFolderList>(body)
                parsed.value.map { f ->
                    val role = detectGraphRole(f.displayName)
                    RemoteFolderInfo(
                        remoteName = mapWellKnownFolderName(role, f.id),
                        displayName = if (role == FolderRole.INBOX) "收件箱" else f.displayName,
                        role = role,
                        selectable = true
                    )
                }
            }
        }
    }

    suspend fun syncFolderHeaders(
        accessToken: String,
        proxy: ProxyConfig,
        folderRemoteName: String,
        maxMessages: Int
    ): Pair<List<MessageHeader>, Int> = withContext(Dispatchers.IO) {
        rateLimiter.withPermit(proxy.bucketIdentity, graphHost) {
            val client = RoutedOkHttpFactory.getOrCreate(proxy, socketFactory)
            val folderSegment = mapFolderSegment(folderRemoteName)
            val top = maxMessages.coerceIn(1, 200)
            val url = "$graphBaseUrl/me/mailFolders/${enc(folderSegment)}/messages" +
                "?\$top=$top" +
                "&\$select=id,internetMessageId,subject,bodyPreview,receivedDateTime,isRead,hasAttachments,from,toRecipients,ccRecipients,flag" +
                "&\$orderby=receivedDateTime%20desc"
            val req = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $accessToken")
                .get()
                .build()

            client.newCall(req).execute().use { resp ->
                if (resp.code == 429) recordRateLimitCooldown(proxy, resp)
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw IOException("Graph syncHeaders 失败: HTTP ${resp.code}")
                val list = json.decodeFromString<GraphMessageList>(body)
                val headers = list.value.map { m ->
                    val stableUid = stableUidFromGraphId(m.id)
                    MessageHeader(
                        uid = stableUid,
                        uidValidity = 1L,
                        messageId = m.internetMessageId,
                        inReplyTo = null,
                        references = null,
                        fromAddr = m.from?.emailAddress?.address.orEmpty(),
                        fromName = m.from?.emailAddress?.name.orEmpty(),
                        to = m.toRecipients.mapNotNull { r ->
                            r.emailAddress?.address?.let { MailAddress(r.emailAddress.name.orEmpty(), it) }
                        },
                        cc = m.ccRecipients.mapNotNull { r ->
                            r.emailAddress?.address?.let { MailAddress(r.emailAddress.name.orEmpty(), it) }
                        },
                        subject = m.subject?.ifBlank { "(无主题)" } ?: "(无主题)",
                        dateUtc = parseIsoDate(m.receivedDateTime),
                        sizeBytes = 0L,
                        hasAttachments = m.hasAttachments,
                        isSeen = m.isRead,
                        isStarred = m.flag?.flagStatus.equals("flagged", ignoreCase = true),
                        remoteId = m.id,
                        previewText = m.bodyPreview.orEmpty().replace(Regex("\\s+"), " ").trim().take(200)
                    )
                }
                val unread = headers.count { !it.isSeen }
                headers to unread
            }
        }
    }

    suspend fun fetchMessageBody(
        accessToken: String,
        proxy: ProxyConfig,
        graphMessageId: String
    ): FetchedMessageBody = withContext(Dispatchers.IO) {
        rateLimiter.withPermit(proxy.bucketIdentity, graphHost) {
            val client = RoutedOkHttpFactory.getOrCreate(proxy, socketFactory)
            val msgReq = Request.Builder()
                .url("$graphBaseUrl/me/messages/${enc(graphMessageId)}")
                .header("Authorization", "Bearer $accessToken")
                .get()
                .build()
            val message = client.newCall(msgReq).execute().use { resp ->
                if (resp.code == 429) recordRateLimitCooldown(proxy, resp)
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw IOException("Graph fetchBody 失败: HTTP ${resp.code}")
                json.decodeFromString<GraphMessage>(body)
            }

            val attachments = if (message.hasAttachments) {
                val attReq = Request.Builder()
                    .url("$graphBaseUrl/me/messages/${enc(graphMessageId)}/attachments")
                    .header("Authorization", "Bearer $accessToken")
                    .get()
                    .build()
                runCatching {
                    client.newCall(attReq).execute().use { resp ->
                        if (!resp.isSuccessful) return@use emptyList()
                        val attBody = resp.body?.string().orEmpty()
                        json.decodeFromString<GraphAttachmentList>(attBody).value.mapNotNull { a ->
                            val raw = a.contentBytes ?: return@mapNotNull null
                            val bytes = runCatching { Base64.getDecoder().decode(raw) }.getOrNull() ?: return@mapNotNull null
                            AttachmentPart(
                                partId = a.id,
                                filename = a.name,
                                mimeType = a.contentType,
                                sizeBytes = bytes.size.toLong(),
                                contentId = a.contentId,
                                isInline = a.isInline,
                                bytes = bytes
                            )
                        }
                    }
                }.getOrDefault(emptyList())
            } else {
                emptyList()
            }

            val content = message.body?.content.orEmpty()
            val isHtml = message.body?.contentType.equals("html", ignoreCase = true)
            FetchedMessageBody(
                plainText = if (isHtml) "" else content,
                htmlBody = if (isHtml) content else null,
                attachments = attachments
            )
        }
    }

    suspend fun setReadFlag(
        accessToken: String,
        proxy: ProxyConfig,
        graphMessageId: String,
        isRead: Boolean
    ) = withContext(Dispatchers.IO) {
        rateLimiter.withPermit(proxy.bucketIdentity, graphHost) {
            val client = RoutedOkHttpFactory.getOrCreate(proxy, socketFactory)
            val payload = buildJsonObject { put("isRead", isRead) }.toString()
            val req = Request.Builder()
                .url("$graphBaseUrl/me/messages/${enc(graphMessageId)}")
                .header("Authorization", "Bearer $accessToken")
                .patch(payload.toRequestBody(jsonMediaType))
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.code == 429) recordRateLimitCooldown(proxy, resp)
                if (!resp.isSuccessful) throw IOException("Graph setReadFlag 失败: HTTP ${resp.code}")
            }
        }
    }

    suspend fun setFlagged(
        accessToken: String,
        proxy: ProxyConfig,
        graphMessageId: String,
        flagged: Boolean
    ) = withContext(Dispatchers.IO) {
        rateLimiter.withPermit(proxy.bucketIdentity, graphHost) {
            val client = RoutedOkHttpFactory.getOrCreate(proxy, socketFactory)
            val payload = buildJsonObject {
                put("flag", buildJsonObject {
                    put("flagStatus", if (flagged) "flagged" else "notFlagged")
                })
            }.toString()
            val req = Request.Builder()
                .url("$graphBaseUrl/me/messages/${enc(graphMessageId)}")
                .header("Authorization", "Bearer $accessToken")
                .patch(payload.toRequestBody(jsonMediaType))
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.code == 429) recordRateLimitCooldown(proxy, resp)
                if (!resp.isSuccessful) throw IOException("Graph setFlagged 失败: HTTP ${resp.code}")
            }
        }
    }

    suspend fun moveMessage(
        accessToken: String,
        proxy: ProxyConfig,
        graphMessageId: String,
        targetFolderRemoteName: String
    ) = withContext(Dispatchers.IO) {
        rateLimiter.withPermit(proxy.bucketIdentity, graphHost) {
            val client = RoutedOkHttpFactory.getOrCreate(proxy, socketFactory)
            val destination = mapFolderSegment(targetFolderRemoteName)
            val payload = buildJsonObject { put("destinationId", destination) }.toString()
            val req = Request.Builder()
                .url("$graphBaseUrl/me/messages/${enc(graphMessageId)}/move")
                .header("Authorization", "Bearer $accessToken")
                .post(payload.toRequestBody(jsonMediaType))
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.code == 429) recordRateLimitCooldown(proxy, resp)
                if (!resp.isSuccessful) throw IOException("Graph moveMessage 失败: HTTP ${resp.code}")
            }
        }
    }

    suspend fun deleteMessage(
        accessToken: String,
        proxy: ProxyConfig,
        graphMessageId: String,
        permanent: Boolean = false
    ) = withContext(Dispatchers.IO) {
        rateLimiter.withPermit(proxy.bucketIdentity, graphHost) {
            val client = RoutedOkHttpFactory.getOrCreate(proxy, socketFactory)
            val req = if (permanent) {
                Request.Builder()
                    .url("$graphBaseUrl/me/messages/${enc(graphMessageId)}")
                    .header("Authorization", "Bearer $accessToken")
                    .delete()
                    .build()
            } else {
                val payload = buildJsonObject { put("destinationId", "deleteditems") }.toString()
                Request.Builder()
                    .url("$graphBaseUrl/me/messages/${enc(graphMessageId)}/move")
                    .header("Authorization", "Bearer $accessToken")
                    .post(payload.toRequestBody(jsonMediaType))
                    .build()
            }
            client.newCall(req).execute().use { resp ->
                if (resp.code == 429) recordRateLimitCooldown(proxy, resp)
                if (!resp.isSuccessful) throw IOException("Graph deleteMessage 失败: HTTP ${resp.code}")
            }
        }
    }

    suspend fun sendMail(
        accessToken: String,
        proxy: ProxyConfig,
        outgoing: OutgoingMessage
    ): SendOutcome = withContext(Dispatchers.IO) {
        val totalAttBytes = outgoing.attachments.sumOf { it.bytes.size.toLong() }
        if (totalAttBytes > MAX_GRAPH_INLINE_ATTACHMENT_BYTES) {
            return@withContext SendOutcome.Failed("Outlook Graph 单封附件总大小不能超过 3 MB", retryable = false)
        }
        val bodyJson = buildJsonObject {
            put("message", buildJsonObject {
                put("subject", outgoing.subject)
                put("body", buildJsonObject {
                    put("contentType", if (!outgoing.htmlBody.isNullOrBlank()) "HTML" else "Text")
                    put("content", outgoing.htmlBody?.takeIf { it.isNotBlank() } ?: outgoing.plainBody)
                })
                put("toRecipients", buildJsonArray {
                    outgoing.to.forEach { addr ->
                        add(buildJsonObject {
                            put("emailAddress", buildJsonObject {
                                put("address", addr.address)
                                if (addr.name.isNotBlank()) put("name", addr.name)
                            })
                        })
                    }
                })
                if (outgoing.cc.isNotEmpty()) {
                    put("ccRecipients", buildJsonArray {
                        outgoing.cc.forEach { addr ->
                            add(buildJsonObject {
                                put("emailAddress", buildJsonObject {
                                    put("address", addr.address)
                                    if (addr.name.isNotBlank()) put("name", addr.name)
                                })
                            })
                        }
                    })
                }
                if (outgoing.attachments.isNotEmpty()) {
                    put("attachments", buildJsonArray {
                        outgoing.attachments.forEach { att ->
                            add(buildJsonObject {
                                put("@odata.type", "#microsoft.graph.fileAttachment")
                                put("name", att.filename)
                                put("contentType", att.mimeType.ifBlank { "application/octet-stream" })
                                put("contentBytes", Base64.getEncoder().encodeToString(att.bytes))
                            })
                        }
                    })
                }
            })
            put("saveToSentItems", true)
        }

        return@withContext try {
            rateLimiter.withPermit(proxy.bucketIdentity, graphHost) {
                val client = RoutedOkHttpFactory.getOrCreate(proxy, socketFactory)
                val req = Request.Builder()
                    .url("$graphBaseUrl/me/sendMail")
                    .header("Authorization", "Bearer $accessToken")
                    .post(json.encodeToString(bodyJson).toRequestBody(jsonMediaType))
                    .build()

                try {
                    client.newCall(req).execute().use { resp ->
                        when (resp.code) {
                            202, 200 -> SendOutcome.Accepted("Graph Accepted (${resp.code})")
                            in 400..499 -> {
                                if (resp.code == 429) recordRateLimitCooldown(proxy, resp)
                                val err = resp.body?.string()?.take(180).orEmpty()
                                SendOutcome.Failed("Graph 拒绝 (${resp.code}): $err", retryable = resp.code == 429)
                            }
                            in 500..599 -> SendOutcome.Failed("Graph 服务错误 (${resp.code})", retryable = true)
                            else -> SendOutcome.Failed("Graph 异常响应 (${resp.code})", retryable = false)
                        }
                    }
                } catch (e: IOException) {
                    // Network timeout/drop during POST /sendMail might still have been accepted by Microsoft
                    SendOutcome.Unknown("Graph 发信请求超时或中断，请确认已发送文件夹后再决定是否重发 (${e.message ?: "EOF"})")
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            SendOutcome.Failed(e.message ?: "Graph 发送被限流或中断", retryable = true)
        }
    }

    private fun recordRateLimitCooldown(proxy: ProxyConfig, resp: okhttp3.Response) {
        val retryAfterSec = resp.header("Retry-After")?.trim()?.toLongOrNull()
        val cooldownMs = parseRetryAfterMs(retryAfterSec)
        rateLimiter.recordCooldown(proxy.bucketIdentity, graphHost, cooldownMs)
    }

    internal fun parseRetryAfterMs(retryAfterSeconds: Long?): Long {
        val sec = retryAfterSeconds?.coerceIn(5L, 300L) ?: 30L
        return sec * 1000L
    }

    private fun stableUidFromGraphId(id: String): Long {
        var h = 1125899906842597L
        for (ch in id) {
            h = 31L * h + ch.code
        }
        return abs(h and 0x7FFF_FFFF_FFFF_FFFFL).coerceAtLeast(1L)
    }

    private fun mapFolderSegment(remoteName: String): String = when (remoteName.lowercase()) {
        "inbox" -> "inbox"
        "sent", "sentitems" -> "sentitems"
        "drafts" -> "drafts"
        "junk", "junkemail" -> "junkemail"
        "trash", "deleteditems" -> "deleteditems"
        "archive" -> "archive"
        else -> remoteName
    }

    private fun mapWellKnownFolderName(role: FolderRole, id: String): String = when (role) {
        FolderRole.INBOX -> "INBOX"
        FolderRole.SENT -> "sentitems"
        FolderRole.DRAFTS -> "drafts"
        FolderRole.JUNK -> "junkemail"
        FolderRole.TRASH -> "deleteditems"
        FolderRole.ARCHIVE -> "archive"
        FolderRole.CUSTOM -> id
    }

    private fun detectGraphRole(displayName: String): FolderRole {
        val lower = displayName.lowercase()
        return when {
            lower == "inbox" || displayName == "收件箱" -> FolderRole.INBOX
            lower in setOf("sent items", "sent") || displayName == "已发送邮件" || displayName == "已发送" -> FolderRole.SENT
            lower == "drafts" || displayName == "草稿" || displayName == "草稿箱" -> FolderRole.DRAFTS
            lower in setOf("junk email", "junk", "spam") || displayName == "垃圾邮件" -> FolderRole.JUNK
            lower in setOf("deleted items", "trash") || displayName == "已删除邮件" || displayName == "已删除" -> FolderRole.TRASH
            lower == "archive" || displayName == "存档" || displayName == "归档" -> FolderRole.ARCHIVE
            else -> FolderRole.CUSTOM
        }
    }

    private fun parseIsoDate(iso: String?): Long {
        if (iso.isNullOrBlank()) return System.currentTimeMillis()
        return runCatching { Instant.parse(iso).toEpochMilli() }.getOrDefault(System.currentTimeMillis())
    }

    private fun enc(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8.name())

    companion object {
        const val DEFAULT_GRAPH_BASE_URL = "https://graph.microsoft.com/v1.0"
        const val MAX_GRAPH_INLINE_ATTACHMENT_BYTES = 3L * 1024 * 1024
    }
}
