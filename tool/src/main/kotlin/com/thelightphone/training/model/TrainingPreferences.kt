package com.thelightphone.training.model

import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey

/**
 * DataStore preference keys for the training tool: the user's preferred
 * [WeightUnit] for displaying/entering weights, and [DistanceUnit] for
 * displaying/entering cardio distances.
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
}

internal fun weightUnitFromStorage(stored: String?): WeightUnit =
    WeightUnit.entries.firstOrNull { it.name == stored } ?: WeightUnit.KG

internal fun distanceUnitFromStorage(stored: String?): DistanceUnit =
    DistanceUnit.entries.firstOrNull { it.name == stored } ?: DistanceUnit.KM
