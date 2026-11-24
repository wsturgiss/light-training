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

    private fun zonesOf(zones: String) =
        assertIs<SeriesResult.Ok>(parseReportSeries("""{"schema":"whoop-poc/report@1","zones":$zones}""")).zones

    @Test
    fun `zones parse from the report alongside the series`() {
        val body = """{"schema":"whoop-poc/report@1","hr":{"series":{"points":[[1,100]]}},
            "zones":{"max_hr":190,"rest_hr":60,"Z1":125,"Z2":138,"Z3":151,"Z4":164,"Z5":177,
                     "max_hr_source":"default","observed_peak":{"bpm":182}}}"""
        val r = assertIs<SeriesResult.Ok>(parseReportSeries(body))
        assertEquals(listOf(HrPoint(1, 100.0)), r.points)
        assertEquals(
            listOf(ZoneThreshold("Z1", 125), ZoneThreshold("Z2", 138), ZoneThreshold("Z3", 151), ZoneThreshold("Z4", 164), ZoneThreshold("Z5", 177)),
            r.zones,
        )
    }

    @Test
    fun `partial zones keep the ones present`() {
        assertEquals(listOf(ZoneThreshold("Z2", 138), ZoneThreshold("Z4", 164)), zonesOf("""{"Z2":138,"Z4":163.6}"""))
    }

    @Test
    fun `missing or malformed zones are empty, the series still parses`() {
        assertTrue(assertIs<SeriesResult.Ok>(parseReportSeries(REPORT)).zones.isEmpty())
        assertEquals(3, assertIs<SeriesResult.Ok>(parseReportSeries(REPORT)).points.size)
        assertTrue(zonesOf("null").isEmpty())
        assertTrue(zonesOf("[125,138]").isEmpty())
        assertTrue(zonesOf("\"Z1\"").isEmpty())
        assertTrue(zonesOf("""{"Z1":"125","Z2":null,"Z3":{"bpm":151},"Z4":[164]}""").isEmpty())
    }

    @Test
    fun `ticks step by 10 when that gives at most six labels, else wider`() {
        assertEquals(listOf(110, 120, 130, 140, 150, 160), graphTicks(GraphAxis(110, 160)))
        assertEquals(listOf(120, 130), graphTicks(GraphAxis(120, 130)))
        assertEquals(listOf(100, 120, 140, 160), graphTicks(GraphAxis(100, 160)))
        assertEquals(listOf(120, 140, 160, 180), graphTicks(GraphAxis(110, 180)))
        assertEquals(listOf(60, 80, 100, 120, 140, 160), graphTicks(GraphAxis(60, 170)))
        assertEquals(listOf(60, 90, 120, 150, 180), graphTicks(GraphAxis(60, 190)))
        assertTrue(graphTicks(GraphAxis(40, 200)).size in 3..6)
    }

    @Test
    fun `only thresholds within the axis are drawn, ends included`() {
        val zones = listOf(ZoneThreshold("Z1", 125), ZoneThreshold("Z2", 138), ZoneThreshold("Z3", 151), ZoneThreshold("Z4", 164), ZoneThreshold("Z5", 177))
        assertEquals(listOf("Z2", "Z3"), zonesInRange(zones, GraphAxis(130, 160)).map { it.name })
        assertEquals(listOf("Z1", "Z2", "Z3", "Z4"), zonesInRange(zones, GraphAxis(125, 164)).map { it.name })
        assertTrue(zonesInRange(zones, GraphAxis(90, 120)).isEmpty())
        assertTrue(zonesInRange(emptyList(), GraphAxis(90, 200)).isEmpty())
    }

    @Test
    fun `threshold heights come from the same scale as the line`() {
        val axis = GraphAxis(100, 200)
        val scale = GraphScale(0, 1, axis, width = 400f, height = 200f)
        val ys = zonesInRange(listOf(ZoneThreshold("Z1", 125), ZoneThreshold("Z3", 150), ZoneThreshold("Z5", 200)), axis)
            .map { scale.y(it.bpm.toDouble()) }
        assertEquals(listOf(150f, 100f, 0f), ys)
    }
}
