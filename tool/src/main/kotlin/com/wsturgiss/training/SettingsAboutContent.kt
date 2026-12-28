package com.wsturgiss.training

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightScrollView
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter

internal const val ABOUT_CONTACT_EMAIL = "opensource@williamsturgiss.net"
internal const val ABOUT_SOURCE_URL = "github.com/wsturgiss/light-training"

internal fun aboutVersionLabel(versionName: String?): String =
    if (versionName.isNullOrBlank()) "Version unknown" else "Version $versionName"

internal fun SettingsScreen.openAbout() {
    navigateTo(
        screenFactory = { activity ->
            SubScreen<Unit>(activity) { aboutScreen ->
                AboutContent(onBack = { aboutScreen.goBack(null) })
            }
        },
    )
}

@Composable
private fun AboutContent(onBack: () -> Unit) {
    Column(modifier = Modifier.fillMaxSize()) {
        LightTopBar(
            leftButton = LightBarButton.LightIcon(
                icon = LightIcons.BACK,
                onClick = onBack,
                contentDescription = "Back",
            ),
            center = LightTopBarCenter.Text("About"),
        )

        LightScrollView(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(UiConstants.scrollViewPadding(vertical = 0.dp)),
        ) {
            AboutRow(title = "Training", detail = aboutVersionLabel(BuildConfig.VERSION_NAME))
            AboutRow(title = "Contact", detail = ABOUT_CONTACT_EMAIL)
            AboutRow(title = "Source and issues", detail = ABOUT_SOURCE_URL)
        }
    }
}

@Composable
private fun AboutRow(title: String, detail: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 16.dp),
    ) {
        LightText(text = title, variant = LightTextVariant.Copy)
        LightText(
            text = detail,
            variant = LightTextVariant.Detail,
            lighten = true,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}
