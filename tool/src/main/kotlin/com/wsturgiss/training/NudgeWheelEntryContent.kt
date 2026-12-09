package com.wsturgiss.training

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightBottomBar
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter

private const val DISABLED_ICON_ALPHA = 0.35f

/** [onWheelValueChange] should keep [fieldState] in sync; callers read it at confirm. */
class NudgeFieldConfig(
    val label: String,
    val fieldState: TextFieldState,
    val wheelRange: IntRange,
    val wheelValue: Int,
    val onWheelValueChange: (Int) -> Unit,
    val wheelFormat: (Int) -> String = { it.toString() },
    val wheelWraps: Boolean = false,
    val wheelEnabled: Boolean = true,
)

/** Reset is hidden while running: resetting a running timer is more likely a misclick. */
class TimerControls(
    val isRunning: Boolean,
    val onToggleRunning: () -> Unit,
    val onReset: () -> Unit,
    /** False at 0:00:00, so the play button reads "Start" rather than "Resume". */
    val hasElapsedTime: Boolean = true,
)

@Composable
fun NudgeWheelEntryContent(
    title: String,
    fields: List<NudgeFieldConfig>,
    onConfirm: () -> Unit,
    onBack: () -> Unit,
    showFieldSeparators: Boolean = false,
    fieldSeparator: String = ":",
    // Use instead of per-field labels (pass those empty).
    centeredLabel: String? = null,
    timerControls: TimerControls? = null,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        LightTopBar(
            leftButton = LightBarButton.LightIcon(
                icon = LightIcons.BACK,
                onClick = onBack,
                contentDescription = if (timerControls?.isRunning == true) "Back" else "Cancel",
            ),
            center = LightTopBarCenter.Text(title),
        )

        Column(modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp)) {
            Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                fields.forEachIndexed { index, field ->
                    if (index > 0 && showFieldSeparators) {
                        // Same structure as NudgeFieldColumn so the colon centres on the wheel.
                        Column(modifier = Modifier.fillMaxHeight()) {
                            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                                LightText(
                                    text = fieldSeparator,
                                    variant = LightTextVariant.Title,
                                    modifier = Modifier.offset(y = (-6).dp),
                                )
                            }
                            if (centeredLabel == null) {
                                LightText(
                                    text = "",
                                    variant = LightTextVariant.Detail,
                                    modifier = Modifier.padding(vertical = 8.dp),
                                )
                            }
                        }
                    }
                    NudgeFieldColumn(config = field, showLabel = centeredLabel == null)
                }
            }
            if (centeredLabel != null) {
                LightText(
                    text = centeredLabel,
                    variant = LightTextVariant.Detail,
                    lighten = true,
                    align = androidx.compose.ui.text.style.TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                )
            }
        }

        LightBottomBar(
            items = if (timerControls == null) {
                listOf(
                    LightBarButton.LightIcon(
                        icon = LightIcons.ACCEPT,
                        onClick = onConfirm,
                        contentDescription = "Confirm",
                    ),
                )
            } else {
                listOf(
                    LightBarButton.LightIcon(
                        icon = if (timerControls.isRunning) LightIcons.PAUSE else LightIcons.PLAY,
                        onClick = timerControls.onToggleRunning,
                        contentDescription = when {
                            timerControls.isRunning -> "Pause"
                            timerControls.hasElapsedTime -> "Resume"
                            else -> "Start"
                        },
                    ),
                    LightBarButton.LightIcon(
                        icon = LightIcons.ACCEPT,
                        onClick = onConfirm,
                        contentDescription = "Confirm",
                    ),
                    if (!timerControls.isRunning) {
                        LightBarButton.LightIcon(
                            icon = LightIcons.REFRESH,
                            onClick = timerControls.onReset,
                            contentDescription = "Reset timer",
                        )
                    } else {
                        null
                    },
                )
            },
        )
    }
}

