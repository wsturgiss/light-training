package com.thelightphone.training.heartrate

import com.thelightphone.training.model.HeartRateSummary
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.roundToInt

/** Where whoop-poc's API is and the bearer token it wants (whoop-poc API.md, "LAN mode"). */
data class HeartRateConfig(val baseUrl: String, val token: String)

/** What a fetch of the source's periods came back with. */
sealed interface FetchResult {
    /** [newestUnix]: the newest data the source holds (whoop-poc: the newest frame in whoop.db). */
    data class Ok(val periods: List<HrPeriod>, val newestUnix: Long?) : FetchResult

    /** Nothing answered: off home Wi-Fi, laptop asleep, or the API not running. Try later. */
    data object Unreachable : FetchResult

    /** The API answered 401/403: the token is wrong, or the API isn't in LAN mode. */
    data object Unauthorized : FetchResult

    data class Failed(val message: String) : FetchResult
}

/** Something that lists HR periods for a window; [WhoopPocClient] in the app, a fake in tests. */
fun interface PeriodSource {
    suspend fun fetch(sinceUnix: Long, untilUnix: Long): FetchResult
}

/** What a read of one window's heart rate came back with. */
sealed interface WindowResult {
    /**
     * [covered]: the source holds data past the window's end, so a later sync won't change the
     * answer. [summary] is null when nothing worn was recorded in the window.
     */
    data class Ok(val summary: HeartRateSummary?, val covered: Boolean) : WindowResult

    /** The fetch failed; see [FetchResult] for what each failure means. */
    data class Failed(val result: FetchResult) : WindowResult
}

/** Heart rate over exactly one session's window, whatever measures it: [WhoopPocClient] (whoop-poc's
 * `/v1/hr`) today, a direct Bluetooth strap later, a fake in tests. */
fun interface WindowHeartRateSource {
    /** The name stored in [HeartRateSummary.source]. */
    val name: String get() = WHOOP_POC_SOURCE

    suspend fun heartRate(window: SessionWindow): WindowResult
}

/** The longest window `/v1/workouts` accepts. */
const val WORKOUTS_MAX_WINDOW_SECONDS = 31 * 86400L

/** The longest window `/v1/hr` accepts. */
const val HR_WINDOW_MAX_SECONDS = 24 * 3600L

/**
 * whoop-poc's API: `GET /v1/workouts` ([fetch], the picker's periods), `GET /v1/hr`
 * ([heartRate], one session's window, for auto-match) and `GET /v1/report` ([series], the
 * attached view's graph). Blocking: call it off the main thread.
 * The token is sent only as the Authorization header and never logged.
 */
class WhoopPocClient(
    private val config: HeartRateConfig,
    private val connectTimeoutMs: Int = 3_000,
    private val readTimeoutMs: Int = 30_000,
) : PeriodSource, WindowHeartRateSource {

    override suspend fun fetch(sinceUnix: Long, untilUnix: Long): FetchResult =
        get("/v1/workouts?since=$sinceUnix&until=$untilUnix", ::parseWorkouts) { it }

    /** A window longer than [HR_WINDOW_MAX_SECONDS] is read from its start for that long. */
    override suspend fun heartRate(window: SessionWindow): WindowResult {
        val until = minOf(window.endUnix, window.startUnix + HR_WINDOW_MAX_SECONDS)
        return get(
            "/v1/hr?since=${window.startUnix}&until=$until",
            parse = { parseHrWindow(it, window.startUnix, until) },
            failed = { WindowResult.Failed(it) },
        )
    }

    /**
     * Every worn minute's mean heart rate in [startUnix, endUnix), from `/v1/report?series=minute`
     * (whose window ends now). [SeriesResult.TooOld] without a request when [startUnix] is out of
     * the report's reach.
     */
    suspend fun series(startUnix: Long, endUnix: Long, nowUnix: Long = System.currentTimeMillis() / 1000): SeriesResult {
        val hours = reportHours(startUnix, nowUnix) ?: return SeriesResult.TooOld
        return get(
            "/v1/report?hours=$hours&series=minute",
            parse = { body ->
                when (val r = parseReportSeries(body)) {
                    is SeriesResult.Ok -> SeriesResult.Ok(pointsInWindow(r.points, startUnix, endUnix))
                    else -> r
                }
            },
            failed = { SeriesResult.Failed(it) },
        )
    }

    /** GETs [pathAndQuery]; a 200 body goes to [parse], anything else to [failed]. */
    private fun <T> get(pathAndQuery: String, parse: (String) -> T, failed: (FetchResult) -> T): T {
        val url = "${normalizeBaseUrl(config.baseUrl)}$pathAndQuery"
        val connection = try {
            URL(url).openConnection() as HttpURLConnection
        } catch (e: IOException) {
            return failed(FetchResult.Failed("Bad address: ${config.baseUrl}"))
        } catch (e: IllegalArgumentException) {
            return failed(FetchResult.Failed("Bad address: ${config.baseUrl}"))
        }
        return try {
            connection.connectTimeout = connectTimeoutMs
            connection.readTimeout = readTimeoutMs
            connection.setRequestProperty("Authorization", "Bearer ${config.token}")
            connection.setRequestProperty("Accept", "application/json")
            when (val code = connection.responseCode) {
                200 -> parse(connection.inputStream.bufferedReader().use { it.readText() })
                401, 403 -> failed(FetchResult.Unauthorized)
                else -> failed(FetchResult.Failed("whoop-poc answered $code"))
            }
        } catch (e: IOException) {
            failed(FetchResult.Unreachable)
        } finally {
            connection.disconnect()
        }
    }
}

