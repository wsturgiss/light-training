package com.thelightphone.training.heartrate

import com.thelightphone.training.model.HeartRateSummary
import com.thelightphone.training.model.SessionHeartRate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals

class HeartRateFormattingTest {
    private val ny = ZoneId.of("America/New_York")
    private val summary = HeartRateSummary("whoop-poc", "2026-11-13-0733", 1_794_573_180, 1_794_573_780, 140, 156,
        mapOf("Z0" to 0, "Z1" to 180, "Z2" to 360, "Z3" to 60, "Z4" to 20))

    @Test
    fun `session line for each state`() {
        assertEquals("Not matched yet", heartRateLine(null))
        assertEquals("None", heartRateLine(SessionHeartRate.Declined))
        assertEquals("avg 140 · max 156 bpm", heartRateLine(SessionHeartRate.Attached(summary, auto = true)))
    }

    @Test
    fun `period title and detail in local time`() {
        val p = HrPeriod("2026-11-13-0733", 1_794_573_180, 1_794_573_780, 140, 156, emptyMap())
        assertEquals("Fri Nov 13 · 07:33–07:43 (10 min)", periodTitle(p, ny))
        assertEquals("avg 140 · max 156 bpm", periodDetail(p))
    }

    @Test
    fun `zone lines skip empty zones, highest first`() {
        assertEquals(listOf("Z4 hard · <1 min", "Z3 moderate · 1 min", "Z2 light · 6 min", "Z1 very light · 3 min"), zoneLines(summary))
    }

    @Test
    fun `source line names the source, id and how it was matched`() {
        assertEquals("Whoop via whoop-poc · 2026-11-13-0733 · matched automatically", sourceLine(SessionHeartRate.Attached(summary, true)))
        val ble = summary.copy(source = "ble-strap", sourceId = null)
        assertEquals("ble-strap · picked by hand", sourceLine(SessionHeartRate.Attached(ble, false)))
    }
}
