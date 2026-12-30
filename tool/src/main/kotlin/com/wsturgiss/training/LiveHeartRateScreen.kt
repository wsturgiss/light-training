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
import com.wsturgiss.training.whoop.DataStoreRememberedStrap
import com.wsturgiss.training.whoop.HeartRateStraps
import com.wsturgiss.training.whoop.LightBleHeartRateStraps
import com.wsturgiss.training.whoop.LiveHeartRateAction
import com.wsturgiss.training.whoop.LiveHeartRateController
import com.wsturgiss.training.whoop.LiveHeartRateState
import com.wsturgiss.training.whoop.RememberedStrap
import kotlinx.coroutines.launch

/** Holds the strap only while the app is in front; clearing the ViewModel also ends the session. */
class LiveHeartRateViewModel(straps: HeartRateStraps, rememberedStrap: RememberedStrap) : LightViewModel<Unit>() {
    val controller = LiveHeartRateController(viewModelScope, straps, rememberedStrap)

    init {
        viewModelScope.launch { controller.follow(AppForeground.isForeground) }
    }

    override fun onScreenShow(screen: SimpleLightScreen<Unit>) = AppForeground.onScreenShow()
    override fun onAppPause() = AppForeground.onAppPause()
}

/** Live heart rate from the user's strap. */
class LiveHeartRateScreen(
    sealedActivity: SealedLightActivity,
) : LightScreen<Unit, LiveHeartRateViewModel>(sealedActivity) {

    override val viewModelClass: Class<LiveHeartRateViewModel>
        get() = LiveHeartRateViewModel::class.java

    override fun createViewModel() = LiveHeartRateViewModel(
        LightBleHeartRateStraps(lightContext.ble),
        DataStoreRememberedStrap(lightContext.dataStore),
    )

    @Composable
    override fun Content() {
        val themeColors by LightThemeController.colors.collectAsState()
        val controller = viewModel.controller
        val state by controller.state.collectAsState()

        OpenStrapPickerEffect(state, controller)

        LightTheme(colors = themeColors) {
            LiveHeartRateContent(
                state = state,
                onBack = { goBack(null) },
                onConnect = controller::connect,
                onDisconnect = controller::disconnect,
                onChangeStrap = controller::changeStrap,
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
    onChangeStrap: () -> Unit,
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
                LightBarButton.Text(text = "CHANGE", onClick = onChangeStrap)
                    .takeIf { state.action == LiveHeartRateAction.CONNECT && state.strapName != null },
                when (state.action) {
                    LiveHeartRateAction.CONNECT -> LightBarButton.Text(text = "CONNECT", onClick = onConnect)
                    LiveHeartRateAction.DISCONNECT -> LightBarButton.Text(text = "DISCONNECT", onClick = onDisconnect)
                    null -> null
                },
            ),
        )
    }
}
