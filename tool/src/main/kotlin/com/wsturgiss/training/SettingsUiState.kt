package com.wsturgiss.training

import com.wsturgiss.training.model.CARDIO_MUSCLE_GROUP_ID
import com.wsturgiss.training.model.DistanceUnit
import com.wsturgiss.training.model.Exercise
import com.wsturgiss.training.model.IntervalScheme
import com.wsturgiss.training.model.MuscleGroup
import com.wsturgiss.training.model.TrackedField
import com.wsturgiss.training.model.WeightUnit
import com.wsturgiss.training.model.isCardio
import com.wsturgiss.training.model.normalizeTrackedFields
import com.wsturgiss.training.model.toggleTrackedField

sealed class SettingsMode {
    data object Menu : SettingsMode()

    data object MuscleGroupList : SettingsMode()

    data object MuscleGroupName : SettingsMode()

    data object ExerciseList : SettingsMode()

    data object ExerciseName : SettingsMode()

    data object ExercisePrimaryGroup : SettingsMode()

    data object ExerciseSecondaryGroups : SettingsMode()

    data object ExerciseDetail : SettingsMode()

    data object ExerciseDetailEditName : SettingsMode()

    data object ExerciseDetailEditPrimaryGroup : SettingsMode()

    data object ExerciseDetailEditSecondaryGroups : SettingsMode()

    data object ExerciseDetailEditTrackedFields : SettingsMode()

    data object IntervalSchemeList : SettingsMode()

    data object IntervalSchemeName : SettingsMode()

    data object IntervalSchemeConfigure : SettingsMode()
}

