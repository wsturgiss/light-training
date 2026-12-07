package com.wsturgiss.training.model

import kotlinx.serialization.Serializable
import java.time.Clock
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

@Serializable
enum class PlanSlotKind(val displayName: String) {
    /** Filled by a strength session with at least one logged set. */
    STRENGTH("Strength"),

    /** Filled by a logged cardio or interval session. */
    CARDIO("Cardio"),
}

@Serializable
data class PlanSlot(
    val name: String,
    val kind: PlanSlotKind,
)

/**
 * Ordered workout rotation plus a sessions-per-week target. Progress is never stored;
 * [PlanProgress] derives it from recorded workouts starting at [rotationStartIndex] for
 * workouts created at or after [rotationStartedAt].
 */
@Serializable
data class TrainingPlan(
    val rotation: List<PlanSlot>,
    val sessionsPerWeek: Int,
    val rotationStartIndex: Int = 0,
    val rotationStartedAt: Long = 0,
    /** Epoch millis of the last edit; drives the plan export's backup window. */
    val updatedAt: Long = 0,
) {
    fun withSessionsPerWeek(value: Int): TrainingPlan = copy(
        sessionsPerWeek = value.coerceIn(MIN_SESSIONS_PER_WEEK, MAX_SESSIONS_PER_WEEK),
    )

    /** Renaming leaves rotation order and kinds unchanged, so the anchor stays put. */
    fun withSlotRenamed(index: Int, name: String): TrainingPlan {
        if (index !in rotation.indices) return this
        return copy(
            rotation = rotation.mapIndexed { i, slot ->
                if (i == index) slot.copy(name = name) else slot
            },
        )
    }

    fun withSlotAdded(slot: PlanSlot, currentNextIndex: Int, now: Long): TrainingPlan {
        val updated = rotation + slot
        return copy(
            rotation = updated,
            rotationStartIndex = currentNextIndex.coerceIn(0, updated.lastIndex),
            rotationStartedAt = now,
        )
    }

    fun withSlotKindToggled(index: Int, currentNextIndex: Int, now: Long): TrainingPlan {
        if (index !in rotation.indices) return this
        val updated = rotation.mapIndexed { i, slot ->
            if (i != index) {
                slot
            } else {
                val nextKind = PlanSlotKind.entries[(slot.kind.ordinal + 1) % PlanSlotKind.entries.size]
                slot.copy(kind = nextKind)
            }
        }
        return copy(
            rotation = updated,
            rotationStartIndex = currentNextIndex.coerceIn(0, updated.lastIndex),
            rotationStartedAt = now,
        )
    }

    /** Swaps slot at [index] with [index] + [delta] and keeps the same slot marked as next. */
    fun withSlotMoved(index: Int, delta: Int, currentNextIndex: Int, now: Long): TrainingPlan {
        val target = index + delta
        if (index !in rotation.indices || target !in rotation.indices) return this
        val updated = rotation.toMutableList()
        updated[index] = rotation[target]
        updated[target] = rotation[index]
        val nextIndex = when (currentNextIndex) {
            index -> target
            target -> index
            else -> currentNextIndex
        }.coerceIn(0, updated.lastIndex)
        return copy(
            rotation = updated,
            rotationStartIndex = nextIndex,
            rotationStartedAt = now,
        )
    }

    /** Removes [index] if more than one slot remains, keeping the same next slot (or wrapping if deleted). */
    fun withSlotDeleted(index: Int, currentNextIndex: Int, now: Long): TrainingPlan {
        if (rotation.size <= 1 || index !in rotation.indices) return this
        val updated = rotation.filterIndexed { i, _ -> i != index }
        val nextIndex = when {
            index < currentNextIndex -> currentNextIndex - 1
            index == currentNextIndex -> currentNextIndex % updated.size
            else -> currentNextIndex
        }.coerceIn(0, updated.lastIndex)
        return copy(
            rotation = updated,
            rotationStartIndex = nextIndex,
            rotationStartedAt = now,
        )
    }

    fun withNextSlot(index: Int, now: Long): TrainingPlan {
        if (index !in rotation.indices) return this
        return copy(
            rotationStartIndex = index,
            rotationStartedAt = now,
        )
    }

    companion object {
        const val MIN_SESSIONS_PER_WEEK = 1
        const val MAX_SESSIONS_PER_WEEK = 14

        fun default(now: Long): TrainingPlan = TrainingPlan(
            rotation = listOf(
                PlanSlot("Lift A", PlanSlotKind.STRENGTH),
                PlanSlot("Lift B", PlanSlotKind.STRENGTH),
                PlanSlot("Cardio", PlanSlotKind.CARDIO),
            ),
            sessionsPerWeek = 3,
            rotationStartIndex = 0,
            rotationStartedAt = now,
            updatedAt = now,
        )
    }
}

