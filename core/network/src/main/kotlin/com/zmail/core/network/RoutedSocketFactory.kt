package com.zmail.core.network

import com.zmail.core.model.ProxyConfig
import com.zmail.core.model.ProxyType
import okio.BufferedSink
import okio.BufferedSource
import okio.buffer
import okio.sink
import okio.source
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

class ProxyConnectionException(message: String, cause: Throwable? = null) : IOException(message, cause)

data class RoutedStream(
    val socket: Socket,
    val source: BufferedSource,
    val sink: BufferedSink
) {
    /** Only direct, verified loopback sockets may serve a local test mailbox without TLS. */
    fun isDirectLoopback(host: String, proxy: ProxyConfig): Boolean =
        proxy.type == ProxyType.DIRECT && socket.inetAddress?.isLoopbackAddress == true &&
            host.lowercase() in setOf("localhost", "127.0.0.1", "::1", "[::1]")

    fun upgradeToTls(
        host: String,
        port: Int,
        pinnedSha256: String? = null
    ): RoutedStream {
        val sslFactory = SSLSocketFactory.getDefault() as SSLSocketFactory
        val sslSocket = sslFactory.createSocket(socket, host, port, true) as SSLSocket
        configureTlsSocket(sslSocket, host, pinnedSha256)
        return RoutedStream(
            socket = sslSocket,
            source = sslSocket.inputStream.source().buffer(),
            sink = sslSocket.outputStream.sink().buffer()
        )
    }

    fun closeQuietly() {
        runCatching { socket.close() }
    }
}

/** Enable JSSE certificate-chain and peer-name verification before any credentials are sent. */
private fun SSLSocket.startVerifiedHandshake() {
    sslParameters = sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
    startHandshake()
}

internal fun configureTlsSocket(
    sslSocket: SSLSocket,
    host: String,
    pinnedSha256: String?
) {
    sslSocket.startVerifiedHandshake()

    val hostnameVerifier: HostnameVerifier = HttpsURLConnection.getDefaultHostnameVerifier()
    if (!hostnameVerifier.verify(host, sslSocket.session)) {
        sslSocket.close()
        throw IOException("TLS 主机名校验失败: $host")
    }

    if (!pinnedSha256.isNullOrBlank()) {
        val cert = sslSocket.session.peerCertificates.firstOrNull()
            ?: throw IOException("服务端未提供 TLS 证书")
        val digest = MessageDigest.getInstance("SHA-256").digest(cert.encoded)
        val actualHex = digest.joinToString("") { "%02x".format(it) }
        if (!actualHex.equals(pinnedSha256.replace(":", ""), ignoreCase = true)) {
            sslSocket.close()
            throw IOException("TLS 证书指纹不匹配")
        }
    }
}

/**
 * Fail-closed routed socket factory.
 * - DIRECT connects straight to target host.
 * - SOCKS5H / SOCKS5 connects via RFC 1928 handshake (SOCKS5H passes domain ATYP=0x03 so DNS never leaks locally).
 * - HTTP and HTTPS use CONNECT. HTTPS authenticates the proxy itself before CONNECT.
 * When a proxy is configured and fails, it throws ProxyConnectionException and NEVER falls back to direct.
 */
