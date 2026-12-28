package com.wsturgiss.training.webhook

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The delivery run end to end against fakes: [SessionWebhookTrigger] picks what is due from a
 * stored delivery state, [deliverSessions] posts it, and accepted sends are recorded back. The
 * store stands in for Room's `last_sent_at` / `sent_updated_at` columns, so a new run over the
 * same store is what the app sees after a restart.
 */
class SessionWebhookDeliveryTest {

    /** Delivery state per session, as the Room columns hold it. */
    private class FakeDeliveryStore(states: List<DeliveryState>) {
        val states = states.associateBy { it.sessionId }.toMutableMap()

        fun markDelivered(state: DeliveryState, prepared: PreparedDelivery, sentAt: Long) {
            states[state.sessionId] = states.getValue(state.sessionId).copy(sentEditedAt = prepared.lastEditedAt, lastSentAt = sentAt)
        }
    }

    /** A receiver that answers each post with the next of [outcomes] (the last one repeats). */
    private class FakeReceiver(private vararg val outcomes: DeliveryOutcome) {
        val bodies = mutableListOf<String>()

        fun post(body: String): DeliveryOutcome {
            bodies += body
            return outcomes[minOf(bodies.size - 1, outcomes.size - 1)]
        }
    }

    private fun completed(id: String, at: Long = EDIT) =
        DeliveryState(id, SessionKind.WEIGHTS, lastEditedAt = at, completedAt = at, sentEditedAt = null)

    /** One run, as SessionWebhook.deliverDue does it. */
    private fun run(
        store: FakeDeliveryStore,
        receiver: FakeReceiver,
        sentAt: Long = EDIT + 1_000,
        stillActive: suspend () -> Boolean = { true },
        deleted: Set<String> = emptySet(),
    ): DeliveryRun = runBlocking {
        val due = SessionWebhookTrigger.dueSessions(store.states.values.toList(), ACTIVE_SINCE)
        deliverSessions(
            due,
            prepare = { s -> if (s.sessionId in deleted) null else PreparedDelivery("""{"sessionId":"${s.sessionId}"}""", s.lastEditedAt) },
            post = receiver::post,
            markDelivered = { s, p -> store.markDelivered(s, p, sentAt) },
            stillActive = stillActive,
        )
    }

    @Test
    fun `offline delivery is kept and sent on a later run, then never again`() {
        val store = FakeDeliveryStore(listOf(completed("a")))

        // Offline: nothing is recorded, and the run asks to be retried.
        val offline = run(store, FakeReceiver(DeliveryOutcome.Transient("Offline or unknown host")))
        assertEquals(DeliveryRun(0, DeliveryOutcome.Transient("Offline or unknown host")), offline)
        assertEquals("Offline or unknown host - will retry", offline.summary)
        assertEquals(null, store.states.getValue("a").sentEditedAt)

        // The app restarts: the stored state still says "a" is due, and this time it goes out.
        val online = FakeReceiver(DeliveryOutcome.Delivered)
        assertEquals(DeliveryRun(1, null), run(store, online))
        assertEquals(1, online.bodies.size)

        // Duplicate prevention: nothing changed, so nothing is due and nothing is posted again.
        val again = FakeReceiver(DeliveryOutcome.Delivered)
        assertEquals(DeliveryRun(0, null), run(store, again))
        assertTrue(again.bodies.isEmpty())
    }

    @Test
    fun `a failure part way stops the run and keeps the rest due`() {
        val store = FakeDeliveryStore(listOf(completed("a", EDIT), completed("b", EDIT + 1), completed("c", EDIT + 2)))
        val receiver = FakeReceiver(DeliveryOutcome.Delivered, DeliveryOutcome.Transient("Timed out"))
        assertEquals(DeliveryRun(1, DeliveryOutcome.Transient("Timed out")), run(store, receiver))
        assertEquals(2, receiver.bodies.size) // "c" was never tried
        assertEquals(
            listOf("b", "c"),
            SessionWebhookTrigger.dueSessions(store.states.values.toList(), ACTIVE_SINCE).map { it.sessionId },
        )
    }

    @Test
    fun `a rejected send stops the run without retrying`() {
        val store = FakeDeliveryStore(listOf(completed("a"), completed("b", EDIT + 1)))
        val result = run(store, FakeReceiver(DeliveryOutcome.Rejected("HTTP 401")))
        assertEquals(DeliveryRun(0, DeliveryOutcome.Rejected("HTTP 401")), result)
        assertEquals("Rejected: HTTP 401", result.summary)
    }

    @Test
    fun `switching the webhook off stops a run under way`() {
        val store = FakeDeliveryStore(listOf(completed("a"), completed("b", EDIT + 1)))
        var checks = 0
        val receiver = FakeReceiver(DeliveryOutcome.Delivered)
        val result = run(store, receiver, stillActive = { checks++ == 0 })
        assertEquals(DeliveryRun(1, null), result)
        assertEquals(1, receiver.bodies.size)
    }

    @Test
    fun `a session deleted since it was listed is skipped`() {
        val store = FakeDeliveryStore(listOf(completed("gone"), completed("kept", EDIT + 1)))
        val receiver = FakeReceiver(DeliveryOutcome.Delivered)
        assertEquals(DeliveryRun(1, null), run(store, receiver, deleted = setOf("gone")))
        assertEquals(listOf("""{"sessionId":"kept"}"""), receiver.bodies)
    }

    @Test
    fun `in-progress sessions are never posted`() {
        val store = FakeDeliveryStore(listOf(completed("a").copy(completedAt = null)))
        val receiver = FakeReceiver(DeliveryOutcome.Delivered)
        assertEquals(DeliveryRun(0, null), run(store, receiver))
        assertTrue(receiver.bodies.isEmpty())
    }

    @Test
    fun `the webhook is off by default, without a URL, and until switched on`() {
        // Defaults: no URL, not enabled, activeSince unset (Long.MAX_VALUE).
        assertFalse(SessionWebhook.Config(url = "", enabled = false, activeSince = Long.MAX_VALUE).isActive)
        assertFalse(SessionWebhook.Config(url = "https://example.com/hook", enabled = false, activeSince = 1).isActive)
        assertFalse(SessionWebhook.Config(url = "", enabled = true, activeSince = 1).isActive)
        assertTrue(SessionWebhook.Config(url = "https://example.com/hook", enabled = true, activeSince = 1).isActive)
        // And with activeSince unset nothing would be due anyway.
        assertTrue(SessionWebhookTrigger.dueSessions(listOf(completed("a")), Long.MAX_VALUE).isEmpty())
    }

    private companion object {
        const val ACTIVE_SINCE = 1_761_300_000_000L
        const val EDIT = ACTIVE_SINCE + 60_000L
    }
}
