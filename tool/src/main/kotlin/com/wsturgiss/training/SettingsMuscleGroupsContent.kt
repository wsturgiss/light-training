package com.wsturgiss.training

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
import com.thelightphone.sdk.rememberKeyboardOptions
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightBottomBar
import com.thelightphone.sdk.ui.LightIcon
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightScrollView
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextInputEditor
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.thelightphone.sdk.ui.lightClickable
import com.wsturgiss.training.model.CARDIO_MUSCLE_GROUP_ID
import com.wsturgiss.training.model.MuscleGroup

internal fun SettingsScreen.openMuscleGroups() {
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

private fun SettingsScreen.openMuscleGroupName(listScreen: SubScreen<Unit>) {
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
