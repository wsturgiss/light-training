package com.wsturgiss.training.heartrate

import com.wsturgiss.training.model.decodeZoneSeconds
import com.wsturgiss.training.withRefusingPort
import com.wsturgiss.training.model.encodeZoneSeconds
import kotlinx.coroutines.runBlocking
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** The contract's example, from whoop-poc API.md, with an unknown field added. */
private const val RANGE = """{"schema":"light-hr/range@1","source":"whoop-poc",
 "window":{"since_unix":1794573180,"until_unix":1794573780},
 "newest_unix":1794573800,"covered":true,"later_field":{"x":1},
 "hr":{"stats":{"min":95,"avg":131.6,"max":160},
        "peak_hr_5s":158,
        "zone_sec":{"Z0":0,"Z1":60,"Z2":300,"Z3":240,"Z4":0,"Z5":0}},
 "samples":[[1794573240,126],[1794573180,120],[1794573780,99]]}"""

/** A source that isn't whoop-poc and sends only the required fields. */
private const val MINIMAL_RANGE = """{"schema":"light-hr/range@1","source":"chest-strap-bridge","covered":true,
 "hr":{"stats":{"avg":110,"max":140}}}"""

private const val LIVE = """{"schema":"light-hr/live@1","source":"whoop-poc","bpm":132,"unix":1794573180}"""

class HeartRateSourceClientTest {
    private var server: ServerSocket? = null

    @AfterTest
    fun stop() {
        server?.close()
    }

