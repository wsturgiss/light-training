package com.wsturgiss.training

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightBottomBar
import com.thelightphone.sdk.ui.LightIcon
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightScrollView
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.thelightphone.sdk.ui.lightClickable
import com.wsturgiss.training.model.MuscleGroup
import com.wsturgiss.training.model.TrackedField

@Composable
internal fun MuscleGroupSingleSelectContent(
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
internal fun MuscleGroupMultiSelectContent(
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
internal fun TrackedFieldMultiSelectContent(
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
