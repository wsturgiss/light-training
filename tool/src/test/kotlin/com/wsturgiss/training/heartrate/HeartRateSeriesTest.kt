package com.wsturgiss.training.heartrate

import com.wsturgiss.training.model.HeartRateSummary
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HeartRateSeriesTest {
    @Test
    fun `samples parse oldest first and skip malformed entries`() {
        val samples = kotlinx.serialization.json.Json.parseToJsonElement(
            """[[1795370460,121.5],[1795370400,118],["x",1],[1795370520],[1795370580,null],[1795370640,130]]""",
        )
        assertEquals(listOf(HrPoint(1795370400, 118.0), HrPoint(1795370460, 121.5), HrPoint(1795370640, 130.0)), parseSamples(samples))
        assertEquals(emptyList(), parseSamples(null))
        assertEquals(emptyList(), parseSamples(kotlinx.serialization.json.JsonPrimitive("no")))
    }

    @Test
    fun `window filter keeps start, drops end`() {
        val pts = listOf(HrPoint(99, 1.0), HrPoint(100, 2.0), HrPoint(150, 3.0), HrPoint(200, 4.0))
        assertEquals(listOf(HrPoint(100, 2.0), HrPoint(150, 3.0)), pointsInWindow(pts, 100, 200))
    }

    @Test
    fun `duration and average line`() {
        val s = HeartRateSummary("any-source", null, 1000, 1000 + 30 * 60, 110, 150, emptyMap())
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

}
