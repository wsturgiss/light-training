package com.thelightphone.training.heartrate

import com.thelightphone.training.model.HEART_RATE_ZONES
import com.thelightphone.training.model.HeartRateSummary
import com.thelightphone.training.model.SessionHeartRate
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val timeFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
private val dayFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE MMM d")

/** The session screens' one-line heart-rate value. */
fun heartRateLine(heartRate: SessionHeartRate?): String = when (heartRate) {
    null -> "Not matched yet"
    SessionHeartRate.Declined -> "None"
    is SessionHeartRate.NoData -> "None recorded"
    is SessionHeartRate.Attached -> "avg ${heartRate.summary.avgBpm} · max ${heartRate.summary.maxBpm} bpm"
}

/** "07:33–07:43 (10 min)" in [zone]. */
fun timeSpan(startUnix: Long, endUnix: Long, zone: ZoneId): String =
    "${clockSpan(startUnix, endUnix, zone)} (${minutes(endUnix - startUnix)})"

/** "07:33–07:43" in [zone]. */
fun clockSpan(startUnix: Long, endUnix: Long, zone: ZoneId): String =
    "${clockTime(startUnix, zone)}–${clockTime(endUnix, zone)}"

/** "07:33" in [zone]. */
fun clockTime(unix: Long, zone: ZoneId): String = Instant.ofEpochSecond(unix).atZone(zone).format(timeFormat)

/** "30 min · avg 110 bpm", the attached view's headline. */
fun durationAverageLine(summary: HeartRateSummary): String =
    "${minutes(summary.durationSeconds)} · avg ${summary.avgBpm} bpm"

/** "Thu Nov 13 · 07:33–07:43 (10 min)", a picker row's title. */
fun periodTitle(period: HrPeriod, zone: ZoneId): String =
    "${Instant.ofEpochSecond(period.startUnix).atZone(zone).format(dayFormat)} · ${timeSpan(period.startUnix, period.endUnix, zone)}"

/** "avg 140 · max 156 bpm", a picker row's detail. */
fun periodDetail(period: HrPeriod): String = "avg ${period.avgBpm} · max ${period.maxBpm} bpm"

/** One line per zone with time in it, highest first: "Z4 hard · 4 min". Seconds are rounded to
 * whole minutes; under a minute shows as "<1 min". */
fun zoneLines(summary: HeartRateSummary): List<String> =
    HEART_RATE_ZONES.mapNotNull { (key, name) ->
        val seconds = summary.zoneSeconds[key] ?: 0
        if (seconds <= 0) null else "$key $name · ${minutes(seconds.toLong())}"
    }

/** Where the summary came from: "Whoop via whoop-poc · 2026-11-13-0733 · matched automatically". */
fun sourceLine(heartRate: SessionHeartRate.Attached): String {
    val s = heartRate.summary
    val name = if (s.source == WHOOP_POC_SOURCE) "Whoop via whoop-poc" else s.source
    val how = if (heartRate.auto) "matched automatically" else "picked by hand"
    return listOfNotNull(name, s.sourceId, how).joinToString(" · ")
}

private fun minutes(seconds: Long): String =
    if (seconds in 1..29) "<1 min" else "${(seconds + 30) / 60} min"
