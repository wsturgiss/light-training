package com.wsturgiss.training

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import com.thelightphone.sdk.LightScreen
import com.thelightphone.sdk.LightViewModel
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightBottomBar
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightTheme
import com.thelightphone.sdk.ui.LightThemeController
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.wsturgiss.training.whoop.LightBleWhoop4Straps
import com.wsturgiss.training.whoop.LiveHeartRateAction
import com.wsturgiss.training.whoop.LiveHeartRateController
import com.wsturgiss.training.whoop.LiveHeartRateState
import com.wsturgiss.training.whoop.Whoop4Straps

/** Holds the strap only while its screen is in front; clearing the ViewModel also ends the session. */
class LiveHeartRateViewModel(straps: Whoop4Straps) : LightViewModel<Unit>() {
    private val controller = LiveHeartRateController(viewModelScope, straps)
    val state = controller.state

    fun connect() = controller.connect()
    fun disconnect() = controller.disconnect()

    override fun onScreenShow(screen: SimpleLightScreen<Unit>) = controller.onShow()
    override fun onScreenHide(screen: SimpleLightScreen<Unit>) = controller.disconnect()
    override fun onAppPause() = controller.disconnect()
}

/** Live heart rate from the WHOOP 4.0 strap paired with this phone. */
class LiveHeartRateScreen(
    sealedActivity: SealedLightActivity,
) : LightScreen<Unit, LiveHeartRateViewModel>(sealedActivity) {

    override val viewModelClass: Class<LiveHeartRateViewModel>
        get() = LiveHeartRateViewModel::class.java

    override fun createViewModel() = LiveHeartRateViewModel(LightBleWhoop4Straps(lightContext.ble))

    @Composable
    override fun Content() {
        val themeColors by LightThemeController.colors.collectAsState()
        val state by viewModel.state.collectAsState()

        LightTheme(colors = themeColors) {
            LiveHeartRateContent(
                state = state,
                onBack = { goBack(null) },
                onConnect = viewModel::connect,
                onDisconnect = viewModel::disconnect,
            )
        }
    }
}

@Composable
private fun LiveHeartRateContent(
    state: LiveHeartRateState,
    onBack: () -> Unit,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(LightThemeTokens.colors.background),
    ) {
        LightTopBar(
            leftButton = LightBarButton.LightIcon(
                icon = LightIcons.BACK,
                onClick = onBack,
                contentDescription = "Back",
            ),
            center = LightTopBarCenter.Text("Live Heart Rate"),
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            LightText(text = state.bpm?.toString() ?: "--", variant = LightTextVariant.Title)
            LightText(text = "bpm", variant = LightTextVariant.Detail, lighten = true)
            LightText(
                text = state.status,
                variant = LightTextVariant.Copy,
                align = TextAlign.Center,
                modifier = Modifier.padding(top = 32.dp),
            )
            state.strapName?.let {
                LightText(
                    text = it,
                    variant = LightTextVariant.Detail,
                    lighten = true,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }

        LightBottomBar(
            items = listOfNotNull(
                when (state.action) {
                    LiveHeartRateAction.CONNECT -> LightBarButton.Text(text = "CONNECT", onClick = onConnect)
                    LiveHeartRateAction.DISCONNECT -> LightBarButton.Text(text = "DISCONNECT", onClick = onDisconnect)
                    null -> null
                },
            ),
        )
    }
}
