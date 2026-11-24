package com.thelightphone.training.heartrate

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlin.math.ceil
import kotlin.math.floor

/** One worn minute's mean heart rate, at that minute's time. */
data class HrPoint(val unix: Long, val bpm: Double)

/** What a fetch of a window's per-minute heart rate came back with. */
sealed interface SeriesResult {
    /** [points] are oldest first; empty when nothing worn was recorded. */
    data class Ok(val points: List<HrPoint>) : SeriesResult

    /** The window starts more than [REPORT_MAX_HOURS] ago, so `/v1/report` can't reach it. */
    data object TooOld : SeriesResult

    data class Failed(val result: FetchResult) : SeriesResult
}

/** The longest window `/v1/report` accepts, in hours (31 days). */
const val REPORT_MAX_HOURS = 744

/** Added to the report's window so its start is safely before the session's. */
private const val REPORT_MARGIN_SECONDS = 600L

/**
 * The `hours` to ask `/v1/report` for so its window (which ends now) reaches back past
 * [startUnix], or null when that is more than [REPORT_MAX_HOURS].
 */
fun reportHours(startUnix: Long, nowUnix: Long): Int? {
    val seconds = (nowUnix - startUnix).coerceAtLeast(0) + REPORT_MARGIN_SECONDS
    val hours = ceil(seconds / 3600.0).toInt()
    return if (hours > REPORT_MAX_HOURS) null else hours
}

private val json = Json { ignoreUnknownKeys = true }

/**
 * Parses `hr.series.points` (`[[unix, bpm], …]`) from a `whoop-poc/report@1` document. A report
 * without a series has no points; malformed entries are skipped; anything that isn't a report
 * is a failure.
 */
fun parseReportSeries(body: String): SeriesResult {
    val root = try {
        json.parseToJsonElement(body) as? JsonObject
    } catch (e: IllegalArgumentException) {
        null
    } ?: return SeriesResult.Failed(FetchResult.Failed("whoop-poc sent something unexpected"))
    val schema = (root["schema"] as? JsonPrimitive)?.content
    if (schema == null || !schema.startsWith("whoop-poc/report@")) {
        return SeriesResult.Failed(FetchResult.Failed("whoop-poc sent ${schema ?: "no schema"}, not report"))
    }
    val points = ((root["hr"] as? JsonObject)?.get("series") as? JsonObject)?.get("points") as? JsonArray
    val parsed = points.orEmpty().mapNotNull { entry ->
        val pair = entry as? JsonArray ?: return@mapNotNull null
        if (pair.size < 2) return@mapNotNull null
        val unix = (pair[0] as? JsonPrimitive)?.longOrNull ?: return@mapNotNull null
        val bpm = (pair[1] as? JsonPrimitive)?.doubleOrNull ?: return@mapNotNull null
        HrPoint(unix, bpm)
    }
    return SeriesResult.Ok(parsed.sortedBy { it.unix })
}

/** The points with [startUnix] <= time < [endUnix]. */
fun pointsInWindow(points: List<HrPoint>, startUnix: Long, endUnix: Long): List<HrPoint> =
    points.filter { it.unix >= startUnix && it.unix < endUnix }

/** The graph's y range: the points' lowest and highest bpm, widened to whole tens. */
data class GraphAxis(val lowBpm: Int, val highBpm: Int)

fun graphAxis(points: List<HrPoint>): GraphAxis? {
    if (points.isEmpty()) return null
    val low = (floor(points.minOf { it.bpm } / 10) * 10).toInt()
    var high = (ceil(points.maxOf { it.bpm } / 10) * 10).toInt()
    if (high <= low) high = low + 10
    return GraphAxis(low, high)
}

/** Maps a point to canvas pixels: [startUnix, endUnix] across [width], the axis's range up [height]. */
class GraphScale(
    private val startUnix: Long,
    private val endUnix: Long,
    private val axis: GraphAxis,
    private val width: Float,
    private val height: Float,
) {
    fun x(unix: Long): Float {
        val span = (endUnix - startUnix).coerceAtLeast(1)
        return ((unix - startUnix).toFloat() / span * width).coerceIn(0f, width)
    }

    fun y(bpm: Double): Float {
        val span = (axis.highBpm - axis.lowBpm).coerceAtLeast(1)
        val fraction = ((bpm - axis.lowBpm) / span).toFloat().coerceIn(0f, 1f)
        return height - fraction * height
    }
}

/** A gap longer than this between minutes (strap off) breaks the line. */
const val GRAPH_MAX_GAP_SECONDS = 180L

/** [points] split wherever consecutive minutes are more than [maxGapSeconds] apart. */
fun graphSegments(points: List<HrPoint>, maxGapSeconds: Long = GRAPH_MAX_GAP_SECONDS): List<List<HrPoint>> {
    val segments = mutableListOf<MutableList<HrPoint>>()
    for (p in points) {
        val current = segments.lastOrNull()
        if (current == null || p.unix - current.last().unix > maxGapSeconds) segments += mutableListOf(p) else current += p
    }
    return segments
}
