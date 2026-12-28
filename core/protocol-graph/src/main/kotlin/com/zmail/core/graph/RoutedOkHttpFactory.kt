package com.zmail.core.graph

import com.zmail.core.model.ProxyConfig
import com.zmail.core.model.ProxyType
import com.zmail.core.network.RoutedSocketFactory
import okhttp3.Credentials
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.OkHttpClient
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.Socket
import java.net.SocketAddress
import java.net.URI
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory

/**
 * Builds OkHttpClient instances strictly enforcing Fail-Closed proxy routing:
 * - DIRECT: direct connection
 * - HTTP: locked HTTP proxy with Basic auth (never falls back to direct)
 * - HTTPS / SOCKS5 / SOCKS5H: the socket factory owns the tunnel and any outer TLS layer
 *   (SOCKS5H uses a placeholder DNS entry so DNS resolves remotely via ATYP=0x03).
 */
object RoutedOkHttpFactory {
    private const val MAX_POOLED_CLIENTS = 32
    private val sharedDispatcher = Dispatcher().apply {
        maxRequests = 64
        maxRequestsPerHost = 16
    }
    private val clientPoolLock = Any()
    private val clientPool = object : LinkedHashMap<ProxyConfig, OkHttpClient>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<ProxyConfig, OkHttpClient>): Boolean {
            if (size > MAX_POOLED_CLIENTS) {
                runCatching { eldest.value.connectionPool.evictAll() }
                return true
            }
            return false
        }
    }

    /**
     * Returns a pooled OkHttpClient keyed by exact ProxyConfig so connection pools and dispatchers
     * are reused across requests without cross-proxy leakage.
     */
    fun getOrCreate(
        proxy: ProxyConfig,
        socketFactory: RoutedSocketFactory = RoutedSocketFactory()
    ): OkHttpClient {
        synchronized(clientPoolLock) {
            clientPool[proxy]?.let { return it }
            val created = create(proxy, socketFactory)
            clientPool[proxy] = created
            return created
        }
    }

    fun clearPool() {
        synchronized(clientPoolLock) {
            clientPool.values.forEach { runCatching { it.connectionPool.evictAll() } }
            clientPool.clear()
        }
    }

    fun create(
        proxy: ProxyConfig,
        socketFactory: RoutedSocketFactory = RoutedSocketFactory()
    ): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .dispatcher(sharedDispatcher)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)

        when (proxy.type) {
            ProxyType.DIRECT -> Unit

            ProxyType.HTTP -> {
                val fixedProxy = Proxy(Proxy.Type.HTTP, InetSocketAddress(proxy.host, proxy.port))
                builder.proxy(fixedProxy)
                builder.proxySelector(object : ProxySelector() {
                    override fun select(uri: URI?): List<Proxy> = listOf(fixedProxy)
                    override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) = Unit
                })
                if (!proxy.username.isNullOrEmpty()) {
                    val credential = Credentials.basic(proxy.username!!, proxy.password.orEmpty())
                    builder.proxyAuthenticator { _, response ->
                        if (response.request.header("Proxy-Authorization") != null) null
                        else response.request.newBuilder().header("Proxy-Authorization", credential).build()
                    }
                }
            }

            ProxyType.SOCKS5, ProxyType.SOCKS5H, ProxyType.HTTPS -> {
                // Route through exactly one configured tunnel, even on Wi-Fi with a system proxy.
                builder.proxy(Proxy.NO_PROXY)
                builder.dns(object : Dns {
                    override fun lookup(hostname: String): List<InetAddress> =
                        if (proxy.type != ProxyType.SOCKS5) {
                            // The tunnel endpoint resolves the destination name.
                            listOf(InetAddress.getByAddress(hostname, byteArrayOf(127, 0, 0, 1)))
                        } else {
                            Dns.SYSTEM.lookup(hostname)
                        }
                })
                builder.socketFactory(TunnelSocketFactory(proxy, socketFactory))
            }
        }

        return builder.build()
    }

    private class TunnelSocketFactory(
        private val proxy: ProxyConfig,
        private val routedFactory: RoutedSocketFactory
    ) : SocketFactory() {
        override fun createSocket(): Socket = DelegatingTunnelSocket(proxy, routedFactory)

        override fun createSocket(host: String, port: Int): Socket =
            routedFactory.openTcp(host, port, proxy, useImplicitTls = false).socket

        override fun createSocket(host: String, port: Int, localHost: InetAddress?, localPort: Int): Socket =
            createSocket(host, port)

        override fun createSocket(address: InetAddress, port: Int): Socket =
            routedFactory.openTcp(address.hostName, port, proxy, useImplicitTls = false).socket

        override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress?, localPort: Int): Socket =
            createSocket(address, port)
    }

    private class DelegatingTunnelSocket(
        private val proxy: ProxyConfig,
        private val routedFactory: RoutedSocketFactory
    ) : Socket() {
        private var delegate: Socket? = null
        private var pendingSoTimeout: Int? = null
        private var pendingTcpNoDelay: Boolean? = null

        override fun connect(endpoint: SocketAddress) = connect(endpoint, 15_000)

        override fun connect(endpoint: SocketAddress, timeout: Int) {
            val inet = endpoint as? InetSocketAddress
                ?: throw IOException("不支持的 SocketAddress 类型: $endpoint")
            val host = inet.hostString ?: inet.address.hostName
            val stream = routedFactory.openTcp(
                targetHost = host,
                targetPort = inet.port,
                proxy = proxy,
                useImplicitTls = false,
                connectTimeoutOverrideMs = timeout.takeIf { it > 0 }
            )
            val sock = stream.socket
            pendingSoTimeout?.let { sock.soTimeout = it }
            pendingTcpNoDelay?.let { sock.tcpNoDelay = it }
            delegate = sock
        }

        override fun getInputStream(): InputStream = (delegate ?: throw IOException("Socket 未连接")).getInputStream()
        override fun getOutputStream(): OutputStream = (delegate ?: throw IOException("Socket 未连接")).getOutputStream()
        override fun isConnected(): Boolean = delegate?.isConnected ?: false
        override fun isClosed(): Boolean = delegate?.isClosed ?: false
        override fun close() { delegate?.close() }
        override fun setSoTimeout(timeout: Int) {
            pendingSoTimeout = timeout
            delegate?.soTimeout = timeout
        }
        override fun getSoTimeout(): Int = delegate?.soTimeout ?: pendingSoTimeout ?: 0
        override fun setTcpNoDelay(on: Boolean) {
            pendingTcpNoDelay = on
            delegate?.tcpNoDelay = on
        }
        override fun getTcpNoDelay(): Boolean = delegate?.tcpNoDelay ?: pendingTcpNoDelay ?: false
        override fun getInetAddress(): InetAddress? = delegate?.inetAddress
        override fun getPort(): Int = delegate?.port ?: 0
        override fun getLocalAddress(): InetAddress? = delegate?.localAddress
        override fun getLocalPort(): Int = delegate?.localPort ?: 0
    }
}
