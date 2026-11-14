package com.thelightphone.training.heartrate

import com.thelightphone.training.model.HeartRateSummary

/** What auto-match reads and writes; [com.thelightphone.training.model.TrainingRepository]
 * implements it in the app, a fake in tests. */
interface HeartRateStore {
    /** Windows of cardio sessions with no heart-rate row (neither attached nor declined).
     * Sessions without a known window are left out. */
    suspend fun unmatchedWindows(): List<SessionWindow>

    /** [HeartRateSummary.sourceId]s already attached to some session, for [source]. */
    suspend fun claimedSourceIds(source: String): Set<String>

    suspend fun attachHeartRate(sessionId: String, summary: HeartRateSummary, auto: Boolean)
}

/** Only cardio sessions that started this recently are auto-matched. */
const val AUTO_MATCH_LOOKBACK_SECONDS = 30 * 86400L

/** Fetch from this long before the oldest session, so a period that began before it is listed. */
const val FETCH_LEAD_SECONDS = 3 * 3600L

/** Auto-match runs at most this often (home-screen shows are frequent). */
const val AUTO_MATCH_INTERVAL_MS = 5 * 60_000L

sealed interface AutoMatchOutcome {
    /** No URL or token set. */
    data object NotConfigured : AutoMatchOutcome

    /** Ran less than [AUTO_MATCH_INTERVAL_MS] ago. */
    data object TooSoon : AutoMatchOutcome

    /** No recent session is waiting for heart rate. */
    data object NothingToMatch : AutoMatchOutcome

    /** The fetch didn't succeed (usually: not on home Wi-Fi). Nothing changed. */
    data class FetchFailed(val result: FetchResult) : AutoMatchOutcome

    /** [attached] sessions got heart rate; [waiting] are still unmatched (pending, none, ambiguous). */
    data class Done(val attached: Int, val waiting: Int) : AutoMatchOutcome
}

/**
 * Attaches heart rate to every recent unmatched session that exactly one period fits (see
 * [autoMatches]). Failures change nothing and are retried on a later run.
 */
class HeartRateAutoMatch(
    private val store: HeartRateStore,
    private val sourceFor: (HeartRateConfig) -> PeriodSource = { WhoopPocClient(it) },
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) {
    /** [lastRunMs] is read and updated here; pass the same holder each time to throttle. */
    suspend fun runIfDue(config: HeartRateConfig?, lastRunMs: LastRun): AutoMatchOutcome {
        if (config == null) return AutoMatchOutcome.NotConfigured
        val now = nowMs()
        if (!lastRunMs.tryStart(now)) return AutoMatchOutcome.TooSoon
        return run(config)
    }

    suspend fun run(config: HeartRateConfig): AutoMatchOutcome {
        val nowUnix = nowMs() / 1000
        val windows = store.unmatchedWindows().filter { it.startUnix >= nowUnix - AUTO_MATCH_LOOKBACK_SECONDS }
        if (windows.isEmpty()) return AutoMatchOutcome.NothingToMatch
        val since = (windows.minOf { it.startUnix } - FETCH_LEAD_SECONDS)
            .coerceAtLeast(nowUnix - WORKOUTS_MAX_WINDOW_SECONDS + 60)
        val result = sourceFor(config).fetch(since, nowUnix)
        if (result !is FetchResult.Ok) return AutoMatchOutcome.FetchFailed(result)
        val claimed = store.claimedSourceIds(WHOOP_POC_SOURCE)
        val matches = autoMatches(windows, result.periods, result.newestUnix, claimed)
        matches.forEach { (sessionId, period) -> store.attachHeartRate(sessionId, period.toSummary(), auto = true) }
        return AutoMatchOutcome.Done(attached = matches.size, waiting = windows.size - matches.size)
    }
}

/** When auto-match last ran, shared by every caller in the process. */
class LastRun(private val intervalMs: Long = AUTO_MATCH_INTERVAL_MS) {
    private var lastMs: Long? = null

    /** True (and records [nowMs]) when the last run was at least [intervalMs] ago. */
    @Synchronized
    fun tryStart(nowMs: Long): Boolean {
        val last = lastMs
        if (last != null && nowMs - last < intervalMs) return false
        lastMs = nowMs
        return true
    }

    companion object {
        val process = LastRun()
    }
}
