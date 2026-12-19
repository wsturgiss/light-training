package com.wsturgiss.training

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.unit.dp
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.lifecycle.viewModelScope
import com.thelightphone.sdk.LightScreen
import com.thelightphone.sdk.LightViewModel
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.rememberKeyboardOptions
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightBottomBar
import com.thelightphone.sdk.ui.LightIcon
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightScrollView
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextInputEditor
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightTheme
import com.thelightphone.sdk.ui.LightThemeController
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.thelightphone.sdk.ui.lightClickable
import com.wsturgiss.training.model.CARDIO_MUSCLE_GROUP_ID
import com.wsturgiss.training.model.DistanceUnit
import com.wsturgiss.training.model.Exercise
import com.wsturgiss.training.model.IntervalScheme
import com.wsturgiss.training.model.MuscleGroup
import com.wsturgiss.training.model.TrackedField
import com.wsturgiss.training.model.TrainingPreferences
import com.wsturgiss.training.model.TrainingRepository
import com.wsturgiss.training.model.WeightUnit
import com.wsturgiss.training.model.distanceUnitFromStorage
import com.wsturgiss.training.model.isCardio
import com.wsturgiss.training.model.normalizeTrackedFields
import com.wsturgiss.training.model.toggleTrackedField
import com.wsturgiss.training.model.trainingRepository
import com.wsturgiss.training.model.weightUnitFromStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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

private const val DEFAULT_SCHEME_WORK_SEC = 30
private const val DEFAULT_SCHEME_REST_SEC = 15
private const val DEFAULT_SCHEME_ROUNDS = 8
private const val SCHEME_TIME_STEP_SEC = 5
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

