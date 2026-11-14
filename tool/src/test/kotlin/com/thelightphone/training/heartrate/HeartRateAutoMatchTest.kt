package com.thelightphone.training.heartrate

import com.thelightphone.training.model.HeartRateSummary
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val NOW = 1_763_100_000L
private val CONFIG = HeartRateConfig("127.0.0.1:8787", "token")

private class FakeStore(
    var windows: List<SessionWindow>,
    val claimed: Set<String> = emptySet(),
) : HeartRateStore {
    val attached = mutableMapOf<String, Pair<HeartRateSummary, Boolean>>()
    override suspend fun unmatchedWindows() = windows.filter { it.sessionId !in attached }
    override suspend fun claimedSourceIds(source: String) = claimed + attached.values.mapNotNull { it.first.sourceId }
    override suspend fun attachHeartRate(sessionId: String, summary: HeartRateSummary, auto: Boolean) {
        attached[sessionId] = summary to auto
    }
}

private class FakeSource(val result: FetchResult) : PeriodSource {
    val asked = mutableListOf<Pair<Long, Long>>()
    override suspend fun fetch(sinceUnix: Long, untilUnix: Long): FetchResult {
        asked += sinceUnix to untilUnix
        return result
    }
}

class HeartRateAutoMatchTest {
    private val morning = SessionWindow("lift", NOW - 86400, NOW - 86400 + 2400)
    private val evening = SessionWindow("run", NOW - 7200, NOW - 5400)

    private fun auto(store: HeartRateStore, source: FakeSource) =
        HeartRateAutoMatch(store, sourceFor = { source }, nowMs = { NOW * 1000 })

    @Test
    fun `attaches the single fit for each session and back-fills older ones`() = runBlocking {
        val store = FakeStore(listOf(morning, evening))
        val p1 = period("2026-11-12-0733", morning.startUnix + 120, 30)
        val p2 = period("2026-11-13-1900", evening.startUnix, 25, avg = 150, max = 171)
        val source = FakeSource(FetchResult.Ok(listOf(p1, p2), newestUnix = NOW - 60))
        assertEquals(AutoMatchOutcome.Done(attached = 2, waiting = 0), auto(store, source).run(CONFIG))
        val (summary, isAuto) = store.attached.getValue("run")
        assertEquals(HeartRateSummary("whoop-poc", "2026-11-13-1900", p2.startUnix, p2.endUnix, 150, 171, p2.zoneSeconds), summary)
        assertTrue(isAuto)
        assertEquals("2026-11-12-0733", store.attached.getValue("lift").first.sourceId)
        assertEquals(listOf(morning.startUnix - FETCH_LEAD_SECONDS to NOW), source.asked)
    }

    @Test
    fun `ambiguous and unsynced sessions wait, and nothing is written`() = runBlocking {
        val store = FakeStore(listOf(morning, evening))
        val a = period("a", morning.startUnix, 10)
        val b = period("b", morning.startUnix + 1200, 10)
        val source = FakeSource(FetchResult.Ok(listOf(a, b), newestUnix = evening.endUnix - 60))
        assertEquals(AutoMatchOutcome.Done(attached = 0, waiting = 2), auto(store, source).run(CONFIG))
        assertTrue(store.attached.isEmpty())
    }

    @Test
    fun `a failed fetch changes nothing`() = runBlocking {
        val store = FakeStore(listOf(evening))
        for (failure in listOf(FetchResult.Unreachable, FetchResult.Unauthorized, FetchResult.Failed("500"))) {
            assertEquals(AutoMatchOutcome.FetchFailed(failure), auto(store, FakeSource(failure)).run(CONFIG))
        }
        assertTrue(store.attached.isEmpty())
    }

    @Test
    fun `sessions older than the lookback and claimed periods are left alone`() = runBlocking {
        val old = SessionWindow("old", NOW - 40 * 86400, NOW - 40 * 86400 + 1800)
        val source = FakeSource(FetchResult.Ok(emptyList(), NOW))
        assertEquals(AutoMatchOutcome.NothingToMatch, auto(FakeStore(listOf(old)), source).run(CONFIG))
        assertTrue(source.asked.isEmpty())

        val p = period("p", evening.startUnix, 20)
        val store = FakeStore(listOf(evening), claimed = setOf("p"))
        auto(store, FakeSource(FetchResult.Ok(listOf(p), NOW))).run(CONFIG)
        assertTrue(store.attached.isEmpty())
    }

    @Test
    fun `the fetch window never exceeds what whoop-poc accepts`() = runBlocking {
        val edge = SessionWindow("edge", NOW - 30 * 86400 + 10, NOW - 30 * 86400 + 1800)
        val source = FakeSource(FetchResult.Ok(emptyList(), NOW))
        auto(FakeStore(listOf(edge)), source).run(CONFIG)
        val (since, until) = source.asked.single()
        assertTrue(until - since <= WORKOUTS_MAX_WINDOW_SECONDS)
    }

    @Test
    fun `runIfDue needs a config and throttles`() = runBlocking {
        val store = FakeStore(emptyList())
        val source = FakeSource(FetchResult.Unreachable)
        val last = LastRun(intervalMs = 60_000)
        val a = auto(store, source)
        assertEquals(AutoMatchOutcome.NotConfigured, a.runIfDue(null, last))
        assertEquals(AutoMatchOutcome.NothingToMatch, a.runIfDue(CONFIG, last))
        assertEquals(AutoMatchOutcome.TooSoon, a.runIfDue(CONFIG, last))
        assertTrue(last.tryStart(NOW * 1000 + 60_000))
    }
}
