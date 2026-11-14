package com.thelightphone.training.heartrate

import com.thelightphone.training.model.CardioSession
import com.thelightphone.training.model.HeartRateSummary
import com.thelightphone.training.model.WorkoutSession

/** The whoop-poc source name stored in [HeartRateSummary.source]. */
const val WHOOP_POC_SOURCE = "whoop-poc"

/** A period overlaps a session if it overlaps the session's window widened by this, each side. */
const val MATCH_SLACK_SECONDS = 5 * 60L

/** A strength session's window ends at its last edit, but never more than this after it starts. */
const val STRENGTH_MAX_SECONDS = 3 * 60 * 60L

/** When a session ran, in unix seconds, as far as the app knows. */
data class SessionWindow(val sessionId: String, val startUnix: Long, val endUnix: Long)

/** A period of elevated heart rate reported by a source (whoop-poc: a detected workout). */
data class HrPeriod(
    val id: String,
    val startUnix: Long,
    val endUnix: Long,
    val avgBpm: Int,
    val maxBpm: Int,
    val zoneSeconds: Map<String, Int>,
) {
    fun toSummary(source: String = WHOOP_POC_SOURCE): HeartRateSummary =
        HeartRateSummary(source, id, startUnix, endUnix, avgBpm, maxBpm, zoneSeconds)
}

/**
 * A strength session runs from creation to its last edit, capped at [STRENGTH_MAX_SECONDS] so a
 * later edit doesn't stretch it over the following days. Null for sessions with no creation time.
 */
fun strengthWindow(session: WorkoutSession): SessionWindow? {
    if (session.createdAt <= 0) return null
    val start = session.createdAt / 1000
    val end = (session.updatedAt / 1000).coerceIn(start, start + STRENGTH_MAX_SECONDS)
    return SessionWindow(session.id, start, end)
}

/** A cardio session is saved when its timer stops: it ran for [CardioSession.durationSeconds]
 * before [CardioSession.createdAt]. Null for sessions with no creation time. */
fun cardioWindow(session: CardioSession): SessionWindow? {
    if (session.createdAt <= 0) return null
    val end = session.createdAt / 1000
    return SessionWindow(session.id, end - session.durationSeconds.coerceAtLeast(0), end)
}

fun overlaps(period: HrPeriod, window: SessionWindow): Boolean =
    period.startUnix < window.endUnix + MATCH_SLACK_SECONDS &&
        period.endUnix > window.startUnix - MATCH_SLACK_SECONDS

sealed interface MatchResult {
    /** Exactly one period fits: attach it. */
    data class Single(val period: HrPeriod) : MatchResult

    /** More than one fits: the user picks. */
    data class Ambiguous(val periods: List<HrPeriod>) : MatchResult

    /** The source has data past the session and nothing fits: the user may pick another. */
    data object NoMatch : MatchResult

    /** The source hasn't synced past the session's end yet; ask again later. */
    data object Pending : MatchResult
}

/**
 * Matches one session against [periods]. [newestUnix] is the newest data the source holds;
 * until it reaches past the window, a period could still grow or appear, so the answer is
 * [MatchResult.Pending]. Periods in [claimed] (attached to other sessions) don't fit.
 */
fun matchSession(
    window: SessionWindow,
    periods: List<HrPeriod>,
    newestUnix: Long?,
    claimed: Set<String> = emptySet(),
): MatchResult {
    if (newestUnix == null || newestUnix < window.endUnix + MATCH_SLACK_SECONDS) return MatchResult.Pending
    val fits = periods.filter { it.id !in claimed && overlaps(it, window) }
    return when (fits.size) {
        0 -> MatchResult.NoMatch
        1 -> MatchResult.Single(fits.single())
        else -> MatchResult.Ambiguous(fits.sortedBy { it.startUnix })
    }
}

/**
 * Auto-match for many sessions at once: each session id to the period to attach. A session gets
 * one only when [matchSession] says [MatchResult.Single] and no other session in [windows] also
 * fits that period (two sessions over one period are for the user to sort out).
 */
fun autoMatches(
    windows: List<SessionWindow>,
    periods: List<HrPeriod>,
    newestUnix: Long?,
    claimed: Set<String>,
): Map<String, HrPeriod> {
    val singles = windows.mapNotNull { window ->
        (matchSession(window, periods, newestUnix, claimed) as? MatchResult.Single)?.let { window to it.period }
    }
    return singles
        .filter { (window, period) -> windows.none { it != window && overlaps(period, it) } }
        .associate { (window, period) -> window.sessionId to period }
}

/**
 * Periods for the manual picker: unclaimed ones, those overlapping [window] first (in time
 * order), then the rest nearest the window first.
 */
fun pickerOrder(window: SessionWindow?, periods: List<HrPeriod>, claimed: Set<String>): List<HrPeriod> {
    val free = periods.filter { it.id !in claimed }
    if (window == null) return free.sortedByDescending { it.startUnix }
    val (fit, rest) = free.partition { overlaps(it, window) }
    val mid = (window.startUnix + window.endUnix) / 2
    return fit.sortedBy { it.startUnix } + rest.sortedBy { kotlin.math.abs((it.startUnix + it.endUnix) / 2 - mid) }
}
