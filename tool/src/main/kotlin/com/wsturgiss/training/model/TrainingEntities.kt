package com.wsturgiss.training.model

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
    /** Comma-joined ids. */
    @ColumnInfo(name = "secondary_muscle_group_ids") val secondaryMuscleGroupIds: String,
    /** Comma-joined [TrackedField] names. */
    @ColumnInfo(name = "tracked_fields", defaultValue = "''") val trackedFields: String = "",
)

@Entity(tableName = "workout_sessions")
internal data class WorkoutSessionEntity(
    @PrimaryKey val id: String,
    val name: String,
    /** ISO-8601, e.g. "2024-01-31". */
    val date: String,
    @ColumnInfo(name = "created_at", defaultValue = "0") val createdAt: Long = 0,
    @ColumnInfo(name = "updated_at", defaultValue = "0") val updatedAt: Long = 0,
    @ColumnInfo(name = "completed_at") val completedAt: Long? = null,
    /** Epoch millis of the last successful webhook delivery; null if never sent. */
    @ColumnInfo(name = "last_sent_at") val lastSentAt: Long? = null,
    /** The version that last successful delivery carried. The session has unsent changes
     * whenever this differs from its current version; see SessionWebhookTrigger. */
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
    /** [SetStatus] name. */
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

@Entity(tableName = "cardio_sessions")
internal data class CardioSessionEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "exercise_id") val exerciseId: String,
    /** ISO-8601, e.g. "2024-01-31". */
    val date: String,
    @ColumnInfo(name = "duration_seconds") val durationSeconds: Int,
    @ColumnInfo(name = "distance_km") val distanceKm: Double?,
    val pace: String?,
    @ColumnInfo(name = "created_at", defaultValue = "0") val createdAt: Long = 0,
    @ColumnInfo(name = "updated_at", defaultValue = "0") val updatedAt: Long = 0,
    @ColumnInfo(name = "completed_at") val completedAt: Long? = null,
    /** Epoch millis of the last successful webhook delivery; null if never sent. */
    @ColumnInfo(name = "last_sent_at") val lastSentAt: Long? = null,
    /** The version that last successful delivery carried. The session has unsent changes
     * whenever this differs from its current version; see SessionWebhookTrigger. */
    @ColumnInfo(name = "sent_updated_at") val sentUpdatedAt: Long? = null,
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

/** The columns the webhook needs to decide whether a session is due to be sent. */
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
 * A session's heart rate, keyed by the session's id. Only cardio sessions get one. [status] is
 * AUTO or MANUAL (attached), NO_DATA (the source recorded nothing), or DECLINED (the user said
 * the session has none); see [SessionHeartRate]. [updatedAt] is when the row last changed; the
 * webhook treats it as a new version of the session.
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
