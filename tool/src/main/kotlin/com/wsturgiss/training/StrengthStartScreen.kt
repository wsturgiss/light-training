package com.wsturgiss.training

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import com.thelightphone.sdk.LightScreen
import com.thelightphone.sdk.LightViewModel
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightIcon
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightScrollView
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightTheme
import com.thelightphone.sdk.ui.LightThemeController
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.thelightphone.sdk.ui.lightClickable
import com.wsturgiss.training.model.TrainingRepository
import com.wsturgiss.training.model.WorkoutSession
import com.wsturgiss.training.model.trainingRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.time.format.DateTimeFormatter

private val startDateFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM d")

sealed interface StrengthStartChoice {
    data object Empty : StrengthStartChoice

    data class CopyOf(val sessionId: String) : StrengthStartChoice
}

class StrengthStartViewModel(
    private val repository: TrainingRepository,
) : LightViewModel<StrengthStartChoice>() {

    val templates = MutableStateFlow<List<WorkoutSession>>(emptyList())
    val loading = MutableStateFlow(true)

    init {
        viewModelScope.launch(Dispatchers.IO) {
            repository.ensureSeeded()
            templates.value = repository.listSessions().filter { it.exercises.isNotEmpty() }
            loading.value = false
        }
    }
}

/** Returns the choice via [goBack] so backing out of the new workout lands on home, not here. */
class StrengthStartScreen(
    sealedActivity: SealedLightActivity,
) : LightScreen<StrengthStartChoice, StrengthStartViewModel>(sealedActivity) {

    private val repository = lightContext.trainingRepository()

    override val viewModelClass: Class<StrengthStartViewModel>
        get() = StrengthStartViewModel::class.java

    override fun createViewModel(): StrengthStartViewModel = StrengthStartViewModel(repository)

    @Composable
    override fun Content() {
        val templates by viewModel.templates.collectAsState()
        val loading by viewModel.loading.collectAsState()
        val themeColors by LightThemeController.colors.collectAsState()

        LightTheme(colors = themeColors) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(LightThemeTokens.colors.background),
            ) {
                LightTopBar(
                    leftButton = LightBarButton.LightIcon(
                        icon = LightIcons.BACK,
                        onClick = { goBack(null) },
                        contentDescription = "Cancel",
                    ),
                    center = LightTopBarCenter.Text("Strength Training"),
                )

                LightScrollView(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(UiConstants.SpacedScrollPadding),
                ) {
                    StartOptionRow(
                        title = "Start empty workout",
                        subtitle = "Add exercises as you go",
                        onClick = { goBack(StrengthStartChoice.Empty) },
                    )

                    if (!loading) {
                        if (templates.isEmpty()) {
                            LightText(
                                text = "Once you've logged a strength session, it'll show up here to copy.",
                                variant = LightTextVariant.Detail,
                                lighten = true,
                                modifier = Modifier.padding(top = 24.dp),
                            )
                        } else {
                            LightText(
                                text = "Or copy a previous workout",
                                variant = LightTextVariant.Detail,
                                lighten = true,
                                modifier = Modifier.padding(top = 24.dp, bottom = 4.dp),
                            )
                            templates.forEach { session ->
                                TemplateRow(
                                    session = session,
                                    onClick = { goBack(StrengthStartChoice.CopyOf(session.id)) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StartOptionRow(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .lightClickable(onClick = onClick)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LightIcon(
            icon = LightIcons.ADD,
            size = 3f,
            contentDescription = null,
            modifier = Modifier.padding(end = 16.dp),
        )
        Column {
            LightText(text = title, variant = LightTextVariant.Copy)
            LightText(
                text = subtitle,
                variant = LightTextVariant.Detail,
                lighten = true,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

@Composable
private fun TemplateRow(session: WorkoutSession, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .lightClickable(onClick = onClick)
            .padding(vertical = 12.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth()) {
            LightText(
                text = session.muscleGroups.joinToString(", ") { it.name },
                variant = LightTextVariant.Copy,
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 16.dp),
            )
            LightText(
                text = session.date.format(startDateFormatter),
                variant = LightTextVariant.Detail,
                lighten = true,
            )
        }
        LightText(
            text = templateSummary(session),
            variant = LightTextVariant.Detail,
            lighten = true,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

internal fun templateSummary(session: WorkoutSession): String {
    val exercises = session.exercises.size
    val sets = session.totalSets
    return "$exercises ${plural(exercises, "exercise")} · $sets ${plural(sets, "set")}"
}

private fun plural(count: Int, singular: String): String =
    if (count == 1) singular else "${singular}s"