data class SettingsUiState(
    val mode: SettingsMode = SettingsMode.Menu,
    val muscleGroups: List<MuscleGroup> = emptyList(),
    val exercises: List<Exercise> = emptyList(),
    val draftMuscleGroupId: String? = null,
    val draftMuscleGroupName: String = "",
    val draftExerciseId: String? = null,
    val draftExerciseName: String = "",
    val draftPrimaryMuscleGroupId: String? = null,
    val pendingPrimaryMuscleGroupId: String? = null,
    val draftSecondaryMuscleGroupIds: Set<String> = emptySet(),
    val pendingSecondaryMuscleGroupIds: Set<String>? = null,
    val draftTrackedFields: Set<TrackedField> = emptySet(),
    val pendingTrackedFields: Set<TrackedField>? = null,
    val weightUnit: WeightUnit = WeightUnit.KG,
    val distanceUnit: DistanceUnit = DistanceUnit.KM,
    val intervalSchemes: List<IntervalScheme> = emptyList(),
    val draftSchemeId: String? = null,
    val draftSchemeName: String = "",
    val draftSchemeWorkSeconds: Int = DEFAULT_SCHEME_WORK_SEC,
    val draftSchemeRestSeconds: Int = DEFAULT_SCHEME_REST_SEC,
    val draftSchemeRounds: Int = DEFAULT_SCHEME_ROUNDS,
    val errorModal: String? = null,
) {
    val isEditingMuscleGroup: Boolean get() = draftMuscleGroupId != null
    val isEditingScheme: Boolean get() = draftSchemeId != null

    internal fun beginAddExercise(): SettingsUiState = copy(
        draftExerciseId = null,
        draftExerciseName = "",
        draftPrimaryMuscleGroupId = null,
        pendingPrimaryMuscleGroupId = null,
        draftSecondaryMuscleGroupIds = emptySet(),
        pendingSecondaryMuscleGroupIds = null,
        draftTrackedFields = emptySet(),
        pendingTrackedFields = null,
    )

    internal fun beginEditExercise(exercise: Exercise): SettingsUiState = copy(
        draftExerciseId = exercise.id,
        draftExerciseName = exercise.name,
        draftPrimaryMuscleGroupId = exercise.primaryMuscleGroupId,
        pendingPrimaryMuscleGroupId = null,
        draftSecondaryMuscleGroupIds = exercise.secondaryMuscleGroupIds.toSet(),
        pendingSecondaryMuscleGroupIds = null,
        draftTrackedFields = exercise.trackedFields,
        pendingTrackedFields = null,
    )

    internal fun selectAddExercisePrimaryGroup(id: String): SettingsUiState {
        val updated = copy(
            draftPrimaryMuscleGroupId = id,
            draftSecondaryMuscleGroupIds = draftSecondaryMuscleGroupIds - id,
        )
        return if (updated.isDraftExerciseCardio()) updated else updated.copy(draftTrackedFields = emptySet())
    }

    internal fun toggleAddExerciseTrackedField(field: TrackedField): SettingsUiState = copy(
        draftTrackedFields = draftTrackedFields.toggleTrackedField(field),
    )

    internal fun resolvedDraftTrackedFields(): Set<TrackedField> =
        if (isDraftExerciseCardio()) draftTrackedFields.normalizeTrackedFields() else emptySet()

    internal fun beginEditExerciseDetailPrimaryGroup(): SettingsUiState = copy(
        mode = SettingsMode.ExerciseDetailEditPrimaryGroup,
        pendingPrimaryMuscleGroupId = draftPrimaryMuscleGroupId,
    )

    internal fun selectPendingExerciseDetailPrimaryGroup(id: String): SettingsUiState = copy(
        pendingPrimaryMuscleGroupId = id,
    )

    internal fun cancelEditExerciseDetailPrimaryGroup(): SettingsUiState = copy(
        mode = SettingsMode.ExerciseDetail,
        pendingPrimaryMuscleGroupId = null,
    )

    internal fun confirmEditExerciseDetailPrimaryGroup(): SettingsUiState {
        val primaryId = pendingPrimaryMuscleGroupId
            ?: return copy(errorModal = "Please choose a primary muscle group.")
        return copy(
            mode = SettingsMode.ExerciseDetail,
            draftPrimaryMuscleGroupId = primaryId,
            pendingPrimaryMuscleGroupId = null,
            draftSecondaryMuscleGroupIds = draftSecondaryMuscleGroupIds - primaryId,
        )
    }

    internal fun beginEditExerciseDetailSecondaryGroups(): SettingsUiState = copy(
        mode = SettingsMode.ExerciseDetailEditSecondaryGroups,
        pendingSecondaryMuscleGroupIds = draftSecondaryMuscleGroupIds,
    )

    internal fun togglePendingExerciseDetailSecondaryGroup(id: String): SettingsUiState {
        if (id == draftPrimaryMuscleGroupId) return this
        val current = pendingSecondaryMuscleGroupIds ?: draftSecondaryMuscleGroupIds
        val updated = if (id in current) current - id else current + id
        return copy(pendingSecondaryMuscleGroupIds = updated)
    }

    internal fun cancelEditExerciseDetailSecondaryGroups(): SettingsUiState = copy(
        mode = SettingsMode.ExerciseDetail,
        pendingSecondaryMuscleGroupIds = null,
    )

    internal fun confirmEditExerciseDetailSecondaryGroups(): SettingsUiState {
        val base = pendingSecondaryMuscleGroupIds ?: draftSecondaryMuscleGroupIds
        val secondaryIds = if (draftPrimaryMuscleGroupId != null) base - draftPrimaryMuscleGroupId else base
        return copy(
            mode = SettingsMode.ExerciseDetail,
            draftSecondaryMuscleGroupIds = secondaryIds,
            pendingSecondaryMuscleGroupIds = null,
        )
    }

    internal fun beginEditExerciseDetailTrackedFields(): SettingsUiState = copy(
        mode = SettingsMode.ExerciseDetailEditTrackedFields,
        pendingTrackedFields = draftTrackedFields,
    )

    internal fun togglePendingExerciseDetailTrackedField(field: TrackedField): SettingsUiState {
        val current = pendingTrackedFields ?: draftTrackedFields
        return copy(pendingTrackedFields = current.toggleTrackedField(field))
    }

    internal fun cancelEditExerciseDetailTrackedFields(): SettingsUiState = copy(
        mode = SettingsMode.ExerciseDetail,
        pendingTrackedFields = null,
    )

    internal fun confirmEditExerciseDetailTrackedFields(): SettingsUiState {
        val fields = (pendingTrackedFields ?: draftTrackedFields).normalizeTrackedFields()
        return copy(
            mode = SettingsMode.ExerciseDetail,
            draftTrackedFields = fields,
            pendingTrackedFields = null,
        )
    }

    internal fun isDraftExerciseCardio(): Boolean {
        val primaryId = draftPrimaryMuscleGroupId ?: return false
        return primaryId == CARDIO_MUSCLE_GROUP_ID ||
            muscleGroups.any { it.id == primaryId && it.isCardio() }
    }

    internal fun validateRemoveMuscleGroup(group: MuscleGroup): String? = when {
        group.id == CARDIO_MUSCLE_GROUP_ID -> CARDIO_GROUP_PROTECTED_MESSAGE
        exercises.any { it.primaryMuscleGroupId == group.id } -> MUSCLE_GROUP_PRIMARY_IN_USE_MESSAGE
        else -> null
    }
}

internal const val CARDIO_GROUP_PROTECTED_MESSAGE =
    "The Cardio muscle group is required for cardio workouts and can't be deleted."
internal const val MUSCLE_GROUP_PRIMARY_IN_USE_MESSAGE =
    "This muscle group is used as the primary group for an exercise. Update that exercise first."
internal const val EXERCISE_IN_USE_MESSAGE =
    "This exercise is used in one or more sessions. Remove it from those sessions or delete them first."

internal const val DEFAULT_SCHEME_WORK_SEC = 30
internal const val DEFAULT_SCHEME_REST_SEC = 15
internal const val DEFAULT_SCHEME_ROUNDS = 8
