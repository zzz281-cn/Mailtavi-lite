package com.zmail.core.network

import com.zmail.core.model.AccountCredentials
import com.zmail.core.model.ProxyConfig
import com.zmail.core.model.ProxyType
import com.zmail.core.model.TokenRefreshOutcome
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.security.KeyStore
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManagerFactory
import kotlin.concurrent.thread

class ProxyTransportTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun proxyIdentityAndErrorsOmitCredentials() {
        val proxy = ProxyConfig.parse("https://fixture:p+a%20b@example.invalid")
        assertEquals(ProxyType.HTTPS, proxy.type)
        assertEquals(443, proxy.port)
        assertEquals("p+a b", proxy.password)
        assertEquals(8080, ProxyConfig.parse("http://example.invalid").port)
        assertNotEquals(proxy.bucketIdentity, ProxyConfig.parse("http://example.invalid:443").bucketIdentity)
        val bad = runCatching { ProxyConfig.parse("https://fixture:private@host with space") }.exceptionOrNull()!!
        listOf(bad.stackTraceToString(), proxy.toString(),
            AccountCredentials("fixture@example.invalid", "private", "private", "private").toString(),
            TokenRefreshOutcome("private", "private", true, 60).toString()
        ).forEach { assertFalse("fixture" in it || "private" in it || "p+a" in it) }
    }

    // A throwaway certificate is trusted only by this test's client. No device or system trust changes.
    private fun loopbackTls(): SSLContext {
        val file = File(temp.root, "proxy-test.p12")
        val pass = "local-fixture"
        val tool = File(System.getProperty("java.home"), "bin/keytool" +
            if (File.separatorChar == '\\') ".exe" else "")
        val process = ProcessBuilder(
            tool.path, "-genkeypair", "-alias", "loopback", "-keyalg", "EC", "-groupname", "secp256r1",
            "-validity", "2", "-dname", "CN=proxy.example.invalid", "-ext", "SAN=IP:127.0.0.1",
            "-keystore", file.path, "-storetype", "PKCS12", "-storepass", pass, "-noprompt"
        ).redirectErrorStream(true).start()
        try {
            check(process.waitFor(20, TimeUnit.SECONDS))
            check(process.exitValue() == 0) { process.inputStream.bufferedReader().readText() }
        } finally {
            process.destroy()
        }
        val keys = KeyStore.getInstance("PKCS12")
        file.inputStream().use { keys.load(it, pass.toCharArray()) }
        val km = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        km.init(keys, pass.toCharArray())
        val tm = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        tm.init(keys)
        return SSLContext.getInstance("TLS").apply { init(km.keyManagers, tm.trustManagers, null) }
    }

    @Test fun verifiedProxySeesConnectOnlyAfterSuccessfulTls() {
        val tls = loopbackTls()
        val trusted = RoutedSocketFactory(3000, 5000) { tls.socketFactory }

        fun visit(host: String, client: RoutedSocketFactory, shouldConnect: Boolean) {
            tls.serverSocketFactory.createServerSocket(0, 2, InetAddress.getByName(host)).use { server ->
                server.soTimeout = 6000
                val observed = FutureTask {
                    (server.accept() as SSLSocket).use { peer ->
                        peer.soTimeout = 5000
                        val headers = mutableListOf<String>()
                        try {
                            peer.startHandshake()
                            val reader = peer.inputStream.bufferedReader()
                            while (true) {
                                val line = reader.readLine() ?: break
                                if (line.isEmpty()) break
                                headers += line
                            }
                            peer.outputStream.write("HTTP/1.1 200 OK\r\n\r\n* OK ready\r\n".toByteArray())
                        } catch (e: IOException) {
                            if (shouldConnect) throw e
                        }
                        headers
                    }
                }
                thread(isDaemon = true) { observed.run() }
                val proxy = ProxyConfig.parse("https://demo:fixture@$host:" + server.localPort)
                val opened = runCatching { client.openTcp("mail.example.invalid", 993, proxy) }
                val stream = opened.getOrNull()
                try {
                    if (shouldConnect) {
                        assertEquals("* OK ready", opened.getOrThrow().source.readUtf8LineStrict())
                        assertFalse(stream!!.isDirectLoopback("127.0.0.1", proxy))
                    } else {
                        assertTrue(opened.exceptionOrNull() is ProxyConnectionException)
                    }
                    val sent = observed.get(7, TimeUnit.SECONDS)
                    if (shouldConnect) {
                        assertEquals("CONNECT mail.example.invalid:993 HTTP/1.1", sent.first())
                        assertTrue(sent.any { it.startsWith("Proxy-Authorization: Basic ") })
                    } else {
                        assertTrue(sent.isEmpty())
                    }
                } finally {
                    stream?.closeQuietly()
                }
            }
        }
        visit("127.0.0.1", trusted, true)
        visit("localhost", trusted, false)
        visit("127.0.0.1", RoutedSocketFactory(3000, 5000), false)
    }

    @Test fun httpsProxyNeverSendsAPlaintextConnectEvenIfHandshakeFails() {
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 4000
            val firstByte = FutureTask { server.accept().use { it.inputStream.read() } }
            thread(isDaemon = true) { firstByte.run() }
            val proxy = ProxyConfig.parse("https://demo:fixture@127.0.0.1:" + server.localPort)
            val result = runCatching { RoutedSocketFactory(3000, 3000).openTcp("mail.example.invalid", 993, proxy) }
            assertTrue(result.exceptionOrNull() is ProxyConnectionException)
            assertEquals(0x16, firstByte.get(5, TimeUnit.SECONDS)) // TLS handshake record
        }
    }
}
