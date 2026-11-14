package com.thelightphone.training.heartrate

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

/** The longest window `/v1/workouts` accepts. */
const val WORKOUTS_MAX_WINDOW_SECONDS = 31 * 86400L

/**
 * `GET /v1/workouts` on whoop-poc. Blocking: call it off the main thread. The token is sent
 * only as the Authorization header and never logged.
 */
class WhoopPocClient(
    private val config: HeartRateConfig,
    private val connectTimeoutMs: Int = 3_000,
    private val readTimeoutMs: Int = 30_000,
) : PeriodSource {

    override suspend fun fetch(sinceUnix: Long, untilUnix: Long): FetchResult {
        val url = "${normalizeBaseUrl(config.baseUrl)}/v1/workouts?since=$sinceUnix&until=$untilUnix"
        val connection = try {
            URL(url).openConnection() as HttpURLConnection
        } catch (e: IOException) {
            return FetchResult.Failed("Bad address: ${config.baseUrl}")
        } catch (e: IllegalArgumentException) {
            return FetchResult.Failed("Bad address: ${config.baseUrl}")
        }
        return try {
            connection.connectTimeout = connectTimeoutMs
            connection.readTimeout = readTimeoutMs
            connection.setRequestProperty("Authorization", "Bearer ${config.token}")
            connection.setRequestProperty("Accept", "application/json")
            when (val code = connection.responseCode) {
                200 -> parseWorkouts(connection.inputStream.bufferedReader().use { it.readText() })
                401, 403 -> FetchResult.Unauthorized
                else -> FetchResult.Failed("whoop-poc answered $code")
            }
        } catch (e: IOException) {
            FetchResult.Unreachable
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
        HrPeriod(w.id, w.startUnix, w.endUnix, avg.roundToInt(), max.roundToInt(), w.zoneSec)
    }
    return FetchResult.Ok(periods, doc.newestUnix)
}
