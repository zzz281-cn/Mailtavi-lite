package com.zmail.core.smtp

import com.zmail.core.model.AccountCredentials
import com.zmail.core.model.MailAccount
import com.zmail.core.model.ProxyConfig
import com.zmail.core.model.SendOutcome
import com.zmail.core.network.BucketedRateLimiter
import com.zmail.core.network.RoutedSocketFactory
import com.zmail.core.network.RoutedStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okio.BufferedSink
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.util.Base64

/**
 * Pure-Kotlin SMTP client routed strictly through RoutedSocketFactory (fail-closed proxy)
 * and BucketedRateLimiter.
 *
 * Critical safety guarantee: once the DATA terminator (`\r\n.\r\n`) is flushed onto the socket,
 * any subsequent network drop, EOF, or timeout returns `SendOutcome.Unknown` so the outbox
 * NEVER blindly resends a message the server may already have accepted.
 */
class SmtpClient(
    private val socketFactory: RoutedSocketFactory = RoutedSocketFactory(),
    private val rateLimiter: BucketedRateLimiter = BucketedRateLimiter()
) {
    suspend fun send(
        account: MailAccount,
        credentials: AccountCredentials,
        effectiveProxy: ProxyConfig,
        recipients: List<String>,
        mimeBytes: ByteArray
    ): SendOutcome = sendStream(account, credentials, effectiveProxy, recipients) { mimeBytes.inputStream() }

    suspend fun sendFile(
        account: MailAccount,
        credentials: AccountCredentials,
        effectiveProxy: ProxyConfig,
        recipients: List<String>,
        file: File
    ): SendOutcome = sendStream(account, credentials, effectiveProxy, recipients) { file.inputStream() }

    private suspend fun sendStream(
        account: MailAccount,
        credentials: AccountCredentials,
        effectiveProxy: ProxyConfig,
        recipients: List<String>,
        open: () -> InputStream
    ): SendOutcome = withContext(Dispatchers.IO) {
        if (account.smtpHost.isBlank()) {
            return@withContext SendOutcome.Failed("未配置 SMTP 服务器", retryable = false)
        }
        if (recipients.isEmpty()) {
            return@withContext SendOutcome.Failed("收件人列表为空", retryable = false)
        }

        try {
            rateLimiter.withPermit(effectiveProxy.bucketIdentity, account.smtpHost) {
                open().use { sendBlocking(account, credentials, effectiveProxy, recipients, it) }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            SendOutcome.Failed(e.message ?: "SMTP 发送失败", retryable = true)
        }
    }

    internal fun sendBlocking(
        account: MailAccount,
        credentials: AccountCredentials,
        effectiveProxy: ProxyConfig,
        recipients: List<String>,
        mimeBytes: ByteArray
    ): SendOutcome = sendBlocking(account, credentials, effectiveProxy, recipients, mimeBytes.inputStream())

    private fun sendBlocking(
        account: MailAccount,
        credentials: AccountCredentials,
        effectiveProxy: ProxyConfig,
        recipients: List<String>,
        input: InputStream
    ): SendOutcome {
        if (!validEnvelope(account.email) || recipients.any { !validEnvelope(it) }) {
            return SendOutcome.Failed("发件人或收件人地址无效", retryable = false)
        }
        var dataTerminatorSent = false
        try {
            return authenticated<SendOutcome>(account, credentials, effectiveProxy, reject = { it }) { current ->
                val mailFromResp = sendCommand(current, "MAIL FROM:<${account.email}>")
                if (mailFromResp.code !in 200..299) {
                    return@authenticated SendOutcome.Failed("MAIL FROM 失败: ${mailFromResp.raw}", retryable = mailFromResp.code in 400..499)
                }

                for (rcpt in recipients) {
                    val rcptResp = sendCommand(current, "RCPT TO:<${rcpt.trim()}>")
                    if (rcptResp.code !in 200..299) {
                        return@authenticated SendOutcome.Failed("收件人被拒绝 ($rcpt): ${rcptResp.raw}", retryable = rcptResp.code in 400..499)
                    }
                }

                val dataResp = sendCommand(current, "DATA")
                if (dataResp.code !in 300..399) {
                    return@authenticated SendOutcome.Failed("DATA 命令被拒绝: ${dataResp.raw}", retryable = dataResp.code in 400..499)
                }

                writeSmtpData(input, current.sink)
                dataTerminatorSent = true
                current.sink.writeUtf8(".\r\n")
                current.sink.flush()

                val finalResp = readReply(current)
                runCatching { sendCommand(current, "QUIT") }

                when (finalResp.code) {
                    in 200..299 -> SendOutcome.Accepted(finalResp.raw)
                    in 400..499 -> SendOutcome.Failed("服务器暂时拒绝: ${finalResp.raw}", retryable = true)
                    else -> SendOutcome.Failed("服务器永久拒绝: ${finalResp.raw}", retryable = false)
                }
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            return if (dataTerminatorSent) {
                val rawDetail = e.message?.trim().orEmpty()
                val detail = if (
                    rawDetail.isEmpty() ||
                    rawDetail.contains("limit=", ignoreCase = true) ||
                    rawDetail.contains("content=", ignoreCase = true) ||
                    rawDetail.contains("unexpected end of stream", ignoreCase = true) ||
                    rawDetail.contains("unexpected eof", ignoreCase = true)
                ) {
                    "连接提前断开"
                } else {
                    rawDetail
                }
                SendOutcome.Unknown("连接在投递确认前中断，邮件可能已被服务器接收，请人工核实后再决定是否重发 ($detail)")
            } else {
                SendOutcome.Failed("SMTP 网络错误: ${e.message ?: e.javaClass.simpleName}", retryable = true)
            }
        }
    }

    /** The connection test and actual submission must use the same TLS and authentication policy. */
    private inline fun <T> authenticated(
        account: MailAccount,
        credentials: AccountCredentials,
        effectiveProxy: ProxyConfig,
        reject: (SendOutcome.Failed) -> T,
        ready: (RoutedStream) -> T
    ): T {
        var stream: RoutedStream? = null
        try {
            var current = socketFactory.openTcp(
                targetHost = account.smtpHost,
                targetPort = account.smtpPort,
                proxy = effectiveProxy,
                useImplicitTls = account.smtpUseTls
            )
            stream = current

            val greeting = readReply(current)
            if (greeting.code !in 200..299) {
                return reject(SendOutcome.Failed("SMTP 握手失败: ${greeting.raw}", retryable = greeting.code in 400..499))
            }

            var ehlo = sendCommand(current, "EHLO zmail.local")
            if (ehlo.code !in 200..299) {
                ehlo = sendCommand(current, "HELO zmail.local")
                if (ehlo.code !in 200..299) {
                    return reject(SendOutcome.Failed("EHLO 失败: ${ehlo.raw}", retryable = ehlo.code in 400..499))
                }
            }

            if (!account.smtpUseTls) {
                if (ehlo.containsCapability("STARTTLS")) {
                    val tlsResp = sendCommand(current, "STARTTLS")
                    if (tlsResp.code != 220) {
                        return reject(SendOutcome.Failed("STARTTLS 被拒绝: ${tlsResp.raw}", retryable = false))
                    }
                    current = current.upgradeToTls(account.smtpHost, account.smtpPort)
                    stream = current
                    ehlo = sendCommand(current, "EHLO zmail.local")
                    if (ehlo.code !in 200..299) {
                        return reject(SendOutcome.Failed("TLS 后 EHLO 失败: ${ehlo.raw}", retryable = ehlo.code in 400..499))
                    }
                } else if (!current.isDirectLoopback(account.smtpHost, effectiveProxy)) {
                    return reject(SendOutcome.Failed("SMTP 服务器不支持 STARTTLS，已拒绝明文认证", retryable = false))
                }
            }

            val authOutcome = authenticate(current, ehlo, credentials)
            if (authOutcome != null) return reject(authOutcome)
            return ready(current)
        } finally {
            stream?.closeQuietly()
        }
    }

    suspend fun verifyAuth(
        account: MailAccount,
        credentials: AccountCredentials,
        effectiveProxy: ProxyConfig
    ): Result<String> = withContext(Dispatchers.IO) {
        if (account.smtpHost.isBlank()) {
            return@withContext Result.failure(IOException("未配置 SMTP 服务器"))
        }
        try {
            rateLimiter.withPermit(effectiveProxy.bucketIdentity, account.smtpHost) {
                authenticated<Result<String>>(account, credentials, effectiveProxy,
                    reject = { Result.failure(IOException(it.reason)) }
                ) { current ->
                    runCatching { sendCommand(current, "QUIT") }
                    Result.success("SMTP 认证成功")
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(IOException(e.message ?: "SMTP 连接失败", e))
        }
    }

    private fun authenticate(
        stream: RoutedStream,
        ehlo: SmtpReply,
        credentials: AccountCredentials
    ): SendOutcome.Failed? {
        val resp = if (!credentials.accessToken.isNullOrBlank()) {
            if (!ehlo.containsCapability("XOAUTH2")) {
                return SendOutcome.Failed("SMTP 服务器不支持 OAuth 登录", retryable = false)
            }
            val sasl = "user=${credentials.email}\u0001auth=Bearer ${credentials.accessToken}\u0001\u0001"
            val token = Base64.getEncoder().encodeToString(sasl.toByteArray(StandardCharsets.UTF_8))
            val firstResp = sendCommand(stream, "AUTH XOAUTH2 $token")
            if (firstResp.code == 334) {
                // Acknowledge XOAUTH2 error challenge to receive final 535/454 status
                sendCommand(stream, "")
            } else {
                firstResp
            }
        } else {
            val password = credentials.password
                ?: return SendOutcome.Failed("缺少 SMTP 密码/授权码或 OAuth 令牌", retryable = false)
            if (ehlo.containsCapability("PLAIN") || !ehlo.containsCapability("LOGIN")) {
                val sasl = "\u0000${credentials.email}\u0000$password"
                val token = Base64.getEncoder().encodeToString(sasl.toByteArray(StandardCharsets.UTF_8))
                val plainResp = sendCommand(stream, "AUTH PLAIN $token")
                if (plainResp.code !in 200..299 && ehlo.containsCapability("LOGIN")) {
                    authenticateLogin(stream, credentials.email, password)
                        ?: return SendOutcome.Failed("SMTP 认证失败: ${plainResp.raw}", retryable = false)
                } else {
                    plainResp
                }
            } else {
                authenticateLogin(stream, credentials.email, password)
                    ?: return SendOutcome.Failed("AUTH LOGIN 被拒绝", retryable = false)
            }
        }

        if (resp.code !in 200..299) {
            return SendOutcome.Failed("SMTP 认证失败: ${resp.code}", retryable = resp.code in 400..499)
        }
        return null
    }

    private fun authenticateLogin(
        stream: RoutedStream,
        email: String,
        password: String
    ): SmtpReply? {
        val start = sendCommand(stream, "AUTH LOGIN")
        if (start.code !in 300..399) return start
        val uResp = sendCommand(
            stream,
            Base64.getEncoder().encodeToString(email.toByteArray(StandardCharsets.UTF_8))
        )
        if (uResp.code !in 300..399) return uResp
        return sendCommand(
            stream,
            Base64.getEncoder().encodeToString(password.toByteArray(StandardCharsets.UTF_8))
        )
    }

    private fun sendCommand(stream: RoutedStream, command: String): SmtpReply {
        stream.sink.writeUtf8("$command\r\n")
        stream.sink.flush()
        return readReply(stream)
    }

    private fun readReply(stream: RoutedStream): SmtpReply {
        val lines = mutableListOf<String>()
        var code = 0
        while (true) {
            val line = stream.source.readUtf8LineStrict(64 * 1024)
            lines += line
            val status = line.take(3).toIntOrNull()
            if (line.length < 3 || status == null || status !in 200..599 ||
                (code != 0 && status != code) || lines.size > 100
            ) throw IOException("SMTP 响应格式异常")
            code = status
            if (line.length == 3 || line[3] == ' ') break
            if (line[3] != '-') throw IOException("SMTP 响应格式异常")
        }
        return SmtpReply(code, lines)
    }

    private fun validEnvelope(address: String): Boolean =
        '@' in address && address.none { it.isISOControl() || it == '<' || it == '>' }

    /** Normalize line endings and dot-stuff in one pass, even when CRLF spans buffers. */
    internal fun writeSmtpData(input: InputStream, sink: BufferedSink) {
        val bytes = ByteArray(8192)
        var atLineStart = true
        var previousCr = false
        while (true) {
            val size = input.read(bytes)
            if (size < 0) break
            var start = 0
            for (i in 0 until size) {
                val b = bytes[i].toInt()
                if (b == '\r'.code || b == '\n'.code) {
                    if (i > start) sink.write(bytes, start, i - start)
                    if (b != '\n'.code || !previousCr) sink.writeUtf8("\r\n")
                    start = i + 1
                    atLineStart = true
                } else {
                    if (atLineStart && b == '.'.code) sink.writeByte(b)
                    atLineStart = false
                }
                previousCr = b == '\r'.code
            }
            if (size > start) sink.write(bytes, start, size - start)
        }
        if (!atLineStart) sink.writeUtf8("\r\n")
    }

    private data class SmtpReply(val code: Int, val lines: List<String>) {
        val raw: String get() = lines.lastOrNull().orEmpty()
        fun containsCapability(token: String): Boolean = lines.any { line ->
            val parts = line.drop(4).trim().uppercase().split(' ', '=', '\t')
            if (token == "STARTTLS") parts.firstOrNull() == token
            else parts.firstOrNull() == "AUTH" && token in parts
        }
    }
}
