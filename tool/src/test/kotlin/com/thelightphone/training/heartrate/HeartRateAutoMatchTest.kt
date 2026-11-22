package com.thelightphone.training.heartrate

import com.thelightphone.training.model.HeartRateSummary
import com.thelightphone.training.model.SessionHeartRate
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

private const val NOW = 1_795_400_000L

private class FakeStore(windows: List<SessionWindow>) : HeartRateStore {
    val recorded = linkedMapOf<String, SessionHeartRate>()
    private val all = windows

    override suspend fun unmatchedWindows() = all.filter { it.sessionId !in recorded }

    override suspend fun recordHeartRate(sessionId: String, value: SessionHeartRate) {
        recorded[sessionId] = value
    }
}

/** Answers per session id; records which windows were asked for. */
private class FakeWindowSource(val answers: Map<String, WindowResult>) : WindowHeartRateSource {
    val asked = mutableListOf<String>()

    override suspend fun heartRate(window: SessionWindow): WindowResult {
        asked += window.sessionId
        return answers[window.sessionId] ?: WindowResult.Ok(null, covered = false)
    }
}

private fun summary(window: SessionWindow, avg: Int = 132) = HeartRateSummary(
    WHOOP_POC_SOURCE, null, window.startUnix, window.endUnix, avg, 151, mapOf("Z2" to 1200, "Z3" to 600), peak5sBpm = 158,
)

class HeartRateAutoMatchTest {
    private val config = HeartRateConfig("192.168.1.20", "t")
    private val today = SessionWindow("today", NOW - 3600, NOW - 1800)
    private val lastWeek = SessionWindow("last-week", NOW - 7 * 86400, NOW - 7 * 86400 + 1800)
    private val beforeStrap = SessionWindow("before-strap", NOW - 90 * 86400, NOW - 90 * 86400 + 1200)

    private fun auto(store: HeartRateStore, source: WindowHeartRateSource) =
        HeartRateAutoMatch(store, sourceFor = { source }, nowMs = { NOW * 1000 })

    @Test
    fun `a covered window with readings is attached automatically, with its peak`() = runBlocking {
        val store = FakeStore(listOf(today))
        val hr = summary(today)
        val outcome = auto(store, FakeWindowSource(mapOf("today" to WindowResult.Ok(hr, covered = true)))).run(config)
        assertEquals(AutoMatchOutcome.Done(attached = 1, noData = 0, waiting = 0), outcome)
        assertEquals(SessionHeartRate.Attached(hr, auto = true), store.recorded["today"])
    }

    @Test
    fun `an uncovered window is left for a later run, even if it has partial readings`() = runBlocking {
        val store = FakeStore(listOf(today))
        val partial = WindowResult.Ok(summary(today, avg = 94), covered = false)
        val outcome = auto(store, FakeWindowSource(mapOf("today" to partial))).run(config)
        assertEquals(AutoMatchOutcome.Done(attached = 0, noData = 0, waiting = 1), outcome)
        assertTrue(store.recorded.isEmpty())

        // Whoop syncs; the next run attaches it.
        val synced = FakeWindowSource(mapOf("today" to WindowResult.Ok(summary(today), covered = true)))
        assertEquals(AutoMatchOutcome.Done(1, 0, 0), auto(store, synced).run(config))
        assertIs<SessionHeartRate.Attached>(store.recorded["today"])
        Unit
    }

    @Test
    fun `a covered window with nothing worn is recorded as no data, which is final`() = runBlocking {
        val store = FakeStore(listOf(beforeStrap))
        val source = FakeWindowSource(mapOf("before-strap" to WindowResult.Ok(null, covered = true)))
        assertEquals(AutoMatchOutcome.Done(0, noData = 1, waiting = 0), auto(store, source).run(config))
        assertEquals(SessionHeartRate.NoData(WHOOP_POC_SOURCE, beforeStrap.startUnix, beforeStrap.endUnix), store.recorded["before-strap"])
        assertEquals(AutoMatchOutcome.NothingToMatch, auto(store, source).run(config))
    }

