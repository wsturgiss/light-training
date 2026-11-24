package com.thelightphone.training.heartrate

import com.thelightphone.training.model.SessionHeartRate

/** What reading a session's own window again means for its stored heart rate. */
sealed interface RecheckResult {
    /** The session is [SessionHeartRate.Declined] or [SessionHeartRate.Attached]; it isn't read again. */
    data object NotEligible : RecheckResult

    /** Store [value] and send the coach webhook its update. */
    data class Store(val value: SessionHeartRate) : RecheckResult

    /** The source has synced past the session and still recorded nothing; the stored value already says so. */
    data object Unchanged : RecheckResult

    /** The source hasn't synced past the session yet; the stored value stays. */
    data object NotSynced : RecheckResult

    /** The read failed; the stored value stays. */
    data class Failed(val result: FetchResult) : RecheckResult
}

/** Whether a session's own window may be read again: no heart rate yet, or none recorded. */
fun canRecheck(current: SessionHeartRate?): Boolean = current == null || current is SessionHeartRate.NoData

/**
 * Decides what to store after reading [window] for a session whose heart rate is [current].
 * Covered with readings attaches them (auto); covered with none records
 * [SessionHeartRate.NoData], unless that is already what is stored.
 */
fun recheckResult(
    current: SessionHeartRate?,
    window: SessionWindow,
    read: WindowResult,
    sourceName: String = WHOOP_POC_SOURCE,
): RecheckResult {
    if (!canRecheck(current)) return RecheckResult.NotEligible
    return when (read) {
        is WindowResult.Failed -> RecheckResult.Failed(read.result)
        is WindowResult.Ok -> when {
            !read.covered -> RecheckResult.NotSynced
            read.summary != null -> RecheckResult.Store(SessionHeartRate.Attached(read.summary, auto = true))
            else -> {
                val noData = SessionHeartRate.NoData(sourceName, window.startUnix, window.endUnix)
                if (noData == current) RecheckResult.Unchanged else RecheckResult.Store(noData)
            }
        }
    }
}
