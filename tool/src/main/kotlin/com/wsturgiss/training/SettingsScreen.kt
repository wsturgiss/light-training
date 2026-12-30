package com.wsturgiss.training

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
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
import com.thelightphone.sdk.LightScreen
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.ui.LightBarButton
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
import com.wsturgiss.training.model.trainingRepository

class SettingsScreen(
    sealedActivity: SealedLightActivity,
) : LightScreen<Unit, SettingsViewModel>(sealedActivity) {

    override val viewModelClass: Class<SettingsViewModel>
        get() = SettingsViewModel::class.java

    private val repository = lightContext.trainingRepository()

    override fun createViewModel(): SettingsViewModel = SettingsViewModel(lightContext.dataStore, repository)

    @Composable
    override fun Content() {
        val state by viewModel.uiState.collectAsState()
        val themeColors by LightThemeController.colors.collectAsState()

        LightTheme(colors = themeColors) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(LightThemeTokens.colors.background),
            ) {
                MenuContent(
                    state = state,
                    onBack = { goBack(Unit) },
                    onMuscleGroups = ::openMuscleGroups,
                    onExercises = ::openExercises,
                    onIntervalSchemes = ::openIntervalSchemes,
                    onToggleWeightUnit = viewModel::toggleWeightUnit,
                    onToggleDistanceUnit = viewModel::toggleDistanceUnit,
                    onHeartRate = { navigateTo(screenFactory = { HeartRateSettingsScreen(it) }) },
                    onWebhook = { navigateTo(screenFactory = { SessionWebhookScreen(it) }) },
                    onLiveHeartRate = { navigateTo(screenFactory = { LiveHeartRateScreen(it) }) },
                    onAbout = ::openAbout,
                )
            }
        }
    }
}

@Composable
private fun MenuContent(
    state: SettingsUiState,
    onBack: () -> Unit,
    onMuscleGroups: () -> Unit,
    onExercises: () -> Unit,
    onIntervalSchemes: () -> Unit,
    onToggleWeightUnit: () -> Unit,
    onToggleDistanceUnit: () -> Unit,
    onHeartRate: () -> Unit,
    onWebhook: () -> Unit,
    onLiveHeartRate: () -> Unit,
    onAbout: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        LightTopBar(
            leftButton = LightBarButton.LightIcon(
                icon = LightIcons.BACK,
                onClick = onBack,
                contentDescription = "Back",
            ),
            center = LightTopBarCenter.Text("Settings"),
        )

        LightScrollView(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(UiConstants.scrollViewPadding(vertical = 0.dp)),
        ) {
            SettingsMenuRow(title = "Muscle Groups", onClick = onMuscleGroups)
            SettingsMenuRow(title = "Exercises", onClick = onExercises)
            if (UiConstants.INTERVAL_TRAINING_ENABLED) {
                SettingsMenuRow(title = "Interval Schemes", onClick = onIntervalSchemes)
            }
            SettingsMenuRow(
                title = "Weight Unit",
                value = state.weightUnit.displayName.uppercase(),
                onClick = onToggleWeightUnit,
            )
            SettingsMenuRow(
                title = "Distance Unit",
                value = state.distanceUnit.displayName.uppercase(),
                onClick = onToggleDistanceUnit,
            )
            SettingsMenuRow(title = "Heart Rate", onClick = onHeartRate)
            SettingsMenuRow(title = "Webhook", onClick = onWebhook)
            SettingsMenuRow(title = "Live Heart Rate", onClick = onLiveHeartRate)
            SettingsMenuRow(title = "About", onClick = onAbout)
        }
    }
}

@Composable
private fun SettingsMenuRow(
    title: String,
    onClick: () -> Unit,
    value: String? = null,
    subtitle: String? = null,
    enabled: Boolean = true,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .let { if (enabled) it.lightClickable(onClick = onClick) else it }
            .padding(vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            LightText(text = title, variant = LightTextVariant.Copy, lighten = !enabled)
            if (subtitle != null) {
                LightText(
                    text = subtitle,
                    variant = LightTextVariant.Detail,
                    lighten = true,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
        if (value != null) {
            LightText(text = value, variant = LightTextVariant.Detail, lighten = true)
        }
    }
}

@Composable
internal fun EmptyListMessage(title: String, detail: String) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = UiConstants.screenHorizontalMargin(), vertical = 24.dp),
    ) {
        LightText(text = title, variant = LightTextVariant.Copy, lighten = true)
        LightText(
            text = detail,
            variant = LightTextVariant.Detail,
            lighten = true,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}
