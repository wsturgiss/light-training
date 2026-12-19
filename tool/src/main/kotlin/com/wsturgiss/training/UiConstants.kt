package com.wsturgiss.training

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.gridUnitsAsDp

object UiConstants {
    /**
     * Start-only padding for [com.thelightphone.sdk.ui.LightScrollView], aligned to LightTopBar's
     * 1-grid-unit edge so the built-in right scrollbar sits flush against the screen edge.
     */
    @Composable
    fun scrollViewPadding(vertical: Dp = 12.dp): PaddingValues =
        PaddingValues(start = 1f.gridUnitsAsDp(), top = vertical, bottom = vertical)

    /** Horizontal margin aligned to LightTopBar's 1-grid-unit edge for non-scrolling layouts. */
    @Composable
    fun screenHorizontalMargin(): Dp = 1f.gridUnitsAsDp()

    /** Interval training is built but hidden until it's ready to ship. */
    const val INTERVAL_TRAINING_ENABLED = false
}

/** Subtle monochrome hairline divider for separating sections and cards. */
@Composable
internal fun LightDivider(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(LightThemeTokens.colors.contentSecondary.copy(alpha = 0.25f)),
    )
}
