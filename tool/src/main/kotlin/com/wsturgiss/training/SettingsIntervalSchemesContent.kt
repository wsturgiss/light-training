package com.wsturgiss.training

import androidx.compose.foundation.layout.Arrangement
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
import com.wsturgiss.training.model.IntervalScheme

private const val SCHEME_TIME_STEP_SEC = 5

internal fun SettingsScreen.openIntervalSchemes() {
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

private fun SettingsScreen.openIntervalSchemeName(listScreen: SubScreen<Unit>) {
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

private fun SettingsScreen.openIntervalSchemeConfigure(listScreen: SubScreen<Unit>) {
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

private fun SettingsScreen.openIntervalSchemeConfigureFromName(nameScreen: SubScreen<Boolean>) {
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
