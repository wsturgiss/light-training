package com.wsturgiss.training.heartrate

import com.wsturgiss.training.model.HeartRateSummary
import com.wsturgiss.training.model.SessionHeartRate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val SRC = "any-source"

class HeartRateRecheckTest {
    private val window = SessionWindow("s", 1_000, 2_800)
    private val summary = HeartRateSummary(SRC, null, 1_000, 2_800, 132, 151, mapOf("Z2" to 1200), peak5sBpm = 158)
    private val readings = WindowResult.Ok(SRC, summary, covered = true)
    private val nothingWorn = WindowResult.Ok(SRC, null, covered = true)
    private val noData = SessionHeartRate.NoData(SRC, window.startUnix, window.endUnix)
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
        assertEquals(RecheckResult.NotSynced, recheckResult(noData, window, WindowResult.Ok(SRC, summary, covered = false)))
        assertEquals(RecheckResult.NotSynced, recheckResult(null, window, WindowResult.Ok(SRC, null, covered = false)))
    }

    @Test
    fun `a failed read leaves the stored value`() {
        assertEquals(
            RecheckResult.Failed(SourceFailure.Unreachable),
            recheckResult(noData, window, WindowResult.Failed(SourceFailure.Unreachable)),
        )
    }

    @Test
    fun `declined can be checked again by hand, and attaches what it finds`() {
        assertTrue(canRecheck(SessionHeartRate.Declined))
        assertEquals(
            RecheckResult.Store(SessionHeartRate.Attached(summary, auto = true)),
            recheckResult(SessionHeartRate.Declined, window, readings),
        )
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
