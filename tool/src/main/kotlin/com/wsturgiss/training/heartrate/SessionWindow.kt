package com.wsturgiss.training.heartrate

import com.wsturgiss.training.model.CardioSession

/** When a session ran, in unix seconds, as far as the app knows. Heart rate is matched to cardio
 * sessions only ([cardioWindow]). */
data class SessionWindow(val sessionId: String, val startUnix: Long, val endUnix: Long)

/** A cardio session is saved when its timer stops: it ran for [CardioSession.durationSeconds]
 * before [CardioSession.createdAt]. Null for sessions with no creation time. */
fun cardioWindow(session: CardioSession): SessionWindow? {
    if (session.createdAt <= 0) return null
    val end = session.createdAt / 1000
    return SessionWindow(session.id, end - session.durationSeconds.coerceAtLeast(0), end)
}

/** Whether a window can be read at all: `/v1/hr/range` refuses an empty one. */
fun isReadable(window: SessionWindow): Boolean = window.endUnix > window.startUnix
