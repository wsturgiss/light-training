package com.wsturgiss.training

import com.wsturgiss.training.heartrate.RecheckResult
import com.wsturgiss.training.heartrate.SessionWindow
import com.wsturgiss.training.heartrate.SourceFailure
import com.wsturgiss.training.model.SessionHeartRate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HeartRateStatusTest {
    private val window = SessionWindow("s", 1000, 2000)

    private fun message(
        heartRate: SessionHeartRate? = null,
        w: SessionWindow? = window,
        configured: Boolean = true,
        recheck: RecheckResult? = null,
    ) = statusMessage(
        HeartRateUiState(loading = false, heartRate = heartRate, window = w, sourceConfigured = configured, recheck = recheck),
    )

    @Test
    fun `no source points to settings`() {
        assertTrue(message(configured = false).contains("Settings → Heart Rate"))
    }

    @Test
    fun `a session without a start time says so`() {
        assertTrue(message(w = null).contains("no recorded start time"))
    }

    @Test
    fun `waiting, declined and no data`() {
        assertTrue(message().startsWith("Waiting for the source"))
        assertTrue(message(SessionHeartRate.Declined).startsWith("Marked as no heart rate."))
        assertEquals(
            "The source recorded no heart rate during this session.",
            message(SessionHeartRate.NoData("any-source", 1000, 2000)),
        )
    }

    @Test
    fun `check again says what it found`() {
        val noData = SessionHeartRate.NoData("any-source", 1000, 2000)
        assertTrue(message(noData, recheck = RecheckResult.Unchanged).startsWith("Checked again: no heart rate in this session's time. "))
        assertTrue(message(recheck = RecheckResult.NotSynced).startsWith("Checked again: the source doesn't have"))
        assertTrue(message(recheck = RecheckResult.Failed(SourceFailure.Unreachable)).startsWith("Checked again: can't reach the source. "))
        assertTrue(message(recheck = RecheckResult.Failed(SourceFailure.NotSupported)).contains("only serves live"))
        assertTrue(message(recheck = RecheckResult.Failed(SourceFailure.Unauthorized)).contains("token"))
    }
}
