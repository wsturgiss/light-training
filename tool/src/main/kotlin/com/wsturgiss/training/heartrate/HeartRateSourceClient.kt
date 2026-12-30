package com.wsturgiss.training.heartrate

import com.wsturgiss.training.model.HeartRateSummary
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.roundToInt

/** Where the heart-rate source's API is, and its bearer token (null or blank: none sent). */
data class HeartRateConfig(val baseUrl: String, val token: String?)

/** Why a request to the heart-rate source didn't return a reading. */
sealed interface SourceFailure {
    /** Nothing answered: off the source's network, the source asleep, or not running. Try later. */
    data object Unreachable : SourceFailure

    /** The source answered 401/403: the token is wrong or missing. */
    data object Unauthorized : SourceFailure

    /** The source answered 404: it doesn't serve this endpoint (for `/v1/hr/range`, a live-only source). */
    data object NotSupported : SourceFailure

    data class Failed(val message: String) : SourceFailure
}

/** What a read of one window's heart rate came back with. */
sealed interface WindowResult {
    /**
     * [source] is the source's own name. [covered]: the source holds everything up to the
     * window's end, so a later sync won't change the answer. [summary] is null when nothing was
     * recorded in the window. [samples] are the readings for a graph, oldest first; often empty.
     */
    data class Ok(
        val source: String,
        val summary: HeartRateSummary?,
        val covered: Boolean,
        val samples: List<HrPoint> = emptyList(),
    ) : WindowResult

    data class Failed(val failure: SourceFailure) : WindowResult
}

/** Heart rate over exactly one session's window: [HeartRateSourceClient] in the app, a fake in tests. */
fun interface WindowHeartRateSource {
    suspend fun heartRate(window: SessionWindow): WindowResult
}

/** What a read of the live heart rate came back with. */
sealed interface LiveResult {
    /** [bpm] and [unix] are null when the source has no current live reading. */
    data class Reading(val source: String, val bpm: Int?, val unix: Long?) : LiveResult

    data class Failed(val failure: SourceFailure) : LiveResult
}

/** The latest live heart rate: [HeartRateSourceClient] today, a Bluetooth strap later, a fake in tests. */
fun interface LiveHeartRateSource {
    suspend fun live(): LiveResult
}

/** The longest window `/v1/hr/range` accepts. */
const val HR_WINDOW_MAX_SECONDS = 24 * 3600L

const val LIVE_SCHEMA = "light-hr/live@1"
const val RANGE_SCHEMA = "light-hr/range@1"

/**
 * A heart-rate source serving the light-hr contract (tool/HEART_RATE.md): `GET /v1/hr/live`
 * ([live]) and `GET /v1/hr/range` ([heartRate]). Blocking: call it off the main thread.
 * The token is sent only as the Authorization header and never logged.
 */
class HeartRateSourceClient(
    private val config: HeartRateConfig,
    private val connectTimeoutMs: Int = 3_000,
    private val readTimeoutMs: Int = 30_000,
) : WindowHeartRateSource, LiveHeartRateSource {

    override suspend fun live(): LiveResult =
        get("/v1/hr/live", ::parseLive) { LiveResult.Failed(it) }

    /** A window longer than [HR_WINDOW_MAX_SECONDS] is read from its start for that long. */
    override suspend fun heartRate(window: SessionWindow): WindowResult {
        val until = minOf(window.endUnix, window.startUnix + HR_WINDOW_MAX_SECONDS)
        return get(
            "/v1/hr/range?since=${window.startUnix}&until=$until",
            parse = { parseRange(it, window.startUnix, until) },
            failed = { WindowResult.Failed(it) },
        )
    }

    /** GETs [pathAndQuery]; a 200 body goes to [parse], anything else to [failed]. */
    private fun <T> get(pathAndQuery: String, parse: (String) -> T, failed: (SourceFailure) -> T): T {
        val url = "${normalizeBaseUrl(config.baseUrl)}$pathAndQuery"
        val connection = try {
            URL(url).openConnection() as HttpURLConnection
        } catch (e: IOException) {
            return failed(SourceFailure.Failed("Bad address: ${config.baseUrl}"))
        } catch (e: IllegalArgumentException) {
            return failed(SourceFailure.Failed("Bad address: ${config.baseUrl}"))
        }
        return try {
            connection.connectTimeout = connectTimeoutMs
            connection.readTimeout = readTimeoutMs
            if (!config.token.isNullOrBlank()) {
                connection.setRequestProperty("Authorization", "Bearer ${config.token}")
            }
            connection.setRequestProperty("Accept", "application/json")
            when (val code = connection.responseCode) {
                200 -> parse(connection.inputStream.bufferedReader().use { it.readText() })
                401, 403 -> failed(SourceFailure.Unauthorized)
                404 -> failed(SourceFailure.NotSupported)
                else -> failed(SourceFailure.Failed(errorMessage(code, connection)))
            }
        } catch (e: IOException) {
            failed(SourceFailure.Unreachable)
        } finally {
            connection.disconnect()
        }
    }

    /** "The source answered 400: since must be before until", using the contract's `{"error": ...}` body when there is one. */
    private fun errorMessage(code: Int, connection: HttpURLConnection): String {
        val body = try {
            connection.errorStream?.bufferedReader()?.use { it.readText() }
        } catch (e: IOException) {
            null
        }
        val error = body?.let { runCatching { json.decodeFromString<ErrorDocument>(it).error }.getOrNull() }
        return if (error.isNullOrBlank()) "The source answered $code" else "The source answered $code: ${error.take(120)}"
    }
}

