package com.thelightphone.training

import com.thelightphone.training.heartrate.FetchResult
import com.thelightphone.training.heartrate.HrPeriod
import com.thelightphone.training.heartrate.MatchResult
import com.thelightphone.training.heartrate.SessionWindow
import com.thelightphone.training.model.SessionHeartRate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HeartRateStatusTest {
    private val window = SessionWindow("s", 1000, 2000)
    private val p = HrPeriod("p", 1000, 1600, 140, 156, emptyMap())

    private fun message(periods: PeriodsState, heartRate: SessionHeartRate? = null, w: SessionWindow? = window) =
        statusMessage(HeartRateUiState(loading = false, heartRate = heartRate, window = w, periods = periods))

    @Test
    fun `each fetch failure says what to do`() {
        assertTrue(message(PeriodsState.NotConfigured)!!.contains("Settings → Heart Rate"))
        assertTrue(message(PeriodsState.Unavailable(FetchResult.Unreachable))!!.contains("home Wi-Fi"))
        assertTrue(message(PeriodsState.Unavailable(FetchResult.Unauthorized))!!.contains("token"))
        assertEquals("whoop-poc answered 500", message(PeriodsState.Unavailable(FetchResult.Failed("whoop-poc answered 500"))))
    }

    @Test
    fun `match results`() {
        assertTrue(message(PeriodsState.Loaded(MatchResult.Pending, listOf(p)))!!.startsWith("Whoop hasn't synced"))
        assertEquals("2 heart-rate periods overlap this session. Pick one.",
            message(PeriodsState.Loaded(MatchResult.Ambiguous(listOf(p, p.copy(id = "q"))), listOf(p))))
        assertEquals("No heart-rate periods around this session.", message(PeriodsState.Loaded(MatchResult.NoMatch, emptyList())))
        assertTrue(message(PeriodsState.Loaded(MatchResult.NoMatch, listOf(p)), w = null)!!.contains("no recorded start time"))
    }

    @Test
    fun `a declined session says so`() {
        val m = message(PeriodsState.Loaded(MatchResult.NoMatch, listOf(p)), heartRate = SessionHeartRate.Declined)!!
        assertTrue(m.startsWith("Marked as no heart rate. "))
    }
}
