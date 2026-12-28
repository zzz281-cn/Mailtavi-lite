package com.zmail.core.backup

import com.zmail.core.graph.RoutedOkHttpFactory
import com.zmail.core.model.ProxyConfig
import com.zmail.core.network.RoutedSocketFactory
import com.zmail.core.network.readBoundedBytes
import com.zmail.core.network.readBoundedUtf8
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.UUID

const val MAX_BACKUP_FILE_BYTES = 65L * 1024 * 1024

/**
 * Lightweight WebDAV client routed strictly through RoutedOkHttpFactory (Fail-Closed proxy).
 * Supports writable directory test (PUT + DELETE), upload, PROPFIND listing, and GET download.
 */
class WebDavClient(
    private val socketFactory: RoutedSocketFactory = RoutedSocketFactory()
) {
    private val octetMedia = "application/octet-stream".toMediaType()
    private val xmlMedia = "application/xml; charset=utf-8".toMediaType()
    private val hrefRegex = Regex("<(?:[A-Za-z0-9_]+:)?href(?:\\s[^>]*)?>([^<]+)</(?:[A-Za-z0-9_]+:)?href>", RegexOption.IGNORE_CASE)

    suspend fun testWritable(
        dirUrl: String,
        username: String,
        password: String,
        proxy: ProxyConfig = ProxyConfig.DIRECT
    ): WebDavTestResult = withContext(Dispatchers.IO) {
        try {
            val cleanDir = normalizeDirUrl(dirUrl)
            val probeName = ".zmail_probe_${UUID.randomUUID().toString().take(8)}.tmp"
            val probeUrl = "$cleanDir/$probeName"
            val client = RoutedOkHttpFactory.getOrCreate(proxy, socketFactory)

            val putReq = Request.Builder()
                .url(probeUrl)
                .applyAuth(username, password)
                .put("ok".toRequestBody(octetMedia))
                .build()
            client.newCall(putReq).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext WebDavTestResult(false, "写入测试失败 (HTTP ${resp.code})")
                }
            }
            val delReq = Request.Builder()
                .url(probeUrl)
                .applyAuth(username, password)
                .delete()
                .build()
            runCatching { client.newCall(delReq).execute().close() }
            WebDavTestResult(true, "WebDAV 目录可写，验证成功")
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            WebDavTestResult(false, "WebDAV 连接失败: ${e.message ?: "未知错误"}")
        }
    }

    suspend fun upload(
        dirUrl: String,
        filename: String,
        bytes: ByteArray,
        username: String,
        password: String,
        proxy: ProxyConfig = ProxyConfig.DIRECT
    ): String = withContext(Dispatchers.IO) {
        val safeName = filename.substringAfterLast('/').substringAfterLast('\\')
        val encodedName = URLEncoder.encode(safeName, StandardCharsets.UTF_8.name()).replace("+", "%20")
        val targetUrl = "${normalizeDirUrl(dirUrl)}/$encodedName"
        val client = RoutedOkHttpFactory.getOrCreate(proxy, socketFactory)
        val req = Request.Builder()
            .url(targetUrl)
            .applyAuth(username, password)
            .put(bytes.toRequestBody(octetMedia))
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IOException("WebDAV 上传失败 (HTTP ${resp.code})")
            }
        }
        targetUrl
    }

    suspend fun listBackupFiles(
        dirUrl: String,
        username: String,
        password: String,
        proxy: ProxyConfig = ProxyConfig.DIRECT
    ): List<String> = withContext(Dispatchers.IO) {
        val cleanDir = normalizeDirUrl(dirUrl)
        val client = RoutedOkHttpFactory.getOrCreate(proxy, socketFactory)
        val propfindXml = """<?xml version="1.0" encoding="utf-8"?><d:propfind xmlns:d="DAV:"><d:prop><d:displayname/></d:prop></d:propfind>"""
        val req = Request.Builder()
            .url("$cleanDir/")
            .applyAuth(username, password)
            .header("Depth", "1")
            .method("PROPFIND", propfindXml.toRequestBody(xmlMedia))
            .build()

        client.newCall(req).execute().use { resp ->
            if (resp.code !in listOf(200, 207)) {
                throw IOException("WebDAV 列出备份失败 (HTTP ${resp.code})")
            }
            val body = resp.body?.source()?.readBoundedUtf8(4L * 1024 * 1024).orEmpty()
            hrefRegex.findAll(body)
                .map { match ->
                    val decoded = runCatching {
                        URLDecoder.decode(match.groupValues[1], StandardCharsets.UTF_8.name())
                    }.getOrDefault(match.groupValues[1])
                    decoded.trimEnd('/').substringAfterLast('/')
                }
                .filter { it.endsWith(".zmailbak", ignoreCase = true) }
                .distinct()
                .sortedDescending()
                .toList()
        }
    }

    suspend fun download(
        dirUrl: String,
        filename: String,
        username: String,
        password: String,
        proxy: ProxyConfig = ProxyConfig.DIRECT
    ): ByteArray = withContext(Dispatchers.IO) {
        val safeName = filename.substringAfterLast('/').substringAfterLast('\\')
        val encodedName = URLEncoder.encode(safeName, StandardCharsets.UTF_8.name()).replace("+", "%20")
        val targetUrl = "${normalizeDirUrl(dirUrl)}/$encodedName"
        val client = RoutedOkHttpFactory.getOrCreate(proxy, socketFactory)
        val req = Request.Builder()
            .url(targetUrl)
            .applyAuth(username, password)
            .get()
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IOException("WebDAV 下载失败 (HTTP ${resp.code})")
            }
            resp.body?.byteStream()?.readBoundedBytes(MAX_BACKUP_FILE_BYTES) ?: throw IOException("WebDAV 返回空内容")
        }
    }

    private fun normalizeDirUrl(raw: String): String {
        val trimmed = raw.trim().trimEnd('/')
        require(trimmed.startsWith("https://", ignoreCase = true) || trimmed.startsWith("http://", ignoreCase = true)) {
            "WebDAV URL 必须以 https:// 或 http:// 开头"
        }
        return trimmed
    }

    private fun Request.Builder.applyAuth(username: String, password: String): Request.Builder {
        if (username.isNotBlank()) {
            header("Authorization", Credentials.basic(username, password))
        }
        return this
    }
}
