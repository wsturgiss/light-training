package com.thelightphone.training.heartrate

import com.thelightphone.training.model.decodeZoneSeconds
import com.thelightphone.training.model.encodeZoneSeconds
import kotlinx.coroutines.runBlocking
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

private const val WORKOUTS = """{"schema":"whoop-poc/workouts@1","demo":false,
 "window":{"since_unix":1762900000,"until_unix":1763100000},"newest_unix":1763090000,"covered":false,
 "workouts":[{"id":"2026-11-13-0733","start_unix":1763037180,"end_unix":1763037780,"duration_min":10,
   "detected_min":10,"confirmed":false,"avg_hr":140,"max_hr":156,"peak_hr_5s":168,"zone_min":{"Z1":3},
   "recovery":null,"zone_sec":{"Z0":0,"Z1":180,"Z2":360,"Z3":60,"Z4":0,"Z5":0},"later_field":1},
  {"id":"broken","start_unix":1,"end_unix":2,"avg_hr":null,"max_hr":null}],
 "zones":{"max_hr":190}}"""

class WhoopPocClientTest {
    private var server: ServerSocket? = null

    @AfterTest
    fun stop() {
        server?.close()
    }

    /** A local stand-in for whoop-poc that answers each request with [code] and [body], and
     * records its request line and Authorization header in [seen]. */
    private fun serve(code: Int, body: String, seen: MutableList<String> = mutableListOf()): String {
        val socket = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        server = socket
        thread(isDaemon = true) {
            while (!socket.isClosed) {
                val client = try { socket.accept() } catch (e: java.io.IOException) { break }
                client.use { c ->
                    val reader = c.getInputStream().bufferedReader()
                    val target = reader.readLine().orEmpty().split(" ").getOrElse(1) { "" }
                    var auth: String? = null
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                        if (line.startsWith("Authorization:", ignoreCase = true)) auth = line.substringAfter(":").trim()
                    }
                    synchronized(seen) { seen += "$target $auth" }
                    val bytes = body.toByteArray()
                    val head = "HTTP/1.1 $code X\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                    c.getOutputStream().apply { write(head.toByteArray()); write(bytes); flush() }
                }
            }
        }
        return "127.0.0.1:${socket.localPort}"
    }

    @Test
    fun `parses workouts and drops rows without heart rate`() {
        val ok = assertIs<FetchResult.Ok>(parseWorkouts(WORKOUTS))
        assertEquals(1763090000L, ok.newestUnix)
        val p = ok.periods.single()
        assertEquals(HrPeriod("2026-11-13-0733", 1763037180, 1763037780, 140, 156,
            mapOf("Z0" to 0, "Z1" to 180, "Z2" to 360, "Z3" to 60, "Z4" to 0, "Z5" to 0)), p)
    }

    @Test
    fun `another document or garbage is a failure, not an empty list`() {
        assertIs<FetchResult.Failed>(parseWorkouts("""{"schema":"whoop-poc/status@1"}"""))
        assertIs<FetchResult.Failed>(parseWorkouts("<html>"))
    }

    @Test
    fun `base url accepts host and port, a scheme, a trailing v1`() {
        assertEquals("http://192.168.1.20:8787", normalizeBaseUrl("192.168.1.20:8787"))
        assertEquals("http://192.168.1.20:8787", normalizeBaseUrl(" http://192.168.1.20:8787/v1/ "))
        assertEquals("http://laptop.local:8787", normalizeBaseUrl("laptop.local"))
        assertEquals("http://10.0.0.5:9000", normalizeBaseUrl("http://10.0.0.5:9000/"))
    }

    @Test
    fun `fetch sends the window and the bearer token`() = runBlocking {
        val seen = mutableListOf<String>()
        val host = serve(200, WORKOUTS, seen)
        val result = WhoopPocClient(HeartRateConfig(host, "secret-token")).fetch(100, 200)
        assertIs<FetchResult.Ok>(result)
        assertEquals(listOf("/v1/workouts?since=100&until=200 Bearer secret-token"), seen)
    }

    @Test
    fun `401 is unauthorized, a dead port is unreachable`() = runBlocking {
        val host = serve(401, """{"error":"needs Authorization"}""")
        assertEquals(FetchResult.Unauthorized, WhoopPocClient(HeartRateConfig(host, "x")).fetch(1, 2))
        stop()
        server = null
        val dead = WhoopPocClient(HeartRateConfig(host, "x"), connectTimeoutMs = 500).fetch(1, 2)
        assertEquals(FetchResult.Unreachable, dead)
    }

    @Test
    fun `zone seconds round-trip through the column format`() {
        val zones = mapOf("Z2" to 360, "Z0" to 0, "Z1" to 180)
        assertEquals("Z0=0,Z1=180,Z2=360", encodeZoneSeconds(zones))
        assertEquals(zones, decodeZoneSeconds(encodeZoneSeconds(zones)))
        assertTrue(decodeZoneSeconds("Z1=x,junk,Z2=5").let { it == mapOf("Z2" to 5) })
        assertEquals(emptyMap(), decodeZoneSeconds(null))
    }
}
