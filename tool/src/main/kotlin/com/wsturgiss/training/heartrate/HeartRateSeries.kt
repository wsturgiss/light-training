package com.wsturgiss.training.heartrate

import kotlin.math.ceil
import kotlin.math.floor

/** One heart-rate reading (whoop-poc: a worn minute's mean, at that minute's start). */
data class HrPoint(val unix: Long, val bpm: Double)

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

/** Tick steps the y axis may use, smallest first. */
private val TICK_STEPS = listOf(10, 20, 30, 40, 50, 100)

/** At most this many y labels fit the graph's height on the LP3. */
const val GRAPH_MAX_TICKS = 6

/** The y labels: multiples of the smallest step in [TICK_STEPS] that gives at most [GRAPH_MAX_TICKS] within the axis. */
fun graphTicks(axis: GraphAxis): List<Int> {
    for (step in TICK_STEPS) {
        val first = ceil(axis.lowBpm / step.toDouble()).toInt() * step
        val ticks = (first..axis.highBpm step step).toList()
        if (ticks.size <= GRAPH_MAX_TICKS) return ticks
    }
    return listOf(axis.lowBpm, axis.highBpm)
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

/** A gap longer than this between readings (strap off) breaks the line. */
const val GRAPH_MAX_GAP_SECONDS = 180L

/** [points] split wherever consecutive readings are more than [maxGapSeconds] apart. */
fun graphSegments(points: List<HrPoint>, maxGapSeconds: Long = GRAPH_MAX_GAP_SECONDS): List<List<HrPoint>> {
    val segments = mutableListOf<MutableList<HrPoint>>()
    for (p in points) {
        val current = segments.lastOrNull()
        if (current == null || p.unix - current.last().unix > maxGapSeconds) segments += mutableListOf(p) else current += p
    }
    return segments
}
