package com.wsturgiss.training.heartrate

import com.wsturgiss.training.model.SessionHeartRate

/** What reading a session's own window again means for its stored heart rate. */
sealed interface RecheckResult {
    /** The session already has heart rate attached; it isn't read again. */
    data object NotEligible : RecheckResult

    /** Store [value] and send the webhook its update. */
    data class Store(val value: SessionHeartRate) : RecheckResult

    /** The source has stored everything past the session and still recorded nothing; the stored value already says so. */
    data object Unchanged : RecheckResult

    /** The source hasn't stored everything past the session yet; the stored value stays. */
    data object NotSynced : RecheckResult

    /** The read failed; the stored value stays. */
    data class Failed(val failure: SourceFailure) : RecheckResult
}

/**
 * Whether "Check again" may read a session's own window: anything but attached heart rate.
 * A declined session can be checked again by hand; auto-match still leaves it alone.
 */
fun canRecheck(current: SessionHeartRate?): Boolean = current !is SessionHeartRate.Attached

/**
 * Decides what to store after reading [window] for a session whose heart rate is [current].
 * Covered with readings attaches them (auto); covered with none records
 * [SessionHeartRate.NoData], unless that is already what is stored.
 */
fun recheckResult(
    current: SessionHeartRate?,
    window: SessionWindow,
    read: WindowResult,
): RecheckResult {
    if (!canRecheck(current)) return RecheckResult.NotEligible
    return when (read) {
        is WindowResult.Failed -> RecheckResult.Failed(read.failure)
        is WindowResult.Ok -> when {
            !read.covered -> RecheckResult.NotSynced
            read.summary != null -> RecheckResult.Store(SessionHeartRate.Attached(read.summary, auto = true))
            else -> {
                val noData = SessionHeartRate.NoData(read.source, window.startUnix, window.endUnix)
                if (noData == current) RecheckResult.Unchanged else RecheckResult.Store(noData)
            }
        }
    }
}
