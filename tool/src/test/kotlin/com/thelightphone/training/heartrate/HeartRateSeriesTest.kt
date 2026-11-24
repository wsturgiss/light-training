package com.thelightphone.training.heartrate

import com.thelightphone.training.model.HeartRateSummary
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val REPORT = """{"schema":"whoop-poc/report@1","demo":false,
 "window":{"since_unix":1795300000,"until_unix":1795400000,"hours":28},"newest_unix":1795399000,
 "hr":{"latest":null,"stats":{"min":60,"avg":90,"max":150},"zone_sec":{},
       "series":{"agg":"mean","bins":null,"points":[[1795370460,121.5],[1795370400,118.0],["x",1],[1795370520],[1795370580,null],[1795370640,130]]}}}"""

class HeartRateSeriesTest {
    @Test
    fun `report series parses points oldest first and skips malformed entries`() {
        val r = assertIs<SeriesResult.Ok>(parseReportSeries(REPORT))
        assertEquals(listOf(HrPoint(1795370400, 118.0), HrPoint(1795370460, 121.5), HrPoint(1795370640, 130.0)), r.points)
    }

    @Test
    fun `a report without a series has no points`() {
        assertEquals(SeriesResult.Ok(emptyList()), parseReportSeries("""{"schema":"whoop-poc/report@1","hr":{"stats":null}}"""))
        assertEquals(SeriesResult.Ok(emptyList()), parseReportSeries("""{"schema":"whoop-poc/report@1"}"""))
        assertEquals(SeriesResult.Ok(emptyList()), parseReportSeries("""{"schema":"whoop-poc/report@1","hr":{"series":{"points":"no"}}}"""))
    }

    @Test
    fun `garbage or another document is a failure`() {
        assertIs<SeriesResult.Failed>(parseReportSeries("not json"))
        assertIs<SeriesResult.Failed>(parseReportSeries("[1,2]"))
        assertIs<SeriesResult.Failed>(parseReportSeries("""{"schema":"whoop-poc/hr-window@1"}"""))
        assertIs<SeriesResult.Failed>(parseReportSeries("""{"hr":{}}"""))
    }

    @Test
    fun `window filter keeps start, drops end`() {
        val pts = listOf(HrPoint(99, 1.0), HrPoint(100, 2.0), HrPoint(150, 3.0), HrPoint(200, 4.0))
        assertEquals(listOf(HrPoint(100, 2.0), HrPoint(150, 3.0)), pointsInWindow(pts, 100, 200))
    }

    @Test
    fun `report hours reach past the session start, up to 31 days`() {
        val now = 1_795_400_000L
        assertEquals(1, reportHours(now - 1800, now))
        assertEquals(2, reportHours(now - 3600, now))
        assertEquals(1, reportHours(now + 60, now))
        assertEquals(744, reportHours(now - 744 * 3600 + 600, now))
        assertNull(reportHours(now - 744 * 3600, now))
        assertNull(reportHours(now - 40 * 86400, now))
    }

    @Test
    fun `duration and average line`() {
        val s = HeartRateSummary(WHOOP_POC_SOURCE, null, 1000, 1000 + 30 * 60, 110, 150, emptyMap())
        assertEquals("30 min · avg 110 bpm", durationAverageLine(s))
    }

    @Test
    fun `axis widens to whole tens`() {
        assertEquals(GraphAxis(110, 160), graphAxis(listOf(HrPoint(1, 118.0), HrPoint(2, 151.2))))
        assertEquals(GraphAxis(120, 130), graphAxis(listOf(HrPoint(1, 120.0))))
        assertNull(graphAxis(emptyList()))
    }

    @Test
    fun `scale maps time across and bpm up`() {
        val scale = GraphScale(1000, 2000, GraphAxis(100, 200), width = 500f, height = 200f)
        assertEquals(0f, scale.x(1000))
        assertEquals(250f, scale.x(1500))
        assertEquals(500f, scale.x(2000))
        assertEquals(500f, scale.x(9999))
        assertEquals(200f, scale.y(100.0))
        assertEquals(100f, scale.y(150.0))
        assertEquals(0f, scale.y(200.0))
        assertEquals(0f, scale.y(250.0))
    }

    @Test
    fun `segments break at gaps longer than three minutes`() {
        val pts = listOf(HrPoint(0, 1.0), HrPoint(60, 1.0), HrPoint(240, 1.0), HrPoint(600, 1.0))
        assertEquals(listOf(pts.take(3), pts.drop(3)), graphSegments(pts))
        assertTrue(graphSegments(emptyList()).isEmpty())
    }
}
