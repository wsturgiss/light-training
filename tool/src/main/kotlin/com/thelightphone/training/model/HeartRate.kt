package com.thelightphone.training.model

/**
 * Heart rate recorded during a session, whatever recorded it. Every source fills the same
 * fields: [source] names it (`whoop-poc` for the laptop API; a direct Bluetooth source would
 * use its own name), [sourceId] is that source's id for the period (whoop-poc: its workout id,
 * e.g. `2026-11-13-0733`), or null when the source has none.
 */
data class HeartRateSummary(
    val source: String,
    val sourceId: String?,
    val startUnix: Long,
    val endUnix: Long,
    /** Mean over the worn minutes in [startUnix, endUnix] (whoop-poc: of its 1-minute means). */
    val avgBpm: Int,
    /** The highest 1-minute mean. */
    val maxBpm: Int,
    /** Seconds per zone, keyed "Z0" (below Z1) to "Z5"; zones with no time may be absent. */
    val zoneSeconds: Map<String, Int>,
    /** The highest 5-second average of the per-second readings, or null if the source has none. */
    val peak5sBpm: Int? = null,
) {
    val durationSeconds: Long get() = (endUnix - startUnix).coerceAtLeast(0)
}

/** A session's heart-rate state, once one has been decided. No row means "not matched yet". */
sealed interface SessionHeartRate {
    /** [auto] is true when auto-match attached it, false when the user picked it. */
    data class Attached(val summary: HeartRateSummary, val auto: Boolean) : SessionHeartRate

    /** The user said this session has no heart rate; auto-match leaves it alone. */
    data object Declined : SessionHeartRate

    /**
     * [source] holds data past the session's end but recorded nothing worn during it (strap off,
     * or before the strap was in use). Final, like [Declined], but decided by auto-match.
     */
    data class NoData(val source: String, val startUnix: Long, val endUnix: Long) : SessionHeartRate
}

/** Zone keys in display order, highest first, with whoop-poc's names for them. */
val HEART_RATE_ZONES: List<Pair<String, String>> = listOf(
    "Z5" to "max",
    "Z4" to "hard",
    "Z3" to "moderate",
    "Z2" to "light",
    "Z1" to "very light",
    "Z0" to "rest",
)

/** "Z0=0,Z1=120" for the `zone_seconds` column. */
internal fun encodeZoneSeconds(zones: Map<String, Int>): String =
    zones.entries.sortedBy { it.key }.joinToString(",") { "${it.key}=${it.value}" }

/** Reverses [encodeZoneSeconds]; malformed parts are skipped. */
internal fun decodeZoneSeconds(raw: String?): Map<String, Int> =
    raw.orEmpty().split(",").mapNotNull { part ->
        val (key, value) = part.split("=", limit = 2).takeIf { it.size == 2 } ?: return@mapNotNull null
        value.trim().toIntOrNull()?.let { key.trim() to it }
    }.toMap()
