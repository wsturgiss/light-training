package com.wsturgiss.training.model

const val CARDIO_MUSCLE_GROUP_ID = "cardio"
private const val CARDIO_MUSCLE_GROUP_NAME = "Cardio"

data class MuscleGroup(
    val id: String,
    val name: String,
)

/**
 * Identifies Cardio by its stable built-in ID so renaming it never breaks Cardio mode,
 * with a case-insensitive name fallback for any user-created "Cardio" group.
 */
fun MuscleGroup.isCardio(): Boolean =
    id == CARDIO_MUSCLE_GROUP_ID || name.equals(CARDIO_MUSCLE_GROUP_NAME, ignoreCase = true)

fun isCardioExercise(exercise: Exercise, muscleGroups: List<MuscleGroup>): Boolean =
    exercise.primaryMuscleGroupId == CARDIO_MUSCLE_GROUP_ID ||
        muscleGroups.any { it.id == exercise.primaryMuscleGroupId && it.isCardio() }
