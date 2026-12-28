package com.zmail.core.imap

import com.zmail.core.model.ProxyConfig
import com.zmail.core.network.RoutedSocketFactory
import org.junit.Assert.*
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class PreviewBatchTest {
    @Test fun outOfOrderPreviewsAreBatchedAndMappedByRequestedUid() {
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 4000
            val fetches = mutableListOf<String>()
            val task = FutureTask {
                server.accept().use { socket ->
                    socket.soTimeout = 4000
                    val input = socket.getInputStream().bufferedReader()
                    fun send(line: String) = socket.getOutputStream().write((line + "\r\n").toByteArray())
                    send("* OK test")
                    while (true) {
                        val line = input.readLine() ?: break
                        val tag = line.substringBefore(' ')
                        val command = line.substringAfter(' ')
                        when {
                            command == "CAPABILITY" -> send("* CAPABILITY IMAP4rev1")
                            command.startsWith("UID FETCH ") -> {
                                fetches.add(command)
                                for (uid in listOf(99, 1, 3, 2)) {
                                    val text = "message-$uid"
                                    send("* 1 FETCH (UID $uid BODY[]<0> {${text.length}}")
                                    send("$text)")
                                }
                            }
                            command == "LOGOUT" -> { send("$tag OK done"); break }
                        }
                        send("$tag OK done")
                    }
                }
            }
            thread(isDaemon = true) { task.run() }
            ImapClient(RoutedSocketFactory(3000, 4000)).use { client ->
                client.connect("127.0.0.1", server.localPort, false, ProxyConfig.DIRECT)
                val parts = client.fetchMessagePrefixes(listOf(3, 2, 1, 1))
                assertEquals(setOf(1L, 2L, 3L), parts.keys)
                for ((uid, body) in parts) assertEquals("message-$uid", body.decodeToString())
                client.logoutQuietly()
            }
            task.get(5, TimeUnit.SECONDS)
            assertEquals(listOf("UID FETCH 3,2,1 (UID BODY.PEEK[]<0.16384>)"), fetches)
        }
    }
}
