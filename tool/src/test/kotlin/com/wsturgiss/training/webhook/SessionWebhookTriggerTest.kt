package com.wsturgiss.training.webhook

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The rules for when a session goes to the webhook. Times are epoch millis; [ACTIVE_SINCE] is when
 * the webhook was switched on, and [EDIT] a moment after it.
 */
class SessionWebhookTriggerTest {

    private fun state(
        lastEditedAt: Long = EDIT,
        completedAt: Long? = null,
        sentEditedAt: Long? = null,
        id: String = "s1",
    ) = DeliveryState(
        sessionId = id,
        kind = SessionKind.WEIGHTS,
        lastEditedAt = lastEditedAt,
        completedAt = completedAt,
        sentEditedAt = sentEditedAt,
    )

    private fun isDue(state: DeliveryState) = SessionWebhookTrigger.isDue(state, ACTIVE_SINCE)

    // --- "Complete workout" ---

    @Test
    fun `completed and never sent is due immediately`() {
        assertTrue(isDue(state(completedAt = EDIT)))
    }

    @Test
    fun `completed and already sent at its current edit is not due`() {
        assertFalse(isDue(state(completedAt = EDIT, sentEditedAt = EDIT)))
    }

    @Test
    fun `editing a completed session makes it due again immediately`() {
        val edited = state(lastEditedAt = EDIT + 1_000, completedAt = EDIT, sentEditedAt = EDIT)
        assertTrue(isDue(edited))
    }

    // --- Incomplete sessions ---

    @Test
    fun `an in-progress session is never due, however long it sits`() {
        assertFalse(isDue(state()))
        assertFalse(isDue(state(lastEditedAt = EDIT + 10.hoursMs)))
    }

    // --- Edits racing a send ---

    @Test
    fun `an edit that lands while a send is in flight is still unsent afterwards`() {
        // The send carried EDIT; the session was edited again before the send was recorded.
        val raced = state(lastEditedAt = EDIT + 500, completedAt = EDIT, sentEditedAt = EDIT)
        assertTrue(raced.hasUnsentChanges)
        assertTrue(isDue(raced))
    }

    @Test
    fun `an edit stamped earlier than the last send still counts as unsent`() {
        // Edit times are wall-clock; if the clock is set back, an edit can carry an older time.
        assertTrue(state(lastEditedAt = EDIT, completedAt = EDIT, sentEditedAt = EDIT + 1_000).hasUnsentChanges)
    }

    // --- activeSince cutoff ---

    @Test
    fun `history from before the webhook was switched on is never sent`() {
        val old = state(lastEditedAt = ACTIVE_SINCE - 1, completedAt = ACTIVE_SINCE - 1)
        assertFalse(isDue(old))
    }

    @Test
    fun `an old session edited after the webhook was switched on is sent`() {
        val revived = state(lastEditedAt = ACTIVE_SINCE, completedAt = ACTIVE_SINCE - 10.hoursMs)
        assertTrue(isDue(revived))
    }

    @Test
    fun `nothing is due while the webhook has never been switched on`() {
        assertFalse(SessionWebhookTrigger.isDue(state(completedAt = EDIT), activeSince = Long.MAX_VALUE))
    }

    // --- Heart rate changes (lastEditedAt is the session version, sessionEditedAt the user's edit) ---

    @Test
    fun `heart rate arriving for a session already sent since activeSince makes it due as an update`() {
        val sent = state(lastEditedAt = EDIT + 10.hoursMs, completedAt = EDIT, sentEditedAt = EDIT)
            .copy(sessionEditedAt = EDIT, lastSentAt = EDIT + 1_000)
        assertTrue(isDue(sent))
        assertTrue(SessionWebhookTrigger.isUpdate(sent, ACTIVE_SINCE))
    }

    @Test
    fun `heart rate arriving for an old session never sent does not post it`() {
        val old = state(lastEditedAt = EDIT, completedAt = ACTIVE_SINCE - 10.hoursMs)
            .copy(sessionEditedAt = ACTIVE_SINCE - 10.hoursMs)
        assertFalse(isDue(old))
    }

    @Test
    fun `a session sent to a previous URL is new to the current one`() {
        val sentBefore = state(lastEditedAt = EDIT, completedAt = EDIT, sentEditedAt = EDIT - 1)
            .copy(lastSentAt = ACTIVE_SINCE - 1)
        assertTrue(isDue(sentBefore))
        assertFalse(SessionWebhookTrigger.isUpdate(sentBefore, ACTIVE_SINCE))
    }

    // --- dueSessions ---

    @Test
    fun `dueSessions keeps only due sessions, oldest edit first`() {
        val states = listOf(
            state(id = "newer-complete", lastEditedAt = EDIT + 2.hoursMs, completedAt = EDIT + 2.hoursMs),
            state(id = "already-sent", lastEditedAt = EDIT, completedAt = EDIT, sentEditedAt = EDIT),
            state(id = "in-progress", lastEditedAt = EDIT),
            state(id = "complete", lastEditedAt = EDIT + 1.hoursMs, completedAt = EDIT + 1.hoursMs),
            state(id = "pre-webhook", lastEditedAt = ACTIVE_SINCE - 1, completedAt = ACTIVE_SINCE - 1),
        )
        assertEquals(
            listOf("complete", "newer-complete"),
            SessionWebhookTrigger.dueSessions(states, ACTIVE_SINCE).map { it.sessionId },
        )
    }

    private companion object {
        const val ACTIVE_SINCE = 1_761_300_000_000L
        const val EDIT = ACTIVE_SINCE + 60_000L

        val Int.hoursMs: Long get() = this * 3_600_000L
    }
}
