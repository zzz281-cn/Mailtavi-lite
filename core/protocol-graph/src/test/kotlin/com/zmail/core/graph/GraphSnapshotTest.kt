package com.zmail.core.graph

import com.zmail.core.model.ProxyConfig
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class GraphSnapshotTest {
    private fun withGraph(
        replies: (String) -> List<String>,
        check: suspend (OutlookGraphClient) -> Unit
    ) {
        ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { server ->
            val base = "http://127.0.0.1:${server.localPort}"
            server.soTimeout = 5000
            val task = FutureTask {
                for (body in replies(base)) server.accept().use { socket ->
                    socket.soTimeout = 5000
                    val input = socket.getInputStream().bufferedReader()
                    while (!input.readLine().isNullOrEmpty()) { /* headers */ }
                    val response = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n" +
                        "Content-Length: ${body.toByteArray().size}\r\nConnection: close\r\n\r\n$body"
                    socket.getOutputStream().write(response.toByteArray())
                }
            }
            thread(isDaemon = true) { task.run() }
            runBlocking { check(OutlookGraphClient(graphBaseUrl = base)) }
            task.get(5, TimeUnit.SECONDS)
        }
    }

    @Test fun graphHttpsProxyNegotiatesTlsBeforeAnyHttpRequest() {
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 5000
            val firstByte = FutureTask { server.accept().use { it.inputStream.read() } }
            thread(isDaemon = true) { firstByte.run() }
            val proxy = ProxyConfig.parse("https://demo:fixture@127.0.0.1:${server.localPort}")
            val client = RoutedOkHttpFactory.create(proxy)
            val request = okhttp3.Request.Builder().url("https://mail.example.invalid/test").build()
            assertTrue(runCatching { client.newCall(request).execute().close() }.isFailure)
            assertEquals(0x16, firstByte.get(6, TimeUnit.SECONDS))
        }
    }

    @Test fun absentValueAndBadHeadersDoNotBecomeAnEmptyMailbox() = withGraph({
        listOf("{}", """{"value":[{}]}""", """{"value":[{"id":"1","receivedDateTime":"bad"}]}""",
            """{"value":[],"@odata.nextLink":"more"}""", """{"value":[]}""")
    }) { client ->
        repeat(4) {
            assertTrue(runCatching { client.syncFolderHeaders("fixture", ProxyConfig.DIRECT, "INBOX", 50) }.isFailure)
        }
        assertTrue(client.syncFolderHeaders("fixture", ProxyConfig.DIRECT, "INBOX", 50).headers.isEmpty())
    }

    @Test fun fullAndPaginatedSnapshotsHaveDifferentDeletionBoundaries() = withGraph({ base ->
        val first = """{"id":"first","receivedDateTime":"2025-06-12T14:00:00Z","isRead":true}"""
        val older = """{"id":"older","receivedDateTime":"2025-06-01T08:00:00Z","isRead":false}"""
        listOf(
            """{"value":[$first],"@odata.nextLink":"$base/next"}""",
            """{"value":[$first,$older]}""",
            """{"value":[$older,$first],"@odata.nextLink":"$base/next"}""",
            """{"value":[],"@odata.nextLink":""}"""
        )
    }) { client ->
        suspend fun pull() = client.syncFolderHeaders("fixture", ProxyConfig.DIRECT, "INBOX", 50)
        assertFalse(pull().coversEntireFolder)
        val full = pull()
        assertTrue(full.coversEntireFolder)
        assertEquals(1, full.unreadCount)
        assertEquals(2, full.totalCount)
        repeat(2) { assertTrue(runCatching { pull() }.isFailure) }
    }

    @Test fun inlineOnlyBodyFollowsAttachmentPagesOnTheSameCollection() = withGraph({ base ->
        listOf(
            """{"id":"m","body":{"contentType":"html","content":"<img src='cid:a'>"}}""",
            """{"value":[{"id":"1","isInline":true,"contentId":"a","contentBytes":"YQ=="}],"@odata.nextLink":"$base/me/messages/m/attachments?page=2"}""",
            """{"value":[{"id":"2","contentBytes":"Yg=="}]}"""
        )
    }) { client ->
        val body = client.fetchMessageBody("fixture", ProxyConfig.DIRECT, "m")
        assertTrue(body.attachmentsComplete)
        assertEquals(listOf("a", "b"), body.attachments.map { it.bytes.decodeToString() })
    }

    @Test fun missingBodyContentIsNotAnEmptyMessage() = withGraph({
        listOf(
            """{"id":"m","body":{"contentType":"html"}}""",
            """{"id":"m","body":{"contentType":"text","content":null}}""",
            """{"id":"m","body":{"contentType":"text","content":""}}"""
        )
    }) { client ->
        suspend fun fetch() = client.fetchMessageBody("fixture", ProxyConfig.DIRECT, "m")
        repeat(2) { assertTrue(runCatching { fetch() }.exceptionOrNull() is java.io.IOException) }
        assertEquals("", fetch().plainText)
    }

    @Test fun oneCorruptPartDoesNotDiscardLaterReadableAttachments() = withGraph({
        listOf(
            """{"id":"m","hasAttachments":true,"body":{"contentType":"text","content":"readable"}}""",
            """{"value":[
                {"id":"first","size":1,"contentBytes":"YQ=="},
                {"id":"bad","contentBytes":"%%invalid%%"},
                {"id":"missing","size":10,"contentBytes":""},
                {"id":"empty","size":0,"contentBytes":""},
                {"id":"last","size":1,"contentBytes":"Yg=="}
            ]}"""
        )
    }) { client ->
        val body = client.fetchMessageBody("fixture", ProxyConfig.DIRECT, "m")
        assertFalse(body.attachmentsComplete)
        assertEquals("readable", body.plainText)
        assertEquals(listOf("first", "empty", "last"), body.attachments.map { it.partId })
        assertEquals(listOf("a", "", "b"), body.attachments.map { it.bytes.decodeToString() })
    }

    @Test fun invalidAttachmentPagePreservesTextAndAllowsRetry() = withGraph({
        listOf(
            """{"id":"m","hasAttachments":true,"body":{"contentType":"text","content":"readable"}}""",
            """{"value":[],"@odata.nextLink":"https://example.invalid/unrelated"}"""
        )
    }) { client ->
        val body = client.fetchMessageBody("fixture", ProxyConfig.DIRECT, "m")
        assertFalse(body.attachmentsComplete)
        assertEquals("readable", body.plainText)
    }
}
