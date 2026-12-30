package com.wsturgiss.training

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameMillis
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
import com.wsturgiss.training.heartrate.LiveHeartRateState
import com.wsturgiss.training.heartrate.liveHeartRateLine
import com.wsturgiss.training.model.WorkoutSession
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val detailDateFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM d, yyyy")
private val detailTimeFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a")

@Composable
internal fun SessionOverviewContent(
    state: SessionDetailUiState,
    liveHeartRate: LiveHeartRateState,
    scrollState: ScrollState,
    heartRateRow: @Composable () -> Unit,
    onBack: () -> Unit,
    onAddSet: (Int) -> Unit,
    onEditSet: (Int, Int) -> Unit,
    onDeleteSet: (Int, Int, String) -> Unit,
    onConfirmSuggestedSet: (Int, Int) -> Unit,
    onAddExercise: () -> Unit,
    onManageExercises: () -> Unit,
    onComplete: () -> Unit,
    onScrolledToLatestExercise: () -> Unit,
) {
    val session = state.session

    LaunchedEffect(state.scrollToLatestExercise) {
        if (state.scrollToLatestExercise) {
            withFrameMillis { }
            scrollState.animateScrollTo(scrollState.maxValue)
            onScrolledToLatestExercise()
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        LightTopBar(
            leftButton = LightBarButton.LightIcon(
                icon = LightIcons.BACK,
                onClick = onBack,
                contentDescription = "Back",
            ),
            center = LightTopBarCenter.Text("Exercises"),
        )

        if (session != null && !session.isCompleted) heartRateRow()

        Column(modifier = Modifier.weight(1f)) {
            if (session == null) {
                if (!state.loading) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = UiConstants.screenHorizontalMargin(), vertical = 24.dp),
                    ) {
                        LightText(
                            text = "This session couldn't be found.",
                            variant = LightTextVariant.Copy,
                            lighten = true,
                        )
                    }
                }
            } else {
                LightScrollView(
                    scrollState = scrollState,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(UiConstants.scrollViewPadding()),
                ) {
                    val liveLine = liveHeartRateLine(liveHeartRate).takeIf { !session.isCompleted }
                    LightText(
                        text = session.date.format(detailDateFormatter),
                        variant = LightTextVariant.Detail,
                        lighten = true,
                        modifier = Modifier.padding(bottom = if (session.isCompleted || liveLine != null) 4.dp else 16.dp),
                    )
                    liveLine?.let { LiveHeartRateText(it) }
                    completionSummary(session)?.let { summary ->
                        LightText(
                            text = summary,
                            variant = LightTextVariant.Detail,
                            lighten = true,
                            modifier = Modifier.padding(bottom = 16.dp),
                        )
                    }

                    if (session.exercises.isEmpty()) {
                        Column(modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp)) {
                            LightText(
                                text = "No exercises added yet",
                                variant = LightTextVariant.Copy,
                                lighten = true,
                            )
                            LightText(
                                text = "Tap the add button below to log your first exercise.",
                                variant = LightTextVariant.Detail,
                                lighten = true,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                        }
                    }

                    session.exercises.forEachIndexed { exerciseIndex, exercise ->
                        Column(modifier = Modifier.fillMaxWidth().padding(bottom = 20.dp)) {
                            Row(modifier = Modifier.fillMaxWidth()) {
                                LightText(
                                    text = exercise.name,
                                    variant = LightTextVariant.Copy,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            LightText(
                                text = muscleGroupSummary(exercise),
                                variant = LightTextVariant.Detail,
                                lighten = true,
                                modifier = Modifier.padding(top = 2.dp, bottom = 8.dp),
                            )

                            val sections = partitionExerciseSets(
                                sets = exercise.sets,
                                isSessionCompleted = session.isCompleted,
                            )

                            if (sections.logged.isEmpty() && sections.suggested.isEmpty()) {
                                LightText(
                                    text = "No sets yet",
                                    variant = LightTextVariant.Detail,
                                    lighten = true,
                                )
                            } else {
                                if (sections.logged.isNotEmpty()) {
                                    if (shouldShowLoggedSectionHeader(sections)) {
                                        LightText(
                                            text = "Logged",
                                            variant = LightTextVariant.Detail,
                                            lighten = true,
                                            modifier = Modifier.padding(top = 4.dp, bottom = 2.dp),
                                        )
                                    }
                                    sections.logged.forEach { row ->
                                        val label = setRowLabel(row.displayNumber, row.set, state.weightUnit)
                                        SetRow(
                                            label = label,
                                            muted = false,
                                            showConfirm = false,
                                            onEdit = { onEditSet(exerciseIndex, row.setIndex) },
                                            onConfirm = {},
                                            onDelete = { onDeleteSet(exerciseIndex, row.setIndex, label) },
                                        )
                                    }
                                }

                                if (sections.suggested.isNotEmpty()) {
                                    LightText(
                                        text = "From last time",
                                        variant = LightTextVariant.Detail,
                                        lighten = true,
                                        modifier = Modifier.padding(
                                            top = if (sections.logged.isNotEmpty()) 10.dp else 4.dp,
                                            bottom = 2.dp,
                                        ),
                                    )
                                    sections.suggested.forEach { row ->
                                        val label = setRowLabel(row.displayNumber, row.set, state.weightUnit)
                                        SetRow(
                                            label = label,
                                            muted = true,
                                            showConfirm = true,
                                            onEdit = { onEditSet(exerciseIndex, row.setIndex) },
                                            onConfirm = { onConfirmSuggestedSet(exerciseIndex, row.setIndex) },
                                            onDelete = { onDeleteSet(exerciseIndex, row.setIndex, label) },
                                        )
                                    }
                                }
                            }

                            val addSetLabel = if (sections.suggested.isNotEmpty()) "Log set" else "Add set"
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .lightClickable(onClick = { onAddSet(exerciseIndex) })
                                    .padding(top = 8.dp, start = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                LightIcon(
                                    icon = LightIcons.ADD,
                                    size = 2f,
                                    contentDescription = addSetLabel,
                                )
                                LightText(
                                    text = addSetLabel,
                                    variant = LightTextVariant.Detail,
                                    lighten = true,
                                    modifier = Modifier.padding(start = 8.dp),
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
                    icon = LightIcons.ADD,
                    onClick = onAddExercise,
                    contentDescription = "Add exercise",
                ),
                LightBarButton.LightIcon(
                    icon = LightIcons.SETTINGS,
                    onClick = onManageExercises,
                    contentDescription = "Manage Session",
                ),
            ) + listOfNotNull(
                if (session != null && !session.isCompleted) {
                    acceptBarButton(
                        ready = state.hasLoggedSets,
                        contentDescription = "Complete workout",
                        onClick = onComplete,
                    )
                } else {
                    null
                },
            ),
        )
    }
}

private fun completionSummary(session: WorkoutSession): String? =
    session.completedAt?.let { "Completed ${formatLocalTime(it)}" }

private fun formatLocalTime(epochMillis: Long): String =
    Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault()).format(detailTimeFormatter)

@Composable
private fun SetRow(
    label: String,
    muted: Boolean,
    showConfirm: Boolean,
    onEdit: () -> Unit,
    onConfirm: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LightText(
            text = label,
            variant = LightTextVariant.Detail,
            lighten = muted,
            modifier = Modifier
                .weight(1f)
                .lightClickable(onClick = onEdit)
                .padding(vertical = 4.dp),
        )
        if (showConfirm) {
            Box(
                modifier = Modifier
                    .lightClickable(onClick = onConfirm)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                LightIcon(
                    icon = LightIcons.ACCEPT,
                    size = 2f,
                    contentDescription = "Accept set from last time",
                )
            }
        }
        Box(
            modifier = Modifier
                .padding(start = 4.dp)
                .lightClickable(onClick = onDelete)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            LightIcon(
                icon = LightIcons.TRASH,
                size = 2f,
                contentDescription = "Delete set",
            )
        }
    }
}