data class RecordedWorkout(
    val date: LocalDate,
    val createdAt: Long,
    val kind: PlanSlotKind,
)

data class WeekTally(
    val weekStart: LocalDate,
    val sessions: Int,
)

data class PlanSummary(
    val plan: TrainingPlan,
    val nextSlotIndex: Int,
    val thisWeek: WeekTally,
    /** Current week first, then preceding weeks. */
    val recentWeeks: List<WeekTally>,
) {
    val nextSlot: PlanSlot get() = plan.rotation[nextSlotIndex]
}

/** Derives plan progress from recorded workouts. Weeks start Monday; "today" is in [ZONE]. */
object PlanProgress {
    val ZONE: ZoneId = ZoneId.of("America/New_York")
    const val HISTORY_WEEKS = 8

    fun today(clock: Clock): LocalDate = LocalDate.now(clock.withZone(ZONE))

    fun weekStart(date: LocalDate): LocalDate =
        date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

    /**
     * Starting at [TrainingPlan.rotationStartIndex], each workout created at or after
     * [TrainingPlan.rotationStartedAt] (oldest first) advances the rotation when its kind matches
     * the currently owed slot. Workouts of the other kind still count toward weekly totals.
     */
    fun nextSlotIndex(plan: TrainingPlan, workouts: List<RecordedWorkout>): Int {
        val size = plan.rotation.size
        require(size > 0) { "a plan needs at least one slot" }
        var index = plan.rotationStartIndex.coerceIn(0, size - 1)
        workouts
            .filter { it.createdAt >= plan.rotationStartedAt }
            .sortedBy { it.createdAt }
            .forEach { workout ->
                if (plan.rotation[index].kind == workout.kind) {
                    index = (index + 1) % size
                }
            }
        return index
    }

    fun weeklyTallies(
        workouts: List<RecordedWorkout>,
        today: LocalDate,
        weeks: Int = HISTORY_WEEKS,
    ): List<WeekTally> {
        val countsByWeek = workouts.groupingBy { weekStart(it.date) }.eachCount()
        val currentWeek = weekStart(today)
        return (0 until weeks).map { offset ->
            val start = currentWeek.minusWeeks(offset.toLong())
            WeekTally(weekStart = start, sessions = countsByWeek[start] ?: 0)
        }
    }

    fun summarize(plan: TrainingPlan, workouts: List<RecordedWorkout>, today: LocalDate): PlanSummary {
        val weeks = weeklyTallies(workouts, today)
        return PlanSummary(
            plan = plan,
            nextSlotIndex = nextSlotIndex(plan, workouts),
            thisWeek = weeks.first(),
            recentWeeks = weeks,
        )
    }

    /** Strength sessions count once at least one set is LOGGED; all cardio sessions count. */
    fun recordedWorkouts(strength: List<WorkoutSession>, cardio: List<CardioSession>): List<RecordedWorkout> =
        strength
            .filter { session -> session.exercises.any { exercise -> exercise.sets.any { it.status == SetStatus.LOGGED } } }
            .map { RecordedWorkout(date = it.date, createdAt = it.createdAt, kind = PlanSlotKind.STRENGTH) } +
            cardio.map { RecordedWorkout(date = it.date, createdAt = it.createdAt, kind = PlanSlotKind.CARDIO) }
}
