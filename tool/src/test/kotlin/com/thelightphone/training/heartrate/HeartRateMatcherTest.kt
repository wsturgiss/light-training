package com.thelightphone.training.heartrate

import com.thelightphone.training.model.CardioSession
import com.thelightphone.training.model.WorkoutSession
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private const val T0 = 1_794_573_180L          // 2026-11-13 07:33 EST

internal fun period(id: String, start: Long, minutes: Int, avg: Int = 140, max: Int = 156) =
    HrPeriod(id, start, start + minutes * 60L, avg, max, mapOf("Z2" to minutes * 60))

class HeartRateMatcherTest {
    private val session = SessionWindow("s1", T0, T0 + 20 * 60)
    private val synced = T0 + 3600

    @Test
    fun `one overlapping period is a single match`() {
        val p = period("2026-11-13-0733", T0 + 60, 10)
        assertEquals(MatchResult.Single(p), matchSession(session, listOf(p, period("other", T0 + 7200, 15)), synced))
    }

    @Test
    fun `a period just outside the window still fits within the slack`() {
        val before = period("warmup", T0 - 15 * 60, 11)          // ends 4 min before the session starts
        assertEquals(MatchResult.Single(before), matchSession(session, listOf(before), synced))
        val tooEarly = period("earlier", T0 - 30 * 60, 20)       // ends 10 min before
        assertEquals(MatchResult.NoMatch, matchSession(session, listOf(tooEarly), synced))
    }

    @Test
    fun `two overlapping periods are ambiguous, oldest first`() {
        val a = period("a", T0 + 600, 10)
        val b = period("b", T0, 10)
        assertEquals(MatchResult.Ambiguous(listOf(b, a)), matchSession(session, listOf(a, b), synced))
    }

    @Test
    fun `nothing is decided until the source has synced past the session`() {
        val p = period("p", T0, 10)
        assertEquals(MatchResult.Pending, matchSession(session, listOf(p), newestUnix = T0 + 20 * 60))
        assertEquals(MatchResult.Pending, matchSession(session, emptyList(), newestUnix = null))
        assertEquals(MatchResult.Single(p), matchSession(session, listOf(p), newestUnix = T0 + 25 * 60))
    }

    @Test
    fun `a period claimed by another session does not fit`() {
        val p = period("p", T0, 10)
        assertEquals(MatchResult.NoMatch, matchSession(session, listOf(p), synced, claimed = setOf("p")))
    }

    @Test
    fun `auto-match skips a period that fits two sessions`() {
        val shared = period("shared", T0 + 600, 30)
        val other = SessionWindow("s2", T0 + 1500, T0 + 2400)
        assertEquals(emptyMap(), autoMatches(listOf(session, other), listOf(shared), synced, emptySet()))
        val own = period("own", T0 + 5000, 10)
        val later = SessionWindow("s3", T0 + 4900, T0 + 5800)
        assertEquals(mapOf("s3" to own), autoMatches(listOf(session, later), listOf(own), T0 + 9000, emptySet()))
    }

    @Test
    fun `picker lists overlapping periods first, then the nearest`() {
        val fit = period("fit", T0, 10)
        val near = period("near", T0 + 3600, 10)
        val far = period("far", T0 + 86400, 10)
        val taken = period("taken", T0 + 300, 10)
        assertEquals(listOf(fit, near, far), pickerOrder(session, listOf(far, near, taken, fit), setOf("taken")))
        assertEquals(listOf(far, near, fit), pickerOrder(null, listOf(fit, far, near), emptySet()))
    }

    @Test
    fun `strength window runs from creation to the last edit, capped at three hours`() {
        val s = WorkoutSession("w", "W", LocalDate.of(2026, 11, 13), emptyList(), createdAt = T0 * 1000, updatedAt = (T0 + 2400) * 1000)
        assertEquals(SessionWindow("w", T0, T0 + 2400), strengthWindow(s))
        val editedNextDay = s.copy(updatedAt = (T0 + 86400) * 1000)
        assertEquals(SessionWindow("w", T0, T0 + STRENGTH_MAX_SECONDS), strengthWindow(editedNextDay))
        assertNull(strengthWindow(s.copy(createdAt = 0)))
    }

    @Test
    fun `cardio window ends when it was saved and lasts its duration`() {
        val c = CardioSession("c", "running", LocalDate.of(2026, 11, 13), durationSeconds = 1800, createdAt = (T0 + 1800) * 1000)
        assertEquals(SessionWindow("c", T0, T0 + 1800), cardioWindow(c))
        assertNull(cardioWindow(c.copy(createdAt = 0)))
    }
}