class SettingsScreen(
    sealedActivity: SealedLightActivity,
) : LightScreen<Unit, SettingsViewModel>(sealedActivity) {

    override val viewModelClass: Class<SettingsViewModel>
        get() = SettingsViewModel::class.java

    private val repository = lightContext.trainingRepository()

    override fun createViewModel(): SettingsViewModel = SettingsViewModel(lightContext.dataStore, repository)

    private fun openAbout() {
        navigateTo(
            screenFactory = { activity ->
                SubScreen<Unit>(activity) { aboutScreen ->
                    AboutContent(onBack = { aboutScreen.goBack(null) })
                }
            },
        )
    }

    private fun openMuscleGroups() {
        navigateTo(
            screenFactory = { activity ->
                SubScreen<Unit>(activity) { listScreen ->
                    val state by viewModel.uiState.collectAsState()
                    MuscleGroupListContent(
                        state = state,
                        onBack = { listScreen.goBack(null) },
                        onAdd = {
                            viewModel.startAddMuscleGroup()
                            openMuscleGroupName(listScreen)
                        },
                        onEdit = { group ->
                            viewModel.startEditMuscleGroup(group)
                            openMuscleGroupName(listScreen)
                        },
                        onDelete = { group ->
                            val error = viewModel.validateRemoveMuscleGroup(group)
                            if (error != null) {
                                listScreen.showErrorModal(error)
                            } else {
                                listScreen.showConfirmDelete(
                                    title = "Delete muscle group",
                                    message = "Are you sure you want to delete ${group.name}? This cannot be undone.",
                                    onConfirm = {
                                        viewModel.removeMuscleGroup(group)?.let { listScreen.showErrorModal(it) }
                                    },
                                )
                            }
                        },
                    )
                }
            },
        )
    }

    private fun openMuscleGroupName(listScreen: SubScreen<Unit>) {
        val fieldState = TextFieldState(viewModel.uiState.value.draftMuscleGroupName)
        listScreen.navigateTo(
            screenFactory = { activity ->
                SubScreen<Unit>(activity) { nameScreen ->
                    val state by viewModel.uiState.collectAsState()
                    val keyboardOptionsFlow = rememberKeyboardOptions()
                    LightTextInputEditor(
                        title = if (state.isEditingMuscleGroup) "Rename muscle group" else "New muscle group",
                        state = fieldState,
                        keyboardOptionsFlow = keyboardOptionsFlow,
                        onSubmit = { raw ->
                            val error = viewModel.submitMuscleGroupName(raw)
                            if (error != null) nameScreen.showErrorModal(error) else nameScreen.goBack(Unit)
                        },
                        onBack = { nameScreen.goBack(null) },
                        singleLine = true,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            },
        )
    }

    private fun openExercises() {
        navigateTo(
            screenFactory = { activity ->
                SubScreen<Unit>(activity) { listScreen ->
                    val state by viewModel.uiState.collectAsState()
                    ExerciseListContent(
                        state = state,
                        onBack = { listScreen.goBack(null) },
                        onAdd = {
                            viewModel.startAddExercise()
                            openAddExerciseName(listScreen)
                        },
                        onEdit = { exercise ->
                            viewModel.startEditExercise(exercise)
                            openExerciseDetail(listScreen)
                        },
                    )
                }
            },
        )
    }

    private fun openAddExerciseName(listScreen: SubScreen<Unit>) {
        val fieldState = TextFieldState(viewModel.uiState.value.draftExerciseName)
        listScreen.navigateTo(
            screenFactory = { activity ->
                SubScreen<Boolean>(activity) { nameScreen ->
                    val keyboardOptionsFlow = rememberKeyboardOptions()
                    LightTextInputEditor(
                        title = "Exercise name",
                        state = fieldState,
                        keyboardOptionsFlow = keyboardOptionsFlow,
                        onSubmit = { raw ->
                            val error = viewModel.submitExerciseName(raw)
                            if (error != null) {
                                nameScreen.showErrorModal(error)
                            } else {
                                openAddExercisePrimaryGroup(nameScreen)
                            }
                        },
                        onBack = { nameScreen.goBack(null) },
                        singleLine = true,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            },
        )
    }

    private fun openAddExercisePrimaryGroup(nameScreen: SubScreen<Boolean>) {
        nameScreen.navigateTo(
            screenFactory = { activity ->
                SubScreen<Boolean>(activity) { primaryScreen ->
                    val state by viewModel.uiState.collectAsState()
                    MuscleGroupSingleSelectContent(
                        muscleGroups = state.muscleGroups,
                        selectedId = state.draftPrimaryMuscleGroupId,
                        doneLabel = "NEXT",
                        onBack = { primaryScreen.goBack(null) },
                        onSelect = viewModel::selectPrimaryMuscleGroup,
                        onDone = {
                            val error = viewModel.validatePrimaryGroup()
                            if (error != null) {
                                primaryScreen.showErrorModal(error)
                            } else {
                                openAddExerciseSecondaryGroups(primaryScreen)
                            }
                        },
                    )
                }
            },
            resultCallback = { finished ->
                if (finished) nameScreen.goBack(true)
            },
        )
    }

    private fun openAddExerciseSecondaryGroups(primaryScreen: SubScreen<Boolean>) {
        primaryScreen.navigateTo(
            screenFactory = { activity ->
                SubScreen<Boolean>(activity) { secondaryScreen ->
                    val state by viewModel.uiState.collectAsState()
                    MuscleGroupMultiSelectContent(
                        muscleGroups = state.muscleGroups,
                        primaryMuscleGroupId = state.draftPrimaryMuscleGroupId,
                        selectedIds = state.draftSecondaryMuscleGroupIds,
                        doneLabel = if (state.isDraftExerciseCardio()) "NEXT" else "DONE",
                        onBack = { secondaryScreen.goBack(null) },
                        onToggle = viewModel::toggleSecondaryMuscleGroup,
                        onDone = {
                            if (viewModel.isDraftExerciseCardio()) {
                                openAddExerciseTrackedFields(secondaryScreen)
                            } else {
                                val error = viewModel.finishExercise()
                                if (error != null) {
                                    secondaryScreen.showErrorModal(error)
                                } else {
                                    secondaryScreen.goBack(true)
                                }
                            }
                        },
                    )
                }
            },
            resultCallback = { finished ->
                if (finished) primaryScreen.goBack(true)
            },
        )
    }

    private fun openAddExerciseTrackedFields(secondaryScreen: SubScreen<Boolean>) {
        secondaryScreen.navigateTo(
            screenFactory = { activity ->
                SubScreen<Boolean>(activity) { trackScreen ->
                    val state by viewModel.uiState.collectAsState()
                    TrackedFieldMultiSelectContent(
                        selectedFields = state.draftTrackedFields,
                        onBack = { trackScreen.goBack(null) },
                        onToggle = viewModel::toggleAddExerciseTrackedField,
                        onDone = {
                            val error = viewModel.finishExercise()
                            if (error != null) {
                                trackScreen.showErrorModal(error)
                            } else {
                                trackScreen.goBack(true)
                            }
                        },
                    )
                }
            },
            resultCallback = { finished ->
                if (finished) secondaryScreen.goBack(true)
            },
        )
    }

    private fun openExerciseDetail(listScreen: SubScreen<Unit>) {
        var checkingDelete = false
        listScreen.navigateTo(
            screenFactory = { activity ->
                SubScreen<Unit>(
                    sealedActivity = activity,
                    onDismissWithoutResult = viewModel::backFromExerciseDetail,
                ) { detailScreen ->
                    val state by viewModel.uiState.collectAsState()
                    ExerciseDetailContent(
                        state = state,
                        onBack = { detailScreen.goBack(null) },
                        onEditName = { openExerciseDetailEditName(detailScreen) },
                        onEditPrimaryGroup = {
                            viewModel.startEditExerciseDetailPrimaryGroup()
                            openExerciseDetailEditPrimaryGroup(detailScreen)
                        },
                        onEditSecondaryGroups = {
                            viewModel.startEditExerciseDetailSecondaryGroups()
                            openExerciseDetailEditSecondaryGroups(detailScreen)
                        },
                        onEditTrackedFields = {
                            viewModel.startEditExerciseDetailTrackedFields()
                            openExerciseDetailEditTrackedFields(detailScreen)
                        },
                        onDelete = {
                            if (checkingDelete) return@ExerciseDetailContent
                            checkingDelete = true
                            viewModel.viewModelScope.launch {
                                try {
                                    val error = viewModel.validateRemoveExerciseFromDetail()
                                    if (error != null) {
                                        detailScreen.showErrorModal(error)
                                    } else {
                                        openConfirmDeleteExercise(detailScreen, state.draftExerciseName)
                                    }
                                } finally {
                                    checkingDelete = false
                                }
                            }
                        },
                    )
                }
            },
        )
    }

    private fun openConfirmDeleteExercise(detailScreen: SubScreen<Unit>, exerciseName: String) {
        var deleting = false
        detailScreen.navigateTo(
            screenFactory = { activity ->
                SubScreen<Boolean>(activity) { confirmScreen ->
                    ConfirmDeleteContent(
                        title = "Delete exercise",
                        message = "Are you sure you want to delete $exerciseName? This cannot be undone.",
                        onCancel = { confirmScreen.goBack(null) },
                        onConfirm = {
                            if (deleting) return@ConfirmDeleteContent
                            deleting = true
                            viewModel.viewModelScope.launch {
                                try {
                                    val error = viewModel.removeExerciseFromDetail()
                                    if (error != null) {
                                        confirmScreen.showErrorModal(error)
                                    } else {
                                        confirmScreen.goBack(true)
                                    }
                                } finally {
                                    deleting = false
                                }
                            }
                        },
                    )
                }
            },
            resultCallback = { deleted ->
                if (deleted) {
                    detailScreen.goBack(Unit)
                }
            },
        )
    }

    private fun openExerciseDetailEditName(detailScreen: SubScreen<Unit>) {
        val fieldState = TextFieldState(viewModel.uiState.value.draftExerciseName)
        detailScreen.navigateTo(
            screenFactory = { activity ->
                SubScreen<Unit>(activity) { editNameScreen ->
                    val keyboardOptionsFlow = rememberKeyboardOptions()
                    LightTextInputEditor(
                        title = "Exercise name",
                        state = fieldState,
                        keyboardOptionsFlow = keyboardOptionsFlow,
                        onSubmit = { raw ->
                            val error = viewModel.submitExerciseDetailName(raw)
                            if (error != null) editNameScreen.showErrorModal(error) else editNameScreen.goBack(Unit)
                        },
                        onBack = { editNameScreen.goBack(null) },
                        singleLine = true,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            },
        )
    }

    private fun openExerciseDetailEditPrimaryGroup(detailScreen: SubScreen<Unit>) {
        detailScreen.navigateTo(
            screenFactory = { activity ->
                SubScreen<Unit>(
                    sealedActivity = activity,
                    onDismissWithoutResult = viewModel::cancelExerciseDetailEditPrimaryGroup,
                ) { primaryScreen ->
                    val state by viewModel.uiState.collectAsState()
                    MuscleGroupSingleSelectContent(
                        muscleGroups = state.muscleGroups,
                        selectedId = state.pendingPrimaryMuscleGroupId,
                        onBack = { primaryScreen.goBack(null) },
                        onSelect = viewModel::selectExerciseDetailPrimaryMuscleGroup,
                        onDone = {
                            val error = viewModel.confirmExerciseDetailPrimaryGroup()
                            if (error != null) primaryScreen.showErrorModal(error) else primaryScreen.goBack(Unit)
                        },
                    )
                }
            },
        )
    }

    private fun openExerciseDetailEditSecondaryGroups(detailScreen: SubScreen<Unit>) {
        detailScreen.navigateTo(
            screenFactory = { activity ->
                SubScreen<Unit>(
                    sealedActivity = activity,
                    onDismissWithoutResult = viewModel::cancelExerciseDetailEditSecondaryGroups,
                ) { secondaryScreen ->
                    val state by viewModel.uiState.collectAsState()
                    MuscleGroupMultiSelectContent(
                        muscleGroups = state.muscleGroups,
                        primaryMuscleGroupId = state.draftPrimaryMuscleGroupId,
                        selectedIds = state.pendingSecondaryMuscleGroupIds ?: state.draftSecondaryMuscleGroupIds,
                        onBack = { secondaryScreen.goBack(null) },
                        onToggle = viewModel::toggleExerciseDetailSecondaryMuscleGroup,
                        onDone = {
                            viewModel.confirmExerciseDetailSecondaryGroups()
                            secondaryScreen.goBack(Unit)
                        },
                    )
                }
            },
        )
    }

    private fun openExerciseDetailEditTrackedFields(detailScreen: SubScreen<Unit>) {
        detailScreen.navigateTo(
            screenFactory = { activity ->
                SubScreen<Unit>(
                    sealedActivity = activity,
                    onDismissWithoutResult = viewModel::cancelExerciseDetailEditTrackedFields,
                ) { trackScreen ->
                    val state by viewModel.uiState.collectAsState()
                    TrackedFieldMultiSelectContent(
                        selectedFields = state.pendingTrackedFields ?: state.draftTrackedFields,
                        onBack = { trackScreen.goBack(null) },
                        onToggle = viewModel::toggleExerciseDetailTrackedField,
                        onDone = {
                            viewModel.confirmExerciseDetailTrackedFields()
                            trackScreen.goBack(Unit)
                        },
                    )
                }
            },
        )
    }

    private fun openIntervalSchemes() {
        navigateTo(
            screenFactory = { activity ->
                SubScreen<Unit>(activity) { listScreen ->
                    val state by viewModel.uiState.collectAsState()
                    IntervalSchemeListContent(
                        state = state,
                        onBack = { listScreen.goBack(null) },
                        onAdd = {
                            viewModel.startAddIntervalScheme()
                            openIntervalSchemeName(listScreen)
                        },
                        onConfigure = { scheme ->
                            viewModel.startConfigureIntervalScheme(scheme)
                            openIntervalSchemeConfigure(listScreen)
                        },
                        onRename = { scheme ->
                            viewModel.startEditIntervalSchemeName(scheme)
                            openIntervalSchemeName(listScreen)
                        },
                        onDelete = viewModel::removeIntervalScheme,
                    )
                }
            },
        )
    }

    private fun openIntervalSchemeName(listScreen: SubScreen<Unit>) {
        val fieldState = TextFieldState(viewModel.uiState.value.draftSchemeName)
        listScreen.navigateTo(
            screenFactory = { activity ->
                SubScreen<Boolean>(activity) { nameScreen ->
                    val state by viewModel.uiState.collectAsState()
                    val keyboardOptionsFlow = rememberKeyboardOptions()
                    LightTextInputEditor(
                        title = if (state.isEditingScheme) "Rename scheme" else "New scheme",
                        state = fieldState,
                        keyboardOptionsFlow = keyboardOptionsFlow,
                        onSubmit = { raw ->
                            val error = viewModel.submitIntervalSchemeName(raw)
                            if (error != null) {
                                nameScreen.showErrorModal(error)
                            } else if (state.isEditingScheme) {
                                nameScreen.goBack(true)
                            } else {
                                openIntervalSchemeConfigureFromName(nameScreen)
                            }
                        },
                        onBack = { nameScreen.goBack(null) },
                        singleLine = true,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            },
        )
    }

    private fun openIntervalSchemeConfigure(listScreen: SubScreen<Unit>) {
        listScreen.navigateTo(
            screenFactory = { activity ->
                SubScreen<Unit>(activity) { configScreen ->
                    val state by viewModel.uiState.collectAsState()
                    IntervalSchemeConfigureContent(
                        state = state,
                        onAdjustWork = viewModel::adjustDraftSchemeWork,
                        onAdjustRest = viewModel::adjustDraftSchemeRest,
                        onAdjustRounds = viewModel::adjustDraftSchemeRounds,
                        onBack = { configScreen.goBack(null) },
                        onSave = {
                            viewModel.saveIntervalScheme()
                            configScreen.goBack(Unit)
                        },
                    )
                }
            },
        )
    }

    private fun openIntervalSchemeConfigureFromName(nameScreen: SubScreen<Boolean>) {
        nameScreen.navigateTo(
            screenFactory = { activity ->
                SubScreen<Boolean>(activity) { configScreen ->
                    val state by viewModel.uiState.collectAsState()
                    IntervalSchemeConfigureContent(
                        state = state,
                        onAdjustWork = viewModel::adjustDraftSchemeWork,
                        onAdjustRest = viewModel::adjustDraftSchemeRest,
                        onAdjustRounds = viewModel::adjustDraftSchemeRounds,
                        onBack = { configScreen.goBack(null) },
                        onSave = {
                            viewModel.saveIntervalScheme()
                            configScreen.goBack(true)
                        },
                    )
                }
            },
            resultCallback = { saved ->
                if (saved) nameScreen.goBack(true)
            },
        )
    }

    @Composable
    override fun Content() {
        val state by viewModel.uiState.collectAsState()
        val themeColors by LightThemeController.colors.collectAsState()

        LightTheme(colors = themeColors) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(LightThemeTokens.colors.background),
            ) {
                MenuContent(
                    state = state,
                    onBack = { goBack(Unit) },
                    onMuscleGroups = ::openMuscleGroups,
                    onExercises = ::openExercises,
                    onIntervalSchemes = ::openIntervalSchemes,
                    onToggleWeightUnit = viewModel::toggleWeightUnit,
                    onToggleDistanceUnit = viewModel::toggleDistanceUnit,
                    onAbout = ::openAbout,
                )
            }
        }
    }
}

@Composable
private fun MenuContent(
    state: SettingsUiState,
    onBack: () -> Unit,
    onMuscleGroups: () -> Unit,
    onExercises: () -> Unit,
    onIntervalSchemes: () -> Unit,
    onToggleWeightUnit: () -> Unit,
    onToggleDistanceUnit: () -> Unit,
    onAbout: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        LightTopBar(
            leftButton = LightBarButton.LightIcon(
                icon = LightIcons.BACK,
                onClick = onBack,
                contentDescription = "Back",
            ),
            center = LightTopBarCenter.Text("Settings"),
        )

        LightScrollView(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(UiConstants.scrollViewPadding(vertical = 8.dp)),
        ) {
            SettingsMenuRow(title = "Muscle Groups", onClick = onMuscleGroups)
            SettingsMenuRow(title = "Exercises", onClick = onExercises)
            if (UiConstants.INTERVAL_TRAINING_ENABLED) {
                SettingsMenuRow(title = "Interval Schemes", onClick = onIntervalSchemes)
            }
            SettingsMenuRow(
                title = "Weight Unit",
                value = state.weightUnit.displayName.uppercase(),
                onClick = onToggleWeightUnit,
            )
            SettingsMenuRow(
                title = "Distance Unit",
                value = state.distanceUnit.displayName.uppercase(),
                onClick = onToggleDistanceUnit,
            )
            SettingsMenuRow(title = "About", onClick = onAbout)
        }
    }
}

internal const val ABOUT_CONTACT_EMAIL = "opensource@williamsturgiss.net"
internal const val ABOUT_SOURCE_URL = "github.com/wsturgiss/light-training"

internal fun aboutVersionLabel(versionName: String?): String =
    if (versionName.isNullOrBlank()) "Version unknown" else "Version $versionName"

@Composable
private fun AboutContent(onBack: () -> Unit) {
    Column(modifier = Modifier.fillMaxSize()) {
        LightTopBar(
            leftButton = LightBarButton.LightIcon(
                icon = LightIcons.BACK,
                onClick = onBack,
                contentDescription = "Back",
            ),
            center = LightTopBarCenter.Text("About"),
        )

        LightScrollView(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(UiConstants.scrollViewPadding(vertical = 8.dp)),
        ) {
            AboutRow(title = "Training", detail = aboutVersionLabel(BuildConfig.VERSION_NAME))
            AboutRow(title = "Contact", detail = ABOUT_CONTACT_EMAIL)
            AboutRow(title = "Source and issues", detail = ABOUT_SOURCE_URL)
        }
    }
}

@Composable
private fun AboutRow(title: String, detail: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 14.dp),
    ) {
        LightText(text = title, variant = LightTextVariant.Copy)
        LightText(
            text = detail,
            variant = LightTextVariant.Detail,
            lighten = true,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

@Composable
private fun SettingsMenuRow(
    title: String,
    onClick: () -> Unit,
    value: String? = null,
    subtitle: String? = null,
    enabled: Boolean = true,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .let { if (enabled) it.lightClickable(onClick = onClick) else it }
            .padding(vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            LightText(text = title, variant = LightTextVariant.Copy, lighten = !enabled)
            if (subtitle != null) {
                LightText(
                    text = subtitle,
                    variant = LightTextVariant.Detail,
                    lighten = true,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
        if (value != null) {
            LightText(text = value, variant = LightTextVariant.Detail, lighten = true)
        }
    }
}

@Composable
private fun MuscleGroupListContent(
    state: SettingsUiState,
    onBack: () -> Unit,
    onAdd: () -> Unit,
    onEdit: (MuscleGroup) -> Unit,
    onDelete: (MuscleGroup) -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        LightTopBar(
            leftButton = LightBarButton.LightIcon(
                icon = LightIcons.BACK,
                onClick = onBack,
                contentDescription = "Back",
            ),
            center = LightTopBarCenter.Text("Muscle Groups"),
        )

        Column(modifier = Modifier.weight(1f)) {
            if (state.muscleGroups.isEmpty()) {
                EmptyListMessage("No muscle groups yet", "Tap the add button below to create one.")
            } else {
                LightScrollView(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(UiConstants.scrollViewPadding(vertical = 8.dp)),
                ) {
                    state.muscleGroups.forEach { group ->
                        SingleFieldEditableRow(
                            label = group.name,
                            deleteMuted = group.id == CARDIO_MUSCLE_GROUP_ID,
                            onEdit = { onEdit(group) },
                            onDelete = { onDelete(group) },
                        )
                    }
                }
            }
        }

        LightBottomBar(
            items = listOf(
                LightBarButton.LightIcon(
                    icon = LightIcons.ADD,
                    onClick = onAdd,
                    contentDescription = "Add muscle group",
                ),
            ),
        )
    }
}

@Composable
private fun ExerciseListContent(
    state: SettingsUiState,
    onBack: () -> Unit,
    onAdd: () -> Unit,
    onEdit: (Exercise) -> Unit,
) {
    val muscleGroupsById = state.muscleGroups.associateBy { it.id }

    Column(modifier = Modifier.fillMaxSize()) {
        LightTopBar(
            leftButton = LightBarButton.LightIcon(
                icon = LightIcons.BACK,
                onClick = onBack,
                contentDescription = "Back",
            ),
            center = LightTopBarCenter.Text("Exercises"),
        )

        Column(modifier = Modifier.weight(1f)) {
            if (state.exercises.isEmpty()) {
                EmptyListMessage("No exercises yet", "Tap the add button below to create one.")
            } else {
                LightScrollView(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(UiConstants.scrollViewPadding(vertical = 8.dp)),
                ) {
                    state.exercises.forEach { exercise ->
                        val primaryName = muscleGroupsById[exercise.primaryMuscleGroupId]?.name ?: "Unknown"
                        val secondaryNames = exercise.secondaryMuscleGroupIds
                            .mapNotNull { muscleGroupsById[it]?.name }
                        LightEditableRow(
                            label = exercise.name,
                            subscript = formatMuscleGroupSummary(primaryName, secondaryNames),
                            onClick = { onEdit(exercise) },
                        )
                    }
                }
            }
        }

        LightBottomBar(
            items = listOf(
                LightBarButton.LightIcon(
                    icon = LightIcons.ADD,
                    onClick = onAdd,
                    contentDescription = "Add exercise",
                ),
            ),
        )
    }
}

@Composable
private fun SingleFieldEditableRow(
    label: String,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    deleteMuted: Boolean = false,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LightText(
            text = label,
            variant = LightTextVariant.Copy,
            modifier = Modifier
                .weight(1f)
                .lightClickable(onClick = onEdit)
                .padding(top = 12.dp, bottom = 12.dp, end = 8.dp),
        )
        Box(
            modifier = Modifier
                .lightClickable(onClick = onEdit)
                .padding(horizontal = 10.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            LightIcon(
                icon = LightIcons.PENCIL,
                size = 2f,
                contentDescription = "Edit $label",
            )
        }
        Box(
            modifier = Modifier
                .padding(start = 6.dp)
                .lightClickable(onClick = onDelete)
                .padding(horizontal = 8.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            LightIcon(
                icon = LightIcons.TRASH,
                size = 2f,
                contentDescription = "Delete $label",
                modifier = if (deleteMuted) Modifier.alpha(0.35f) else Modifier,
            )
        }
    }
}

@Composable
private fun ExerciseDetailContent(
    state: SettingsUiState,
    onBack: () -> Unit,
    onEditName: () -> Unit,
    onEditPrimaryGroup: () -> Unit,
    onEditSecondaryGroups: () -> Unit,
    onEditTrackedFields: () -> Unit,
    onDelete: () -> Unit,
) {
    val muscleGroupsById = state.muscleGroups.associateBy { it.id }
    val primaryGroup = muscleGroupsById[state.draftPrimaryMuscleGroupId]
    val primaryName = primaryGroup?.name ?: "None"
    val secondaryNames = state.draftSecondaryMuscleGroupIds
        .mapNotNull { muscleGroupsById[it]?.name }
    val secondaryText = if (secondaryNames.isEmpty()) "None" else secondaryNames.joinToString(", ")
    val isCardio = state.draftPrimaryMuscleGroupId == CARDIO_MUSCLE_GROUP_ID ||
        primaryGroup?.isCardio() == true
    val trackedFieldsText = if (state.draftTrackedFields.isEmpty()) {
        "None"
    } else {
        TrackedField.entries
            .filter { it in state.draftTrackedFields }
            .joinToString(", ") { it.displayName }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        LightTopBar(
            leftButton = LightBarButton.LightIcon(
                icon = LightIcons.BACK,
                onClick = onBack,
                contentDescription = "Back",
            ),
            center = LightTopBarCenter.Text("Exercise"),
        )

        LightScrollView(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(UiConstants.scrollViewPadding()),
        ) {
            LightEditableRow(superscript = "Name", label = state.draftExerciseName, onClick = onEditName)
            LightEditableRow(
                superscript = "Primary muscle group",
                label = primaryName,
                lightenLabel = primaryGroup == null,
                onClick = onEditPrimaryGroup,
            )
            LightEditableRow(
                superscript = "Secondary muscle groups",
                label = secondaryText,
                lightenLabel = secondaryNames.isEmpty(),
                onClick = onEditSecondaryGroups,
            )
            if (isCardio) {
                LightEditableRow(
                    superscript = "Track",
                    label = trackedFieldsText,
                    lightenLabel = state.draftTrackedFields.isEmpty(),
                    onClick = onEditTrackedFields,
                )
            }
        }

        LightBottomBar(
            items = listOf(
                LightBarButton.LightIcon(
                    icon = LightIcons.TRASH,
                    onClick = onDelete,
                    contentDescription = "Delete exercise",
                ),
            ),
        )
    }
}

@Composable
private fun MuscleGroupSingleSelectContent(
    muscleGroups: List<MuscleGroup>,
    selectedId: String?,
    onBack: () -> Unit,
    onSelect: (String) -> Unit,
    onDone: () -> Unit,
    doneLabel: String = "DONE",
) {
    Column(modifier = Modifier.fillMaxSize()) {
        LightTopBar(
            leftButton = LightBarButton.LightIcon(
                icon = LightIcons.BACK,
                onClick = onBack,
                contentDescription = "Back",
            ),
            center = LightTopBarCenter.Text("Primary muscle group"),
        )

        Column(modifier = Modifier.weight(1f)) {
            if (muscleGroups.isEmpty()) {
                EmptyListMessage(
                    "No muscle groups yet",
                    "Add a muscle group from the Settings menu first.",
                )
            } else {
                LightScrollView(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(UiConstants.scrollViewPadding()),
                ) {
                    muscleGroups.forEach { group ->
                        SelectableRow(
                            title = group.name,
                            selected = group.id == selectedId,
                            onClick = { onSelect(group.id) },
                        )
                    }
                }
            }
        }

        LightBottomBar(
            items = listOf(
                LightBarButton.Text(text = doneLabel, onClick = onDone),
            ),
        )
    }
}

@Composable
private fun MuscleGroupMultiSelectContent(
    muscleGroups: List<MuscleGroup>,
    primaryMuscleGroupId: String?,
    selectedIds: Set<String>,
    onBack: () -> Unit,
    onToggle: (String) -> Unit,
    onDone: () -> Unit,
    doneLabel: String = "DONE",
) {
    val selectableGroups = muscleGroups.filter { it.id != primaryMuscleGroupId }

    Column(modifier = Modifier.fillMaxSize()) {
        LightTopBar(
            leftButton = LightBarButton.LightIcon(
                icon = LightIcons.BACK,
                onClick = onBack,
                contentDescription = "Back",
            ),
            center = LightTopBarCenter.Text("Secondary muscle groups"),
        )

        Column(modifier = Modifier.weight(1f)) {
            if (selectableGroups.isEmpty()) {
                EmptyListMessage(
                    "No other muscle groups",
                    "This exercise will only be tagged with its primary muscle group.",
                )
            } else {
                LightScrollView(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(UiConstants.scrollViewPadding()),
                ) {
                    selectableGroups.forEach { group ->
                        SelectableRow(
                            title = group.name,
                            selected = group.id in selectedIds,
                            onClick = { onToggle(group.id) },
                        )
                    }
                }
            }
        }

        LightBottomBar(
            items = listOf(
                LightBarButton.Text(text = doneLabel, onClick = onDone),
            ),
        )
    }
}

@Composable
private fun TrackedFieldMultiSelectContent(
    selectedFields: Set<TrackedField>,
    onBack: () -> Unit,
    onToggle: (TrackedField) -> Unit,
    onDone: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        LightTopBar(
            leftButton = LightBarButton.LightIcon(
                icon = LightIcons.BACK,
                onClick = onBack,
                contentDescription = "Back",
            ),
            center = LightTopBarCenter.Text("Track"),
        )

        LightScrollView(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(UiConstants.scrollViewPadding()),
        ) {
            TrackedField.entries.forEach { field ->
                SelectableRow(
                    title = field.displayName,
                    selected = field in selectedFields,
                    onClick = { onToggle(field) },
                )
            }
        }

        LightBottomBar(
            items = listOf(
                LightBarButton.Text(text = "DONE", onClick = onDone),
            ),
        )
    }
}

@Composable
private fun SelectableRow(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .lightClickable(onClick = onClick)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LightText(text = title, variant = LightTextVariant.Copy, modifier = Modifier.weight(1f))
        LightIcon(
            icon = if (selected) LightIcons.SELECT_ON else LightIcons.SELECT_OFF,
            size = 2f,
            contentDescription = if (selected) "Selected" else "Not selected",
        )
    }
}

@Composable
private fun EmptyListMessage(title: String, detail: String) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = UiConstants.screenHorizontalMargin(), vertical = 24.dp),
    ) {
        LightText(text = title, variant = LightTextVariant.Copy, lighten = true)
        LightText(
            text = detail,
            variant = LightTextVariant.Detail,
            lighten = true,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}

@Composable
private fun IntervalSchemeListContent(
    state: SettingsUiState,
    onBack: () -> Unit,
    onAdd: () -> Unit,
    onConfigure: (IntervalScheme) -> Unit,
    onRename: (IntervalScheme) -> Unit,
    onDelete: (IntervalScheme) -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        LightTopBar(
            leftButton = LightBarButton.LightIcon(
                icon = LightIcons.BACK,
                onClick = onBack,
                contentDescription = "Back",
            ),
            center = LightTopBarCenter.Text("Interval Schemes"),
        )

        Column(modifier = Modifier.weight(1f)) {
            if (state.intervalSchemes.isEmpty()) {
                EmptyListMessage(
                    "No schemes yet",
                    "Tap the add button below to create one, e.g. your own Tabata variant.",
                )
            } else {
                LightScrollView(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(UiConstants.scrollViewPadding(vertical = 8.dp)),
                ) {
                    state.intervalSchemes.forEach { scheme ->
                        IntervalSchemeRow(
                            scheme = scheme,
                            onConfigure = { onConfigure(scheme) },
                            onRename = { onRename(scheme) },
                            onDelete = { onDelete(scheme) },
                        )
                    }
                }
            }
        }

        LightBottomBar(
            items = listOf(
                LightBarButton.LightIcon(
                    icon = LightIcons.ADD,
                    onClick = onAdd,
                    contentDescription = "Add interval scheme",
                ),
            ),
        )
    }
}

@Composable
private fun IntervalSchemeRow(
    scheme: IntervalScheme,
    onConfigure: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .lightClickable(onClick = onConfigure)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            LightText(text = scheme.name, variant = LightTextVariant.Copy)
            LightText(
                text = formatSchemeSubtitle(scheme),
                variant = LightTextVariant.Detail,
                lighten = true,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        LightIcon(
            icon = LightIcons.PENCIL,
            size = 2f,
            contentDescription = "Rename ${scheme.name}",
            modifier = Modifier
                .lightClickable(onClick = onRename)
                .padding(end = 16.dp),
        )
        LightIcon(
            icon = LightIcons.TRASH,
            size = 2f,
            contentDescription = "Delete ${scheme.name}",
            modifier = Modifier.lightClickable(onClick = onDelete),
        )
    }
}

@Composable
private fun IntervalSchemeConfigureContent(
    state: SettingsUiState,
    onAdjustWork: (Int) -> Unit,
    onAdjustRest: (Int) -> Unit,
    onAdjustRounds: (Int) -> Unit,
    onBack: () -> Unit,
    onSave: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        LightTopBar(
            leftButton = LightBarButton.LightIcon(
                icon = LightIcons.BACK,
                onClick = onBack,
                contentDescription = "Cancel",
            ),
            center = LightTopBarCenter.Text(state.draftSchemeName),
        )

        Row(
            modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp),
        ) {
            SchemeNudgeField(
                modifier = Modifier.weight(1f),
                value = state.draftSchemeWorkSeconds.toString(),
                label = "Work (sec)",
                onIncrement = { onAdjustWork(SCHEME_TIME_STEP_SEC) },
                onDecrement = { onAdjustWork(-SCHEME_TIME_STEP_SEC) },
                incrementDescription = "Increase work time",
                decrementDescription = "Decrease work time",
            )
            SchemeNudgeField(
                modifier = Modifier.weight(1f),
                value = state.draftSchemeRestSeconds.toString(),
                label = "Rest (sec)",
                onIncrement = { onAdjustRest(SCHEME_TIME_STEP_SEC) },
                onDecrement = { onAdjustRest(-SCHEME_TIME_STEP_SEC) },
                incrementDescription = "Increase rest time",
                decrementDescription = "Decrease rest time",
            )
            SchemeNudgeField(
                modifier = Modifier.weight(1f),
                value = state.draftSchemeRounds.toString(),
                label = "Rounds",
                onIncrement = { onAdjustRounds(1) },
                onDecrement = { onAdjustRounds(-1) },
                incrementDescription = "Increase rounds",
                decrementDescription = "Decrease rounds",
            )
        }

        LightBottomBar(
            items = listOf(
                LightBarButton.LightIcon(
                    icon = LightIcons.ACCEPT,
                    onClick = onSave,
                    contentDescription = "Save scheme",
                ),
            ),
        )
    }
}

@Composable
private fun SchemeNudgeField(
    value: String,
    label: String,
    onIncrement: () -> Unit,
    onDecrement: () -> Unit,
    incrementDescription: String,
    decrementDescription: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        LightIcon(
            icon = LightIcons.UP,
            contentDescription = incrementDescription,
            size = 3f,
            modifier = Modifier.lightClickable(onClick = onIncrement),
        )
        LightText(
            text = value,
            variant = LightTextVariant.Heading,
            modifier = Modifier.padding(top = 12.dp),
        )
        LightText(
            text = label,
            variant = LightTextVariant.Detail,
            lighten = true,
            modifier = Modifier.padding(top = 4.dp),
        )
        LightIcon(
            icon = LightIcons.DOWN,
            contentDescription = decrementDescription,
            size = 3f,
            modifier = Modifier
                .padding(top = 20.dp)
                .lightClickable(onClick = onDecrement),
        )
    }
}
