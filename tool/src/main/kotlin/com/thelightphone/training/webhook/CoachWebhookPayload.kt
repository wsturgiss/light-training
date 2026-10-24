package com.thelightphone.training.webhook

import com.thelightphone.training.model.CardioSession
import com.thelightphone.training.model.WorkoutSession
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * The body POSTed to the coach webhook: one session per request.
 *
 * Receivers should upsert by [sessionId]. A session is sent again whenever it changes, and
 * retries mean the same version can arrive more than once, so a receiver that keeps the copy
 * with the greatest [lastEditedAt] ends up with the latest version whatever order requests land
 * in. Every timestamp is UTC ISO-8601 with exactly three fractional digits, so they also sort
 * correctly as plain strings.
 *
 * Bump [SCHEMA_VERSION] on any change a receiver could trip over: a field renamed, removed, or
 * changing type. New optional fields don't need a bump.
 */
@Serializable
internal data class CoachWebhookPayload(
    val schemaVersion: Int = SCHEMA_VERSION,
    val sessionId: String,
    val lastEditedAt: String,
    /** Null while a strength session is still in progress -- i.e. it went out through the idle
     * fallback rather than the "Complete workout" button. */
    val completedAt: String?,
    val session: SessionJson,
) {
    companion object {
        const val SCHEMA_VERSION = 1

        private val json = Json {
            encodeDefaults = true
            // Absent and null mean the same thing to most receivers, but an explicit null is
            // unambiguous: "completedAt": null says in progress, not "older client".
            explicitNulls = true
            classDiscriminator = "kind"
        }

        fun forWorkout(session: WorkoutSession): CoachWebhookPayload = CoachWebhookPayload(
            sessionId = session.id,
            lastEditedAt = isoTimestamp(session.updatedAt),
            completedAt = session.completedAt?.let(::isoTimestamp),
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

        /** [exerciseName] is resolved by the caller, as for the backup export, so the receiver
         * never has to look up an exercise id it can't resolve. */
        fun forCardio(session: CardioSession, exerciseName: String): CoachWebhookPayload = CoachWebhookPayload(
            sessionId = session.id,
            lastEditedAt = isoTimestamp(session.updatedAt),
            completedAt = session.completedAt?.let(::isoTimestamp),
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

        fun encode(payload: CoachWebhookPayload): String = json.encodeToString(serializer(), payload)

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
     * Every set, in order. Unlike the backup export this includes SUGGESTED sets (templates
     * copied from an earlier workout, not yet done), labelled by [SetJson.status], because a
     * coach reviewing an unfinished session wants to see what was planned as well as done.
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
