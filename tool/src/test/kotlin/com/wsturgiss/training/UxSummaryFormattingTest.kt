package com.wsturgiss.training

import com.wsturgiss.training.model.CardioSession
import com.wsturgiss.training.model.DistanceUnit
import com.wsturgiss.training.model.LoggedWeightExercise
import com.wsturgiss.training.model.MuscleGroup
import com.wsturgiss.training.model.SetStatus
import com.wsturgiss.training.model.WeightSet
import com.wsturgiss.training.model.WorkoutSession
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class UxSummaryFormattingTest {

    private val chest = MuscleGroup("chest", "Chest")
    private val quads = MuscleGroup("quads", "Quads")

    private fun session(
        exercises: List<LoggedWeightExercise>,
        completedAt: Long? = null,
    ) = WorkoutSession(
        id = "s-1",
        name = "Workout",
        date = LocalDate.of(2026, 12, 19),
        exercises = exercises,
        completedAt = completedAt,
    )

    private fun bench(vararg sets: WeightSet) = LoggedWeightExercise(
        exerciseId = "bench-press",
        name = "Bench Press",
        muscleGroup = chest,
        sets = sets.toList(),
    )

    private fun squat(vararg sets: WeightSet) = LoggedWeightExercise(
        exerciseId = "back-squat",
        name = "Back Squat",
        muscleGroup = quads,
        sets = sets.toList(),
    )

    @Test
    fun `strengthSessionSummary distinguishes in-progress and completed sessions`() {
        val emptyInProgress = session(exercises = emptyList(), completedAt = null)
        assertEquals("In progress", strengthSessionSummary(emptyInProgress))

        val copiedUntouched = session(
            exercises = listOf(
                bench(WeightSet(10, 60.0, SetStatus.SUGGESTED)),
                squat(WeightSet(8, 80.0, SetStatus.SUGGESTED)),
            ),
            completedAt = null,
        )
        assertEquals("In progress · 2 exercises", strengthSessionSummary(copiedUntouched))

        val partiallyLogged = session(
            exercises = listOf(
                bench(
                    WeightSet(10, 60.0, SetStatus.LOGGED),
                    WeightSet(10, 60.0, SetStatus.SUGGESTED),
                ),
            ),
            completedAt = null,
        )
        assertEquals("In progress · 1 exercise · 1 set", strengthSessionSummary(partiallyLogged))

        val completed = session(
            exercises = listOf(
                bench(WeightSet(10, 60.0, SetStatus.LOGGED), WeightSet(8, 65.0, SetStatus.LOGGED)),
                squat(WeightSet(5, 100.0, SetStatus.LOGGED)),
            ),
            completedAt = 5_000L,
        )
        assertEquals("2 exercises · 3 sets", strengthSessionSummary(completed))
    }

    @Test
    fun `cardioSessionSummary formats duration and optional converted distance`() {
        val durationOnly = CardioSession(
            id = "c-1",
            exerciseId = "rowing",
            date = LocalDate.of(2026, 12, 19),
            durationSeconds = 1800,
            distanceKm = null,
        )
        assertEquals("30:00", cardioSessionSummary(durationOnly, DistanceUnit.KM))

        val withDistance = durationOnly.copy(distanceKm = 5.0)
        assertEquals("30:00 · 5 km", cardioSessionSummary(withDistance, DistanceUnit.KM))
        assertEquals("30:00 · 3.11 mi", cardioSessionSummary(withDistance, DistanceUnit.MI))
    }

    @Test
    fun `formatMuscleGroupSummary formats primary alone or with plus-joined secondaries`() {
        assertEquals("Cardio", formatMuscleGroupSummary("Cardio", emptyList()))
        assertEquals("Chest + Triceps", formatMuscleGroupSummary("Chest", listOf("Triceps")))
        assertEquals(
            "Chest + Triceps, Shoulders",
            formatMuscleGroupSummary("Chest", listOf("Triceps", "Shoulders")),
        )
    }

    @Test
    fun `shouldShowLoggedSectionHeader is true only when logged and suggested sets coexist`() {
        val loggedOnly = partitionExerciseSets(
            sets = listOf(WeightSet(10, 60.0, SetStatus.LOGGED)),
            isSessionCompleted = false,
        )
        assertFalse(shouldShowLoggedSectionHeader(loggedOnly))

        val suggestedOnly = partitionExerciseSets(
            sets = listOf(WeightSet(10, 60.0, SetStatus.SUGGESTED)),
            isSessionCompleted = false,
        )
        assertFalse(shouldShowLoggedSectionHeader(suggestedOnly))

        val both = partitionExerciseSets(
            sets = listOf(
                WeightSet(10, 60.0, SetStatus.LOGGED),
                WeightSet(8, 65.0, SetStatus.SUGGESTED),
            ),
            isSessionCompleted = false,
        )
        assertTrue(shouldShowLoggedSectionHeader(both))

        val completedWithLegacySuggested = partitionExerciseSets(
            sets = listOf(
                WeightSet(10, 60.0, SetStatus.LOGGED),
                WeightSet(8, 65.0, SetStatus.SUGGESTED),
            ),
            isSessionCompleted = true,
        )
        assertFalse(shouldShowLoggedSectionHeader(completedWithLegacySuggested))
    }
}
