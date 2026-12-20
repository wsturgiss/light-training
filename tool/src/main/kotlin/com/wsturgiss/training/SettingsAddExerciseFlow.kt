package com.wsturgiss.training

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.thelightphone.sdk.rememberKeyboardOptions
import com.thelightphone.sdk.ui.LightTextInputEditor

internal fun SettingsScreen.openAddExerciseName(listScreen: SubScreen<Unit>) {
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

private fun SettingsScreen.openAddExercisePrimaryGroup(nameScreen: SubScreen<Boolean>) {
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

private fun SettingsScreen.openAddExerciseSecondaryGroups(primaryScreen: SubScreen<Boolean>) {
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

private fun SettingsScreen.openAddExerciseTrackedFields(secondaryScreen: SubScreen<Boolean>) {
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
