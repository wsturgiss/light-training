package com.thelightphone.training.model

import java.time.LocalDate

/**
 * The unit weights are displayed/entered in. Sets are always stored
 * internally in kilograms ([WeightSet.weightKg]); this is purely a
 * display/input preference, converted at the UI layer.
 */
enum class WeightUnit(val displayName: String) {
    KG("kg"),
    LB("lb");

    /** Converts a value already in this unit into kilograms for storage. */
    fun toKg(value: Double): Double = when (this) {
        KG -> value
        LB -> value / KG_PER_LB
    }

    /** Converts a stored kilogram value into this unit for display. */
    fun fromKg(kg: Double): Double = when (this) {
        KG -> kg
        LB -> kg * KG_PER_LB
    }

    fun next(): WeightUnit = entries[(ordinal + 1) % entries.size]

    companion object {
        private const val KG_PER_LB = 2.2046226218
    }
}

/**
 * The unit distance is displayed/entered in. Cardio sessions always store
 * distance internally in kilometers ([CardioSession.distanceKm]); this is
 * purely a display/input preference, converted at the UI layer.
 */
enum class DistanceUnit(val displayName: String) {
    KM("km"),
    MI("mi");

    /** Converts a value already in this unit into kilometers for storage. */
    fun toKm(value: Double): Double = when (this) {
        KM -> value
        MI -> value * KM_PER_MILE
    }

    /** Converts a stored kilometer value into this unit for display. */
    fun fromKm(km: Double): Double = when (this) {
        KM -> km
        MI -> km / KM_PER_MILE
    }

    fun next(): DistanceUnit = entries[(ordinal + 1) % entries.size]

    companion object {
        private const val KM_PER_MILE = 1.609344
    }
}

/**
 * Whether a strength set is a template awaiting confirmation ([SUGGESTED]) or a set the
 * user has actually recorded ([LOGGED]). Copied workouts start as suggested; manually
 * added sets land as logged; accepting a suggested set promotes it to logged.
 */
enum class SetStatus {
    LOGGED,
    SUGGESTED,
}

/**
 * A single set of a weight exercise: how many reps, the weight used, and whether it is
 * still a suggestion or has been logged. [weightKg] is null for bodyweight-only sets.
 */
data class WeightSet(
    val reps: Int,
    val weightKg: Double?,
    val status: SetStatus = SetStatus.LOGGED,
)

/**
 * One weight exercise performed during a [WorkoutSession], e.g. "Bench Press",
 * referencing the library [Exercise] it came from via [exerciseId], and
 * carrying the resolved [muscleGroup] (primary) and [secondaryMuscleGroups]
 * populated at load time from the current exercise/muscle-group tables. Cardio
 * exercises aren't logged this way -- see CardioWorkoutContent.kt / IntervalWorkoutContent.kt.
 */
data class LoggedWeightExercise(
    val exerciseId: String,
    val name: String,
    val muscleGroup: MuscleGroup,
    val secondaryMuscleGroups: List<MuscleGroup> = emptyList(),
    val sets: List<WeightSet>,
) {
    /** Total reps across all sets. */
    val totalReps: Int
        get() = sets.sumOf { it.reps }

    /** Total weight moved (reps * weight, summed across sets). Ignores bodyweight sets. */
    val totalVolumeKg: Double
        get() = sets.sumOf { (it.weightKg ?: 0.0) * it.reps }

    /** Heaviest weight used for this exercise in this session, if any. */
    val topWeightKg: Double?
        get() = sets.mapNotNull { it.weightKg }.maxOrNull()
}

/**
 * A single training session containing one or more exercises.
 */
data class WorkoutSession(
    val id: String,
    val name: String,
    val date: LocalDate,
    val exercises: List<LoggedWeightExercise>,
    /** When this session was created, in epoch millis -- used to order same-day sessions by
     * time instead of arbitrarily (see [TrainingRepository]/HomeScreen's combined feed). */
    val createdAt: Long = System.currentTimeMillis(),
    /** When this session was last edited, in epoch millis. Stamped by [TrainingRepository] on
     * every write; drives backup windowing, not display. */
    val updatedAt: Long = createdAt,
    /** When the user tapped "Complete workout", in epoch millis; null while in progress.
     * Read-only here: set through [TrainingRepository.completeSession]. */
    val completedAt: Long? = null,
    /** When the coach webhook last accepted this session, in epoch millis; null if never.
     * Read-only here: written by the webhook job. */
    val lastSentAt: Long? = null,
) {
    val isCompleted: Boolean
        get() = completedAt != null

    val muscleGroups: List<MuscleGroup>
        get() = exercises.map { it.muscleGroup }.distinct()

    val totalSets: Int
        get() = exercises.sumOf { it.sets.size }
}

/**
 * A single logged cardio or interval result: which exercise, how long it took, and any
 * optional tracked fields (distance/pace) configured for that exercise. [durationSeconds] is
 * either typed in by hand or carried over from the in-app timer -- see
 * [TrainingRepository.insertCardioSession].
 */
data class CardioSession(
    val id: String,
    val exerciseId: String,
    val date: LocalDate,
    val durationSeconds: Int,
    /** Distance, always stored in kilometers regardless of the user's display [DistanceUnit]. */
    val distanceKm: Double? = null,
    val pace: String? = null,
    /** When this session was created, in epoch millis -- used to order same-day sessions by
     * time instead of arbitrarily (see [TrainingRepository]/HomeScreen's combined feed). */
    val createdAt: Long = System.currentTimeMillis(),
    /** When this session was last edited, in epoch millis. Stamped by [TrainingRepository] on
     * every write; drives backup windowing, not display. */
    val updatedAt: Long = createdAt,
    /** When the session was logged as finished, in epoch millis -- set on insert, since cardio
     * is only saved once it's done. Null for sessions logged before this existed. */
    val completedAt: Long? = null,
    /** See [WorkoutSession.lastSentAt]. */
    val lastSentAt: Long? = null,
)
