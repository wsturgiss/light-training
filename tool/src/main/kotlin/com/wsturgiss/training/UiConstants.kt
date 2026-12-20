package com.wsturgiss.training

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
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
