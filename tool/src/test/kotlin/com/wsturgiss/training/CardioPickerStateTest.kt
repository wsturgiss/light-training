package com.wsturgiss.training

import com.wsturgiss.training.model.CardioSession
import com.wsturgiss.training.model.DistanceUnit
import com.wsturgiss.training.model.TrackedField
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CardioPickerStateTest {

    @Test
    fun `initial duration state is unset and cannot save`() {
        val state = CardioDurationState()
        assertNull(state.durationSeconds)
        assertFalse(state.isTimerRunning)
        assertFalse(state.hasValidDuration)
        assertFalse(state.canSave)
    }

    @Test
    fun `paused wheel edits revert to baseline on cancel and commit on confirm`() {
        val openedFromUnset = CardioDurationState().openPicker(nowMillis = 1_000L)
        val spun = openedFromUnset.setWheelSeconds(291)
        val cancelled = spun.cancelPicker(nowMillis = 2_000L)
        assertNull(cancelled.durationSeconds)
        assertFalse(cancelled.canSave)

        val confirmed = spun.confirmPicker(nowMillis = 2_000L)
        assertEquals(291, confirmed.durationSeconds)
        assertTrue(confirmed.canSave)

        val reopened = confirmed.openPicker(nowMillis = 3_000L)
        val edited = reopened.setWheelSeconds(420)
        assertEquals(291, edited.cancelPicker(nowMillis = 4_000L).durationSeconds)
        assertEquals(420, edited.confirmPicker(nowMillis = 4_000L).durationSeconds)
    }

    @Test
    fun `reset timer reverts on cancel and clears to unset on confirm`() {
        val opened = CardioDurationState(durationSeconds = 171).openPicker(nowMillis = 1_000L)
        val afterReset = opened.resetTimer(nowMillis = 2_000L)
        assertEquals(0, afterReset.durationSeconds)
        assertFalse(afterReset.hasValidDuration)
        assertFalse(afterReset.canSave)

        val cancelled = afterReset.cancelPicker(nowMillis = 3_000L)
        assertEquals(171, cancelled.durationSeconds)
        assertTrue(cancelled.canSave)

        val confirmed = afterReset.confirmPicker(nowMillis = 3_000L)
        assertNull(confirmed.durationSeconds)
        assertFalse(confirmed.hasValidDuration)
        assertFalse(confirmed.canSave)
    }

    @Test
    fun `confirming zero duration normalizes to unset`() {
        val confirmed = CardioDurationState(durationSeconds = 120)
            .openPicker(nowMillis = 1_000L)
            .setWheelSeconds(0)
            .confirmPicker(nowMillis = 2_000L)

        assertNull(confirmed.durationSeconds)
        assertFalse(confirmed.canSave)
    }

    @Test
    fun `running timer keeps running on cancel and pauses and commits on confirm`() {
        val started = CardioDurationState()
            .openPicker(nowMillis = 1_000L)
            .toggleRunning(nowMillis = 1_000L)
        assertTrue(started.isTimerRunning)
        assertEquals(0, started.durationSeconds)
        assertFalse(started.canSave)

        val backedOut = started.cancelPicker(nowMillis = 6_000L)
        assertTrue(backedOut.isTimerRunning)
        assertEquals(5, backedOut.durationSeconds)
        assertFalse(backedOut.canSave)

        val confirmed = backedOut
            .openPicker(nowMillis = 8_000L)
            .confirmPicker(nowMillis = 10_000L)
        assertFalse(confirmed.isTimerRunning)
        assertEquals(9, confirmed.durationSeconds)
        assertTrue(confirmed.canSave)
    }

    @Test
    fun `confirming a running timer before one second elapses leaves duration unset`() {
        val confirmed = CardioDurationState()
            .openPicker(nowMillis = 1_000L)
            .toggleRunning(nowMillis = 1_000L)
            .confirmPicker(nowMillis = 1_500L)

        assertFalse(confirmed.isTimerRunning)
        assertNull(confirmed.durationSeconds)
        assertFalse(confirmed.canSave)
    }

    @Test
    fun `pausing timer updates baseline so cancel preserves timed run and reverts later edits or reset`() {
        val paused = CardioDurationState()
            .openPicker(nowMillis = 1_000L)
            .toggleRunning(nowMillis = 1_000L)
            .toggleRunning(nowMillis = 16_000L)

        assertFalse(paused.isTimerRunning)
        assertEquals(15, paused.durationSeconds)
        assertEquals(15, paused.pickerBaselineSeconds)
        assertTrue(paused.canSave)

        // Backing out immediately keeps the timed run.
        assertEquals(15, paused.cancelPicker(nowMillis = 17_000L).durationSeconds)

        // Spinning the wheel while paused and cancelling reverts to the paused timed run.
        val spunThenCancelled = paused
            .setWheelSeconds(135)
            .cancelPicker(nowMillis = 18_000L)
        assertEquals(15, spunThenCancelled.durationSeconds)

        // Accidental reset while paused and cancelling also reverts to the paused timed run.
        val resetThenCancelled = paused
            .resetTimer(nowMillis = 19_000L)
            .cancelPicker(nowMillis = 20_000L)
        assertEquals(15, resetThenCancelled.durationSeconds)
    }

    @Test
    fun `wheel edits are ignored while timer is running`() {
        val running = CardioDurationState()
            .openPicker(nowMillis = 1_000L)
            .toggleRunning(nowMillis = 1_000L)
            .syncFromWallClock(nowMillis = 4_000L)

        val ignored = running.setWheelSeconds(500)
        assertEquals(3, ignored.durationSeconds)
        assertTrue(ignored.isTimerRunning)
    }

    @Test
    fun `normalizeDistanceTenths clears zero and negative values to null`() {
        assertNull(normalizeDistanceTenths(0))
        assertNull(normalizeDistanceTenths(-5))
        assertEquals(20, normalizeDistanceTenths(20))
    }

    @Test
    fun `CardioSessionDetailUiState guards zero duration for saving and draft pace`() {
        val unset = CardioSessionDetailUiState(draftDurationSeconds = null, draftDistanceTenths = 20)
        assertFalse(unset.canSaveEdit)
        assertNull(unset.draftPace)

        val zero = CardioSessionDetailUiState(draftDurationSeconds = 0, draftDistanceTenths = 20)
        assertFalse(zero.canSaveEdit)
        assertNull(zero.draftPace)

        val zeroDistance = CardioSessionDetailUiState(draftDurationSeconds = 300, draftDistanceTenths = 0)
        assertTrue(zeroDistance.canSaveEdit)
        assertNull(zeroDistance.draftPace)

        val valid = CardioSessionDetailUiState(
            trackedFields = setOf(TrackedField.DISTANCE, TrackedField.PACE),
            draftDurationSeconds = 300,
            draftDistanceTenths = 10,
            distanceUnit = DistanceUnit.KM,
        )
        assertTrue(valid.canSaveEdit)
        assertEquals("5:00 / km", valid.draftPace)
    }

    @Test
    fun `CardioSessionDetailUiState omits draftPace and displayPace when pace is not tracked`() {
        val distanceOnly = CardioSessionDetailUiState(
            session = CardioSession(
                id = "s-1",
                exerciseId = "running",
                date = LocalDate.of(2026, 12, 6),
                durationSeconds = 300,
                distanceKm = 1.0,
                pace = "5:00 / km",
            ),
            trackedFields = setOf(TrackedField.DISTANCE),
            draftDurationSeconds = 300,
            draftDistanceTenths = 10,
            distanceUnit = DistanceUnit.KM,
        )
        assertNull(distanceOnly.draftPace)
        assertNull(distanceOnly.displayPace)
    }

    @Test
    fun `computeCardioPace requires both pace and distance tracked and positive inputs`() {
        assertNull(
            computeCardioPace(
                trackedFields = setOf(TrackedField.DISTANCE),
                durationSeconds = 300,
                distanceTenths = 10,
                distanceUnit = DistanceUnit.KM,
            ),
        )
        assertNull(
            computeCardioPace(
                trackedFields = setOf(TrackedField.PACE),
                durationSeconds = 300,
                distanceTenths = 10,
                distanceUnit = DistanceUnit.KM,
            ),
        )
        assertNull(
            computeCardioPace(
                trackedFields = setOf(TrackedField.DISTANCE, TrackedField.PACE),
                durationSeconds = 300,
                distanceTenths = null,
                distanceUnit = DistanceUnit.KM,
            ),
        )
        assertNull(
            computeCardioPace(
                trackedFields = setOf(TrackedField.DISTANCE, TrackedField.PACE),
                durationSeconds = 0,
                distanceTenths = 10,
                distanceUnit = DistanceUnit.KM,
            ),
        )
        assertEquals(
            "5:00 / km",
            computeCardioPace(
                trackedFields = setOf(TrackedField.DISTANCE, TrackedField.PACE),
                durationSeconds = 300,
                distanceTenths = 10,
                distanceUnit = DistanceUnit.KM,
            ),
        )
        assertEquals(
            "8:00 / mi",
            computeCardioPace(
                trackedFields = setOf(TrackedField.DISTANCE, TrackedField.PACE),
                durationSeconds = 480,
                distanceTenths = 10,
                distanceUnit = DistanceUnit.MI,
            ),
        )
    }
}
