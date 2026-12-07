package com.wsturgiss.training

import com.wsturgiss.training.model.LoggedWeightExercise
import com.wsturgiss.training.model.MuscleGroup
import com.wsturgiss.training.model.SetStatus
import com.wsturgiss.training.model.WeightSet
import com.wsturgiss.training.model.WeightUnit
import com.wsturgiss.training.model.WorkoutSession
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CopiedWorkoutTest {

    private val chest = MuscleGroup(id = "chest", name = "Chest")
    private val quads = MuscleGroup(id = "quads", name = "Quads")

    private fun sessionWith(
        exercises: List<LoggedWeightExercise>,
        completedAt: Long? = null,
    ): WorkoutSession = WorkoutSession(
        id = "session-1",
        name = "Workout 2026-12-07",
        date = LocalDate.of(2026, 12, 7),
        exercises = exercises,
        createdAt = 1_000L,
        updatedAt = 1_000L,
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
    fun `accepting Set 2 then logging a new set numbers Logged and From last time sequentially`() {
        val initial = listOf(
            WeightSet(reps = 10, weightKg = 40.0, status = SetStatus.SUGGESTED),
            WeightSet(reps = 8, weightKg = 60.0, status = SetStatus.SUGGESTED),
            WeightSet(reps = 6, weightKg = 70.0, status = SetStatus.SUGGESTED),
            WeightSet(reps = 6, weightKg = 70.0, status = SetStatus.SUGGESTED),
        )

        val afterAcceptSet2 = promoteSuggestedSet(initial, setIndex = 1)
        val afterLogNew = appendLoggedSet(
            afterAcceptSet2,
            WeightSet(reps = 5, weightKg = 75.0, status = SetStatus.LOGGED),
        )

        val sections = partitionExerciseSets(afterLogNew, isSessionCompleted = false)
        assertEquals(
            listOf("Set 1: 8 reps @ 60 kg", "Set 2: 5 reps @ 75 kg"),
            sections.logged.map { setRowLabel(it.displayNumber, it.set, WeightUnit.KG) },
        )
        assertEquals(
            listOf(
                "Set 1: 10 reps @ 40 kg",
                "Set 2: 6 reps @ 70 kg",
                "Set 3: 6 reps @ 70 kg",
            ),
            sections.suggested.map { setRowLabel(it.displayNumber, it.set, WeightUnit.KG) },
        )
    }

    @Test
    fun `partitionExerciseSets numbers legacy interleaved sets sequentially while keeping raw indices`() {
        val interleaved = listOf(
            WeightSet(reps = 10, weightKg = 40.0, status = SetStatus.SUGGESTED),
            WeightSet(reps = 8, weightKg = 60.0, status = SetStatus.LOGGED),
            WeightSet(reps = 6, weightKg = 70.0, status = SetStatus.SUGGESTED),
            WeightSet(reps = 5, weightKg = 75.0, status = SetStatus.LOGGED),
        )

        val sections = partitionExerciseSets(interleaved, isSessionCompleted = false)
        assertEquals(listOf(1, 2), sections.logged.map { it.displayNumber })
        assertEquals(listOf(1, 3), sections.logged.map { it.setIndex })
        assertEquals(listOf(1, 2), sections.suggested.map { it.displayNumber })
        assertEquals(listOf(0, 2), sections.suggested.map { it.setIndex })
    }

    @Test
    fun `editing a SUGGESTED set updates values and promotes it to LOGGED at end of logged sets`() {
        val initial = listOf(
            WeightSet(reps = 10, weightKg = 60.0, status = SetStatus.LOGGED),
            WeightSet(reps = 8, weightKg = 70.0, status = SetStatus.SUGGESTED),
            WeightSet(reps = 6, weightKg = 80.0, status = SetStatus.SUGGESTED),
        )

        val edited = editOrPromoteSet(initial, setIndex = 2, reps = 7, weightKg = 82.5)
        val sections = partitionExerciseSets(edited, isSessionCompleted = false)

        assertEquals(2, sections.logged.size)
        assertEquals(WeightSet(reps = 10, weightKg = 60.0, status = SetStatus.LOGGED), sections.logged[0].set)
        assertEquals(WeightSet(reps = 7, weightKg = 82.5, status = SetStatus.LOGGED), sections.logged[1].set)
        assertEquals(1, sections.suggested.size)
        assertEquals(WeightSet(reps = 8, weightKg = 70.0, status = SetStatus.SUGGESTED), sections.suggested[0].set)
    }

    @Test
    fun `editing an already LOGGED set keeps its position`() {
        val initial = listOf(
            WeightSet(reps = 10, weightKg = 60.0, status = SetStatus.LOGGED),
            WeightSet(reps = 8, weightKg = 70.0, status = SetStatus.LOGGED),
            WeightSet(reps = 6, weightKg = 80.0, status = SetStatus.SUGGESTED),
        )

        val edited = editOrPromoteSet(initial, setIndex = 0, reps = 12, weightKg = 62.5)
        assertEquals(WeightSet(reps = 12, weightKg = 62.5, status = SetStatus.LOGGED), edited[0])
        assertEquals(WeightSet(reps = 8, weightKg = 70.0, status = SetStatus.LOGGED), edited[1])
        assertEquals(WeightSet(reps = 6, weightKg = 80.0, status = SetStatus.SUGGESTED), edited[2])
    }

    @Test
    fun `out-of-bounds indices are ignored safely`() {
        val initial = listOf(WeightSet(reps = 10, weightKg = 60.0, status = SetStatus.SUGGESTED))
        assertEquals(initial, editOrPromoteSet(initial, setIndex = 5, reps = 12, weightKg = 65.0))
        assertEquals(initial, promoteSuggestedSet(initial, setIndex = -1))
    }

    @Test
    fun `totalSets and templateSummary count only LOGGED sets`() {
        val session = sessionWith(
            listOf(
                bench(
                    WeightSet(reps = 10, weightKg = 60.0, status = SetStatus.LOGGED),
                    WeightSet(reps = 10, weightKg = 60.0, status = SetStatus.SUGGESTED),
                    WeightSet(reps = 8, weightKg = 65.0, status = SetStatus.SUGGESTED),
                ),
            ),
        )

        assertEquals(1, session.totalSets)
        assertEquals("1 exercise · 1 set", templateSummary(session))

        val multi = sessionWith(
            listOf(
                bench(
                    WeightSet(reps = 10, weightKg = 60.0, status = SetStatus.LOGGED),
                    WeightSet(reps = 8, weightKg = 65.0, status = SetStatus.LOGGED),
                    WeightSet(reps = 6, weightKg = 70.0, status = SetStatus.SUGGESTED),
                ),
                squat(
                    WeightSet(reps = 5, weightKg = 100.0, status = SetStatus.SUGGESTED),
                ),
            ),
        )
        assertEquals(2, multi.totalSets)
        assertEquals("2 exercises · 2 sets", templateSummary(multi))
    }

    @Test
    fun `withoutSuggestedSets drops unconfirmed suggestions across exercises`() {
        val session = sessionWith(
            listOf(
                bench(
                    WeightSet(reps = 10, weightKg = 60.0, status = SetStatus.LOGGED),
                    WeightSet(reps = 8, weightKg = 65.0, status = SetStatus.SUGGESTED),
                ),
                squat(
                    WeightSet(reps = 5, weightKg = 100.0, status = SetStatus.SUGGESTED),
                ),
            ),
        )

        val cleaned = session.withoutSuggestedSets()
        assertEquals(2, cleaned.exercises.size)
        assertEquals(
            listOf(WeightSet(reps = 10, weightKg = 60.0, status = SetStatus.LOGGED)),
            cleaned.exercises[0].sets,
        )
        assertTrue(cleaned.exercises[1].sets.isEmpty())
    }

    @Test
    fun `toTemplateCopy copies only LOGGED sets as SUGGESTED and clears completion`() {
        val source = sessionWith(
            exercises = listOf(
                bench(
                    WeightSet(reps = 10, weightKg = 60.0, status = SetStatus.LOGGED),
                    WeightSet(reps = 8, weightKg = 65.0, status = SetStatus.SUGGESTED),
                ),
                squat(
                    WeightSet(reps = 5, weightKg = 100.0, status = SetStatus.LOGGED),
                ),
            ),
            completedAt = 5_000L,
        )

        val copy = source.toTemplateCopy(
            id = "session-2",
            date = LocalDate.of(2026, 12, 8),
            createdAt = 9_000L,
        )

        assertEquals("session-2", copy.id)
        assertEquals("Workout 2026-12-08", copy.name)
        assertEquals(LocalDate.of(2026, 12, 8), copy.date)
        assertEquals(9_000L, copy.createdAt)
        assertEquals(9_000L, copy.updatedAt)
        assertNull(copy.completedAt)
        assertEquals(
            listOf(WeightSet(reps = 10, weightKg = 60.0, status = SetStatus.SUGGESTED)),
            copy.exercises[0].sets,
        )
        assertEquals(
            listOf(WeightSet(reps = 5, weightKg = 100.0, status = SetStatus.SUGGESTED)),
            copy.exercises[1].sets,
        )
    }

    @Test
    fun `partitionExerciseSets hides any legacy SUGGESTED sets on completed sessions`() {
        val legacySets = listOf(
            WeightSet(reps = 10, weightKg = 60.0, status = SetStatus.LOGGED),
            WeightSet(reps = 8, weightKg = 65.0, status = SetStatus.SUGGESTED),
        )

        val sections = partitionExerciseSets(legacySets, isSessionCompleted = true)
        assertEquals(1, sections.logged.size)
        assertEquals(1, sections.logged[0].displayNumber)
        assertTrue(sections.suggested.isEmpty())
    }
}
