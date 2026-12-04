package com.wsturgiss.training

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.unit.dp

object UiConstants {
    val DenseScrollPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
    val SpacedScrollPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)

    /**
     * Interval training (New Training Session > Interval Training, Settings > Interval Schemes)
     * is built but not ready to ship. While false, neither entry point is shown at all.
     */
    const val INTERVAL_TRAINING_ENABLED = false
}
