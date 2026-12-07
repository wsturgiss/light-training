package com.wsturgiss.training.model

import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class PlanProgressTest {

    private val liftA = PlanSlot("Lift A", PlanSlotKind.STRENGTH)
    private val liftB = PlanSlot("Lift B", PlanSlotKind.STRENGTH)
    private val cardio = PlanSlot("Cardio", PlanSlotKind.CARDIO)

    private fun plan(
        rotation: List<PlanSlot> = listOf(liftA, liftB, cardio),
        startIndex: Int = 0,
        startedAt: Long = ANCHOR,
    ) = TrainingPlan(
        rotation = rotation,
        sessionsPerWeek = 3,
        rotationStartIndex = startIndex,
        rotationStartedAt = startedAt,
    )

    private fun strength(day: String, createdAt: Long) =
        RecordedWorkout(LocalDate.parse(day), createdAt, PlanSlotKind.STRENGTH)

    private fun cardio(day: String, createdAt: Long) =
        RecordedWorkout(LocalDate.parse(day), createdAt, PlanSlotKind.CARDIO)

    // --- Rotation ---

    @Test
    fun `with no workouts the anchored slot is next`() {
        assertEquals(0, PlanProgress.nextSlotIndex(plan(), emptyList()))
        assertEquals(2, PlanProgress.nextSlotIndex(plan(startIndex = 2), emptyList()))
    }

    @Test
    fun `each matching workout advances the rotation by one and wraps around`() {
        val workouts = listOf(
            strength("2026-11-02", ANCHOR + 1),
            strength("2026-11-03", ANCHOR + 2),
        )
        assertEquals(2, PlanProgress.nextSlotIndex(plan(), workouts))

        val fullLoop = workouts + cardio("2026-11-04", ANCHOR + 3)
        assertEquals(0, PlanProgress.nextSlotIndex(plan(), fullLoop))
    }

    @Test
    fun `a workout of the other kind leaves the owed slot next`() {
        assertEquals(0, PlanProgress.nextSlotIndex(plan(), listOf(cardio("2026-11-02", ANCHOR + 1))))

        val owedCardio = listOf(
            strength("2026-11-02", ANCHOR + 1),
            strength("2026-11-03", ANCHOR + 2),
            strength("2026-11-04", ANCHOR + 3),
        )
        assertEquals(2, PlanProgress.nextSlotIndex(plan(), owedCardio))
    }

    @Test
    fun `workouts are applied oldest first regardless of input order`() {
        val workouts = listOf(
            cardio("2026-11-04", ANCHOR + 3),
            strength("2026-11-02", ANCHOR + 1),
            strength("2026-11-03", ANCHOR + 2),
        )
        assertEquals(0, PlanProgress.nextSlotIndex(plan(), workouts))
    }

    @Test
    fun `workouts from before the anchor do not move the rotation`() {
        val workouts = listOf(
            strength("2026-10-20", ANCHOR - 10_000),
            strength("2026-10-21", 0),
            strength("2026-11-02", ANCHOR + 1),
        )
        assertEquals(1, PlanProgress.nextSlotIndex(plan(), workouts))
    }

    @Test
    fun `missed days do not advance or skip the rotation`() {
        val workouts = listOf(strength("2026-11-02", ANCHOR + 1))
        assertEquals(1, PlanProgress.nextSlotIndex(plan(), workouts))

        val today = LocalDate.parse("2026-11-12")
        val summary = PlanProgress.summarize(plan(), workouts, today)
        assertEquals(liftB, summary.nextSlot)
        assertEquals(0, summary.thisWeek.sessions)
    }

    @Test
    fun `an out of range start index is clamped to the rotation`() {
        assertEquals(1, PlanProgress.nextSlotIndex(plan(rotation = listOf(liftA, cardio), startIndex = 5), emptyList()))
    }

    @Test
    fun `an empty rotation is rejected`() {
        assertFailsWith<IllegalArgumentException> { PlanProgress.nextSlotIndex(plan(rotation = emptyList()), emptyList()) }
    }

    // --- Weeks ---

    @Test
    fun `weeks start on Monday`() {
        assertEquals(LocalDate.parse("2026-11-02"), PlanProgress.weekStart(LocalDate.parse("2026-11-02")))
        assertEquals(LocalDate.parse("2026-11-02"), PlanProgress.weekStart(LocalDate.parse("2026-11-08")))
        assertEquals(LocalDate.parse("2026-11-09"), PlanProgress.weekStart(LocalDate.parse("2026-11-09")))
    }

    @Test
    fun `today is the calendar date in New York, not UTC`() {
        // 04:30 UTC Monday is 23:30 Sunday EST (UTC-5).
        val lateSunday = Clock.fixed(Instant.parse("2026-11-09T04:30:00Z"), ZoneOffset.UTC)
        assertEquals(LocalDate.parse("2026-11-08"), PlanProgress.today(lateSunday))

        // 05:00 UTC Monday is 00:00 Monday EST.
        val mondayMidnight = Clock.fixed(Instant.parse("2026-11-09T05:00:00Z"), ZoneOffset.UTC)
        assertEquals(LocalDate.parse("2026-11-09"), PlanProgress.today(mondayMidnight))

        // 03:30 UTC Monday in July is 23:30 Sunday EDT (UTC-4).
        val summerSunday = Clock.fixed(Instant.parse("2026-07-13T03:30:00Z"), ZoneOffset.UTC)
        assertEquals(LocalDate.parse("2026-07-12"), PlanProgress.today(summerSunday))
    }

    @Test
    fun `Sunday sessions count toward the week that began the Monday before`() {
        val workouts = listOf(
            strength("2026-11-02", 1),
            cardio("2026-11-08", 2),
            strength("2026-11-09", 3),
        )
        val tallies = PlanProgress.weeklyTallies(workouts, today = LocalDate.parse("2026-11-09"), weeks = 2)
        assertEquals(
            listOf(
                WeekTally(LocalDate.parse("2026-11-09"), 1),
                WeekTally(LocalDate.parse("2026-11-02"), 2),
            ),
            tallies,
        )
    }

    @Test
    fun `eight weeks of history are listed newest first, with empty weeks as zero`() {
        val workouts = listOf(
            strength("2026-11-04", 1),
            strength("2026-11-05", 2),
            cardio("2026-10-14", 3),
            strength("2026-09-01", 4),
        )
        val tallies = PlanProgress.weeklyTallies(workouts, today = LocalDate.parse("2026-11-06"))

        assertEquals(PlanProgress.HISTORY_WEEKS, tallies.size)
        assertEquals(LocalDate.parse("2026-11-02"), tallies.first().weekStart)
        assertEquals(LocalDate.parse("2026-09-14"), tallies.last().weekStart)
        assertEquals(listOf(2, 0, 0, 1, 0, 0, 0, 0), tallies.map { it.sessions })
    }

    @Test
    fun `two sessions on one day count as two`() {
        val workouts = listOf(strength("2026-11-04", 1), cardio("2026-11-04", 2))
        assertEquals(2, PlanProgress.weeklyTallies(workouts, LocalDate.parse("2026-11-04"), weeks = 1).single().sessions)
    }

    // --- Which records count ---

    @Test
    fun `only strength sessions with a logged set count, and every cardio session does`() {
        val chest = MuscleGroup("chest", "Chest")
        fun session(id: String, vararg sets: WeightSet) = WorkoutSession(
            id = id,
            name = id,
            date = LocalDate.parse("2026-11-04"),
            createdAt = 10,
            exercises = listOf(LoggedWeightExercise("bench-press", "Bench Press", chest, sets = sets.toList())),
        )
        val strength = listOf(
            session("logged", WeightSet(5, 60.0, SetStatus.LOGGED)),
            session("copied-untouched", WeightSet(5, 60.0, SetStatus.SUGGESTED)),
            session("empty"),
            WorkoutSession(id = "no-exercises", name = "", date = LocalDate.parse("2026-11-04"), exercises = emptyList()),
        )
        val cardioSessions = listOf(
            CardioSession(id = "run", exerciseId = "running", date = LocalDate.parse("2026-11-05"), durationSeconds = 1800, createdAt = 20),
        )

        val recorded = PlanProgress.recordedWorkouts(strength, cardioSessions)

        assertEquals(
            listOf(
                RecordedWorkout(LocalDate.parse("2026-11-04"), 10, PlanSlotKind.STRENGTH),
                RecordedWorkout(LocalDate.parse("2026-11-05"), 20, PlanSlotKind.CARDIO),
            ),
            recorded,
        )
    }

    // --- Editing and re-anchoring ---

    @Test
    fun `sessionsPerWeek is clamped to allowed range`() {
        val base = plan()
        assertEquals(TrainingPlan.MIN_SESSIONS_PER_WEEK, base.withSessionsPerWeek(0).sessionsPerWeek)
        assertEquals(TrainingPlan.MAX_SESSIONS_PER_WEEK, base.withSessionsPerWeek(99).sessionsPerWeek)
        assertEquals(5, base.withSessionsPerWeek(5).sessionsPerWeek)
    }

    @Test
    fun `renaming a slot preserves rotation anchor`() {
        val base = plan(startIndex = 1, startedAt = ANCHOR)
        val renamed = base.withSlotRenamed(1, "Upper B")

        assertEquals("Upper B", renamed.rotation[1].name)
        assertEquals(1, renamed.rotationStartIndex)
        assertEquals(ANCHOR, renamed.rotationStartedAt)
    }

    @Test
    fun `moving a slot keeps the same slot marked as next`() {
        val base = plan()
        val movedNextUp = base.withSlotMoved(index = 1, delta = -1, currentNextIndex = 1, now = ANCHOR + 50)
        assertEquals(listOf(liftB, liftA, cardio), movedNextUp.rotation)
        assertEquals(0, movedNextUp.rotationStartIndex)
        assertEquals(liftB, movedNextUp.rotation[movedNextUp.rotationStartIndex])
        assertEquals(ANCHOR + 50, movedNextUp.rotationStartedAt)

        val movedNeighborOverNext = base.withSlotMoved(index = 2, delta = -1, currentNextIndex = 1, now = ANCHOR + 60)
        assertEquals(listOf(liftA, cardio, liftB), movedNeighborOverNext.rotation)
        assertEquals(2, movedNeighborOverNext.rotationStartIndex)
        assertEquals(liftB, movedNeighborOverNext.rotation[movedNeighborOverNext.rotationStartIndex])
    }

    @Test
    fun `deleting a slot preserves the next slot or advances when deleting the next slot`() {
        val base = plan()

        // Delete slot before next (Lift A when Lift B is next) -> Lift B stays next at index 0.
        val deletedBefore = base.withSlotDeleted(index = 0, currentNextIndex = 1, now = ANCHOR + 10)
        assertEquals(listOf(liftB, cardio), deletedBefore.rotation)
        assertEquals(0, deletedBefore.rotationStartIndex)
        assertEquals(liftB, deletedBefore.rotation[deletedBefore.rotationStartIndex])

        // Delete the next slot itself in the middle (Lift B) -> Cardio becomes next at index 1.
        val deletedMiddleNext = base.withSlotDeleted(index = 1, currentNextIndex = 1, now = ANCHOR + 20)
        assertEquals(listOf(liftA, cardio), deletedMiddleNext.rotation)
        assertEquals(1, deletedMiddleNext.rotationStartIndex)
        assertEquals(cardio, deletedMiddleNext.rotation[deletedMiddleNext.rotationStartIndex])

        // Delete the next slot when it is last (Cardio) -> wraps to Lift A at index 0.
        val deletedLastNext = base.withSlotDeleted(index = 2, currentNextIndex = 2, now = ANCHOR + 30)
        assertEquals(listOf(liftA, liftB), deletedLastNext.rotation)
        assertEquals(0, deletedLastNext.rotationStartIndex)
        assertEquals(liftA, deletedLastNext.rotation[deletedLastNext.rotationStartIndex])

        // Deleting the last remaining slot is a no-op.
        val single = plan(rotation = listOf(liftA))
        assertEquals(single, single.withSlotDeleted(index = 0, currentNextIndex = 0, now = ANCHOR + 40))
    }

    @Test
    fun `adding, toggling kind, and making next re-anchor the rotation`() {
        val base = plan()
        val added = base.withSlotAdded(PlanSlot("Mobility", PlanSlotKind.CARDIO), currentNextIndex = 2, now = ANCHOR + 10)
        assertEquals(4, added.rotation.size)
        assertEquals(2, added.rotationStartIndex)
        assertEquals(ANCHOR + 10, added.rotationStartedAt)

        val toggled = base.withSlotKindToggled(index = 0, currentNextIndex = 1, now = ANCHOR + 20)
        assertEquals(PlanSlotKind.CARDIO, toggled.rotation[0].kind)
        assertEquals(1, toggled.rotationStartIndex)
        assertEquals(ANCHOR + 20, toggled.rotationStartedAt)

        val madeNext = base.withNextSlot(index = 2, now = ANCHOR + 30)
        assertEquals(2, madeNext.rotationStartIndex)
        assertEquals(ANCHOR + 30, madeNext.rotationStartedAt)
    }

    // --- Storage ---

    @Test
    fun `a plan survives a round trip through storage`() {
        val plan = TrainingPlan.default(now = 1_000).copy(rotationStartIndex = 2)
        assertEquals(plan, trainingPlanFromStorage(trainingPlanToStorage(plan)))
    }

    @Test
    fun `an unreadable or empty stored plan reads as no plan`() {
        assertNull(trainingPlanFromStorage("not json"))
        assertNull(trainingPlanFromStorage(trainingPlanToStorage(plan(rotation = emptyList()))))
    }

    private companion object {
        const val ANCHOR = 1_800_000_000_000L
    }
}
