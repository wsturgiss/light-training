package com.thelightphone.training.model

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Relation

@Entity(tableName = "muscle_groups")
internal data class MuscleGroupEntity(
    @PrimaryKey val id: String,
    val name: String,
)

@Entity(tableName = "exercises")
internal data class ExerciseEntity(
    @PrimaryKey val id: String,
    val name: String,
    @ColumnInfo(name = "primary_muscle_group_id") val primaryMuscleGroupId: String,
    /** Comma-joined muscle group ids; empty string when there are none. */
    @ColumnInfo(name = "secondary_muscle_group_ids") val secondaryMuscleGroupIds: String,
    /** Comma-joined [TrackedField] names; empty string when there are none. */
    @ColumnInfo(name = "tracked_fields", defaultValue = "''") val trackedFields: String = "",
)

@Entity(tableName = "workout_sessions")
internal data class WorkoutSessionEntity(
    @PrimaryKey val id: String,
    val name: String,
    /** ISO-8601 date string, e.g. "2024-01-31". */
    val date: String,
    /** Epoch millis, used to order same-day sessions by time; 0 for rows created before this
     * column existed. */
    @ColumnInfo(name = "created_at", defaultValue = "0") val createdAt: Long = 0,
    /** Epoch millis of the last edit to this session (or its exercises/sets). Drives which
     * backup window the session's exported file lands in -- see SessionExportStore. */
    @ColumnInfo(name = "updated_at", defaultValue = "0") val updatedAt: Long = 0,
    /** Epoch millis the user tapped "Complete workout"; null while the session is in progress. */
    @ColumnInfo(name = "completed_at") val completedAt: Long? = null,
    /** Epoch millis of the last successful coach-webhook delivery; null if never sent. */
    @ColumnInfo(name = "last_sent_at") val lastSentAt: Long? = null,
    /** The [updatedAt] that last successful delivery carried. The session has unsent edits
     * whenever this differs from [updatedAt] -- see CoachWebhookTrigger. */
    @ColumnInfo(name = "sent_updated_at") val sentUpdatedAt: Long? = null,
)

@Entity(tableName = "logged_exercises")
internal data class LoggedWeightExerciseEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "session_id") val sessionId: String,
    @ColumnInfo(name = "exercise_id") val exerciseId: String,
    @ColumnInfo(name = "order_index") val orderIndex: Int,
)

@Entity(tableName = "exercise_sets")
internal data class WeightSetEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "logged_exercise_id") val loggedWeightExerciseId: Long,
    @ColumnInfo(name = "order_index") val orderIndex: Int,
    val reps: Int,
    @ColumnInfo(name = "weight_kg") val weightKg: Double?,
    /** [SetStatus] name: LOGGED or SUGGESTED. Existing rows default to LOGGED. */
    @ColumnInfo(name = "status", defaultValue = "'LOGGED'") val status: String = SetStatus.LOGGED.name,
)

internal data class LoggedWeightExerciseWithSets(
    @Embedded val exercise: LoggedWeightExerciseEntity,
    @Relation(
        entity = WeightSetEntity::class,
        parentColumn = "id",
        entityColumn = "logged_exercise_id",
    )
    val sets: List<WeightSetEntity>,
)

@Entity(tableName = "interval_presets")
internal data class IntervalPresetEntity(
    @PrimaryKey val id: String,
    val name: String,
    @ColumnInfo(name = "work_seconds") val workSeconds: Int,
    @ColumnInfo(name = "rest_seconds") val restSeconds: Int,
    val rounds: Int,
)

/** A single logged cardio or interval session (steady-state or interval), independent of the
 * weight-training [WorkoutSessionEntity] graph. [durationSeconds] is user-entered and/or
 * filled in from the in-app timer -- see [TrainingRepository.insertCardioSession]. */
@Entity(tableName = "cardio_sessions")
internal data class CardioSessionEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "exercise_id") val exerciseId: String,
    /** ISO-8601 date string, e.g. "2024-01-31". */
    val date: String,
    @ColumnInfo(name = "duration_seconds") val durationSeconds: Int,
    @ColumnInfo(name = "distance_km") val distanceKm: Double?,
    val pace: String?,
    /** Epoch millis, used to order same-day sessions by time; 0 for rows created before this
     * column existed. */
    @ColumnInfo(name = "created_at", defaultValue = "0") val createdAt: Long = 0,
    /** Epoch millis of the last edit to this session. Drives which backup window the session's
     * exported file lands in -- see SessionExportStore. */
    @ColumnInfo(name = "updated_at", defaultValue = "0") val updatedAt: Long = 0,
    /** Epoch millis the session was logged as finished. Cardio is only ever saved once it's
     * done, so this is set on insert; null for rows from before the column existed. */
    @ColumnInfo(name = "completed_at") val completedAt: Long? = null,
    /** See [WorkoutSessionEntity.lastSentAt]. */
    @ColumnInfo(name = "last_sent_at") val lastSentAt: Long? = null,
    /** See [WorkoutSessionEntity.sentUpdatedAt]. */
    @ColumnInfo(name = "sent_updated_at") val sentUpdatedAt: Long? = null,
)

/** The columns the coach webhook needs to decide whether a session is due to be sent. */
internal data class DeliveryStateRow(
    val id: String,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    @ColumnInfo(name = "completed_at") val completedAt: Long?,
    @ColumnInfo(name = "sent_updated_at") val sentUpdatedAt: Long?,
    @ColumnInfo(name = "last_sent_at") val lastSentAt: Long?,
    /** session_heart_rate.updated_at; always null for strength sessions. */
    @ColumnInfo(name = "heart_rate_updated_at") val heartRateUpdatedAt: Long?,
)

/**
 * A session's heart rate, keyed by the session's id. Only cardio sessions get one today; the
 * key is any session id (workout and cardio ids are UUIDs and never collide). [status] is AUTO
 * or MANUAL for an attached summary (the remaining columns are then set), NO_DATA when the
 * source covered the session but recorded nothing (source, start and end set), or DECLINED when
 * the user said the session has none. See [SessionHeartRate].
 *
 * [updatedAt] is when the row last changed. The coach webhook treats it as an edit of the
 * session, so a change here re-sends the session (see CoachWebhookTrigger).
 */
@Entity(tableName = "session_heart_rate")
internal data class SessionHeartRateEntity(
    @PrimaryKey @ColumnInfo(name = "session_id") val sessionId: String,
    val status: String,
    val source: String?,
    @ColumnInfo(name = "source_id") val sourceId: String?,
    @ColumnInfo(name = "start_unix") val startUnix: Long?,
    @ColumnInfo(name = "end_unix") val endUnix: Long?,
    @ColumnInfo(name = "avg_bpm") val avgBpm: Int?,
    @ColumnInfo(name = "max_bpm") val maxBpm: Int?,
    /** Seconds per zone, "Z0=0,Z1=180,..." (see encodeZoneSeconds). */
    @ColumnInfo(name = "zone_seconds") val zoneSeconds: String?,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    @ColumnInfo(name = "peak_5s_bpm") val peak5sBpm: Int? = null,
)

internal data class WorkoutSessionWithExercises(
    @Embedded val session: WorkoutSessionEntity,
    @Relation(
        entity = LoggedWeightExerciseEntity::class,
        parentColumn = "id",
        entityColumn = "session_id",
    )
    val exercises: List<LoggedWeightExerciseWithSets>,
)
