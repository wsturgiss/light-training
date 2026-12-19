package com.wsturgiss.training

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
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
import com.thelightphone.sdk.ui.gridUnitsAsDp
import com.thelightphone.sdk.ui.lightClickable

@Composable
internal fun ManageExercisesContent(
    state: SessionDetailUiState,
    onBack: () -> Unit,
    onMoveUp: (Int) -> Unit,
    onMoveDown: (Int) -> Unit,
    onDeleteExercise: (Int) -> Unit,
    onDeleteWorkout: () -> Unit,
) {
    val session = state.session

    Column(modifier = Modifier.fillMaxSize()) {
        LightTopBar(
            leftButton = LightBarButton.LightIcon(
                icon = LightIcons.BACK,
                onClick = onBack,
                contentDescription = "Back",
            ),
            center = LightTopBarCenter.Text("Manage exercises"),
        )

        Column(modifier = Modifier.weight(1f)) {
            if (session == null || session.exercises.isEmpty()) {
                Column(modifier = Modifier.fillMaxSize().padding(32.dp)) {
                    LightText(
                        text = "No exercises to manage",
                        variant = LightTextVariant.Copy,
                        lighten = true,
                    )
                }
            } else {
                val actionIconSizeUnits = 2f
                val actionIconSize = actionIconSizeUnits.gridUnitsAsDp()
                val actionIconHorizontalPadding = 8.dp
                LightScrollView(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(UiConstants.DenseScrollPadding),
                ) {
                    session.exercises.forEachIndexed { index, exercise ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 12.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                LightText(
                                    text = exercise.name,
                                    variant = LightTextVariant.Copy,
                                )
                                LightText(
                                    text = muscleGroupSummary(exercise),
                                    variant = LightTextVariant.Detail,
                                    lighten = true,
                                    modifier = Modifier.padding(top = 4.dp),
                                )
                            }

                            if (index > 0) {
                                LightIcon(
                                    icon = LightIcons.ARROW_DOWN,
                                    size = actionIconSizeUnits,
                                    contentDescription = "Move up",
                                    modifier = Modifier
                                        .align(Alignment.CenterVertically)
                                        .padding(horizontal = actionIconHorizontalPadding)
                                        .rotate(180f)
                                        .lightClickable(onClick = { onMoveUp(index) }),
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.CenterVertically)
                                        .padding(horizontal = actionIconHorizontalPadding)
                                        .size(actionIconSize),
                                )
                            }

                            if (index < session.exercises.size - 1) {
                                LightIcon(
                                    icon = LightIcons.ARROW_DOWN,
                                    size = actionIconSizeUnits,
                                    contentDescription = "Move down",
                                    modifier = Modifier
                                        .align(Alignment.CenterVertically)
                                        .padding(horizontal = actionIconHorizontalPadding)
                                        .lightClickable(onClick = { onMoveDown(index) }),
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.CenterVertically)
                                        .padding(horizontal = actionIconHorizontalPadding)
                                        .size(actionIconSize),
                                )
                            }

                            LightIcon(
                                icon = LightIcons.TRASH,
                                size = actionIconSizeUnits,
                                contentDescription = "Delete exercise",
                                modifier = Modifier
                                    .align(Alignment.CenterVertically)
                                    .padding(horizontal = actionIconHorizontalPadding)
                                    .lightClickable(onClick = { onDeleteExercise(index) }),
                            )
                        }
                    }
                }
            }
        }

        LightBottomBar(
            items = listOf(
                LightBarButton.LightIcon(
                    icon = LightIcons.TRASH,
                    onClick = onDeleteWorkout,
                    contentDescription = "Delete workout",
                ),
            ),
        )
    }
}

@Composable
internal fun ConfirmDeleteExerciseContent(
    exerciseName: String,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        LightTopBar(
            leftButton = LightBarButton.LightIcon(
                icon = LightIcons.BACK,
                onClick = onCancel,
                contentDescription = "Cancel",
            ),
            center = LightTopBarCenter.Text("Delete exercise"),
        )

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(32.dp),
            contentAlignment = Alignment.Center,
        ) {
            LightText(
                text = "Are you sure you want to delete $exerciseName and its logged sets? This cannot be undone.",
                variant = LightTextVariant.Copy,
            )
        }

        LightBottomBar(
            items = listOf(
                LightBarButton.LightIcon(
                    icon = LightIcons.DENY,
                    onClick = onCancel,
                    contentDescription = "Cancel",
                ),
                LightBarButton.LightIcon(
                    icon = LightIcons.ACCEPT,
                    onClick = onConfirm,
                    contentDescription = "Delete",
                ),
            ),
        )
    }
}

@Composable
internal fun ConfirmDeleteWorkoutContent(
    onCancel: () -> Unit,
    onConfirmAndNavigate: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        LightTopBar(
            leftButton = LightBarButton.LightIcon(
                icon = LightIcons.BACK,
                onClick = onCancel,
                contentDescription = "Cancel",
            ),
            center = LightTopBarCenter.Text("Delete workout"),
        )

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(32.dp),
            contentAlignment = Alignment.Center,
        ) {
            LightText(
                text = "Are you sure you want to delete this workout? This cannot be undone.",
                variant = LightTextVariant.Copy,
            )
        }

        LightBottomBar(
            items = listOf(
                LightBarButton.LightIcon(
                    icon = LightIcons.DENY,
                    onClick = onCancel,
                    contentDescription = "Cancel",
                ),
                LightBarButton.LightIcon(
                    icon = LightIcons.ACCEPT,
                    onClick = onConfirmAndNavigate,
                    contentDescription = "Delete",
                ),
            ),
        )
    }
}