/**
 * "192.168.1.20:8787", "http://192.168.1.20:8787/" and ".../v1" all mean the same API root,
 * `http://192.168.1.20:8787`. No scheme means http.
 */
fun normalizeBaseUrl(raw: String): String {
    var url = raw.trim().trimEnd('/')
    if (!url.contains("://")) url = "http://$url"
    if (url.endsWith("/v1")) url = url.removeSuffix("/v1")
    return url
}

private val json = Json { ignoreUnknownKeys = true }

@Serializable
private data class ErrorDocument(val error: String? = null)

@Serializable
private data class LiveDocument(
    val schema: String,
    val source: String = UNKNOWN_SOURCE,
    val bpm: Double? = null,
    val unix: Long? = null,
)

/** Parses a `light-hr/live@1` document. A reading needs both bpm and its time; otherwise there is none. */
fun parseLive(body: String): LiveResult {
    val doc = try {
        json.decodeFromString<LiveDocument>(body)
    } catch (e: IllegalArgumentException) {
        return LiveResult.Failed(SourceFailure.Failed("The source sent something unexpected"))
    }
    if (doc.schema != LIVE_SCHEMA) {
        return LiveResult.Failed(SourceFailure.Failed("The source sent ${doc.schema}, not $LIVE_SCHEMA"))
    }
    val bpm = doc.bpm?.roundToInt()?.takeIf { it > 0 }
    return if (bpm == null || doc.unix == null) {
        LiveResult.Reading(doc.source, null, null)
    } else {
        LiveResult.Reading(doc.source, bpm, doc.unix)
    }
}

@Serializable
private data class RangeDocument(
    val schema: String,
    val source: String = UNKNOWN_SOURCE,
    val covered: Boolean = false,
    val hr: HrWindowJson? = null,
    val samples: JsonElement? = null,
)

@Serializable
private data class HrWindowJson(
    val stats: HrStatsJson? = null,
    @SerialName("peak_hr_5s") val peakHr5s: Double? = null,
    @SerialName("zone_sec") val zoneSec: Map<String, Int>? = null,
)

@Serializable
private data class HrStatsJson(val avg: Double? = null, val max: Double? = null)

/**
 * Parses a `light-hr/range@1` document for [sinceUnix, untilUnix). No stats (or no avg/max)
 * means nothing was recorded: [WindowResult.Ok] with a null summary.
 */
fun parseRange(body: String, sinceUnix: Long, untilUnix: Long): WindowResult {
    val doc = try {
        json.decodeFromString<RangeDocument>(body)
    } catch (e: IllegalArgumentException) {
        return WindowResult.Failed(SourceFailure.Failed("The source sent something unexpected"))
    }
    if (doc.schema != RANGE_SCHEMA) {
        return WindowResult.Failed(SourceFailure.Failed("The source sent ${doc.schema}, not $RANGE_SCHEMA"))
    }
    val stats = doc.hr?.stats
    val avg = stats?.avg
    val max = stats?.max
    val summary = if (avg == null || max == null) {
        null
    } else {
        HeartRateSummary(
            source = doc.source,
            sourceId = null,
            startUnix = sinceUnix,
            endUnix = untilUnix,
            avgBpm = avg.roundToInt(),
            maxBpm = max.roundToInt(),
            zoneSeconds = doc.hr.zoneSec.orEmpty(),
            peak5sBpm = doc.hr.peakHr5s?.roundToInt(),
        )
    }
    return WindowResult.Ok(doc.source, summary, doc.covered, pointsInWindow(parseSamples(doc.samples), sinceUnix, untilUnix))
}

/** `[[unix, bpm], ...]`, oldest first; malformed entries are skipped. */
internal fun parseSamples(samples: JsonElement?): List<HrPoint> =
    (samples as? JsonArray).orEmpty().mapNotNull { entry ->
        val pair = entry as? JsonArray ?: return@mapNotNull null
        if (pair.size < 2) return@mapNotNull null
        val unix = (pair[0] as? JsonPrimitive)?.longOrNull ?: return@mapNotNull null
        val bpm = (pair[1] as? JsonPrimitive)?.doubleOrNull ?: return@mapNotNull null
        HrPoint(unix, bpm)
    }.sortedBy { it.unix }

/** Stored as the source's name when a document leaves `source` out. */
const val UNKNOWN_SOURCE = "unknown"
