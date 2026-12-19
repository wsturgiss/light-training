package com.wsturgiss.training

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import com.thelightphone.sdk.rememberKeyboardOptions
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightBottomBar
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightScrollView
import com.thelightphone.sdk.ui.LightTextInputEditor
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.wsturgiss.training.model.CARDIO_MUSCLE_GROUP_ID
import com.wsturgiss.training.model.Exercise
import com.wsturgiss.training.model.TrackedField
import com.wsturgiss.training.model.isCardio
import kotlinx.coroutines.launch

internal fun SettingsScreen.openExercises() {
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

private fun SettingsScreen.openExerciseDetail(listScreen: SubScreen<Unit>) {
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

private fun SettingsScreen.openConfirmDeleteExercise(
    detailScreen: SubScreen<Unit>,
    exerciseName: String,
) {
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

private fun SettingsScreen.openExerciseDetailEditName(detailScreen: SubScreen<Unit>) {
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

private fun SettingsScreen.openExerciseDetailEditPrimaryGroup(detailScreen: SubScreen<Unit>) {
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

private fun SettingsScreen.openExerciseDetailEditSecondaryGroups(detailScreen: SubScreen<Unit>) {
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

private fun SettingsScreen.openExerciseDetailEditTrackedFields(detailScreen: SubScreen<Unit>) {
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
                        .padding(UiConstants.DenseScrollPadding),
                ) {
                    state.exercises.forEach { exercise ->
                        val primaryName = muscleGroupsById[exercise.primaryMuscleGroupId]?.name ?: "Unknown"
                        val secondaryNames = exercise.secondaryMuscleGroupIds
                            .mapNotNull { muscleGroupsById[it]?.name }
                        val subtitle = if (secondaryNames.isEmpty()) {
                            primaryName
                        } else {
                            "$primaryName + ${secondaryNames.joinToString(", ")}"
                        }
                        LightEditableRow(
                            label = exercise.name,
                            subscript = subtitle,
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
                .padding(horizontal = 32.dp, vertical = 16.dp),
        ) {
            LightEditableRow(superscript = "Name", label = state.draftExerciseName, onClick = onEditName)
            LightEditableRow(
                superscript = "Primary muscle group",
                label = primaryName,
                onClick = onEditPrimaryGroup,
            )
            LightEditableRow(
                superscript = "Secondary muscle groups",
                label = secondaryText,
                onClick = onEditSecondaryGroups,
            )
            if (isCardio) {
                LightEditableRow(
                    superscript = "Track",
                    label = trackedFieldsText,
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
