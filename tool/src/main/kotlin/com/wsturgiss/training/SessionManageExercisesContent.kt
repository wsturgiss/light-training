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
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = UiConstants.screenHorizontalMargin(), vertical = 24.dp),
                ) {
                    LightText(
                        text = "No exercises to manage",
                        variant = LightTextVariant.Copy,
                        lighten = true,
                    )
                    LightText(
                        text = "Tap the trash button below to delete this workout.",
                        variant = LightTextVariant.Detail,
                        lighten = true,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            } else {
                val actionIconSizeUnits = 2f
                val actionIconSize = actionIconSizeUnits.gridUnitsAsDp()
                val actionTargetWidth = actionIconSize + 16.dp
                LightScrollView(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(UiConstants.denseScrollViewPadding()),
                ) {
                    session.exercises.forEachIndexed { index, exercise ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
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

                            Box(
                                modifier = Modifier
                                    .size(width = actionTargetWidth, height = actionIconSize)
                                    .let { m -> if (index > 0) m.lightClickable(onClick = { onMoveUp(index) }) else m },
                                contentAlignment = Alignment.Center,
                            ) {
                                if (index > 0) {
                                    LightIcon(
                                        icon = LightIcons.ARROW_DOWN,
                                        size = actionIconSizeUnits,
                                        contentDescription = "Move up",
                                        modifier = Modifier.rotate(180f),
                                    )
                                }
                            }

                            Box(
                                modifier = Modifier
                                    .size(width = actionTargetWidth, height = actionIconSize)
                                    .let { m ->
                                        if (index < session.exercises.size - 1) {
                                            m.lightClickable(onClick = { onMoveDown(index) })
                                        } else {
                                            m
                                        }
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                if (index < session.exercises.size - 1) {
                                    LightIcon(
                                        icon = LightIcons.ARROW_DOWN,
                                        size = actionIconSizeUnits,
                                        contentDescription = "Move down",
                                    )
                                }
                            }

                            Box(
                                modifier = Modifier
                                    .size(width = actionTargetWidth, height = actionIconSize)
                                    .lightClickable(onClick = { onDeleteExercise(index) }),
                                contentAlignment = Alignment.Center,
                            ) {
                                LightIcon(
                                    icon = LightIcons.TRASH,
                                    size = actionIconSizeUnits,
                                    contentDescription = "Delete exercise",
                                )
                            }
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
