package com.wsturgiss.training

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.wsturgiss.training.model.WeightUnit
import kotlin.math.roundToLong

private const val MIN_REPS = 1
private const val MAX_REPS = 300
internal const val WEIGHT_STEP = 2.5
internal const val MAX_WEIGHT = 1000.0
internal const val BODYWEIGHT_LABEL = "BW"

internal fun normalizeWeightKg(weightKg: Double?): Double? = weightKg?.takeIf { it > 0.0 }

internal data class WeightWheelOptions(
    val values: List<Double?>,
    val initialIndex: Int,
) {
    fun formatAt(index: Int): String =
        values.getOrNull(index)?.let(::formatWeight) ?: BODYWEIGHT_LABEL

    fun valueAt(index: Int): Double? = values.getOrNull(index)

    fun resolveWeightKg(selectedIndex: Int, initialWeightKg: Double?, unit: WeightUnit): Double? {
        val selectedDisplay = valueAt(selectedIndex) ?: return null
        val positiveInitialKg = normalizeWeightKg(initialWeightKg)
        if (positiveInitialKg != null && selectedIndex == initialIndex) {
            return positiveInitialKg
        }
        return unit.toKg(selectedDisplay)
    }

    companion object {
        private val BASE_VALUES: List<Double?> = buildList {
            add(null)
            val stepCount = (MAX_WEIGHT / WEIGHT_STEP).toInt()
            for (step in 1..stepCount) {
                add(step * WEIGHT_STEP)
            }
        }

        fun forInitialWeight(initialWeightKg: Double?, unit: WeightUnit): WeightWheelOptions {
            val positiveKg = normalizeWeightKg(initialWeightKg)
                ?: return WeightWheelOptions(values = BASE_VALUES, initialIndex = 0)
            val roundedTenths = (unit.fromKg(positiveKg) * 10.0).roundToLong()
            if (roundedTenths <= 0L) {
                return WeightWheelOptions(values = BASE_VALUES, initialIndex = 0)
            }
            val exactIndex = BASE_VALUES.indexOfFirst { value ->
                value != null && (value * 10.0).roundToLong() == roundedTenths
            }
            if (exactIndex >= 0) {
                return WeightWheelOptions(values = BASE_VALUES, initialIndex = exactIndex)
            }
            val displayWeight = roundedTenths / 10.0
            val insertAt = BASE_VALUES.indexOfFirst { value ->
                value != null && (value * 10.0).roundToLong() > roundedTenths
            }.let { if (it < 0) BASE_VALUES.size else it }
            val valuesWithInitial = BASE_VALUES.toMutableList().apply {
                add(insertAt, displayWeight)
            }
            return WeightWheelOptions(values = valuesWithInitial, initialIndex = insertAt)
        }
    }
}

@Composable
fun AddSetContent(
    title: String,
    weightUnit: WeightUnit,
    initialReps: Int,
    initialWeightKg: Double? = null,
    onConfirm: (reps: Int, weightKg: Double?) -> Unit,
    onBack: () -> Unit,
    // Change per add-set flow so the wheels reset instead of keeping the last set's values.
    sessionKey: Any,
) {
    val weightOptions = remember(sessionKey, initialWeightKg, weightUnit) {
        WeightWheelOptions.forInitialWeight(initialWeightKg, weightUnit)
    }
    var weightIndex by remember(sessionKey, weightOptions) { mutableIntStateOf(weightOptions.initialIndex) }
    var reps by remember(sessionKey) { mutableIntStateOf(initialReps.coerceIn(MIN_REPS, MAX_REPS)) }
    // Unused here (this reads/writes `weightIndex` and `reps`); NudgeFieldConfig requires them.
    val weightFieldState = remember(sessionKey) { TextFieldState() }
    val repsFieldState = remember(sessionKey) { TextFieldState() }
    val weightLabel = "Weight (${weightUnit.displayName})"

    NudgeWheelEntryContent(
        title = title,
        fields = listOf(
            NudgeFieldConfig(
                label = weightLabel,
                fieldState = weightFieldState,
                wheelRange = 0..weightOptions.values.lastIndex,
                wheelValue = weightIndex,
                wheelFormat = weightOptions::formatAt,
                onWheelValueChange = { weightIndex = it },
            ),
            NudgeFieldConfig(
                label = "Reps",
                fieldState = repsFieldState,
                wheelRange = MIN_REPS..MAX_REPS,
                wheelValue = reps,
                onWheelValueChange = { reps = it },
            ),
        ),
        onConfirm = {
            val weightKg = weightOptions.resolveWeightKg(
                selectedIndex = weightIndex,
                initialWeightKg = initialWeightKg,
                unit = weightUnit,
            )
            onConfirm(reps, weightKg)
        },
        onBack = onBack,
    )
}
