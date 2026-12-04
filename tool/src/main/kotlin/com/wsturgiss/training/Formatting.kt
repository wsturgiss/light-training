package com.wsturgiss.training

/** `mm:ss`, or `h:mm:ss` from an hour. */
fun formatDuration(totalSeconds: Int): String {
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) {
        "%d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%d:%02d".format(minutes, seconds)
    }
}

fun formatDistance(value: Double): String =
    if (value == value.toLong().toDouble()) value.toLong().toString() else "%.2f".format(value)

/** `mm:ss` per unit; [distanceInUnit] is in the display unit, not always km. Null for no distance. */
fun formatPace(totalSeconds: Int, distanceInUnit: Double, unitLabel: String): String? {
    if (distanceInUnit <= 0.0) return null
    val secondsPerUnit = (totalSeconds / distanceInUnit).roundToLong()
    val minutes = secondsPerUnit / 60
    val seconds = secondsPerUnit % 60
    return "%d:%02d / %s".format(minutes, seconds, unitLabel)
}

private fun Double.roundToLong(): Long = kotlin.math.round(this).toLong()
