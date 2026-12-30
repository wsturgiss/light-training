package com.wsturgiss.training.model

import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.wsturgiss.training.heartrate.HeartRateConfig
import kotlinx.serialization.json.Json

/**
 * The webhook's URL, switch and status live here. Its bearer token deliberately does not; see
 * SessionWebhookTokenStore.
 */
internal object TrainingPreferences {
    val WEIGHT_UNIT = stringPreferencesKey("weight_unit")
    val DISTANCE_UNIT = stringPreferencesKey("distance_unit")
    val PLAN = stringPreferencesKey("training_plan")
    val HEART_RATE_STRAP_ADDRESS = stringPreferencesKey("heart_rate_strap_address")
    val HEART_RATE_STRAP_NAME = stringPreferencesKey("heart_rate_strap_name")

    /** Where the webhook posts. Absent or blank: nothing is ever sent. */
    val WEBHOOK_URL = stringPreferencesKey("webhook_url")

    /** Whether sending is switched on. Absent means off. */
    val WEBHOOK_ENABLED = booleanPreferencesKey("webhook_enabled")

    /** Epoch millis the webhook was last switched on or pointed at a new URL. Sessions last
     * edited before this are never sent; see SessionWebhookTrigger. */
    val WEBHOOK_ACTIVE_SINCE = longPreferencesKey("webhook_active_since")

    /** Human-readable result of the last delivery run that had something to send, and when. */
    val WEBHOOK_LAST_RESULT = stringPreferencesKey("webhook_last_result")
    val WEBHOOK_LAST_RESULT_AT = longPreferencesKey("webhook_last_result_at")

    /** The heart-rate source's API address, e.g. "192.168.1.20:8787" (see HeartRateConfig). */
    val HEART_RATE_API_URL = stringPreferencesKey("heart_rate_api_url")

    /** The heart-rate source's bearer token; optional. */
    val HEART_RATE_API_TOKEN = stringPreferencesKey("heart_rate_api_token")

    /** Whether the workout screens poll `/v1/hr/live`. Absent means off. */
    val HEART_RATE_LIVE_ENABLED = booleanPreferencesKey("heart_rate_live_enabled")

    /** The name the source last answered with, sent as a pending heart rate's `source`. */
    val HEART_RATE_SOURCE_NAME = stringPreferencesKey("heart_rate_source_name")

    /** True once `/v1/hr/range` answered 404 (a live-only source); cleared when it answers again. */
    val HEART_RATE_RANGE_UNSUPPORTED = booleanPreferencesKey("heart_rate_range_unsupported")

    /** Settings written when the heart-rate address changes: they describe the old source. */
    val HEART_RATE_SOURCE_FACTS = listOf(HEART_RATE_SOURCE_NAME, HEART_RATE_RANGE_UNSUPPORTED)
}

/** The heart-rate source config, or null unless an address is set. The token is optional. */
internal fun heartRateConfigFrom(prefs: Preferences): HeartRateConfig? {
    val url = prefs[TrainingPreferences.HEART_RATE_API_URL]?.trim().orEmpty()
    val token = prefs[TrainingPreferences.HEART_RATE_API_TOKEN]?.trim()?.takeIf { it.isNotEmpty() }
    return if (url.isEmpty()) null else HeartRateConfig(url, token)
}

/** The config to poll live heart rate with, or null when no source is set or live is off. */
internal fun liveHeartRateConfigFrom(prefs: Preferences): HeartRateConfig? =
    heartRateConfigFrom(prefs)?.takeIf { prefs[TrainingPreferences.HEART_RATE_LIVE_ENABLED] == true }

/** Whether stored heart rate can be read: a source is set and it hasn't said it is live-only. */
internal fun storedHeartRateAvailable(prefs: Preferences): Boolean =
    heartRateConfigFrom(prefs) != null && prefs[TrainingPreferences.HEART_RATE_RANGE_UNSUPPORTED] != true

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