class RoutedSocketFactory internal constructor(
    private val connectTimeoutMs: Int,
    private val readTimeoutMs: Int,
    private val proxyTls: () -> SSLSocketFactory
) {
    constructor(connectTimeoutMs: Int = 15_000, readTimeoutMs: Int = 30_000) :
        this(connectTimeoutMs, readTimeoutMs, { SSLSocketFactory.getDefault() as SSLSocketFactory })

    fun openTcp(
        targetHost: String,
        targetPort: Int,
        proxy: ProxyConfig,
        useImplicitTls: Boolean = false,
        pinnedSha256: String? = null,
        connectTimeoutOverrideMs: Int? = null
    ): RoutedStream {
        require(targetHost.isNotBlank() && targetHost.none { it.isWhitespace() || it.isISOControl() }) {
            "邮件服务器地址无效"
        }
        require(targetPort in 1..65535) { "服务器端口无效" }
        val effectiveConnectTimeout = connectTimeoutOverrideMs?.takeIf { it > 0 } ?: connectTimeoutMs
        val tcpSocket = when (proxy.type) {
            ProxyType.DIRECT -> {
                val socket = Socket()
                try {
                    socket.soTimeout = readTimeoutMs
                    socket.connect(InetSocketAddress(targetHost, targetPort), effectiveConnectTimeout)
                    socket
                } catch (failure: Exception) {
                    runCatching { socket.close() }
                    throw failure
                }
            }

            ProxyType.SOCKS5, ProxyType.SOCKS5H -> {
                connectViaSocks5(targetHost, targetPort, proxy, effectiveConnectTimeout)
            }

            ProxyType.HTTP, ProxyType.HTTPS -> {
                connectViaHttpTunnel(targetHost, targetPort, proxy, effectiveConnectTimeout)
            }
        }

        return try {
            if (!useImplicitTls) {
                return RoutedStream(
                    socket = tcpSocket,
                    source = tcpSocket.inputStream.source().buffer(),
                    sink = tcpSocket.outputStream.sink().buffer()
                )
            }
            val sslFactory = SSLSocketFactory.getDefault() as SSLSocketFactory
            val sslSocket = sslFactory.createSocket(tcpSocket, targetHost, targetPort, true) as SSLSocket
            sslSocket.soTimeout = readTimeoutMs
            configureTlsSocket(sslSocket, targetHost, pinnedSha256)
            RoutedStream(
                socket = sslSocket,
                source = sslSocket.inputStream.source().buffer(),
                sink = sslSocket.outputStream.sink().buffer()
            )
        } catch (e: Exception) {
            runCatching { tcpSocket.close() }
            throw e
        }
    }

    private fun connectViaSocks5(
        targetHost: String,
        targetPort: Int,
        proxy: ProxyConfig,
        effectiveConnectTimeoutMs: Int
    ): Socket {
        val socket = Socket()
        try {
            socket.soTimeout = readTimeoutMs
            socket.connect(InetSocketAddress(proxy.host, proxy.port), effectiveConnectTimeoutMs)
            val input = socket.inputStream
            val output = socket.outputStream

            val hasAuth = !proxy.username.isNullOrEmpty()
            val methods = if (hasAuth) byteArrayOf(0x05, 0x02, 0x00, 0x02) else byteArrayOf(0x05, 0x01, 0x00)
            output.write(methods)
            output.flush()

            val greeting = ByteArray(2)
            readExact(input, greeting)
            if (greeting[0] != 0x05.toByte()) {
                throw ProxyConnectionException("SOCKS5 代理握手版本异常: ${proxy.bucketIdentity}")
            }

            when (greeting[1].toInt() and 0xFF) {
                0x00 -> Unit
                0x02 -> {
                    val userBytes = (proxy.username ?: "").toByteArray(StandardCharsets.UTF_8)
                    val passBytes = (proxy.password ?: "").toByteArray(StandardCharsets.UTF_8)
                    if (userBytes.size > 255 || passBytes.size > 255) {
                        throw ProxyConnectionException("SOCKS5 用户名或密码过长")
                    }
                    val authPacket = ByteArray(3 + userBytes.size + passBytes.size)
                    authPacket[0] = 0x01
                    authPacket[1] = userBytes.size.toByte()
                    System.arraycopy(userBytes, 0, authPacket, 2, userBytes.size)
                    authPacket[2 + userBytes.size] = passBytes.size.toByte()
                    System.arraycopy(passBytes, 0, authPacket, 3 + userBytes.size, passBytes.size)
                    output.write(authPacket)
                    output.flush()

                    val authResp = ByteArray(2)
                    readExact(input, authResp)
                    if (authResp[1] != 0x00.toByte()) {
                        throw ProxyConnectionException("SOCKS5 代理认证失败: ${proxy.bucketIdentity}")
                    }
                }
                else -> throw ProxyConnectionException("SOCKS5 代理不支持可用的认证方式: ${proxy.bucketIdentity}")
            }

            val addrBytes: ByteArray
            val atyp: Byte
            if (proxy.type == ProxyType.SOCKS5H) {
                val hostBytes = targetHost.toByteArray(StandardCharsets.UTF_8)
                if (hostBytes.size > 255) throw ProxyConnectionException("目标主机名过长")
                atyp = 0x03
                addrBytes = ByteArray(1 + hostBytes.size)
                addrBytes[0] = hostBytes.size.toByte()
                System.arraycopy(hostBytes, 0, addrBytes, 1, hostBytes.size)
            } else {
                val resolved = InetAddress.getByName(targetHost).address
                atyp = if (resolved.size == 4) 0x01 else 0x04
                addrBytes = resolved
            }

            val req = ByteArray(4 + addrBytes.size + 2)
            req[0] = 0x05
            req[1] = 0x01 // CONNECT
            req[2] = 0x00
            req[3] = atyp
            System.arraycopy(addrBytes, 0, req, 4, addrBytes.size)
            req[4 + addrBytes.size] = ((targetPort ushr 8) and 0xFF).toByte()
            req[5 + addrBytes.size] = (targetPort and 0xFF).toByte()
            output.write(req)
            output.flush()

            val respHeader = ByteArray(4)
            readExact(input, respHeader)
            if (respHeader[0] != 0x05.toByte() || respHeader[1] != 0x00.toByte()) {
                throw ProxyConnectionException("SOCKS5 连接目标失败 (code=${respHeader[1].toInt() and 0xFF})")
            }

            val skipLen = when (respHeader[3].toInt() and 0xFF) {
                0x01 -> 4 + 2
                0x04 -> 16 + 2
                0x03 -> {
                    val lenByte = ByteArray(1)
                    readExact(input, lenByte)
                    (lenByte[0].toInt() and 0xFF) + 2
                }
                else -> throw ProxyConnectionException("SOCKS5 响应地址类型未知")
            }
            readExact(input, ByteArray(skipLen))
            return socket
        } catch (e: ProxyConnectionException) {
            runCatching { socket.close() }
            throw e
        } catch (e: Exception) {
            runCatching { socket.close() }
            throw ProxyConnectionException("SOCKS5 代理连接失败 (${proxy.bucketIdentity}): ${e.message}", e)
        }
    }

    private fun connectViaHttpTunnel(
        targetHost: String,
        targetPort: Int,
        proxy: ProxyConfig,
        effectiveConnectTimeoutMs: Int
    ): Socket {
        var socket = Socket()
        try {
            socket.soTimeout = readTimeoutMs
            socket.connect(InetSocketAddress(proxy.host, proxy.port), effectiveConnectTimeoutMs)
            if (proxy.type == ProxyType.HTTPS) {
                val tls = proxyTls().createSocket(socket, proxy.host, proxy.port, true) as SSLSocket
                socket = tls
                tls.soTimeout = readTimeoutMs
                tls.startVerifiedHandshake()
            }
            val out = socket.outputStream
            val input = socket.inputStream
            val host = if (':' in targetHost && !targetHost.startsWith('[')) "[$targetHost]" else targetHost
            val reqBuilder = StringBuilder()
                .append("CONNECT $host:$targetPort HTTP/1.1\r\n")
                .append("Host: $host:$targetPort\r\n")
            if (!proxy.username.isNullOrEmpty()) {
                val creds = "${proxy.username}:${proxy.password.orEmpty()}"
                val token = Base64.getEncoder().encodeToString(creds.toByteArray(StandardCharsets.UTF_8))
                reqBuilder.append("Proxy-Authorization: Basic ").append(token).append("\r\n")
            }
            reqBuilder.append("\r\n")
            out.write(reqBuilder.toString().toByteArray(StandardCharsets.ISO_8859_1))
            out.flush()

            // Read headers byte-by-byte directly from socket.inputStream so NO pipelined bytes
            // after `\r\n\r\n` are ever buffered and discarded by a temporary BufferedSource.
            val headerBytes = java.io.ByteArrayOutputStream(256)
            var matched = 0
            while (true) {
                val b = input.read()
                if (b < 0) throw ProxyConnectionException("HTTP 代理在响应头结束前断开 (EOF)")
                if (headerBytes.size() >= 16 * 1024) {
                    throw ProxyConnectionException("HTTP 代理响应头过大")
                }
                headerBytes.write(b)
                matched = when {
                    matched == 0 && b == '\r'.code -> 1
                    matched == 1 && b == '\n'.code -> 2
                    matched == 2 && b == '\r'.code -> 3
                    matched == 3 && b == '\n'.code -> 4
                    b == '\r'.code -> 1
                    else -> 0
                }
                if (matched == 4) break
            }
            val statusLine = headerBytes.toString(StandardCharsets.ISO_8859_1.name())
                .lineSequence()
                .firstOrNull()
                .orEmpty()
            val code = statusLine.split(' ').getOrNull(1)?.toIntOrNull() ?: 0
            if (code !in 200..299) {
                throw ProxyConnectionException("代理隧道建立失败（HTTP $code）")
            }
            return socket
        } catch (e: ProxyConnectionException) {
            runCatching { socket.close() }
            throw e
        } catch (e: Exception) {
            runCatching { socket.close() }
            throw ProxyConnectionException("代理连接失败 (${proxy.bucketIdentity}): ${e.message}", e)
        }
    }

    private fun readExact(input: java.io.InputStream, buf: ByteArray) {
        var offset = 0
        while (offset < buf.size) {
            val read = input.read(buf, offset, buf.size - offset)
            if (read < 0) throw ProxyConnectionException("代理连接提前断开 (EOF)")
            offset += read
        }
    }
}
