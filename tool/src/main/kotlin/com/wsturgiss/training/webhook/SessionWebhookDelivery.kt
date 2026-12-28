package com.wsturgiss.training.webhook

/** One session as it will be sent: the body, and the version recorded as sent if it is accepted. */
internal class PreparedDelivery(val body: String, val lastEditedAt: Long)

/** What one delivery run did. [failure] is the outcome that stopped it, or null if none did. */
internal data class DeliveryRun(val delivered: Int, val failure: DeliveryOutcome?) {
    /** The line shown under Settings → Webhook. */
    val summary: String
        get() = when (failure) {
            is DeliveryOutcome.Transient -> "${failure.reason} - will retry"
            is DeliveryOutcome.Rejected -> "Rejected: ${failure.reason}"
            else -> if (delivered == 1) "Sent 1 session" else "Sent $delivered sessions"
        }
}

/**
 * Posts each of [due] in order, the delivery loop of [SessionWebhook.deliverDue]. Plain
 * functions in, so it is tested on the JVM with fakes.
 *
 * - [prepare] loads a session as it stands now; null means it was deleted, and it is skipped.
 * - [markDelivered] records an accepted send, so the session is no longer due: the same version
 *   is never posted twice once the receiver has accepted it.
 * - A failed post stops the run, and nothing is recorded for that session, so it is still due on
 *   the next run (a retry with backoff, the next sweep, or after the app restarts).
 * - [stillActive] is checked before every post: switching the webhook off stops a run under way.
 */
internal suspend fun deliverSessions(
    due: List<DeliveryState>,
    prepare: suspend (DeliveryState) -> PreparedDelivery?,
    post: (String) -> DeliveryOutcome,
    markDelivered: suspend (DeliveryState, PreparedDelivery) -> Unit,
    stillActive: suspend () -> Boolean = { true },
): DeliveryRun {
    var delivered = 0
    for (state in due) {
        if (!stillActive()) break
        val prepared = prepare(state) ?: continue
        when (val outcome = post(prepared.body)) {
            DeliveryOutcome.Delivered -> {
                markDelivered(state, prepared)
                delivered++
            }
            // Either way the rest would almost certainly fail the same way (offline, bad token),
            // so stop rather than hammer the receiver.
            is DeliveryOutcome.Transient, is DeliveryOutcome.Rejected -> return DeliveryRun(delivered, outcome)
        }
    }
    return DeliveryRun(delivered, null)
}
