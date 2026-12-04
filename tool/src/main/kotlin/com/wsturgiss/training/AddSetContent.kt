package com.wsturgiss.training

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.wsturgiss.training.model.WeightUnit

private const val MIN_REPS = 1
private const val MAX_REPS = 300
private const val WEIGHT_STEP = 5
private const val MAX_WEIGHT_STEPS = 200 // 200 * 5 = 1000 (kg or lb)

@Composable
fun AddSetContent(
    title: String,
    weightUnit: WeightUnit,
    initialReps: Int,
    initialWeightText: String = "",
    onConfirm: (reps: Int, weightText: CharSequence) -> Unit,
    onBack: () -> Unit,
    // Change per add-set flow so the wheels reset instead of keeping the last set's values.
    sessionKey: Any,
) {
    val weightFieldState = remember(sessionKey) { TextFieldState(initialWeightText) }
    val repsFieldState = remember(sessionKey) { TextFieldState(initialReps.toString()) }
    val weightLabel = "Weight (${weightUnit.displayName})"

    // A prefilled off-step weight (e.g. 62.5) is kept until the wheel is turned.
    val weightWheelValue = ((weightFieldState.text.toString().toDoubleOrNull() ?: 0.0) / WEIGHT_STEP)
        .let { Math.round(it).toInt() }
        .coerceIn(0, MAX_WEIGHT_STEPS)
    val repsWheelValue = (repsFieldState.text.toString().toIntOrNull() ?: initialReps).coerceIn(MIN_REPS, MAX_REPS)

    NudgeWheelEntryContent(
        title = title,
        fields = listOf(
            NudgeFieldConfig(
                label = weightLabel,
                fieldState = weightFieldState,
                wheelRange = 0..MAX_WEIGHT_STEPS,
                wheelValue = weightWheelValue,
                wheelFormat = { (it * WEIGHT_STEP).toString() },
                onWheelValueChange = { setIntField(weightFieldState, it * WEIGHT_STEP) },
            ),
            NudgeFieldConfig(
                label = "Reps",
                fieldState = repsFieldState,
                wheelRange = MIN_REPS..MAX_REPS,
                wheelValue = repsWheelValue,
                onWheelValueChange = { setIntField(repsFieldState, it) },
            ),
        ),
        onConfirm = {
            val reps = repsFieldState.text.toString().toIntOrNull()?.coerceAtLeast(MIN_REPS) ?: initialReps
            onConfirm(reps, weightFieldState.text)
        },
        onBack = onBack,
    )
}
