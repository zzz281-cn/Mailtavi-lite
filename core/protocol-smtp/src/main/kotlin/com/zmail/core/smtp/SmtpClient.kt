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
import java.io.IOException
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
    ): SendOutcome = withContext(Dispatchers.IO) {
        if (account.smtpHost.isBlank()) {
            return@withContext SendOutcome.Failed("未配置 SMTP 服务器", retryable = false)
        }
        if (recipients.isEmpty()) {
            return@withContext SendOutcome.Failed("收件人列表为空", retryable = false)
        }

        try {
            rateLimiter.withPermit(effectiveProxy.bucketIdentity, account.smtpHost) {
                sendBlocking(account, credentials, effectiveProxy, recipients, mimeBytes)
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
    ): SendOutcome {
        var stream: RoutedStream? = null
        var dataTerminatorSent = false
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
                return SendOutcome.Failed("SMTP 握手失败: ${greeting.raw}", retryable = greeting.code in 400..499)
            }

            var ehlo = sendCommand(current, "EHLO zmail.local")
            if (ehlo.code !in 200..299) {
                ehlo = sendCommand(current, "HELO zmail.local")
                if (ehlo.code !in 200..299) {
                    return SendOutcome.Failed("EHLO 失败: ${ehlo.raw}", retryable = ehlo.code in 400..499)
                }
            }

            if (!account.smtpUseTls) {
                if (ehlo.containsCapability("STARTTLS")) {
                    val tlsResp = sendCommand(current, "STARTTLS")
                    if (tlsResp.code !in 200..299) {
                        return SendOutcome.Failed("STARTTLS 被拒绝: ${tlsResp.raw}", retryable = false)
                    }
                    current = current.upgradeToTls(account.smtpHost, account.smtpPort)
                    stream = current
                    ehlo = sendCommand(current, "EHLO zmail.local")
                    if (ehlo.code !in 200..299) {
                        return SendOutcome.Failed("TLS 后 EHLO 失败: ${ehlo.raw}", retryable = ehlo.code in 400..499)
                    }
                } else if (!isLoopbackHost(account.smtpHost)) {
                    return SendOutcome.Failed("SMTP 服务器不支持 STARTTLS，已拒绝明文认证", retryable = false)
                }
            }

            val authOutcome = authenticate(current, ehlo, credentials)
            if (authOutcome != null) return authOutcome

            val mailFromResp = sendCommand(current, "MAIL FROM:<${account.email}>")
            if (mailFromResp.code !in 200..299) {
                return SendOutcome.Failed("MAIL FROM 失败: ${mailFromResp.raw}", retryable = mailFromResp.code in 400..499)
            }

            for (rcpt in recipients) {
                val rcptResp = sendCommand(current, "RCPT TO:<${rcpt.trim()}>")
                if (rcptResp.code !in 200..299) {
                    return SendOutcome.Failed("收件人被拒绝 ($rcpt): ${rcptResp.raw}", retryable = rcptResp.code in 400..499)
                }
            }

            val dataResp = sendCommand(current, "DATA")
            if (dataResp.code !in 300..399) {
                return SendOutcome.Failed("DATA 命令被拒绝: ${dataResp.raw}", retryable = dataResp.code in 400..499)
            }

            val dotStuffed = applyDotStuffing(mimeBytes)
            current.sink.write(dotStuffed)
            if (!dotStuffedEndsWithCrlf(dotStuffed)) {
                current.sink.writeUtf8("\r\n")
            }
            dataTerminatorSent = true
            current.sink.writeUtf8(".\r\n")
            current.sink.flush()

            val finalResp = readReply(current)
            runCatching { sendCommand(current, "QUIT") }

            return when (finalResp.code) {
                in 200..299 -> SendOutcome.Accepted(finalResp.raw)
                in 400..499 -> SendOutcome.Failed("服务器暂时拒绝: ${finalResp.raw}", retryable = true)
                else -> SendOutcome.Failed("服务器永久拒绝: ${finalResp.raw}", retryable = false)
            }
        } catch (e: IOException) {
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
                        return@withPermit Result.failure(IOException("SMTP 握手失败: ${greeting.raw}"))
                    }

                    var ehlo = sendCommand(current, "EHLO zmail.local")
                    if (ehlo.code !in 200..299) {
                        ehlo = sendCommand(current, "HELO zmail.local")
                        if (ehlo.code !in 200..299) {
                            return@withPermit Result.failure(IOException("EHLO 失败: ${ehlo.raw}"))
                        }
                    }

                    if (!account.smtpUseTls) {
                        if (ehlo.containsCapability("STARTTLS")) {
                            val tlsResp = sendCommand(current, "STARTTLS")
                            if (tlsResp.code !in 200..299) {
                                return@withPermit Result.failure(IOException("STARTTLS 被拒绝: ${tlsResp.raw}"))
                            }
                            current = current.upgradeToTls(account.smtpHost, account.smtpPort)
                            stream = current
                            ehlo = sendCommand(current, "EHLO zmail.local")
                            if (ehlo.code !in 200..299) {
                                return@withPermit Result.failure(IOException("TLS 后 EHLO 失败: ${ehlo.raw}"))
                            }
                        } else if (!isLoopbackHost(account.smtpHost)) {
                            return@withPermit Result.failure(IOException("SMTP 服务器不支持 STARTTLS，已拒绝明文认证"))
                        }
                    }

                    val authFailure = authenticate(current, ehlo, credentials)
                    runCatching { sendCommand(current, "QUIT") }
                    if (authFailure != null) {
                        Result.failure(IOException(authFailure.reason))
                    } else {
                        Result.success("SMTP 认证成功")
                    }
                } finally {
                    stream?.closeQuietly()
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
        val resp = if (!credentials.accessToken.isNullOrBlank() && ehlo.containsCapability("XOAUTH2")) {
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
            return SendOutcome.Failed("SMTP 认证失败: ${resp.raw}", retryable = false)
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
            if (line.length >= 3) {
                code = line.substring(0, 3).toIntOrNull() ?: 0
            }
            if (line.length < 4 || line[3] != '-') break
        }
        return SmtpReply(code, lines)
    }

    internal fun applyDotStuffing(raw: ByteArray): ByteArray {
        val text = String(raw, StandardCharsets.UTF_8)
            .replace("\r\n", "\n")
            .replace("\r", "\n")
        val stuffed = text.split('\n').joinToString("\r\n") { line ->
            if (line.startsWith(".")) ".$line" else line
        }
        return stuffed.toByteArray(StandardCharsets.UTF_8)
    }

    private fun dotStuffedEndsWithCrlf(bytes: ByteArray): Boolean =
        bytes.size >= 2 && bytes[bytes.size - 2] == '\r'.code.toByte() && bytes[bytes.size - 1] == '\n'.code.toByte()

    private fun isLoopbackHost(host: String): Boolean {
        val h = host.trim().lowercase()
        return h == "127.0.0.1" || h == "localhost" || h == "::1" || h == "[::1]"
    }

    private data class SmtpReply(val code: Int, val lines: List<String>) {
        val raw: String get() = lines.lastOrNull().orEmpty()
        fun containsCapability(token: String): Boolean =
            lines.any { it.contains(token, ignoreCase = true) }
    }
}
