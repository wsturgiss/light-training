package com.wsturgiss.training.model

import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [
        MuscleGroupEntity::class,
        ExerciseEntity::class,
        WorkoutSessionEntity::class,
        LoggedWeightExerciseEntity::class,
        WeightSetEntity::class,
        IntervalPresetEntity::class,
        CardioSessionEntity::class,
        SessionHeartRateEntity::class,
    ],
    // 1 -> 2: last_sent_at and sent_updated_at on both session tables (webhook delivery state),
    // and the session_heart_rate table. Additive only: the new columns are nullable with no
    // default, so existing rows read as "never sent", and the webhook's activeSince cutoff is
    // what stops it sending old history.
    version = 2,
    autoMigrations = [AutoMigration(from = 1, to = 2)],
    // Auto-migrations only (buildDatabase() takes no Migration objects); commit the schema
    // snapshot in src/main/assets/schemas with every bump. See tool/PERSISTENCE.md.
    exportSchema = true,
)
abstract class TrainingDatabase : RoomDatabase() {
    internal abstract fun muscleGroupDao(): MuscleGroupDao
    internal abstract fun exerciseDao(): ExerciseDao
    internal abstract fun workoutSessionDao(): WorkoutSessionDao
    internal abstract fun intervalPresetDao(): IntervalPresetDao
    internal abstract fun cardioSessionDao(): CardioSessionDao
    internal abstract fun sessionHeartRateDao(): SessionHeartRateDao
}
