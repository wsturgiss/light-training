package com.wsturgiss.training

import com.wsturgiss.training.model.LoggedWeightExercise
import com.wsturgiss.training.model.MuscleGroup
import com.wsturgiss.training.model.SetStatus
import com.wsturgiss.training.model.WeightSet
import com.wsturgiss.training.model.WorkoutSession
import kotlinx.coroutines.runBlocking
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DraftWorkoutPersistenceTest {

    private val chest = MuscleGroup(id = "chest", name = "Chest")
    private val quads = MuscleGroup(id = "quads", name = "Quads")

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

    private fun draftSession(
        id: String = "draft-1",
        exercises: List<LoggedWeightExercise> = emptyList(),
        completedAt: Long? = null,
    ): WorkoutSession = newDraftWorkoutSession(
        id = id,
        date = LocalDate.of(2026, 12, 7),
        createdAt = 1_000L,
    ).copy(exercises = exercises, completedAt = completedAt)

    private class RecordingSink : SessionPersistenceSink {
        val events = mutableListOf<String>()
        val inserted = mutableListOf<WorkoutSession>()
        val updated = mutableListOf<WorkoutSession>()
        val completedIds = mutableListOf<String>()
        val deletedIds = mutableListOf<String>()

        override suspend fun insertSession(session: WorkoutSession) {
            events += "insert:${session.id}:${session.exercises.size}"
            inserted += session
        }

        override suspend fun updateSession(session: WorkoutSession) {
            events += "update:${session.id}:${session.exercises.size}"
            updated += session
        }

        override suspend fun completeSession(id: String) {
            events += "complete:$id"
            completedIds += id
        }

        override suspend fun deleteSession(id: String) {
            events += "delete:$id"
            deletedIds += id
        }
    }

    @Test
    fun `newDraftWorkoutSession starts empty, uncompleted, and not persistable`() {
        val draft = newDraftWorkoutSession(
            id = "s-1",
            date = LocalDate.of(2026, 12, 7),
            createdAt = 4_200L,
        )

        assertEquals("s-1", draft.id)
        assertEquals("Workout 2026-12-07", draft.name)
        assertEquals(LocalDate.of(2026, 12, 7), draft.date)
        assertTrue(draft.exercises.isEmpty())
        assertEquals(4_200L, draft.createdAt)
        assertEquals(4_200L, draft.updatedAt)
        assertNull(draft.completedAt)
        assertFalse(shouldPersistSession(draft))
    }

    @Test
    fun `backing out of an untouched empty draft never writes to storage`() = runBlocking {
        val sink = RecordingSink()
        val coordinator = SessionPersistenceCoordinator(initiallyPersisted = false, sink = sink)

        coordinator.flushPending()

        assertFalse(coordinator.isPersisted)
        assertTrue(sink.events.isEmpty())
    }

    @Test
    fun `deleting an untouched empty draft does not touch storage and blocks late writes`() = runBlocking {
        val sink = RecordingSink()
        val coordinator = SessionPersistenceCoordinator(initiallyPersisted = false, sink = sink)

        coordinator.delete("draft-1")
        coordinator.recordMutation(draftSession(exercises = listOf(bench())))
        coordinator.flushPending()

        assertFalse(coordinator.isPersisted)
        assertTrue(sink.events.isEmpty())
    }

    @Test
    fun `first exercise inserts the draft and subsequent edits update it`() = runBlocking {
        val sink = RecordingSink()
        val coordinator = SessionPersistenceCoordinator(initiallyPersisted = false, sink = sink)

        val withExercise = draftSession(exercises = listOf(bench()))
        coordinator.recordMutation(withExercise)
        coordinator.flushPending()

        val withSet = withExercise.copy(
            exercises = listOf(bench(WeightSet(reps = 10, weightKg = 60.0, status = SetStatus.LOGGED))),
        )
        coordinator.recordMutation(withSet)
        coordinator.flushPending()

        assertTrue(coordinator.isPersisted)
        assertEquals(listOf("insert:draft-1:1", "update:draft-1:1"), sink.events)
        assertEquals(withExercise, sink.inserted.single())
        assertEquals(withSet, sink.updated.single())
    }

    @Test
    fun `removing all exercises from an uncompleted session deletes it and re-adding re-inserts it`() = runBlocking {
        val sink = RecordingSink()
        val coordinator = SessionPersistenceCoordinator(initiallyPersisted = false, sink = sink)

        coordinator.recordMutation(draftSession(exercises = listOf(bench())))
        coordinator.flushPending()
        assertTrue(coordinator.isPersisted)

        coordinator.recordMutation(draftSession(exercises = emptyList()))
        coordinator.flushPending()
        assertFalse(coordinator.isPersisted)

        val withSquat = draftSession(exercises = listOf(squat()))
        coordinator.recordMutation(withSquat)
        coordinator.flushPending()
        assertTrue(coordinator.isPersisted)

        assertEquals(
            listOf("insert:draft-1:1", "delete:draft-1", "insert:draft-1:1"),
            sink.events,
        )
        assertEquals("back-squat", sink.inserted.last().exercises.single().exerciseId)
    }

    @Test
    fun `removing all exercises from a completed session keeps it persisted via update`() = runBlocking {
        val sink = RecordingSink()
        val coordinator = SessionPersistenceCoordinator(initiallyPersisted = true, sink = sink)

        val completedEmpty = draftSession(exercises = emptyList(), completedAt = 5_000L)
        assertTrue(shouldPersistSession(completedEmpty))

        coordinator.recordMutation(completedEmpty)
        coordinator.flushPending()

        assertTrue(coordinator.isPersisted)
        assertEquals(listOf("update:draft-1:0"), sink.events)
    }

    @Test
    fun `rapid mutations before flush coalesce into a single insert of the latest state`() = runBlocking {
        val sink = RecordingSink()
        val coordinator = SessionPersistenceCoordinator(initiallyPersisted = false, sink = sink)

        val first = draftSession(exercises = listOf(bench()))
        val second = draftSession(
            exercises = listOf(
                bench(WeightSet(reps = 8, weightKg = 60.0, status = SetStatus.LOGGED)),
                squat(),
            ),
        )
        coordinator.recordMutation(first)
        coordinator.recordMutation(second)
        coordinator.flushPending()
        // A second flush with no newer mutation is a no-op.
        coordinator.flushPending()

        assertEquals(listOf("insert:draft-1:2"), sink.events)
        assertEquals(second, sink.inserted.single())
    }

    @Test
    fun `complete flushes pending insert before marking session completed`() = runBlocking {
        val sink = RecordingSink()
        val coordinator = SessionPersistenceCoordinator(initiallyPersisted = false, sink = sink)

        val logged = draftSession(
            exercises = listOf(bench(WeightSet(reps = 10, weightKg = 60.0, status = SetStatus.LOGGED))),
        )
        coordinator.recordMutation(logged)
        coordinator.complete("draft-1")

        assertTrue(coordinator.isPersisted)
        assertEquals(listOf("insert:draft-1:1", "complete:draft-1"), sink.events)
    }

    @Test
    fun `complete on an unpersisted empty draft does nothing`() = runBlocking {
        val sink = RecordingSink()
        val coordinator = SessionPersistenceCoordinator(initiallyPersisted = false, sink = sink)

        coordinator.complete("draft-1")

        assertFalse(coordinator.isPersisted)
        assertTrue(sink.events.isEmpty())
    }

    @Test
    fun `deleting a persisted session calls delete once and suppresses queued flushes`() = runBlocking {
        val sink = RecordingSink()
        val coordinator = SessionPersistenceCoordinator(initiallyPersisted = true, sink = sink)

        coordinator.recordMutation(draftSession(exercises = listOf(bench())))
        coordinator.delete("draft-1")
        coordinator.flushPending()
        coordinator.complete("draft-1")

        assertFalse(coordinator.isPersisted)
        assertEquals(listOf("delete:draft-1"), sink.events)
    }
}
