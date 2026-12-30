package com.wsturgiss.training

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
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
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightBottomBar
import com.thelightphone.sdk.ui.LightFullscreenModal
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightTheme
import com.thelightphone.sdk.ui.LightThemeController
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter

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
        AppForeground.onScreenShow()
        onWillShow()
    }

    override fun onAppPause() = AppForeground.onAppPause()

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

/** Standard delete-confirmation layout: Cancel (< or X) and Delete (check). */
@Composable
internal fun ConfirmDeleteContent(
    title: String,
    message: String,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
    confirmContentDescription: String = "Delete",
) {
    Column(modifier = Modifier.fillMaxSize()) {
        LightTopBar(
            leftButton = LightBarButton.LightIcon(
                icon = LightIcons.BACK,
                onClick = onCancel,
                contentDescription = "Cancel",
            ),
            center = LightTopBarCenter.Text(title),
        )

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(32.dp),
            contentAlignment = Alignment.Center,
        ) {
            LightText(
                text = message,
                variant = LightTextVariant.Copy,
                align = TextAlign.Center,
            )
        }

        LightBottomBar(
            items = listOf(
                LightBarButton.LightIcon(
                    icon = LightIcons.DENY,
                    onClick = onCancel,
                    contentDescription = "Cancel",
                ),
                LightBarButton.LightIcon(
                    icon = LightIcons.ACCEPT,
                    onClick = onConfirm,
                    contentDescription = confirmContentDescription,
                ),
            ),
        )
    }
}

/** Pushes a delete-confirmation screen onto the back stack so Cancel, X, and system Back dismiss it. */
internal fun SimpleLightScreen<*>.showConfirmDelete(
    title: String,
    message: String,
    onConfirm: () -> Unit,
) {
    navigateTo(
        screenFactory = { activity ->
            SubScreen<Unit>(activity) { confirmScreen ->
                ConfirmDeleteContent(
                    title = title,
                    message = message,
                    onCancel = { confirmScreen.goBack(null) },
                    onConfirm = {
                        onConfirm()
                        confirmScreen.goBack(Unit)
                    },
                )
            }
        },
    )
}
