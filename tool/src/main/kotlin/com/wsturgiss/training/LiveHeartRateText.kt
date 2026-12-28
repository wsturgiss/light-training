package com.wsturgiss.training

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant

/** The workout screens' live heart-rate line (see liveHeartRateLine). */
@Composable
internal fun LiveHeartRateText(text: String, modifier: Modifier = Modifier) {
    LightText(
        text = text,
        variant = LightTextVariant.Detail,
        modifier = modifier.padding(bottom = 16.dp),
    )
}
