package com.thelightphone.training.model

import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.thelightphone.training.heartrate.HeartRateConfig

/**
 * DataStore preference keys for the training tool: the user's preferred
 * [WeightUnit] for displaying/entering weights, [DistanceUnit] for
 * displaying/entering cardio distances, and where heart rate comes from.
 *
 * The coach webhook's URL and status live here too. Its bearer token deliberately does not --
 * see CoachWebhookTokenStore.
 */
internal object TrainingPreferences {
    val WEIGHT_UNIT = stringPreferencesKey("weight_unit")
    val DISTANCE_UNIT = stringPreferencesKey("distance_unit")

    /** Absent or blank means the webhook is off. */
    val WEBHOOK_URL = stringPreferencesKey("webhook_url")

    /** Epoch millis the current [WEBHOOK_URL] was saved. Sessions last edited before this are
     * never sent automatically -- see CoachWebhookTrigger. */
    val WEBHOOK_ACTIVE_SINCE = longPreferencesKey("webhook_active_since")

    /** Human-readable result of the last delivery run that had something to send, and when. */
    val WEBHOOK_LAST_RESULT = stringPreferencesKey("webhook_last_result")
    val WEBHOOK_LAST_RESULT_AT = longPreferencesKey("webhook_last_result_at")

    /** whoop-poc's API address, e.g. "192.168.1.20:8787" (see HeartRateConfig). */
    val HEART_RATE_API_URL = stringPreferencesKey("heart_rate_api_url")

    /** whoop-poc's WHOOP_API_TOKEN. Shown back only as "Set". */
    val HEART_RATE_API_TOKEN = stringPreferencesKey("heart_rate_api_token")
}

/** The heart-rate source config, or null unless both the address and the token are set. */
internal fun heartRateConfigFrom(prefs: Preferences): HeartRateConfig? {
    val url = prefs[TrainingPreferences.HEART_RATE_API_URL]?.trim().orEmpty()
    val token = prefs[TrainingPreferences.HEART_RATE_API_TOKEN]?.trim().orEmpty()
    return if (url.isEmpty() || token.isEmpty()) null else HeartRateConfig(url, token)
}

internal fun weightUnitFromStorage(stored: String?): WeightUnit =
    WeightUnit.entries.firstOrNull { it.name == stored } ?: WeightUnit.KG

internal fun distanceUnitFromStorage(stored: String?): DistanceUnit =
    DistanceUnit.entries.firstOrNull { it.name == stored } ?: DistanceUnit.KM
