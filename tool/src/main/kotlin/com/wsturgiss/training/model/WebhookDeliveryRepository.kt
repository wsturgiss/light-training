package com.wsturgiss.training.model

import com.wsturgiss.training.webhook.DeliveryState
import com.wsturgiss.training.webhook.SessionKind

/**
 * The webhook's per-session delivery state: the `last_sent_at` and `sent_updated_at` columns of
 * both session tables. Kept apart from [TrainingRepository], whose session writes never touch
 * these columns.
 */
class WebhookDeliveryRepository internal constructor(database: TrainingDatabase) {
    private val sessionDao = database.workoutSessionDao()
    private val cardioSessionDao = database.cardioSessionDao()

    /** Every session of either kind edited, or sent, at or after [since]. */
    internal suspend fun deliveryStates(since: Long): List<DeliveryState> =
        sessionDao.deliveryStates(since).map { it.toDeliveryState(SessionKind.WEIGHTS) } +
            cardioSessionDao.deliveryStates(since).map { it.toDeliveryState(SessionKind.CARDIO) }

    /**
     * Records that the receiver accepted [id] as it stood at [sentEditedAt]. Deliberately not an
     * edit: `updated_at` is untouched, so this neither re-triggers a send nor moves the
     * session's backup window.
     */
    internal suspend fun markDelivered(kind: SessionKind, id: String, sentAt: Long, sentEditedAt: Long) {
        when (kind) {
            SessionKind.WEIGHTS -> sessionDao.markSent(id, sentAt, sentEditedAt)
            SessionKind.CARDIO -> cardioSessionDao.markSent(id, sentAt, sentEditedAt)
        }
    }
}

/** A session's version: the later of its own last edit and its heart rate's last change. The
 * webhook's `lastEditedAt` uses it. */
internal fun sessionVersion(sessionUpdatedAt: Long, heartRateUpdatedAt: Long?): Long =
    maxOf(sessionUpdatedAt, heartRateUpdatedAt ?: Long.MIN_VALUE)

private fun DeliveryStateRow.toDeliveryState(kind: SessionKind): DeliveryState = DeliveryState(
    sessionId = id,
    kind = kind,
    lastEditedAt = sessionVersion(updatedAt, heartRateUpdatedAt),
    sessionEditedAt = updatedAt,
    completedAt = completedAt,
    sentEditedAt = sentUpdatedAt,
    lastSentAt = lastSentAt,
)