/**
 * "192.168.1.20:8787", "http://192.168.1.20:8787/" and ".../v1" all mean the same API root,
 * `http://192.168.1.20:8787`. No port means whoop-poc's default, 8787.
 */
fun normalizeBaseUrl(raw: String): String {
    var url = raw.trim().trimEnd('/')
    if (!url.contains("://")) url = "http://$url"
    if (url.endsWith("/v1")) url = url.removeSuffix("/v1")
    val authority = url.substringAfter("://").substringBefore('/')
    if (!authority.contains(':')) {
        val scheme = url.substringBefore("://")
        url = "$scheme://$authority:8787" + url.substringAfter("://").removePrefix(authority)
    }
    return url
}

private val json = Json { ignoreUnknownKeys = true }

@Serializable
private data class WorkoutsDocument(
    val schema: String,
    @SerialName("newest_unix") val newestUnix: Long? = null,
    val workouts: List<WorkoutJson> = emptyList(),
)

@Serializable
private data class WorkoutJson(
    val id: String,
    @SerialName("start_unix") val startUnix: Long,
    @SerialName("end_unix") val endUnix: Long,
    @SerialName("avg_hr") val avgHr: Double? = null,
    @SerialName("max_hr") val maxHr: Double? = null,
    @SerialName("zone_sec") val zoneSec: Map<String, Int> = emptyMap(),
    @SerialName("peak_hr_5s") val peakHr5s: Double? = null,
)

/** Parses a `whoop-poc/workouts@1` document. Rows without avg/max HR are dropped. */
fun parseWorkouts(body: String): FetchResult {
    val doc = try {
        json.decodeFromString<WorkoutsDocument>(body)
    } catch (e: IllegalArgumentException) {
        return FetchResult.Failed("whoop-poc sent something unexpected")
    }
    if (!doc.schema.startsWith("whoop-poc/workouts@")) {
        return FetchResult.Failed("whoop-poc sent ${doc.schema}, not workouts")
    }
    val periods = doc.workouts.mapNotNull { w ->
        val avg = w.avgHr ?: return@mapNotNull null
        val max = w.maxHr ?: return@mapNotNull null
        HrPeriod(w.id, w.startUnix, w.endUnix, avg.roundToInt(), max.roundToInt(), w.zoneSec, w.peakHr5s?.roundToInt())
    }
    return FetchResult.Ok(periods, doc.newestUnix)
}

@Serializable
private data class HrWindowDocument(
    val schema: String,
    val covered: Boolean = false,
    val hr: HrWindowJson? = null,
)

@Serializable
private data class HrWindowJson(
    val stats: HrStatsJson? = null,
    @SerialName("peak_hr_5s") val peakHr5s: Double? = null,
    @SerialName("zone_sec") val zoneSec: Map<String, Int> = emptyMap(),
)

@Serializable
private data class HrStatsJson(val avg: Double? = null, val max: Double? = null)

/**
 * Parses a `whoop-poc/hr-window@1` document for [sinceUnix, untilUnix]. No stats (or no avg/max)
 * means nothing worn was recorded: [WindowResult.Ok] with a null summary.
 */
fun parseHrWindow(body: String, sinceUnix: Long, untilUnix: Long): WindowResult {
    val doc = try {
        json.decodeFromString<HrWindowDocument>(body)
    } catch (e: IllegalArgumentException) {
        return WindowResult.Failed(FetchResult.Failed("whoop-poc sent something unexpected"))
    }
    if (!doc.schema.startsWith("whoop-poc/hr-window@")) {
        return WindowResult.Failed(FetchResult.Failed("whoop-poc sent ${doc.schema}, not hr-window"))
    }
    val stats = doc.hr?.stats
    val avg = stats?.avg
    val max = stats?.max
    val summary = if (avg == null || max == null) {
        null
    } else {
        HeartRateSummary(
            source = WHOOP_POC_SOURCE,
            sourceId = null,
            startUnix = sinceUnix,
            endUnix = untilUnix,
            avgBpm = avg.roundToInt(),
            maxBpm = max.roundToInt(),
            zoneSeconds = doc.hr.zoneSec,
            peak5sBpm = doc.hr.peakHr5s?.roundToInt(),
        )
    }
    return WindowResult.Ok(summary, doc.covered)
}
