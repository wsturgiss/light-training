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
 "window":{"since_unix":1794436000,"until_unix":1794636000},"newest_unix":1794626000,"covered":false,
 "workouts":[{"id":"2026-11-13-0733","start_unix":1794573180,"end_unix":1794573780,"duration_min":10,
   "detected_min":10,"confirmed":false,"avg_hr":140,"max_hr":156,"peak_hr_5s":168,"zone_min":{"Z1":3},
   "recovery":null,"zone_sec":{"Z0":0,"Z1":180,"Z2":360,"Z3":60,"Z4":0,"Z5":0},"later_field":1},
  {"id":"broken","start_unix":1,"end_unix":2,"avg_hr":null,"max_hr":null}],
 "zones":{"max_hr":190}}"""

/** The shape `/v1/hr` returned for a real 30-minute window on 2026-11-22 (values changed). */
private const val HR_WINDOW = """{"schema":"whoop-poc/hr-window@1","demo":false,
 "window":{"since_unix":1795370400,"until_unix":1795372200},"newest_unix":1795374589,"covered":true,
 "hr":{"stats":{"min":96.4,"avg":131.6,"max":150.5,"rest":96.4,"worn_min":30},"peak_hr_5s":158,"peak_hr_1s":161,
       "zone_sec":{"Z0":120,"Z5":0,"Z4":0,"Z3":600,"Z2":900,"Z1":180}},
 "zones":{"max_hr":190,"rest_hr":60,"Z1":125,"Z2":138,"Z3":151,"Z4":164,"Z5":177,"max_hr_source":"default"}}"""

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
        assertEquals(1794626000L, ok.newestUnix)
        val p = ok.periods.single()
        assertEquals(HrPeriod("2026-11-13-0733", 1794573180, 1794573780, 140, 156,
            mapOf("Z0" to 0, "Z1" to 180, "Z2" to 360, "Z3" to 60, "Z4" to 0, "Z5" to 0), peak5sBpm = 168), p)
    }

    @Test
    fun `another document or garbage is a failure, not an empty list`() {
        assertIs<FetchResult.Failed>(parseWorkouts("""{"schema":"whoop-poc/status@1"}"""))
        assertIs<FetchResult.Failed>(parseWorkouts("<html>"))
    }

    @Test
    fun `workouts carry their 5-second peak`() {
        val ok = assertIs<FetchResult.Ok>(parseWorkouts(WORKOUTS))
        assertEquals(168, ok.periods.single().peak5sBpm)
    }

    @Test
    fun `an hr window parses to a summary over exactly that window`() {
        val ok = assertIs<WindowResult.Ok>(parseHrWindow(HR_WINDOW, 1_795_370_400, 1_795_372_200))
        assertTrue(ok.covered)
        val s = ok.summary!!
        assertEquals(WHOOP_POC_SOURCE, s.source)
        assertEquals(null, s.sourceId)
        assertEquals(1_795_370_400, s.startUnix)
        assertEquals(1_795_372_200, s.endUnix)
        assertEquals(132, s.avgBpm)
        assertEquals(151, s.maxBpm)
        assertEquals(158, s.peak5sBpm)
        assertEquals(mapOf("Z0" to 120, "Z1" to 180, "Z2" to 900, "Z3" to 600, "Z4" to 0, "Z5" to 0), s.zoneSeconds)
    }

    @Test
    fun `an hr window not yet synced says so, one with nothing worn has no summary`() {
        val pending = assertIs<WindowResult.Ok>(parseHrWindow(HR_WINDOW.replace("\"covered\":true", "\"covered\":false"), 1, 2))
        assertEquals(false, pending.covered)
        val nothing = """{"schema":"whoop-poc/hr-window@1","covered":true,
            "hr":{"stats":null,"peak_hr_5s":null,"peak_hr_1s":null,"zone_sec":{"Z0":0}}}"""
        assertEquals(WindowResult.Ok(null, covered = true), parseHrWindow(nothing, 1, 2))
        assertIs<WindowResult.Failed>(parseHrWindow(WORKOUTS, 1, 2))
        assertIs<WindowResult.Failed>(parseHrWindow("<html>", 1, 2))
    }

    @Test
    fun `heartRate asks hr for the session window with the bearer token`() = runBlocking {
        val seen = mutableListOf<String>()
        val host = serve(200, HR_WINDOW, seen)
        val window = SessionWindow("s", 1_795_370_400, 1_795_372_200)
        val result = WhoopPocClient(HeartRateConfig(host, "secret-token")).heartRate(window)
        assertIs<WindowResult.Ok>(result)
        assertEquals(listOf("/v1/hr?since=1795370400&until=1795372200 Bearer secret-token"), seen)
    }

    @Test
    fun `a window longer than a day is read for its first day`() = runBlocking {
        val seen = mutableListOf<String>()
        val host = serve(200, HR_WINDOW, seen)
        WhoopPocClient(HeartRateConfig(host, "t")).heartRate(SessionWindow("s", 1_000, 1_000 + 2 * 86400))
        assertEquals("/v1/hr?since=1000&until=${1_000 + 86400}", seen.single().substringBefore(" "))
    }

    @Test
    fun `heartRate failures map like fetch failures`() = runBlocking {
        val host = serve(401, """{"error":"needs Authorization"}""")
        val window = SessionWindow("s", 1, 2)
        assertEquals(WindowResult.Failed(FetchResult.Unauthorized), WhoopPocClient(HeartRateConfig(host, "x")).heartRate(window))
        stop()
        server = null
        val dead = WhoopPocClient(HeartRateConfig(host, "x"), connectTimeoutMs = 500).heartRate(window)
        assertEquals(WindowResult.Failed(FetchResult.Unreachable), dead)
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
    fun `series asks report for enough hours and keeps the session's minutes`() = runBlocking {
        val seen = mutableListOf<String>()
        val body = """{"schema":"whoop-poc/report@1","hr":{"series":{"points":[[999,90],[1000,100],[1060,110],[2000,120]]}},"zones":{"Z1":125}}"""
        val base = serve(200, body, seen)
        val now = 1000L + 2 * 3600
        val r = WhoopPocClient(HeartRateConfig(base, "secret")).series(1000, 2000, nowUnix = now)
        assertEquals(SeriesResult.Ok(listOf(HrPoint(1000, 100.0), HrPoint(1060, 110.0)), listOf(ZoneThreshold("Z1", 125))), r)
        assertEquals(listOf("/v1/report?hours=3&series=minute Bearer secret"), seen)
    }

    @Test
    fun `series older than 31 days asks nothing`() = runBlocking {
        val seen = mutableListOf<String>()
        val base = serve(200, "{}", seen)
        val now = 1_795_400_000L
        assertEquals(SeriesResult.TooOld, WhoopPocClient(HeartRateConfig(base, "t")).series(now - 40 * 86400, now - 40 * 86400 + 1800, now))
        assertTrue(seen.isEmpty())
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
