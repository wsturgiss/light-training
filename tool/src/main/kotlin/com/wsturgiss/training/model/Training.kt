package com.wsturgiss.training.model

import java.time.LocalDate

/** Display unit only; weights are stored in kg. */
enum class WeightUnit(val displayName: String) {
    KG("kg"),
    LB("lb");

    fun toKg(value: Double): Double = when (this) {
        KG -> value
        LB -> value / KG_PER_LB
    }

    fun fromKg(kg: Double): Double = when (this) {
        KG -> kg
        LB -> kg * KG_PER_LB
    }

    fun next(): WeightUnit = entries[(ordinal + 1) % entries.size]

    companion object {
        private const val KG_PER_LB = 2.2046226218
    }
}

/** Display unit only; distances are stored in km. */
enum class DistanceUnit(val displayName: String) {
    KM("km"),
    MI("mi");

    fun toKm(value: Double): Double = when (this) {
        KM -> value
        MI -> value * KM_PER_MILE
    }

    fun fromKm(km: Double): Double = when (this) {
        KM -> km
        MI -> km / KM_PER_MILE
    }

    fun next(): DistanceUnit = entries[(ordinal + 1) % entries.size]

    companion object {
        private const val KM_PER_MILE = 1.609344
    }
}

/** SUGGESTED: copied from last time, not done yet (shown as "From last time"). */
enum class SetStatus {
    LOGGED,
    SUGGESTED,
}

/** [weightKg] is null for bodyweight sets. */
data class WeightSet(
    val reps: Int,
    val weightKg: Double?,
    val status: SetStatus = SetStatus.LOGGED,
)

data class LoggedWeightExercise(
    val exerciseId: String,
    val name: String,
    val muscleGroup: MuscleGroup,
    val secondaryMuscleGroups: List<MuscleGroup> = emptyList(),
    val sets: List<WeightSet>,
) {
    val totalReps: Int
        get() = sets.sumOf { it.reps }

    val totalVolumeKg: Double
        get() = sets.sumOf { (it.weightKg ?: 0.0) * it.reps }

    val topWeightKg: Double?
        get() = sets.mapNotNull { it.weightKg }.maxOrNull()
}

data class WorkoutSession(
    val id: String,
    val name: String,
    val date: LocalDate,
    val exercises: List<LoggedWeightExercise>,
    val createdAt: Long = System.currentTimeMillis(),
    /** Stamped on every write; drives backup windowing, not display. */
    val updatedAt: Long = createdAt,
    /** Set via [TrainingRepository.completeSession]; null while in progress. */
    val completedAt: Long? = null,
) {
    val isCompleted: Boolean
        get() = completedAt != null

    val muscleGroups: List<MuscleGroup>
        get() = exercises.map { it.muscleGroup }.distinct()

    val totalSets: Int
        get() = exercises.sumOf { exercise -> exercise.sets.count { it.status == SetStatus.LOGGED } }

    /** Drops unconfirmed [SetStatus.SUGGESTED] sets from every exercise. */
    fun withoutSuggestedSets(): WorkoutSession = copy(
        exercises = exercises.map { exercise ->
            exercise.copy(sets = exercise.sets.filter { it.status == SetStatus.LOGGED })
        },
    )

    /** Copies exercises and [SetStatus.LOGGED] sets as [SetStatus.SUGGESTED] for a new workout. */
    fun toTemplateCopy(
        id: String,
        date: LocalDate,
        createdAt: Long,
    ): WorkoutSession = copy(
        id = id,
        name = "Workout $date",
        date = date,
        createdAt = createdAt,
        updatedAt = createdAt,
        completedAt = null,
        exercises = exercises.map { exercise ->
            exercise.copy(
                sets = exercise.sets
                    .filter { it.status == SetStatus.LOGGED }
                    .map { set -> set.copy(status = SetStatus.SUGGESTED) },
            )
        },
    )
}

data class CardioSession(
    val id: String,
    val exerciseId: String,
    val date: LocalDate,
    val durationSeconds: Int,
    val distanceKm: Double? = null,
    val pace: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    /** See [WorkoutSession.updatedAt]. */
    val updatedAt: Long = createdAt,
    /** Set on insert: cardio is only saved once it's done. */
    val completedAt: Long? = null,
)
