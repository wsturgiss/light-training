package com.wsturgiss.training

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import com.wsturgiss.training.model.PlanSlot
import com.wsturgiss.training.model.PlanSummary
import com.wsturgiss.training.model.TrainingPlan
import java.time.format.DateTimeFormatter

private val weekFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM d")
private const val REORDER_ICON_SIZE_UNITS = 2f

@Composable
internal fun PlanOverviewContent(
    state: PlanUiState,
    onBack: () -> Unit,
    onEdit: () -> Unit,
) {
    val summary = state.summary
    Column(modifier = Modifier.fillMaxSize()) {
        LightTopBar(
            leftButton = LightBarButton.LightIcon(
                icon = LightIcons.BACK,
                onClick = onBack,
                contentDescription = "Back",
            ),
            center = LightTopBarCenter.Text("Weekly Plan"),
        )

        Column(modifier = Modifier.weight(1f)) {
            if (summary == null) {
                if (!state.loading) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = UiConstants.screenHorizontalMargin(), vertical = 24.dp),
                    ) {
                        LightText(text = "No weekly plan yet", variant = LightTextVariant.Copy, lighten = true)
                        LightText(
                            text = "Tap the pencil below to set a rotation and a weekly target.",
                            variant = LightTextVariant.Detail,
                            lighten = true,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                }
            } else {
                LightScrollView(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(UiConstants.scrollViewPadding()),
                ) {
                    LightText(text = "Next", variant = LightTextVariant.Detail, lighten = true)
                    LightText(
                        text = summary.nextSlot.name,
                        variant = LightTextVariant.Copy,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    LightText(
                        text = summary.nextSlot.kind.displayName,
                        variant = LightTextVariant.Detail,
                        lighten = true,
                        modifier = Modifier.padding(top = 2.dp, bottom = 16.dp),
                    )
                    LightText(text = "This week", variant = LightTextVariant.Detail, lighten = true)
                    LightText(
                        text = "${summary.thisWeek.sessions} of ${summary.plan.sessionsPerWeek}",
                        variant = LightTextVariant.Copy,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    val previousWeeks = summary.recentWeeks.drop(1)
                    if (previousWeeks.isNotEmpty()) {
                        LightText(
                            text = "Previous ${previousWeeks.size} weeks",
                            variant = LightTextVariant.Detail,
                            lighten = true,
                            modifier = Modifier.padding(top = 20.dp, bottom = 4.dp),
                        )
                        previousWeeks.forEach { week ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                LightText(
                                    text = "Week of ${week.weekStart.format(weekFormatter)}",
                                    variant = LightTextVariant.Copy,
                                    modifier = Modifier.weight(1f),
                                )
                                LightText(
                                    text = "${week.sessions}/${summary.plan.sessionsPerWeek}",
                                    variant = LightTextVariant.Copy,
                                    lighten = week.sessions < summary.plan.sessionsPerWeek,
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
                    icon = LightIcons.PENCIL,
                    onClick = onEdit,
                    contentDescription = if (summary == null) "Set up plan" else "Edit plan",
                ),
            ),
        )
    }
}

@Composable
internal fun PlanEditContent(
    summary: PlanSummary,
    onBack: () -> Unit,
    onEditSessionsPerWeek: () -> Unit,
    onOpenSlot: (Int) -> Unit,
    onMoveSlot: (index: Int, delta: Int) -> Unit,
    onAddSlot: () -> Unit,
) {
    val plan = summary.plan
    val reorderTargetSize = REORDER_ICON_SIZE_UNITS.gridUnitsAsDp() + 16.dp
    Column(modifier = Modifier.fillMaxSize()) {
        LightTopBar(
            leftButton = LightBarButton.LightIcon(
                icon = LightIcons.BACK,
                onClick = onBack,
                contentDescription = "Back",
            ),
            center = LightTopBarCenter.Text("Edit Plan"),
        )

        LightScrollView(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(UiConstants.scrollViewPadding()),
        ) {
            LightEditableRow(
                superscript = "Sessions per week",
                label = plan.sessionsPerWeek.toString(),
                onClick = onEditSessionsPerWeek,
            )
            LightText(
                text = "Rotation · Tap to edit",
                variant = LightTextVariant.Detail,
                lighten = true,
                modifier = Modifier.padding(top = 20.dp, bottom = 4.dp),
            )
            plan.rotation.forEachIndexed { index, slot ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .lightClickable(onClick = { onOpenSlot(index) })
                            .padding(end = 8.dp),
                    ) {
                        LightText(text = "${index + 1}. ${slot.name}", variant = LightTextVariant.Copy)
                        val subtitle = if (index == summary.nextSlotIndex) "${slot.kind.displayName} · Next" else slot.kind.displayName
                        LightText(
                            text = subtitle,
                            variant = LightTextVariant.Detail,
                            lighten = true,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(reorderTargetSize)
                            .let { m -> if (index > 0) m.lightClickable(onClick = { onMoveSlot(index, -1) }) else m },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (index > 0) {
                            LightIcon(
                                icon = LightIcons.ARROW_DOWN,
                                size = REORDER_ICON_SIZE_UNITS,
                                contentDescription = "Move up",
                                modifier = Modifier.rotate(180f),
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .size(reorderTargetSize)
                            .let { m ->
                                if (index < plan.rotation.lastIndex) {
                                    m.lightClickable(onClick = { onMoveSlot(index, 1) })
                                } else {
                                    m
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (index < plan.rotation.lastIndex) {
                            LightIcon(
                                icon = LightIcons.ARROW_DOWN,
                                size = REORDER_ICON_SIZE_UNITS,
                                contentDescription = "Move down",
                            )
                        }
                    }
                }
            }
        }

        LightBottomBar(
            items = listOf(
                LightBarButton.LightIcon(
                    icon = LightIcons.ADD,
                    onClick = onAddSlot,
                    contentDescription = "Add session to rotation",
                ),
            ),
        )
    }
}

@Composable
internal fun SlotDetailContent(
    slot: PlanSlot,
    isNext: Boolean,
    onBack: () -> Unit,
    onRename: () -> Unit,
    onToggleKind: () -> Unit,
    onMakeNext: () -> Unit,
    onDelete: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        LightTopBar(
            leftButton = LightBarButton.LightIcon(
                icon = LightIcons.BACK,
                onClick = onBack,
                contentDescription = "Back",
            ),
            center = LightTopBarCenter.Text(slot.name),
        )

        LightScrollView(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(UiConstants.scrollViewPadding()),
        ) {
            LightEditableRow(superscript = "Name", label = slot.name, onClick = onRename)
            LightEditableRow(
                superscript = "Counts",
                label = "${slot.kind.displayName} sessions",
                subscript = "Tap to switch",
                editable = false,
                onClick = onToggleKind,
            )
            if (isNext) {
                LightText(
                    text = "This is the next session.",
                    variant = LightTextVariant.Detail,
                    lighten = true,
                    modifier = Modifier.padding(top = 16.dp),
                )
            } else {
                LightEditableRow(
                    label = "Make this next",
                    subscript = "The rotation continues from here",
                    editable = false,
                    onClick = onMakeNext,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }

        LightBottomBar(
            items = listOf(
                LightBarButton.LightIcon(
                    icon = LightIcons.TRASH,
                    onClick = onDelete,
                    contentDescription = "Remove from rotation",
                ),
            ),
        )
    }
}

@Composable
internal fun SessionsPerWeekContent(
    initial: Int,
    onConfirm: (Int) -> Unit,
    onBack: () -> Unit,
) {
    val range = TrainingPlan.MIN_SESSIONS_PER_WEEK..TrainingPlan.MAX_SESSIONS_PER_WEEK
    var draftValue by remember { mutableStateOf(initial.coerceIn(range)) }
    val fieldState = remember { TextFieldState(draftValue.toString()) }
    NudgeWheelEntryContent(
        title = "Sessions per week",
        fields = listOf(
            NudgeFieldConfig(
                label = "Sessions",
                fieldState = fieldState,
                wheelRange = range,
                wheelValue = draftValue,
                onWheelValueChange = {
                    draftValue = it
                    setIntField(fieldState, it)
                },
            ),
        ),
        onConfirm = { onConfirm(draftValue) },
        onBack = onBack,
    )
}
