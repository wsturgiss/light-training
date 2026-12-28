package com.wsturgiss.training.heartrate

import com.wsturgiss.training.model.SessionHeartRate

/** What auto-match reads and writes; [com.wsturgiss.training.model.HeartRateRepository]
 * implements it in the app, a fake in tests. */
interface HeartRateStore {
    /** Windows of cardio sessions with no heart-rate row (neither attached, no data, nor
     * declined). Sessions without a known window are left out. */
    suspend fun unmatchedWindows(): List<SessionWindow>

    suspend fun recordHeartRate(sessionId: String, value: SessionHeartRate)
}

/** At most this many sessions are read per run, newest first; the rest wait for the next run.
 * Bounds the first run's back-fill of older sessions. */
const val AUTO_MATCH_MAX_SESSIONS = 20

/** Auto-match runs at most this often (home-screen shows and webhook runs are frequent). */
const val AUTO_MATCH_INTERVAL_MS = 5 * 60_000L

sealed interface AutoMatchOutcome {
    /** No source address set. */
    data object NotConfigured : AutoMatchOutcome

    /** Ran less than [AUTO_MATCH_INTERVAL_MS] ago. */
    data object TooSoon : AutoMatchOutcome

    /** No session is waiting for heart rate. */
    data object NothingToMatch : AutoMatchOutcome

    /**
     * [attached] sessions got heart rate and [noData] were found to have none (both final).
     * [waiting] are still without either: not yet synced, not read this run, or not read
     * because of [failure] (usually: not on the source's network), which stopped the run early.
     * [source] is the name the source answered with, or null if no read succeeded.
     */
    data class Done(
        val attached: Int,
        val noData: Int,
        val waiting: Int,
        val failure: SourceFailure? = null,
        val source: String? = null,
    ) : AutoMatchOutcome
}

/**
 * Reads each waiting cardio session's own window from the heart-rate source and records what
 * it finds: the summary when the source has stored everything past the session and recorded
 * something, [SessionHeartRate.NoData] when it has and recorded nothing. A session the source
 * hasn't covered yet is left alone and read again on a later run, which also covers
 * back-filling older sessions. Every session is read on its own, so overlapping sessions each
 * get the heart rate of their own span.
 */
class HeartRateAutoMatch(
    private val store: HeartRateStore,
    private val sourceFor: (HeartRateConfig) -> WindowHeartRateSource = { HeartRateSourceClient(it) },
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) {
    /** [lastRun] is read and updated here; pass the same holder each time to throttle. */
    suspend fun runIfDue(config: HeartRateConfig?, lastRun: LastRun): AutoMatchOutcome {
        if (config == null) return AutoMatchOutcome.NotConfigured
        if (!lastRun.tryStart(nowMs())) return AutoMatchOutcome.TooSoon
        return run(config)
    }

    suspend fun run(config: HeartRateConfig): AutoMatchOutcome {
        val windows = store.unmatchedWindows().filter(::isReadable).sortedByDescending { it.endUnix }
        if (windows.isEmpty()) return AutoMatchOutcome.NothingToMatch
        val source = sourceFor(config)
        var attached = 0
        var noData = 0
        var failure: SourceFailure? = null
        var sourceName: String? = null
        for (window in windows.take(AUTO_MATCH_MAX_SESSIONS)) {
            when (val result = source.heartRate(window)) {
                is WindowResult.Ok -> {
                    sourceName = result.source
                    when {
                        !result.covered -> Unit // not stored past the session yet: next run
                        result.summary != null -> {
                            store.recordHeartRate(window.sessionId, SessionHeartRate.Attached(result.summary, auto = true))
                            attached++
                        }
                        else -> {
                            store.recordHeartRate(
                                window.sessionId,
                                SessionHeartRate.NoData(result.source, window.startUnix, window.endUnix),
                            )
                            noData++
                        }
                    }
                }
                is WindowResult.Failed -> {
                    failure = result.failure
                    // An error for this one window (e.g. a 400) shouldn't hold up the others; no
                    // connection, a bad token, or a live-only source fails the same way for every one.
                    if (result.failure !is SourceFailure.Failed) break
                }
            }
        }
        return AutoMatchOutcome.Done(attached, noData, windows.size - attached - noData, failure, sourceName)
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
