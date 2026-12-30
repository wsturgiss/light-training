package com.wsturgiss.training.heartrate

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LiveHeartRateTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @AfterTest
    fun cleanUp() {
        scope.cancel()
    }

    /** Answers each poll with the next of [answers] (the last repeats) and counts the polls. */
    private class FakeLiveSource(private vararg val answers: LiveResult) : LiveHeartRateSource {
        val polls = AtomicInteger()

        override suspend fun live(): LiveResult = answers[minOf(polls.getAndIncrement(), answers.size - 1)]
    }

    private suspend fun LiveHeartRatePoller.awaitState(expected: LiveHeartRateState) =
        withTimeout(2_000) { while (state.value != expected) delay(5) }

    @Test
    fun `polls while started, and stops when stopped`() = runBlocking {
        val source = FakeLiveSource(
            LiveResult.Reading("chest-strap-bridge", 128, 1_794_573_180),
            LiveResult.Reading("chest-strap-bridge", 131, 1_794_573_185),
        )
        val poller = LiveHeartRatePoller({ source }, intervalMs = 10)
        poller.start(scope)
        poller.awaitState(LiveHeartRateState.Reading(131))
        assertTrue(poller.isPolling)

        poller.stop()
        assertFalse(poller.isPolling)
        val pollsAtStop = source.polls.get()
        delay(100)
        assertTrue(source.polls.get() <= pollsAtStop + 1, "no polling after stop")
        // The last reading stays on screen until the next start.
        assertEquals(LiveHeartRateState.Reading(131), poller.state.value)
    }

    @Test
    fun `starting twice runs one poll loop`() = runBlocking {
        val source = FakeLiveSource(LiveResult.Reading("s", 100, 1))
        val poller = LiveHeartRatePoller({ source }, intervalMs = 50)
        poller.start(scope)
        poller.start(scope)
        delay(120)
        poller.stop()
        assertTrue(source.polls.get() <= 4, "polled ${source.polls.get()} times")
    }

    @Test
    fun `off when there is no source, and nothing is polled`() = runBlocking {
        val poller = LiveHeartRatePoller({ null }, intervalMs = 10)
        poller.start(scope)
        delay(50)
        assertEquals(LiveHeartRateState.Off, poller.state.value)
        assertFalse(poller.isPolling)
    }

    @Test
    fun `no reading and failures show as such`() = runBlocking {
        val poller = LiveHeartRatePoller({ FakeLiveSource(LiveResult.Reading("s", null, null)) }, intervalMs = 10)
        poller.start(scope)
        poller.awaitState(LiveHeartRateState.NoReading)
        poller.stop()

        val failing = LiveHeartRatePoller({ FakeLiveSource(LiveResult.Failed(SourceFailure.Unreachable)) }, intervalMs = 10)
        failing.start(scope)
        failing.awaitState(LiveHeartRateState.Unavailable(SourceFailure.Unreachable))
        failing.stop()
    }

    @Test
    fun `the on-screen line for each state`() {
        assertNull(liveHeartRateLine(LiveHeartRateState.Off))
        assertEquals("Heart rate: 132 bpm", liveHeartRateLine(LiveHeartRateState.Reading(132)))
        assertEquals("Heart rate: no live reading", liveHeartRateLine(LiveHeartRateState.NoReading))
        assertEquals(
            "Heart rate unavailable: can't reach the source",
            liveHeartRateLine(LiveHeartRateState.Unavailable(SourceFailure.Unreachable)),
        )
        assertEquals(
            "Heart rate unavailable: the source refused the token",
            liveHeartRateLine(LiveHeartRateState.Unavailable(SourceFailure.Unauthorized)),
        )
    }
}
