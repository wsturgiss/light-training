package com.wsturgiss.training

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.ui.LightFullscreenModal
import com.thelightphone.sdk.ui.LightTheme
import com.thelightphone.sdk.ui.LightThemeController
import com.thelightphone.sdk.ui.LightThemeTokens

/**
 * Wraps composable sub-screen content in a [SimpleLightScreen] so each sub-screen occupies its own
 * entry on LightActivity's back stack and pops one level at a time on system Back.
 */
internal class SubScreen<R>(
    sealedActivity: SealedLightActivity,
    private val onWillShow: () -> Unit = {},
    private val onDismissWithoutResult: () -> Unit = {},
    private val body: @Composable (screen: SubScreen<R>) -> Unit,
) : SimpleLightScreen<R>(sealedActivity) {

    private var hasResult = false

    override fun goBack(result: R?) {
        hasResult = result != null
        super.goBack(result)
    }

    override fun willShow() {
        onWillShow()
    }

    override fun onScreenDestroy() {
        if (!hasResult) {
            onDismissWithoutResult()
        }
    }

    @Composable
    override fun Content() {
        val themeColors by LightThemeController.colors.collectAsState()
        LightTheme(colors = themeColors) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(LightThemeTokens.colors.background),
            ) {
                body(this@SubScreen)
            }
        }
    }
}

/** Pushes a [LightFullscreenModal] onto the screen back stack so Close and system Back both dismiss it. */
internal fun SimpleLightScreen<*>.showErrorModal(message: String) {
    navigateTo(
        screenFactory = { activity ->
            SubScreen<Unit>(activity) { modal ->
                LightFullscreenModal(
                    message = message,
                    onClose = { modal.goBack(Unit) },
                )
            }
        },
    )
}
