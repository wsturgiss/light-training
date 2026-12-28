package com.wsturgiss.training.webhook

import com.wsturgiss.training.heartrate.SessionWindow
import com.wsturgiss.training.heartrate.isReadable
import com.wsturgiss.training.model.CardioSession
import com.wsturgiss.training.model.HEART_RATE_ZONES
import com.wsturgiss.training.model.SessionHeartRate
import com.wsturgiss.training.model.WorkoutSession
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * The body POSTed to the webhook: one session per request. Documented in tool/WEBHOOK.md.
 *
 * Receivers should upsert by [sessionId]. A session is sent again whenever it changes (including
 * when its heart rate arrives), and retries mean the same version can arrive more than once, so
 * a receiver that keeps the copy with the greatest [lastEditedAt] ends up with the latest version
 * whatever order requests land in. [deliveryType] says whether the receiver already accepted an
 * earlier version. Every timestamp is UTC ISO-8601 with exactly three fractional digits, so they
 * also sort correctly as plain strings.
 *
 * Bump [SCHEMA_VERSION] on any change a receiver could trip over: a field renamed, removed, or
 * changing type. New optional fields don't need a bump.
 */
@Serializable
internal data class SessionWebhookPayload(
    val schemaVersion: Int = SCHEMA_VERSION,
    val sessionId: String,
    val lastEditedAt: String,
    /** When the session was completed. Only completed sessions are sent, so it is always set;
     * kept nullable because schemaVersion 1 allows null. */
    val completedAt: String?,
    val session: SessionJson,
    /** "new" the first time the receiver gets this session, "update" once it has accepted an
     * earlier version. A retry of a send whose response was lost repeats the same value. */
    val deliveryType: String = DELIVERY_NEW,
    /** When the receiver last accepted this session; null for "new". */
    val previouslySentAt: String? = null,
    /** Cardio sessions only; null for strength. */
    val heartRate: WebhookHeartRateJson? = null,
) {
    companion object {
        const val SCHEMA_VERSION = 1
        const val DELIVERY_NEW = "new"
        const val DELIVERY_UPDATE = "update"

        private val json = Json {
            encodeDefaults = true
            // Absent and null mean the same thing to most receivers, but an explicit null is
            // unambiguous: "completedAt": null says in progress, not "older client".
            explicitNulls = true
            classDiscriminator = "kind"
        }

        fun forWorkout(session: WorkoutSession, previouslySentAt: Long? = null): SessionWebhookPayload = SessionWebhookPayload(
            sessionId = session.id,
            lastEditedAt = isoTimestamp(session.updatedAt),
            completedAt = session.completedAt?.let(::isoTimestamp),
            deliveryType = deliveryType(previouslySentAt),
            previouslySentAt = previouslySentAt?.let(::isoTimestamp),
            session = WeightsSessionJson(
                id = session.id,
                name = session.name,
                date = session.date.toString(),
                createdAt = isoTimestamp(session.createdAt),
                exercises = session.exercises.map { exercise ->
                    ExerciseJson(
                        exerciseId = exercise.exerciseId,
                        name = exercise.name,
                        muscleGroup = exercise.muscleGroup.name,
                        secondaryMuscleGroups = exercise.secondaryMuscleGroups.map { it.name },
                        sets = exercise.sets.map { set ->
                            SetJson(reps = set.reps, weightKg = set.weightKg, status = set.status.name)
                        },
                    )
                },
            ),
        )

        /**
         * [exerciseName] is resolved by the caller, as for the backup export, so the receiver
         * never has to look up an exercise id it can't resolve. [version] is the session's
         * version (sessionVersion), which is later than its `updatedAt` when
         * heart rate arrived after the last edit. [previouslySentAt] is when the receiver last
         * accepted the session, or null if it never has.
         */
        fun forCardio(
            session: CardioSession,
            exerciseName: String,
            heartRate: WebhookHeartRateJson,
            version: Long = session.updatedAt,
            previouslySentAt: Long? = null,
        ): SessionWebhookPayload = SessionWebhookPayload(
            sessionId = session.id,
            lastEditedAt = isoTimestamp(version),
            completedAt = session.completedAt?.let(::isoTimestamp),
            deliveryType = deliveryType(previouslySentAt),
            previouslySentAt = previouslySentAt?.let(::isoTimestamp),
            heartRate = heartRate,
            session = CardioSessionJson(
                id = session.id,
                exerciseId = session.exerciseId,
                exercise = exerciseName,
                date = session.date.toString(),
                createdAt = isoTimestamp(session.createdAt),
                durationSeconds = session.durationSeconds,
                distanceKm = session.distanceKm,
                pace = session.pace,
            ),
        )

        private fun deliveryType(previouslySentAt: Long?) = if (previouslySentAt == null) DELIVERY_NEW else DELIVERY_UPDATE

        fun encode(payload: SessionWebhookPayload): String = json.encodeToString(serializer(), payload)

        /**
         * Always three fractional digits, unlike [Instant.toString], which drops trailing zeros
         * and so makes ".1Z" sort after ".123Z". Rows from before `created_at` existed store 0,
         * which comes out as the epoch rather than null: the field is always present.
         */
        private val timestampFormat: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC)

        fun isoTimestamp(epochMillis: Long): String = timestampFormat.format(Instant.ofEpochMilli(epochMillis))
    }
}

