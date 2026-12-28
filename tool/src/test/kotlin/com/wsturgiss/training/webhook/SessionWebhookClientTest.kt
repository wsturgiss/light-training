package com.wsturgiss.training.webhook

import com.wsturgiss.training.withRefusingPort
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** [SessionWebhookClient] against a local receiver: headers, body, status mapping, redirects. */
class SessionWebhookClientTest {
    private var server: ServerSocket? = null

    @AfterTest
    fun stop() {
        server?.close()
    }

    /** What the local receiver saw of one request. */
    private data class Request(val line: String, val headers: Map<String, String>, val body: String)

    /** Answers every request with [code] (and [extraHeaders]); records each request in [seen]. */
    private fun receive(code: Int, seen: MutableList<Request>, extraHeaders: String = ""): String {
        val socket = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        server = socket
        thread(isDaemon = true) {
            while (!socket.isClosed) {
                val client = try { socket.accept() } catch (e: java.io.IOException) { break }
                client.use { c ->
                    val input = c.getInputStream()
                    val reader = input.bufferedReader()
                    val line = reader.readLine().orEmpty()
                    val headers = mutableMapOf<String, String>()
                    while (true) {
                        val h = reader.readLine() ?: break
                        if (h.isEmpty()) break
                        headers[h.substringBefore(":").lowercase()] = h.substringAfter(":").trim()
                    }
                    val length = headers["content-length"]?.toIntOrNull() ?: 0
                    val body = CharArray(length).also { var read = 0; while (read < length) read += reader.read(it, read, length - read) }
                    synchronized(seen) { seen += Request(line, headers, String(body)) }
                    val head = "HTTP/1.1 $code X\r\nContent-Length: 0\r\n${extraHeaders}Connection: close\r\n\r\n"
                    c.getOutputStream().apply { write(head.toByteArray()); flush() }
                }
            }
        }
        return "http://127.0.0.1:${socket.localPort}/hook"
    }

    @Test
    fun `posts the JSON body with content type and bearer token`() {
        val seen = mutableListOf<Request>()
        val url = receive(204, seen)
        assertEquals(DeliveryOutcome.Delivered, SessionWebhookClient(url, "test-token").post("""{"schemaVersion":1}"""))
        val r = seen.single()
        assertEquals("POST /hook HTTP/1.1", r.line)
        assertEquals("application/json; charset=utf-8", r.headers["content-type"])
        assertEquals("Bearer test-token", r.headers["authorization"])
        assertEquals("""{"schemaVersion":1}""", r.body)
    }

    @Test
    fun `no token sends no Authorization header`() {
        val seen = mutableListOf<Request>()
        SessionWebhookClient(receive(200, seen), null).post("{}")
        assertNull(seen.single().headers["authorization"])
    }

    @Test
    fun `5xx and 429 are retried later, other 4xx are rejected`() {
        for ((code, transient) in listOf(500 to true, 503 to true, 429 to true, 408 to true, 400 to false, 401 to false, 404 to false)) {
            val outcome = SessionWebhookClient(receive(code, mutableListOf()), null).post("{}")
            if (transient) assertIs<DeliveryOutcome.Transient>(outcome, "$code") else assertIs<DeliveryOutcome.Rejected>(outcome, "$code")
            stop()
        }
    }

    @Test
    fun `a redirect is not followed, so the token is never replayed elsewhere`() {
        val seen = mutableListOf<Request>()
        val url = receive(302, seen, extraHeaders = "Location: http://127.0.0.1:1/elsewhere\r\n")
        assertEquals(DeliveryOutcome.Rejected("HTTP 302"), SessionWebhookClient(url, "t").post("{}"))
        assertEquals(1, seen.size)
    }

    @Test
    fun `nothing listening is a transient failure`() {
        withRefusingPort { port ->
            assertIs<DeliveryOutcome.Transient>(SessionWebhookClient("http://127.0.0.1:$port/hook", null).post("{}"))
        }
    }

    @Test
    fun `only https URLs with a host and no credentials are accepted`() {
        assertNull(SessionWebhookClient.validateUrl("https://example.com/hook"))
        assertNotNull(SessionWebhookClient.validateUrl("http://example.com/hook"))
        assertNotNull(SessionWebhookClient.validateUrl("https:///nohost"))
        assertNotNull(SessionWebhookClient.validateUrl("https://user:pw@example.com/hook"))
        assertTrue(SessionWebhookClient.validateUrl("not a url")!!.isNotEmpty())
    }
}
