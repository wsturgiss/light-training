package com.thelightphone.training.heartrate

import com.thelightphone.training.model.HeartRateSummary
import com.thelightphone.training.model.SessionHeartRate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HeartRateRecheckTest {
    private val window = SessionWindow("s", 1_000, 2_800)
    private val summary = HeartRateSummary(WHOOP_POC_SOURCE, null, 1_000, 2_800, 132, 151, mapOf("Z2" to 1200), peak5sBpm = 158)
    private val readings = WindowResult.Ok(summary, covered = true)
    private val nothingWorn = WindowResult.Ok(null, covered = true)
    private val noData = SessionHeartRate.NoData(WHOOP_POC_SOURCE, window.startUnix, window.endUnix)
    private val attached = SessionHeartRate.Attached(summary, auto = false)

    @Test
    fun `no heart rate yet, covered with readings, attaches them`() {
        assertEquals(RecheckResult.Store(SessionHeartRate.Attached(summary, auto = true)), recheckResult(null, window, readings))
    }

    @Test
    fun `none recorded, covered with readings, attaches them`() {
        assertEquals(RecheckResult.Store(SessionHeartRate.Attached(summary, auto = true)), recheckResult(noData, window, readings))
    }

    @Test
    fun `none recorded, covered with nothing worn, changes nothing`() {
        assertEquals(RecheckResult.Unchanged, recheckResult(noData, window, nothingWorn))
    }

    @Test
    fun `none recorded for an older window is replaced with the session's current window`() {
        val stale = noData.copy(endUnix = 2_000)
        assertEquals(RecheckResult.Store(noData), recheckResult(stale, window, nothingWorn))
    }

    @Test
    fun `no heart rate yet, covered with nothing worn, records none`() {
        assertEquals(RecheckResult.Store(noData), recheckResult(null, window, nothingWorn))
    }

    @Test
    fun `not synced past the session leaves the stored value`() {
        assertEquals(RecheckResult.NotSynced, recheckResult(noData, window, WindowResult.Ok(summary, covered = false)))
        assertEquals(RecheckResult.NotSynced, recheckResult(null, window, WindowResult.Ok(null, covered = false)))
    }

    @Test
    fun `a failed read leaves the stored value`() {
        assertEquals(
            RecheckResult.Failed(FetchResult.Unreachable),
            recheckResult(noData, window, WindowResult.Failed(FetchResult.Unreachable)),
        )
    }

    @Test
    fun `declined is never rechecked`() {
        assertFalse(canRecheck(SessionHeartRate.Declined))
        assertEquals(RecheckResult.NotEligible, recheckResult(SessionHeartRate.Declined, window, readings))
    }

    @Test
    fun `attached is not rechecked`() {
        assertFalse(canRecheck(attached))
        assertEquals(RecheckResult.NotEligible, recheckResult(attached, window, readings))
    }

    @Test
    fun `no heart rate and none recorded can be rechecked`() {
        assertTrue(canRecheck(null))
        assertTrue(canRecheck(noData))
    }
}
