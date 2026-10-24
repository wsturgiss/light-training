package com.thelightphone.training.webhook

import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/** Which table a session lives in; the two kinds are loaded and serialized differently. */
internal enum class SessionKind { WEIGHTS, CARDIO }

/**
 * What the webhook needs to know about one session to decide whether to send it. Plain values
 * with no Room or Android surface, so [CoachWebhookTrigger] can be tested on the JVM.
 */
internal data class DeliveryState(
    val sessionId: String,
    val kind: SessionKind,
    /** The session's `updatedAt`: its last edit, in epoch millis. */
    val lastEditedAt: Long,
    val completedAt: Long?,
    /** The [lastEditedAt] the last successful send carried; null if never sent. */
    val sentEditedAt: Long?,
) {
    /** Never sent, or edited since the last send. */
    val hasUnsentChanges: Boolean
        get() = sentEditedAt != lastEditedAt
}

/**
 * Decides which sessions are due to go to the coach webhook.
 *
 * A session is due when it has changes the receiver hasn't seen, and either:
 * - it is complete -- the user tapped "Complete workout", or edited a session that was already
 *   complete (cardio counts as complete from the moment it is logged); or
 * - it has sat unedited for [IDLE_FALLBACK] -- the user walked away without tapping "Complete
 *   workout", so the coach still hears about it.
 *
 * Only sessions edited at or after the webhook's `activeSince` are ever considered. Without
 * that cutoff, switching the webhook on would immediately post the user's entire history, since
 * every pre-existing session is "never sent" and long idle.
 *
 * "Unsent changes" compares the edit time a send carried with the session's current one, rather
 * than comparing the send time with the edit time: an edit landing while a send is in flight is
 * then still unsent afterwards, which a wall-clock comparison would get wrong.
 */
internal object CoachWebhookTrigger {
    val IDLE_FALLBACK: Duration = 45.minutes

    fun isDue(state: DeliveryState, now: Long, activeSince: Long): Boolean {
        if (state.lastEditedAt < activeSince) return false
        if (!state.hasUnsentChanges) return false
        if (state.completedAt != null) return true
        return now - state.lastEditedAt >= IDLE_FALLBACK.inWholeMilliseconds
    }

    /** The sessions in [states] that are due, oldest edit first. */
    fun dueSessions(states: List<DeliveryState>, now: Long, activeSince: Long): List<DeliveryState> =
        states.filter { isDue(it, now, activeSince) }.sortedBy { it.lastEditedAt }
}