/** The session itself. Serialized with a `kind` field: `"weights"` or `"cardio"`. */
@Serializable
internal sealed interface SessionJson

@Serializable
@SerialName("weights")
internal data class WeightsSessionJson(
    val id: String,
    val name: String,
    /** The day the session is logged against, e.g. "2026-10-24" -- local date, no time zone. */
    val date: String,
    val createdAt: String,
    val exercises: List<ExerciseJson>,
) : SessionJson

@Serializable
internal data class ExerciseJson(
    val exerciseId: String,
    val name: String,
    val muscleGroup: String,
    val secondaryMuscleGroups: List<String>,
    /**
     * Every set, in order, labelled by [SetJson.status]. Completing a workout drops its
     * SUGGESTED sets, so a sent session normally has LOGGED sets only.
     */
    val sets: List<SetJson>,
)

@Serializable
internal data class SetJson(
    val reps: Int,
    /** Null for a bodyweight set. Always kilograms, whatever the user's display unit. */
    val weightKg: Double?,
    /** "LOGGED" or "SUGGESTED". */
    val status: String,
)

@Serializable
@SerialName("cardio")
internal data class CardioSessionJson(
    val id: String,
    val exerciseId: String,
    val exercise: String,
    val date: String,
    val createdAt: String,
    val durationSeconds: Int,
    /** Always kilometres, whatever the user's display unit. */
    val distanceKm: Double?,
    val pace: String?,
) : SessionJson

/**
 * A cardio session's heart rate, as the receiver sees it. Every field is always present; the
 * ones that don't apply to [status] are null. See tool/WEBHOOK.md, "Heart rate".
 */