    /** A local stand-in for a heart-rate source. Each request gets the first entry of [routes]
     * whose path prefix matches (code and body), or a 404; its request target and Authorization
     * header are recorded in [seen]. */
    private fun serve(routes: Map<String, Pair<Int, String>>, seen: MutableList<String> = mutableListOf()): String {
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
                    val (code, body) = routes.entries.firstOrNull { target.startsWith(it.key) }?.value
                        ?: (404 to """{"error":"not found"}""")
                    val bytes = body.toByteArray()
                    val head = "HTTP/1.1 $code X\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                    c.getOutputStream().apply { write(head.toByteArray()); write(bytes); flush() }
                }
            }
        }
        return "127.0.0.1:${socket.localPort}"
    }

    private fun serve(code: Int, body: String, seen: MutableList<String> = mutableListOf()) =
        serve(mapOf("/" to (code to body)), seen)

    @Test
    fun `a range parses to a summary over exactly that window, with its samples`() {
        val ok = assertIs<WindowResult.Ok>(parseRange(RANGE, 1_794_573_180, 1_794_573_780))
        assertTrue(ok.covered)
        assertEquals("whoop-poc", ok.source)
        val s = ok.summary!!
        assertEquals("whoop-poc", s.source)
        assertEquals(null, s.sourceId)
        assertEquals(1_794_573_180, s.startUnix)
        assertEquals(1_794_573_780, s.endUnix)
        assertEquals(132, s.avgBpm)
        assertEquals(160, s.maxBpm)
        assertEquals(158, s.peak5sBpm)
        assertEquals(mapOf("Z0" to 0, "Z1" to 60, "Z2" to 300, "Z3" to 240, "Z4" to 0, "Z5" to 0), s.zoneSeconds)
        // Ascending, and the sample at `until` is outside the half-open window.
        assertEquals(listOf(HrPoint(1_794_573_180, 120.0), HrPoint(1_794_573_240, 126.0)), ok.samples)
    }

    @Test
    fun `a non-whoop source with only the required fields parses, keeping its own name`() {
        val ok = assertIs<WindowResult.Ok>(parseRange(MINIMAL_RANGE, 100, 200))
        assertEquals("chest-strap-bridge", ok.source)
        assertEquals("chest-strap-bridge", ok.summary!!.source)
        assertEquals(110, ok.summary!!.avgBpm)
        assertEquals(null, ok.summary!!.peak5sBpm)
        assertEquals(emptyMap(), ok.summary!!.zoneSeconds)
        assertEquals(emptyList(), ok.samples)
    }

    @Test
    fun `pending, empty and malformed ranges`() {
        val pending = assertIs<WindowResult.Ok>(parseRange(RANGE.replace("\"covered\":true", "\"covered\":false"), 1, 2))
        assertEquals(false, pending.covered)
        val empty = """{"schema":"light-hr/range@1","source":"s","covered":true,"hr":{"stats":null}}"""
        assertEquals(WindowResult.Ok("s", null, covered = true), parseRange(empty, 1, 2))
        assertIs<WindowResult.Failed>(parseRange(LIVE, 1, 2))
        assertIs<WindowResult.Failed>(parseRange("""{"schema":"whoop-poc/hr-window@1","covered":true}""", 1, 2))
        assertIs<WindowResult.Failed>(parseRange("<html>", 1, 2))
    }

    @Test
    fun `live parses a reading, and nulls mean no current reading`() {
        assertEquals(LiveResult.Reading("whoop-poc", 132, 1_794_573_180), parseLive(LIVE))
        assertEquals(
            LiveResult.Reading("chest-strap-bridge", null, null),
            parseLive("""{"schema":"light-hr/live@1","source":"chest-strap-bridge","bpm":null,"unix":null}"""),
        )
        assertEquals(LiveResult.Reading("x", null, null), parseLive("""{"schema":"light-hr/live@1","source":"x","bpm":120}"""))
        assertIs<LiveResult.Failed>(parseLive(RANGE))
        assertIs<LiveResult.Failed>(parseLive("nope"))
    }

    @Test
    fun `heartRate asks range for the session window with the bearer token`() = runBlocking {
        val seen = mutableListOf<String>()
        val host = serve(200, RANGE, seen)
        val window = SessionWindow("s", 1_794_573_180, 1_794_573_780)
        assertIs<WindowResult.Ok>(HeartRateSourceClient(HeartRateConfig(host, "secret-token")).heartRate(window))
        assertEquals(listOf("/v1/hr/range?since=1794573180&until=1794573780 Bearer secret-token"), seen)
    }

    @Test
    fun `no token sends no Authorization header`() = runBlocking {
        val seen = mutableListOf<String>()
        val host = serve(200, LIVE, seen)
        assertIs<LiveResult.Reading>(HeartRateSourceClient(HeartRateConfig(host, null)).live())
        assertEquals(listOf("/v1/hr/live null"), seen)
    }

    @Test
    fun `a window longer than a day is read for its first day`() = runBlocking {
        val seen = mutableListOf<String>()
        val host = serve(200, RANGE, seen)
        HeartRateSourceClient(HeartRateConfig(host, "t")).heartRate(SessionWindow("s", 1_000, 1_000 + 2 * 86400))
        assertEquals("/v1/hr/range?since=1000&until=${1_000 + 86400}", seen.single().substringBefore(" "))
    }

    @Test
    fun `a live-only source answers live and 404s range`() = runBlocking {
        val host = serve(mapOf("/v1/hr/live" to (200 to LIVE)))
        val client = HeartRateSourceClient(HeartRateConfig(host, null))
        assertEquals(LiveResult.Reading("whoop-poc", 132, 1_794_573_180), client.live())
        assertEquals(WindowResult.Failed(SourceFailure.NotSupported), client.heartRate(SessionWindow("s", 1, 2)))
    }

    @Test
    fun `401 is unauthorized, 400 carries the error, a dead port is unreachable`() = runBlocking {
        val host = serve(
            mapOf(
                "/v1/hr/live" to (401 to """{"error":"needs Authorization"}"""),
                "/v1/hr/range" to (400 to """{"error":"since must be before until"}"""),
            ),
        )
        val client = HeartRateSourceClient(HeartRateConfig(host, "x"))
        assertEquals(LiveResult.Failed(SourceFailure.Unauthorized), client.live(), "401 on live")
        assertEquals(
            WindowResult.Failed(SourceFailure.Failed("The source answered 400: since must be before until")),
            client.heartRate(SessionWindow("s", 1, 2)),
            "400 on range",
        )
        withRefusingPort { port ->
            val dead = HeartRateSourceClient(HeartRateConfig("127.0.0.1:$port", "x"), connectTimeoutMs = 500)
            assertEquals(LiveResult.Failed(SourceFailure.Unreachable), dead.live(), "live on a refusing port")
            assertEquals(
                WindowResult.Failed(SourceFailure.Unreachable),
                dead.heartRate(SessionWindow("s", 1, 2)),
                "range on a refusing port",
            )
        }
    }

    @Test
    fun `base url accepts host and port, a scheme, a trailing v1`() {
        assertEquals("http://192.168.1.20:8787", normalizeBaseUrl("192.168.1.20:8787"))
        assertEquals("http://192.168.1.20:8787", normalizeBaseUrl(" http://192.168.1.20:8787/v1/ "))
        assertEquals("http://hr.local", normalizeBaseUrl("hr.local"))
        assertEquals("https://10.0.0.5:9000", normalizeBaseUrl("https://10.0.0.5:9000/"))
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
