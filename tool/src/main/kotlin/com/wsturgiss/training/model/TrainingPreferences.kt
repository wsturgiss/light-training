package com.wsturgiss.training.model

import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.serialization.json.Json

internal object TrainingPreferences {
    val WEIGHT_UNIT = stringPreferencesKey("weight_unit")
    val DISTANCE_UNIT = stringPreferencesKey("distance_unit")
    val PLAN = stringPreferencesKey("training_plan")
    val HEART_RATE_STRAP_ADDRESS = stringPreferencesKey("heart_rate_strap_address")
    val HEART_RATE_STRAP_NAME = stringPreferencesKey("heart_rate_strap_name")
}

private val planJson = Json { ignoreUnknownKeys = true }

/** Returns null when stored JSON is unreadable or has an empty rotation. */
internal fun trainingPlanFromStorage(stored: String): TrainingPlan? =
    runCatching { planJson.decodeFromString<TrainingPlan>(stored) }
        .getOrNull()
        ?.takeIf { it.rotation.isNotEmpty() }

internal fun trainingPlanToStorage(plan: TrainingPlan): String = planJson.encodeToString(plan)

internal fun weightUnitFromStorage(stored: String?): WeightUnit =
    WeightUnit.entries.firstOrNull { it.name == stored } ?: WeightUnit.KG

internal fun distanceUnitFromStorage(stored: String?): DistanceUnit =
    DistanceUnit.entries.firstOrNull { it.name == stored } ?: DistanceUnit.KM
