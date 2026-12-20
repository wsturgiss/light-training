package com.wsturgiss.training

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.lifecycle.viewModelScope
import com.thelightphone.sdk.LightViewModel
import com.wsturgiss.training.model.Exercise
import com.wsturgiss.training.model.IntervalScheme
import com.wsturgiss.training.model.MuscleGroup
import com.wsturgiss.training.model.TrackedField
import com.wsturgiss.training.model.TrainingPreferences
import com.wsturgiss.training.model.TrainingRepository
import com.wsturgiss.training.model.distanceUnitFromStorage
import com.wsturgiss.training.model.weightUnitFromStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val MIN_SCHEME_TIME_SEC = 5
private const val MIN_SCHEME_ROUNDS = 1

class SettingsViewModel(
    private val dataStore: DataStore<Preferences>,
    private val repository: TrainingRepository,
) : LightViewModel<Unit>() {

    private val _uiState = MutableStateFlow(SettingsUiState())
    val uiState: StateFlow<SettingsUiState> = _uiState

    init {
        viewModelScope.launch(Dispatchers.IO) {
            repository.ensureSeeded()
        }
        viewModelScope.launch {
            repository.muscleGroups.collect { groups ->
                _uiState.value = _uiState.value.copy(muscleGroups = groups)
            }
        }
        viewModelScope.launch {
            repository.exercises.collect { exercises ->
                _uiState.value = _uiState.value.copy(exercises = exercises)
            }
        }
        viewModelScope.launch {
            repository.intervalSchemes.collect { schemes ->
                _uiState.value = _uiState.value.copy(intervalSchemes = schemes)
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            val unit = weightUnitFromStorage(dataStore.data.first()[TrainingPreferences.WEIGHT_UNIT])
            _uiState.update { it.copy(weightUnit = unit) }
        }
        viewModelScope.launch(Dispatchers.IO) {
            val unit = distanceUnitFromStorage(dataStore.data.first()[TrainingPreferences.DISTANCE_UNIT])
            _uiState.update { it.copy(distanceUnit = unit) }
        }
    }

    fun toggleWeightUnit() {
        val next = _uiState.value.weightUnit.next()
        _uiState.update { it.copy(weightUnit = next) }
        viewModelScope.launch(Dispatchers.IO) {
            dataStore.edit { prefs -> prefs[TrainingPreferences.WEIGHT_UNIT] = next.name }
        }
    }

    fun toggleDistanceUnit() {
        val next = _uiState.value.distanceUnit.next()
        _uiState.update { it.copy(distanceUnit = next) }
        viewModelScope.launch(Dispatchers.IO) {
            dataStore.edit { prefs -> prefs[TrainingPreferences.DISTANCE_UNIT] = next.name }
        }
    }

    fun startAddMuscleGroup() {
        _uiState.value = _uiState.value.copy(
            draftMuscleGroupId = null,
            draftMuscleGroupName = "",
        )
    }

    fun submitMuscleGroupName(rawName: CharSequence): String? {
        val name = rawName.toString().trim()
        if (name.isEmpty()) {
            return "Please enter a muscle group name."
        }
        val draftId = _uiState.value.draftMuscleGroupId
        viewModelScope.launch(Dispatchers.IO) {
            if (draftId == null) {
                repository.addMuscleGroup(name)
            } else {
                repository.renameMuscleGroup(draftId, name)
            }
        }
        return null
    }

    fun startEditMuscleGroup(group: MuscleGroup) {
        _uiState.value = _uiState.value.copy(
            draftMuscleGroupId = group.id,
            draftMuscleGroupName = group.name,
        )
    }

    fun validateRemoveMuscleGroup(group: MuscleGroup): String? =
        _uiState.value.validateRemoveMuscleGroup(group)

    fun removeMuscleGroup(group: MuscleGroup): String? {
        validateRemoveMuscleGroup(group)?.let { return it }
        val id = group.id
        viewModelScope.launch(Dispatchers.IO) {
            repository.removeMuscleGroup(id)
            _uiState.value.exercises.forEach { exercise ->
                if (id in exercise.secondaryMuscleGroupIds) {
                    repository.updateExercise(
                        id = exercise.id,
                        name = exercise.name,
                        primaryMuscleGroupId = exercise.primaryMuscleGroupId,
                        secondaryMuscleGroupIds = exercise.secondaryMuscleGroupIds - id,
                        trackedFields = exercise.trackedFields,
                    )
                }
            }
        }
        return null
    }

    fun startAddExercise() {
        _uiState.update { it.beginAddExercise() }
    }

    fun startEditExercise(exercise: Exercise) {
        _uiState.update { it.beginEditExercise(exercise) }
    }

    fun backFromExerciseDetail() {
        _uiState.value = _uiState.value.copy(
            pendingPrimaryMuscleGroupId = null,
            pendingSecondaryMuscleGroupIds = null,
            pendingTrackedFields = null,
        )
    }

    fun submitExerciseName(rawName: CharSequence): String? {
        val name = rawName.toString().trim()
        if (name.isEmpty()) {
            return "Please enter an exercise name."
        }
        _uiState.value = _uiState.value.copy(draftExerciseName = name)
        return null
    }

    fun selectPrimaryMuscleGroup(id: String) {
        _uiState.update { it.selectAddExercisePrimaryGroup(id) }
    }

    fun validatePrimaryGroup(): String? =
        if (_uiState.value.draftPrimaryMuscleGroupId == null) "Please choose a primary muscle group." else null

    fun toggleSecondaryMuscleGroup(id: String) {
        if (id == _uiState.value.draftPrimaryMuscleGroupId) return
        _uiState.value = _uiState.value.copy(
            draftSecondaryMuscleGroupIds = _uiState.value.draftSecondaryMuscleGroupIds.let { ids ->
                if (id in ids) ids - id else ids + id
            },
        )
    }

    fun isDraftExerciseCardio(): Boolean = _uiState.value.isDraftExerciseCardio()

    fun toggleAddExerciseTrackedField(field: TrackedField) {
        _uiState.update { it.toggleAddExerciseTrackedField(field) }
    }

    fun finishExercise(): String? {
        val state = _uiState.value
        val primaryId = state.draftPrimaryMuscleGroupId
            ?: return "Please choose a primary muscle group."
        val trackedFields = state.resolvedDraftTrackedFields()
        viewModelScope.launch(Dispatchers.IO) {
            repository.addExercise(
                name = state.draftExerciseName,
                primaryMuscleGroupId = primaryId,
                secondaryMuscleGroupIds = state.draftSecondaryMuscleGroupIds.toList(),
                trackedFields = trackedFields,
            )
        }
        return null
    }

    fun submitExerciseDetailName(rawName: CharSequence): String? {
        val name = rawName.toString().trim()
        if (name.isEmpty()) {
            return "Please enter an exercise name."
        }
        val state = _uiState.value
        val id = state.draftExerciseId
        if (id != null) {
            val primaryId = state.draftPrimaryMuscleGroupId ?: return null
            viewModelScope.launch(Dispatchers.IO) {
                repository.updateExercise(
                    id = id,
                    name = name,
                    primaryMuscleGroupId = primaryId,
                    secondaryMuscleGroupIds = state.draftSecondaryMuscleGroupIds.toList(),
                    trackedFields = state.draftTrackedFields,
                )
            }
        }
        _uiState.value = _uiState.value.copy(draftExerciseName = name)
        return null
    }

    fun startEditExerciseDetailPrimaryGroup() {
        _uiState.value = _uiState.value.beginEditExerciseDetailPrimaryGroup()
    }

    fun cancelExerciseDetailEditPrimaryGroup() {
        _uiState.value = _uiState.value.cancelEditExerciseDetailPrimaryGroup()
    }

    fun selectExerciseDetailPrimaryMuscleGroup(id: String) {
        _uiState.value = _uiState.value.selectPendingExerciseDetailPrimaryGroup(id)
    }

    fun confirmExerciseDetailPrimaryGroup(): String? {
        val state = _uiState.value
        val exerciseId = state.draftExerciseId ?: return null
        val next = state.confirmEditExerciseDetailPrimaryGroup()
        val error = next.errorModal
        if (error != null) return error
        _uiState.value = next
        val primaryId = next.draftPrimaryMuscleGroupId ?: return null
        viewModelScope.launch(Dispatchers.IO) {
            repository.updateExercise(
                id = exerciseId,
                name = next.draftExerciseName,
                primaryMuscleGroupId = primaryId,
                secondaryMuscleGroupIds = next.draftSecondaryMuscleGroupIds.toList(),
                trackedFields = next.draftTrackedFields,
            )
        }
        return null
    }

    fun startEditExerciseDetailSecondaryGroups() {
        _uiState.value = _uiState.value.beginEditExerciseDetailSecondaryGroups()
    }

    fun cancelExerciseDetailEditSecondaryGroups() {
        _uiState.value = _uiState.value.cancelEditExerciseDetailSecondaryGroups()
    }

    fun toggleExerciseDetailSecondaryMuscleGroup(id: String) {
        _uiState.value = _uiState.value.togglePendingExerciseDetailSecondaryGroup(id)
    }

    fun confirmExerciseDetailSecondaryGroups() {
        val state = _uiState.value
        val exerciseId = state.draftExerciseId ?: return
        val next = state.confirmEditExerciseDetailSecondaryGroups()
        _uiState.value = next
        val primaryId = next.draftPrimaryMuscleGroupId ?: return
        viewModelScope.launch(Dispatchers.IO) {
            repository.updateExercise(
                id = exerciseId,
                name = next.draftExerciseName,
                primaryMuscleGroupId = primaryId,
                secondaryMuscleGroupIds = next.draftSecondaryMuscleGroupIds.toList(),
                trackedFields = next.draftTrackedFields,
            )
        }
    }

    fun startEditExerciseDetailTrackedFields() {
        _uiState.value = _uiState.value.beginEditExerciseDetailTrackedFields()
    }

    fun cancelExerciseDetailEditTrackedFields() {
        _uiState.value = _uiState.value.cancelEditExerciseDetailTrackedFields()
    }

    fun toggleExerciseDetailTrackedField(field: TrackedField) {
        _uiState.value = _uiState.value.togglePendingExerciseDetailTrackedField(field)
    }

    fun confirmExerciseDetailTrackedFields() {
        val state = _uiState.value
        val exerciseId = state.draftExerciseId ?: return
        val next = state.confirmEditExerciseDetailTrackedFields()
        _uiState.value = next
        val primaryId = next.draftPrimaryMuscleGroupId ?: return
        viewModelScope.launch(Dispatchers.IO) {
            repository.updateExercise(
                id = exerciseId,
                name = next.draftExerciseName,
                primaryMuscleGroupId = primaryId,
                secondaryMuscleGroupIds = next.draftSecondaryMuscleGroupIds.toList(),
                trackedFields = next.draftTrackedFields,
            )
        }
    }

    suspend fun validateRemoveExerciseFromDetail(): String? {
        val id = _uiState.value.draftExerciseId ?: return null
        return withContext(Dispatchers.IO) {
            if (repository.isExerciseInUse(id)) EXERCISE_IN_USE_MESSAGE else null
        }
    }

    suspend fun removeExerciseFromDetail(): String? {
        val id = _uiState.value.draftExerciseId ?: return null
        return withContext(Dispatchers.IO) {
            if (repository.isExerciseInUse(id)) {
                return@withContext EXERCISE_IN_USE_MESSAGE
            }
            repository.removeExercise(id)
            null
        }
    }

    fun startAddIntervalScheme() {
        _uiState.value = _uiState.value.copy(
            draftSchemeId = null,
            draftSchemeName = "",
            draftSchemeWorkSeconds = DEFAULT_SCHEME_WORK_SEC,
            draftSchemeRestSeconds = DEFAULT_SCHEME_REST_SEC,
            draftSchemeRounds = DEFAULT_SCHEME_ROUNDS,
        )
    }

    /** New schemes go on to configure; a rename saves straight away. */
    fun submitIntervalSchemeName(rawName: CharSequence): String? {
        val name = rawName.toString().trim()
        if (name.isEmpty()) {
            return "Please enter a scheme name."
        }
        val state = _uiState.value
        val draftId = state.draftSchemeId
        if (draftId == null) {
            _uiState.value = state.copy(draftSchemeName = name)
        } else {
            viewModelScope.launch(Dispatchers.IO) {
                repository.updateIntervalScheme(
                    id = draftId,
                    name = name,
                    workSeconds = state.draftSchemeWorkSeconds,
                    restSeconds = state.draftSchemeRestSeconds,
                    rounds = state.draftSchemeRounds,
                )
            }
            _uiState.value = state.copy(draftSchemeName = name)
        }
        return null
    }

    fun startEditIntervalSchemeName(scheme: IntervalScheme) {
        _uiState.value = _uiState.value.copy(
            draftSchemeId = scheme.id,
            draftSchemeName = scheme.name,
            draftSchemeWorkSeconds = scheme.workSeconds,
            draftSchemeRestSeconds = scheme.restSeconds,
            draftSchemeRounds = scheme.rounds,
        )
    }

    fun startConfigureIntervalScheme(scheme: IntervalScheme) {
        _uiState.value = _uiState.value.copy(
            draftSchemeId = scheme.id,
            draftSchemeName = scheme.name,
            draftSchemeWorkSeconds = scheme.workSeconds,
            draftSchemeRestSeconds = scheme.restSeconds,
            draftSchemeRounds = scheme.rounds,
        )
    }

    fun adjustDraftSchemeWork(delta: Int) {
        _uiState.value = _uiState.value.let {
            it.copy(draftSchemeWorkSeconds = (it.draftSchemeWorkSeconds + delta).coerceAtLeast(MIN_SCHEME_TIME_SEC))
        }
    }

    fun adjustDraftSchemeRest(delta: Int) {
        _uiState.value = _uiState.value.let {
            it.copy(draftSchemeRestSeconds = (it.draftSchemeRestSeconds + delta).coerceAtLeast(MIN_SCHEME_TIME_SEC))
        }
    }

    fun adjustDraftSchemeRounds(delta: Int) {
        _uiState.value = _uiState.value.let {
            it.copy(draftSchemeRounds = (it.draftSchemeRounds + delta).coerceAtLeast(MIN_SCHEME_ROUNDS))
        }
    }

    fun saveIntervalScheme() {
        val state = _uiState.value
        val draftId = state.draftSchemeId
        viewModelScope.launch(Dispatchers.IO) {
            if (draftId == null) {
                repository.addIntervalScheme(
                    name = state.draftSchemeName,
                    workSeconds = state.draftSchemeWorkSeconds,
                    restSeconds = state.draftSchemeRestSeconds,
                    rounds = state.draftSchemeRounds,
                )
            } else {
                repository.updateIntervalScheme(
                    id = draftId,
                    name = state.draftSchemeName,
                    workSeconds = state.draftSchemeWorkSeconds,
                    restSeconds = state.draftSchemeRestSeconds,
                    rounds = state.draftSchemeRounds,
                )
            }
        }
    }

    fun removeIntervalScheme(scheme: IntervalScheme) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.removeIntervalScheme(scheme.id)
        }
    }
}