@Serializable
internal data class WebhookHeartRateJson(
    /** [STATUS_ATTACHED], [STATUS_PENDING], [STATUS_NONE], [STATUS_DECLINED] or [STATUS_UNAVAILABLE]. */
    val status: String,
    /** False only for [STATUS_PENDING]: an update with the heart rate will follow. */
    val final: Boolean,
    /** The source held data past the session's end when the values were read, so a later sync
     * can't change them. True for [STATUS_ATTACHED] and [STATUS_NONE]. */
    val covered: Boolean,
    /** The source's own name, e.g. "whoop-poc"; for [STATUS_PENDING], the source being waited on
     * (null until it has answered once). */
    val source: String?,
    /** The source's id for the period; null for heart rate read from `/v1/hr/range`. */
    val sourceId: String?,
    /** "auto" or "manual", for [STATUS_ATTACHED]. */
    val matched: String?,
    /** The span the numbers cover (for [STATUS_PENDING], the span that will be read). */
    val windowStart: String?,
    val windowEnd: String?,
    /** Mean heart rate over the window. */
    val avgBpm: Int?,
    /** Highest heart rate over the window (whoop-poc: highest 1-minute mean). */
    val maxBpm: Int?,
    /** Highest 5-second average of the per-second readings. */
    val peak5sBpm: Int?,
    /** Seconds per zone, every key "Z0" (below Z1) to "Z5" present. */
    val zoneSeconds: Map<String, Int>?,
    /** When the heart rate was last attached, changed or decided. */
    val updatedAt: String?,
) {
    companion object {
        const val STATUS_ATTACHED = "attached"
        const val STATUS_PENDING = "pending"
        const val STATUS_NONE = "none"
        const val STATUS_DECLINED = "declined"
        const val STATUS_UNAVAILABLE = "unavailable"

        /**
         * [heartRate] and [updatedAt] are the session's stored heart rate and when it changed,
         * or null if none has been decided. A session with none is [STATUS_PENDING] while a
         * source that serves stored heart rate is set up ([sourceConfigured]) and the session has
         * a [window] to read, since auto-match keeps trying it; otherwise [STATUS_UNAVAILABLE].
         * [pendingSource] is the source's last known name.
         */
        fun from(
            heartRate: SessionHeartRate?,
            updatedAt: Long?,
            window: SessionWindow?,
            sourceConfigured: Boolean,
            pendingSource: String? = null,
        ): WebhookHeartRateJson {
            val changed = updatedAt?.let(SessionWebhookPayload::isoTimestamp)
            return when (heartRate) {
                is SessionHeartRate.Attached -> {
                    val s = heartRate.summary
                    WebhookHeartRateJson(
                        status = STATUS_ATTACHED, final = true, covered = true,
                        source = s.source, sourceId = s.sourceId, matched = if (heartRate.auto) "auto" else "manual",
                        windowStart = unixIso(s.startUnix), windowEnd = unixIso(s.endUnix),
                        avgBpm = s.avgBpm, maxBpm = s.maxBpm, peak5sBpm = s.peak5sBpm,
                        zoneSeconds = allZones(s.zoneSeconds), updatedAt = changed,
                    )
                }
                is SessionHeartRate.NoData -> empty(STATUS_NONE, final = true, covered = true).copy(
                    source = heartRate.source,
                    windowStart = unixIso(heartRate.startUnix), windowEnd = unixIso(heartRate.endUnix),
                    updatedAt = changed,
                )
                SessionHeartRate.Declined -> empty(STATUS_DECLINED, final = true, covered = false).copy(updatedAt = changed)
                null -> if (sourceConfigured && window != null && isReadable(window)) {
                    empty(STATUS_PENDING, final = false, covered = false).copy(
                        source = pendingSource,
                        windowStart = unixIso(window.startUnix), windowEnd = unixIso(window.endUnix),
                    )
                } else {
                    empty(STATUS_UNAVAILABLE, final = true, covered = false)
                }
            }
        }

        private fun empty(status: String, final: Boolean, covered: Boolean) = WebhookHeartRateJson(
            status = status, final = final, covered = covered, source = null, sourceId = null, matched = null,
            windowStart = null, windowEnd = null, avgBpm = null, maxBpm = null, peak5sBpm = null,
            zoneSeconds = null, updatedAt = null,
        )

        private fun unixIso(unix: Long) = SessionWebhookPayload.isoTimestamp(unix * 1000)

        private fun allZones(zones: Map<String, Int>): Map<String, Int> =
            HEART_RATE_ZONES.map { it.first }.sorted().associateWith { zones[it] ?: 0 }
    }
}