    @Test
    fun `older sessions are back-filled, newest first`() = runBlocking {
        val store = FakeStore(listOf(beforeStrap, lastWeek, today))
        val source = FakeWindowSource(
            mapOf(
                "today" to WindowResult.Ok(null, covered = false),
                "last-week" to WindowResult.Ok(summary(lastWeek), covered = true),
                "before-strap" to WindowResult.Ok(null, covered = true),
            ),
        )
        assertEquals(AutoMatchOutcome.Done(attached = 1, noData = 1, waiting = 1), auto(store, source).run(config))
        assertEquals(listOf("today", "last-week", "before-strap"), source.asked)
        assertEquals(setOf("last-week", "before-strap"), store.recorded.keys)
    }

    @Test
    fun `each session is read over its own window`() = runBlocking {
        val a = SessionWindow("a", NOW - 3000, NOW - 2000)
        val b = SessionWindow("b", NOW - 2500, NOW - 1500) // overlaps a
        val seen = mutableListOf<SessionWindow>()
        val source = WindowHeartRateSource { w -> seen += w; WindowResult.Ok(summary(w), covered = true) }
        auto(FakeStore(listOf(a, b)), source).run(config)
        assertEquals(setOf(a, b), seen.toSet())
    }

    @Test
    fun `no connection or a bad token stops the run, a per-window error does not`() = runBlocking {
        for (stop in listOf(FetchResult.Unreachable, FetchResult.Unauthorized)) {
            val store = FakeStore(listOf(lastWeek, today))
            val source = FakeWindowSource(mapOf("today" to WindowResult.Failed(stop)))
            val outcome = auto(store, source).run(config)
            assertEquals(AutoMatchOutcome.Done(0, 0, waiting = 2, failure = stop), outcome)
            assertEquals(listOf("today"), source.asked)
        }
        val store = FakeStore(listOf(lastWeek, today))
        val source = FakeWindowSource(
            mapOf(
                "today" to WindowResult.Failed(FetchResult.Failed("whoop-poc answered 400")),
                "last-week" to WindowResult.Ok(summary(lastWeek), covered = true),
            ),
        )
        val outcome = auto(store, source).run(config)
        assertEquals(AutoMatchOutcome.Done(1, 0, 1, FetchResult.Failed("whoop-poc answered 400")), outcome)
    }

    @Test
    fun `empty windows are never read, and at most a capped number per run`() = runBlocking {
        val empty = SessionWindow("empty", NOW - 100, NOW - 100)
        val many = (1..AUTO_MATCH_MAX_SESSIONS + 5).map { SessionWindow("s$it", NOW - it * 4000L, NOW - it * 4000L + 1800) }
        val source = FakeWindowSource(emptyMap())
        val outcome = auto(FakeStore(many + empty), source).run(config)
        assertEquals(AUTO_MATCH_MAX_SESSIONS, source.asked.size)
        assertTrue("empty" !in source.asked)
        assertEquals(AutoMatchOutcome.Done(0, 0, waiting = many.size), outcome)
    }

    @Test
    fun `not configured, nothing waiting, and throttling`() = runBlocking {
        val source = FakeWindowSource(emptyMap())
        assertEquals(AutoMatchOutcome.NotConfigured, auto(FakeStore(listOf(today)), source).runIfDue(null, LastRun()))
        assertEquals(AutoMatchOutcome.NothingToMatch, auto(FakeStore(emptyList()), source).run(config))
        val last = LastRun(intervalMs = 60_000)
        assertIs<AutoMatchOutcome.Done>(auto(FakeStore(listOf(today)), source).runIfDue(config, last))
        assertEquals(AutoMatchOutcome.TooSoon, auto(FakeStore(listOf(today)), source).runIfDue(config, last))
    }
}