@Composable
private fun RowScope.NudgeFieldColumn(config: NudgeFieldConfig, showLabel: Boolean = true) {
    Column(
        modifier = Modifier.weight(1f).fillMaxHeight(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        WheelNumberPicker(
            value = config.wheelValue,
            range = config.wheelRange,
            onValueChange = config.onWheelValueChange,
            formatValue = config.wheelFormat,
            wraps = config.wheelWraps,
            enabled = config.wheelEnabled,
            modifier = Modifier.weight(1f).fillMaxWidth(),
        )
        if (showLabel) {
            LightText(
                text = config.label,
                variant = LightTextVariant.Detail,
                lighten = true,
                modifier = Modifier.padding(vertical = 8.dp),
            )
        }
    }
}

/** Controlled ([seconds] in, every change out) so a running timer drives it like a spin does. */
@Composable
fun DurationNudgeEntryContent(
    title: String,
    seconds: Int,
    onSecondsChange: (Int) -> Unit,
    onDone: () -> Unit,
    onBack: () -> Unit,
    timerControls: TimerControls? = null,
) {
    val hours = seconds / 3600
    val minutes = (seconds % 3600) / 60
    val secs = seconds % 60
    // Unused here (this reads/writes `seconds`); NudgeFieldConfig just requires them.
    val hoursFieldState = rememberTextFieldState(hours.toString())
    val minutesFieldState = rememberTextFieldState(minutes.toString())
    val secondsFieldState = rememberTextFieldState(secs.toString())
    val wheelEnabled = timerControls?.isRunning != true

    NudgeWheelEntryContent(
        title = title,
        fields = listOf(
            NudgeFieldConfig(
                label = "Hours",
                fieldState = hoursFieldState,
                wheelRange = 0..23,
                wheelValue = hours,
                onWheelValueChange = { onSecondsChange(it * 3600 + minutes * 60 + secs) },
                wheelFormat = { "%02d".format(it) },
                wheelEnabled = wheelEnabled,
            ),
            NudgeFieldConfig(
                label = "Minutes",
                fieldState = minutesFieldState,
                wheelRange = 0..59,
                wheelValue = minutes,
                onWheelValueChange = { onSecondsChange(hours * 3600 + it * 60 + secs) },
                wheelWraps = true,
                wheelFormat = { "%02d".format(it) },
                wheelEnabled = wheelEnabled,
            ),
            NudgeFieldConfig(
                label = "Seconds",
                fieldState = secondsFieldState,
                wheelRange = 0..59,
                wheelValue = secs,
                onWheelValueChange = { onSecondsChange(hours * 3600 + minutes * 60 + it) },
                wheelWraps = true,
                wheelFormat = { "%02d".format(it) },
                wheelEnabled = wheelEnabled,
            ),
        ),
        showFieldSeparators = true,
        onConfirm = onDone,
        onBack = onBack,
        timerControls = timerControls,
    )
}

internal fun normalizeDistanceTenths(tenths: Int): Int? = tenths.takeIf { it > 0 }

/** [initialTenths] is the display-unit distance times 10 (105 = "10.5"), or null when unset. */
@Composable
fun DistanceNudgeEntryContent(
    title: String,
    initialTenths: Int?,
    onConfirm: (Int?) -> Unit,
    onBack: () -> Unit,
) {
    var draftTenths by remember(initialTenths) { mutableStateOf(initialTenths ?: 0) }
    val whole = draftTenths / 10
    val fraction = draftTenths % 10
    val wholeFieldState = rememberTextFieldState(whole.toString())
    val fractionFieldState = rememberTextFieldState(fraction.toString())

    NudgeWheelEntryContent(
        title = title,
        fields = listOf(
            NudgeFieldConfig(
                label = "",
                fieldState = wholeFieldState,
                wheelRange = 0..99,
                wheelValue = whole,
                onWheelValueChange = { draftTenths = it * 10 + fraction },
                wheelFormat = { it.toString() },
            ),
            NudgeFieldConfig(
                label = "",
                fieldState = fractionFieldState,
                wheelRange = 0..9,
                wheelValue = fraction,
                onWheelValueChange = { draftTenths = whole * 10 + it },
                wheelWraps = true,
                wheelFormat = { it.toString() },
            ),
        ),
        showFieldSeparators = true,
        centeredLabel = "Distance",
        fieldSeparator = ".",
        onConfirm = { onConfirm(normalizeDistanceTenths(draftTenths)) },
        onBack = onBack,
    )
}

private class TintedPainter(
    private val delegate: Painter,
    private val tint: Color,
) : Painter() {
    override val intrinsicSize: Size get() = delegate.intrinsicSize

    override fun DrawScope.onDraw() {
        with(delegate) {
            draw(size = size, colorFilter = ColorFilter.tint(tint))
        }
    }
}

/** Renders [LightIcons.ACCEPT] dimmed when [ready] is false while keeping [onClick] active for feedback. */
@Composable
internal fun acceptBarButton(
    ready: Boolean,
    contentDescription: String,
    onClick: (() -> Unit)?,
): LightBarButton {
    if (ready) {
        return LightBarButton.LightIcon(
            icon = LightIcons.ACCEPT,
            onClick = onClick,
            contentDescription = contentDescription,
        )
    }
    val basePainter = painterResource(LightIcons.ACCEPT.drawableResource)
    val dimmedTint = LightThemeTokens.colors.content.copy(alpha = DISABLED_ICON_ALPHA)
    val dimmedPainter = remember(basePainter, dimmedTint) {
        TintedPainter(delegate = basePainter, tint = dimmedTint)
    }
    return LightBarButton.Icon(
        painter = dimmedPainter,
        onClick = onClick,
        contentDescription = contentDescription,
    )
}

fun setIntField(state: TextFieldState, value: Int) {
    state.edit {
        replace(0, length, value.toString())
        selection = TextRange(length)
    }
}
