package com.wsturgiss.training.webhook

/** Which table a session lives in; the two kinds are loaded and serialized differently. */
internal enum class SessionKind { WEIGHTS, CARDIO }

/**
 * What the webhook needs to know about one session to decide whether to send it. Plain values
 * with no Room or Android surface, so [SessionWebhookTrigger] can be tested on the JVM.
 */
internal data class DeliveryState(
    val sessionId: String,
    val kind: SessionKind,
    /** The session's version, in epoch millis: the later of its `updatedAt` and its heart rate's
     * last change (sessionVersion). Sent as the payload's `lastEditedAt`. */
    val lastEditedAt: Long,
    /** The session's own `updatedAt`: the user's last edit, ignoring heart rate. */
    val sessionEditedAt: Long = lastEditedAt,
    val completedAt: Long?,
    /** The [lastEditedAt] the last successful send carried; null if never sent. */
    val sentEditedAt: Long?,
    /** Epoch millis of the last successful send; null if never sent. */
    val lastSentAt: Long? = null,
) {
    /** Never sent, or edited since the last send. */
    val hasUnsentChanges: Boolean
        get() = sentEditedAt != lastEditedAt
}

/**
 * Decides which sessions are due to go to the webhook.
 *
 * A session is due when it is complete -- the user tapped "Complete workout" (cardio counts as
 * complete from the moment it is saved) -- and has changes the receiver hasn't seen: it was
 * never sent, it was edited after it was sent, or its heart rate arrived after it was sent.
 * Sessions that were never completed are never sent.
 *
 * Only sessions the user edited at or after the webhook's `activeSince`, or that were already
 * sent at or after it, are ever considered. Without that cutoff, switching the webhook on would
 * immediately post the user's entire history, since every pre-existing session is "never sent".
 * Heart rate arriving for an old session counts as a change only if the receiver already has the
 * session: back-filling heart rate doesn't post history either.
 *
 * "Unsent changes" compares the version a send carried with the session's current one, rather
 * than comparing the send time with the edit time: an edit landing while a send is in flight is
 * then still unsent afterwards, which a wall-clock comparison would get wrong.
 */
internal object SessionWebhookTrigger {
    fun isDue(state: DeliveryState, activeSince: Long): Boolean =
        state.completedAt != null && state.hasUnsentChanges && isEligible(state, activeSince)

    /** Edited by the user since [activeSince], or already sent to the receiver since then. */
    fun isEligible(state: DeliveryState, activeSince: Long): Boolean =
        state.sessionEditedAt >= activeSince || (state.lastSentAt != null && state.lastSentAt >= activeSince)

    /** Whether the receiver already has an earlier version of the session: the payload's
     * `deliveryType` is "update" rather than "new". */
    fun isUpdate(state: DeliveryState, activeSince: Long): Boolean =
        state.lastSentAt != null && state.lastSentAt >= activeSince

    /** The sessions in [states] that are due, oldest edit first. */
    fun dueSessions(states: List<DeliveryState>, activeSince: Long): List<DeliveryState> =
        states.filter { isDue(it, activeSince) }.sortedBy { it.lastEditedAt }
}
