package com.wsturgiss.training

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.thelightphone.sdk.SealedLightContext
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightIcon
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightScrollView
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.thelightphone.sdk.ui.lightClickable
import com.wsturgiss.training.whoop.DataStoreRememberedStrap
import com.wsturgiss.training.whoop.HeartRateStrap
import com.wsturgiss.training.whoop.LightBleHeartRateStraps
import com.wsturgiss.training.whoop.LiveHeartRateAction
import com.wsturgiss.training.whoop.LiveHeartRateController
import com.wsturgiss.training.whoop.LiveHeartRateState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Live heart rate for one workout session screen. It is off until the user turns it on, and stays
 * connected while a [SubScreen] (Add set, Duration) covers the session.
 */
internal class SessionHeartRate(lightContext: SealedLightContext) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val controller = LiveHeartRateController(
        scope,
        LightBleHeartRateStraps(lightContext.ble),
        DataStoreRememberedStrap(lightContext.dataStore),
    )

    init {
        scope.launch { controller.follow(AppForeground.isForeground) }
    }

    /** Lets go of the strap for good. Call it when the session screen is destroyed. */
    fun close() = scope.cancel()
}

/** The toggle, with bpm or what is happening instead. [horizontalPadding] matches the content below it. */
@Composable
internal fun SimpleLightScreen<*>.SessionHeartRateRow(heartRate: SessionHeartRate, horizontalPadding: Dp) {
    val controller = heartRate.controller
    val state by controller.state.collectAsState()

    OpenStrapPickerEffect(state, controller)
    SessionHeartRateRowContent(
        state = state,
        horizontalPadding = horizontalPadding,
        onTurnOn = controller::connect,
        onTurnOff = controller::disconnect,
    )
}

@Composable
private fun SessionHeartRateRowContent(
    state: LiveHeartRateState,
    horizontalPadding: Dp,
    onTurnOn: () -> Unit,
    onTurnOff: () -> Unit,
) {
    val canRetry = state.isOn && state.action == LiveHeartRateAction.CONNECT
    val onToggle = if (state.isOn) onTurnOff else onTurnOn

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .lightClickable(onClick = if (canRetry) onTurnOn else onToggle)
                .padding(start = horizontalPadding, top = 8.dp, bottom = 8.dp),
        ) {
            LightText(text = "Live heart rate", variant = LightTextVariant.Detail, lighten = true)
            sessionHeartRateLine(state)?.let {
                LightText(
                    text = it,
                    variant = if (state.bpm != null) LightTextVariant.Heading else LightTextVariant.Detail,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
        LightIcon(
            icon = if (state.isOn) LightIcons.TOGGLE_STATE_ON else LightIcons.TOGGLE_STATE_OFF,
            size = 2f,
            contentDescription = if (state.isOn) "Turn live heart rate off" else "Turn live heart rate on",
            modifier = Modifier
                .lightClickable(onClick = onToggle)
                .padding(start = 24.dp, end = horizontalPadding, top = 12.dp, bottom = 12.dp),
        )
    }
}

/** The line under "Live heart rate", or null for nothing. While off, only a reason for being off is shown. */
internal fun sessionHeartRateLine(state: LiveHeartRateState): String? = when {
    state.bpm != null -> "${state.bpm} bpm"
    state.isOn && state.action == LiveHeartRateAction.CONNECT -> "${state.status} Tap to reconnect."
    state.isOn -> state.status
    else -> state.status.takeIf {
        it == LiveHeartRateController.STATUS_PERMISSION_DENIED ||
            it == LiveHeartRateController.STATUS_TIME_LIMIT ||
            it == LiveHeartRateController.STATUS_UNSUPPORTED
    }
}

/**
 * Opens the strap picker when [controller] needs a choice. Leaving it without choosing turns live
 * heart rate off.
 */
@Composable
internal fun SimpleLightScreen<*>.OpenStrapPickerEffect(
    state: LiveHeartRateState,
    controller: LiveHeartRateController,
) {
    val needsChoice = state.choices != null
    LaunchedEffect(needsChoice) {
        if (!needsChoice) return@LaunchedEffect
        navigateTo(
            screenFactory = { activity ->
                SubScreen<Unit>(activity, onDismissWithoutResult = controller::disconnect) { pickerScreen ->
                    val pickerState by controller.state.collectAsState()
                    StrapPickerContent(
                        state = pickerState,
                        onBack = { pickerScreen.goBack(null) },
                        onChoose = { strap ->
                            controller.choose(strap)
                            pickerScreen.goBack(Unit)
                        },
                    )
                }
            },
        )
    }
}

@Composable
private fun StrapPickerContent(
    state: LiveHeartRateState,
    onBack: () -> Unit,
    onChoose: (HeartRateStrap) -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        LightTopBar(
            leftButton = LightBarButton.LightIcon(
                icon = LightIcons.BACK,
                onClick = onBack,
                contentDescription = "Cancel",
            ),
            center = LightTopBarCenter.Text("Choose strap"),
        )

        LightScrollView(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(UiConstants.SpacedScrollPadding),
        ) {
            state.choices.orEmpty().forEach { strap ->
                LightEditableRow(label = strap.name, onClick = { onChoose(strap) }, editable = false)
            }
            LightText(
                text = state.status,
                variant = LightTextVariant.Detail,
                lighten = true,
                modifier = Modifier.padding(top = 16.dp),
            )
            LightText(
                text = "A WHOOP has to be paired first, in LightOS Settings, under Bluetooth. " +
                    "Other heart rate straps show up here while you wear them.",
                variant = LightTextVariant.Detail,
                lighten = true,
                modifier = Modifier.padding(top = 16.dp),
            )
        }
    }
}
