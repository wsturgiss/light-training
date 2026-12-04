package com.wsturgiss.training.model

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
    ],
    // Version 1 of com.wsturgiss.training. The tool ID changed for the 0.3.0 library release,
    // so every install starts with an empty database; there is nothing to migrate from. (The
    // com.thelightphone.training builds were on Room 13, with the coach webhook and heart rate
    // tables; that history is on feat/hr-webhook.)
    version = 1,
    // Writes a JSON snapshot of this schema to src/main/assets/schemas/ on every build (see
    // room.schemaLocation in build.gradle.kts). Commit it with every version bump.
    //
    // Schema changes must use Room auto-migrations, declared here as
    //   autoMigrations = [AutoMigration(from = 1, to = 2, spec = ...)]
    // Hand-written Migration objects are not an option: they have to be passed to the database
    // builder, and the SDK's buildDatabase() does not accept them
    // (https://github.com/lightphone/light-sdk/issues/227). Arbitrary SQL can still run in an
    // AutoMigrationSpec's onPostMigrate(), but only after Room's own schema change -- so a
    // "copy data out, then drop the table" change has to be split across two versions.
    //
    // Auto-migrations read the snapshots at compile time, which is why they live under
    // src/main/assets: Light's builder only copies src/main/{kotlin,java,res,assets} from this
    // module, so a snapshot anywhere else would be missing from the release build.
    exportSchema = true,
)
abstract class TrainingDatabase : RoomDatabase() {
    internal abstract fun muscleGroupDao(): MuscleGroupDao
    internal abstract fun exerciseDao(): ExerciseDao
    internal abstract fun workoutSessionDao(): WorkoutSessionDao
    internal abstract fun intervalPresetDao(): IntervalPresetDao
    internal abstract fun cardioSessionDao(): CardioSessionDao
}
