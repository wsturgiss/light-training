package com.wsturgiss.training

import com.wsturgiss.training.model.Exercise
import com.wsturgiss.training.model.LoggedWeightExercise
import com.wsturgiss.training.model.MuscleGroup
import com.wsturgiss.training.model.SetStatus
import com.wsturgiss.training.model.WeightSet
import com.wsturgiss.training.model.WeightUnit
import com.wsturgiss.training.model.WorkoutSession
import java.util.Locale
import kotlin.math.roundToLong

internal const val DEFAULT_REPS = 10

data class SessionDetailUiState(
    val weightUnit: WeightUnit = WeightUnit.KG,
    val session: WorkoutSession? = null,
    val loading: Boolean = true,
    val exerciseLibrary: List<Exercise> = emptyList(),
    val muscleGroups: List<MuscleGroup> = emptyList(),
    val draftReps: Int = DEFAULT_REPS,
    val draftWeight: InitialWeight = InitialWeight.Unset,
    // See AddSetContent's sessionKey.
    val addSetSession: Long = 0L,
    val scrollToLatestExercise: Boolean = false,
) {
    val hasLoggedData: Boolean
        get() = session?.exercises?.any { it.sets.isNotEmpty() } ?: false

    val hasLoggedSets: Boolean
        get() = session?.exercises?.any { exercise -> exercise.sets.any { it.status == SetStatus.LOGGED } } ?: false
}

internal data class DisplaySetRow(
    val displayNumber: Int,
    val setIndex: Int,
    val set: WeightSet,
)

internal data class ExerciseSetSections(
    val logged: List<DisplaySetRow>,
    val suggested: List<DisplaySetRow>,
)

internal fun partitionExerciseSets(
    sets: List<WeightSet>,
    isSessionCompleted: Boolean,
): ExerciseSetSections {
    val logged = sets.withIndex()
        .filter { it.value.status == SetStatus.LOGGED }
        .mapIndexed { displayIndex, indexed ->
            DisplaySetRow(
                displayNumber = displayIndex + 1,
                setIndex = indexed.index,
                set = indexed.value,
            )
        }
    val suggested = if (isSessionCompleted) {
        emptyList()
    } else {
        sets.withIndex()
            .filter { it.value.status == SetStatus.SUGGESTED }
            .mapIndexed { displayIndex, indexed ->
                DisplaySetRow(
                    displayNumber = displayIndex + 1,
                    setIndex = indexed.index,
                    set = indexed.value,
                )
            }
    }
    return ExerciseSetSections(logged = logged, suggested = suggested)
}

/**
 * Appends [newSet] (always [SetStatus.LOGGED]) right after any existing [SetStatus.LOGGED] sets,
 * keeping logged sets ordered chronologically ahead of remaining suggestions.
 */
internal fun appendLoggedSet(sets: List<WeightSet>, newSet: WeightSet): List<WeightSet> {
    val logged = sets.filter { it.status == SetStatus.LOGGED }
    val suggested = sets.filter { it.status == SetStatus.SUGGESTED }
    return logged + newSet.copy(status = SetStatus.LOGGED) + suggested
}

/**
 * Updates the set at [setIndex]. Editing an already-[SetStatus.LOGGED] set keeps its position;
 * editing a [SetStatus.SUGGESTED] set promotes it to [SetStatus.LOGGED] at the end of the logged sets.
 */
internal fun editOrPromoteSet(
    sets: List<WeightSet>,
    setIndex: Int,
    reps: Int,
    weightKg: Double?,
): List<WeightSet> {
    val target = sets.getOrNull(setIndex) ?: return sets
    val updated = target.copy(reps = reps, weightKg = weightKg, status = SetStatus.LOGGED)
    if (target.status == SetStatus.LOGGED) {
        return sets.mapIndexed { i, set -> if (i == setIndex) updated else set }
    }
    val remaining = sets.filterIndexed { i, _ -> i != setIndex }
    return appendLoggedSet(remaining, updated)
}

/**
 * Confirms the [SetStatus.SUGGESTED] set at [setIndex], moving it to the end of the [SetStatus.LOGGED] sets.
 */
internal fun promoteSuggestedSet(sets: List<WeightSet>, setIndex: Int): List<WeightSet> {
    val target = sets.getOrNull(setIndex) ?: return sets
    if (target.status == SetStatus.LOGGED) return sets
    val remaining = sets.filterIndexed { i, _ -> i != setIndex }
    return appendLoggedSet(remaining, target.copy(status = SetStatus.LOGGED))
}

internal fun setRowLabel(number: Int, set: WeightSet, unit: WeightUnit): String {
    val weightText = normalizeWeightKg(set.weightKg)?.let { kg ->
        val displayValue = unit.fromKg(kg)
        "${formatWeight(displayValue)} ${unit.displayName}"
    } ?: "bodyweight"
    return "Set $number: ${set.reps} reps @ $weightText"
}

internal fun shouldShowLoggedSectionHeader(sections: ExerciseSetSections): Boolean =
    sections.logged.isNotEmpty() && sections.suggested.isNotEmpty()

internal fun muscleGroupSummary(exercise: LoggedWeightExercise): String =
    formatMuscleGroupSummary(
        primaryName = exercise.muscleGroup.name,
        secondaryNames = exercise.secondaryMuscleGroups.map { it.name },
    )

internal fun formatWeight(value: Double): String {
    val roundedTenths = (value * 10.0).roundToLong()
    return if (roundedTenths % 10L == 0L) {
        (roundedTenths / 10L).toString()
    } else {
        "%.1f".format(Locale.US, roundedTenths / 10.0)
    }
}
