package com.wsturgiss.training

import com.wsturgiss.training.model.CardioSession
import com.wsturgiss.training.model.DistanceUnit
import com.wsturgiss.training.model.TrackedField
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FormattingTest {

    @Test
    fun `formatPaceFromKm converts stored km distance to active display unit`() {
        assertEquals("1:37 / km", formatPaceFromKm(totalSeconds = 291, distanceKm = 3.0, distanceUnit = DistanceUnit.KM))
        assertEquals("2:36 / mi", formatPaceFromKm(totalSeconds = 291, distanceKm = 3.0, distanceUnit = DistanceUnit.MI))
    }

    @Test
    fun `formatPaceFromKm round-trips a session logged in miles`() {
        val oneMileInKm = DistanceUnit.MI.toKm(1.0)
        assertEquals("10:00 / mi", formatPaceFromKm(totalSeconds = 600, distanceKm = oneMileInKm, distanceUnit = DistanceUnit.MI))
        assertEquals("6:13 / km", formatPaceFromKm(totalSeconds = 600, distanceKm = oneMileInKm, distanceUnit = DistanceUnit.KM))
    }

    @Test
    fun `formatPaceFromKm returns null when distance is missing or non-positive`() {
        assertNull(formatPaceFromKm(totalSeconds = 291, distanceKm = null, distanceUnit = DistanceUnit.KM))
        assertNull(formatPaceFromKm(totalSeconds = 291, distanceKm = 0.0, distanceUnit = DistanceUnit.KM))
        assertNull(formatPaceFromKm(totalSeconds = 291, distanceKm = -1.0, distanceUnit = DistanceUnit.MI))
    }

    @Test
    fun `CardioSessionDetailUiState displayPace follows distanceUnit instead of stored pace string`() {
        val session = CardioSession(
            id = "session-1",
            exerciseId = "running",
            date = LocalDate.of(2026, 12, 6),
            durationSeconds = 291,
            distanceKm = 3.0,
            pace = "1:37 / km",
        )

        val kmState = CardioSessionDetailUiState(
            session = session,
            trackedFields = setOf(TrackedField.DISTANCE, TrackedField.PACE),
            distanceUnit = DistanceUnit.KM,
        )
        val miState = CardioSessionDetailUiState(
            session = session,
            trackedFields = setOf(TrackedField.DISTANCE, TrackedField.PACE),
            distanceUnit = DistanceUnit.MI,
        )

        assertEquals("1:37 / km", kmState.displayPace)
        assertEquals("2:36 / mi", miState.displayPace)
    }

    @Test
    fun `CardioSessionDetailUiState displayPace returns null when pace was not recorded`() {
        val session = CardioSession(
            id = "session-2",
            exerciseId = "running",
            date = LocalDate.of(2026, 12, 6),
            durationSeconds = 291,
            distanceKm = 3.0,
            pace = null,
        )

        assertNull(
            CardioSessionDetailUiState(
                session = session,
                trackedFields = setOf(TrackedField.DISTANCE, TrackedField.PACE),
                distanceUnit = DistanceUnit.MI,
            ).displayPace,
        )
        assertNull(CardioSessionDetailUiState(session = null, distanceUnit = DistanceUnit.KM).displayPace)
    }

    @Test
    fun `CardioSessionDetailUiState displayPace falls back to stored pace when distanceKm is null`() {
        val session = CardioSession(
            id = "session-3",
            exerciseId = "running",
            date = LocalDate.of(2026, 12, 6),
            durationSeconds = 291,
            distanceKm = null,
            pace = "5:00 / km",
        )

        assertEquals(
            "5:00 / km",
            CardioSessionDetailUiState(
                session = session,
                trackedFields = setOf(TrackedField.DISTANCE, TrackedField.PACE),
                distanceUnit = DistanceUnit.MI,
            ).displayPace,
        )
    }

    @Test
    fun `CardioSessionDetailUiState displayPace returns null when pace is not tracked`() {
        val session = CardioSession(
            id = "session-4",
            exerciseId = "running",
            date = LocalDate.of(2026, 12, 6),
            durationSeconds = 291,
            distanceKm = 3.0,
            pace = "1:37 / km",
        )

        assertNull(
            CardioSessionDetailUiState(
                session = session,
                trackedFields = setOf(TrackedField.DISTANCE),
                distanceUnit = DistanceUnit.KM,
            ).displayPace,
        )
    }
}
