package com.wsturgiss.training.model

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import com.wsturgiss.training.backup.SessionExportStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Clock
import java.util.UUID

/** Room-backed store. Every session write is also mirrored to [exportStore] for backups. */
class TrainingRepository private constructor(
    database: TrainingDatabase,
    private val exportStore: SessionExportStore,
    private val dataStore: DataStore<Preferences>,
    private val now: () -> Long = { System.currentTimeMillis() },
) {
    private val muscleGroupDao = database.muscleGroupDao()
    private val exerciseDao = database.exerciseDao()
    private val sessionDao = database.workoutSessionDao()
    private val intervalPresetDao = database.intervalPresetDao()
    private val cardioSessionDao = database.cardioSessionDao()

    val muscleGroups: Flow<List<MuscleGroup>> =
        muscleGroupDao.observeAll().map { entities -> entities.map { it.toModel() } }

    val exercises: Flow<List<Exercise>> =
        exerciseDao.observeAll().map { entities -> entities.map { it.toModel() } }

    val intervalSchemes: Flow<List<IntervalScheme>> =
        intervalPresetDao.observeAll().map { entities -> entities.map { it.toModel() } }

    val cardioSessions: Flow<List<CardioSession>> =
        cardioSessionDao.observeAll().map { entities -> entities.map { it.toModel() } }

    /** Seeds defaults into empty tables only. Locked: screens call it concurrently on launch. */
    suspend fun ensureSeeded() = seedLock.withLock {
        if (muscleGroupDao.count() == 0) {
            defaultMuscleGroups().forEach { muscleGroupDao.insert(it.toEntity()) }
        }
        if (exerciseDao.count() == 0) {
            defaultExercises().forEach { exerciseDao.insert(it.toEntity()) }
        }
        if (intervalPresetDao.count() == 0) {
            defaultIntervalSchemes().forEach { intervalPresetDao.insert(it.toEntity()) }
        }
        syncExports()
    }

    /** Reconciles export files with the database, once per process. */
    suspend fun syncExports() = exportsSyncLock.withLock {
        if (exportsSynced) return@withLock

        val workouts = listSessions()
        workouts.forEach { session ->
            if (!exportStore.isUpToDate(session.id, session.updatedAt)) {
                exportStore.writeWorkout(session)
            }
        }

        val cardio = cardioSessionDao.getAll().map { it.toModel() }
        val names = exerciseNamesFor(cardio.map { it.exerciseId })
        cardio.forEach { session ->
            if (!exportStore.isUpToDate(session.id, session.updatedAt)) {
                exportStore.writeCardio(session, names.nameFor(session.exerciseId))
            }
        }

        exportStore.removeAllExcept((workouts.map { it.id } + cardio.map { it.id }).toSet())

        currentPlan()?.let { plan ->
            if (!exportStore.isPlanUpToDate(plan.updatedAt)) exportStore.writePlan(plan)
        }
        exportsSynced = true
    }

    @Volatile
    private var exportsSynced = false

    private val exportsSyncLock = Mutex()

    private val seedLock = Mutex()

    private suspend fun exerciseNamesFor(exerciseIds: List<String>): Map<String, String> =
        exerciseDao.getByIds(exerciseIds.distinct()).associate { it.id to it.name }

    private fun Map<String, String>.nameFor(exerciseId: String): String =
        this[exerciseId] ?: exerciseId

    suspend fun exerciseName(exerciseId: String): String =
        exerciseNamesFor(listOf(exerciseId)).nameFor(exerciseId)

    private suspend fun exportWorkout(id: String) {
        getSession(id)?.let { exportStore.writeWorkout(it) }
    }

    private suspend fun exportCardio(id: String) {
        val session = cardioSessionDao.getById(id)?.toModel() ?: return
        val names = exerciseNamesFor(listOf(session.exerciseId))
        exportStore.writeCardio(session, names.nameFor(session.exerciseId))
    }

    val plan: Flow<TrainingPlan?> = dataStore.data.map { prefs ->
        prefs[TrainingPreferences.PLAN]?.let(::trainingPlanFromStorage)
    }

    suspend fun currentPlan(): TrainingPlan? = plan.first()

    suspend fun savePlan(plan: TrainingPlan) {
        val stamped = plan.copy(updatedAt = now())
        dataStore.edit { prefs -> prefs[TrainingPreferences.PLAN] = trainingPlanToStorage(stamped) }
        exportStore.writePlan(stamped)
    }

    suspend fun recordedWorkouts(): List<RecordedWorkout> =
        PlanProgress.recordedWorkouts(listSessions(), cardioSessionDao.getAll().map { it.toModel() })

    suspend fun planSummary(clock: Clock = Clock.systemUTC()): PlanSummary? {
        val plan = currentPlan()?.takeIf { it.rotation.isNotEmpty() } ?: return null
        return PlanProgress.summarize(plan, recordedWorkouts(), PlanProgress.today(clock))
    }

    suspend fun addMuscleGroup(name: String): MuscleGroup {
        val group = MuscleGroup(id = UUID.randomUUID().toString(), name = name)
        muscleGroupDao.insert(group.toEntity())
        return group
    }

    suspend fun renameMuscleGroup(id: String, name: String) {
        muscleGroupDao.update(MuscleGroupEntity(id = id, name = name))
    }

    suspend fun removeMuscleGroup(id: String) {
        muscleGroupDao.deleteById(id)
    }

    suspend fun addExercise(
        name: String,
        primaryMuscleGroupId: String,
        secondaryMuscleGroupIds: List<String>,
        trackedFields: Set<TrackedField> = emptySet(),
    ): Exercise {
        val exercise = Exercise(
            id = UUID.randomUUID().toString(),
            name = name,
            primaryMuscleGroupId = primaryMuscleGroupId,
            secondaryMuscleGroupIds = secondaryMuscleGroupIds,
            trackedFields = trackedFields,
        )
        exerciseDao.insert(exercise.toEntity())
        return exercise
    }

    /** No default for [trackedFields]: this replaces the whole row, so a default would wipe them. */
    suspend fun updateExercise(
        id: String,
        name: String,
        primaryMuscleGroupId: String,
        secondaryMuscleGroupIds: List<String>,
        trackedFields: Set<TrackedField>,
    ) {
        exerciseDao.update(
            Exercise(
                id = id,
                name = name,
                primaryMuscleGroupId = primaryMuscleGroupId,
                secondaryMuscleGroupIds = secondaryMuscleGroupIds,
                trackedFields = trackedFields,
            ).toEntity(),
        )
    }

    suspend fun removeExercise(id: String) {
        exerciseDao.deleteById(id)
    }

    suspend fun isExerciseInUse(id: String): Boolean =
        sessionDao.countByExerciseId(id) > 0 || cardioSessionDao.countByExerciseId(id) > 0

    suspend fun addIntervalScheme(name: String, workSeconds: Int, restSeconds: Int, rounds: Int): IntervalScheme {
        val scheme = IntervalScheme(
            id = UUID.randomUUID().toString(),
            name = name,
            workSeconds = workSeconds,
            restSeconds = restSeconds,
            rounds = rounds,
        )
        intervalPresetDao.insert(scheme.toEntity())
        return scheme
    }

    suspend fun updateIntervalScheme(id: String, name: String, workSeconds: Int, restSeconds: Int, rounds: Int) {
        intervalPresetDao.update(
            IntervalScheme(
                id = id,
                name = name,
                workSeconds = workSeconds,
                restSeconds = restSeconds,
                rounds = rounds,
            ).toEntity(),
        )
    }

    suspend fun removeIntervalScheme(id: String) {
        intervalPresetDao.deleteById(id)
    }

    /** [distanceKm] is always kilometres; callers convert from the display unit. */
    suspend fun insertCardioSession(
        exerciseId: String,
        durationSeconds: Int,
        distanceKm: Double?,
        pace: String?,
        date: java.time.LocalDate = java.time.LocalDate.now(),
    ): CardioSession {
        val timestamp = now()
        val session = CardioSession(
            id = UUID.randomUUID().toString(),
            exerciseId = exerciseId,
            date = date,
            durationSeconds = durationSeconds,
            distanceKm = distanceKm,
            pace = pace,
            createdAt = timestamp,
            updatedAt = timestamp,
            completedAt = timestamp,
        )
        cardioSessionDao.insert(session.toEntity())
        exportCardio(session.id)
        return session
    }

    suspend fun getCardioSession(id: String): CardioSession? =
        cardioSessionDao.getById(id)?.toModel()

    suspend fun updateCardioSession(
        id: String,
        durationSeconds: Int,
        distanceKm: Double?,
        pace: String?,
    ) {
        cardioSessionDao.updateResult(
            id = id,
            durationSeconds = durationSeconds,
            distanceKm = distanceKm,
            pace = pace,
            updatedAt = now(),
        )
        exportCardio(id)
    }

    suspend fun deleteCardioSession(id: String) {
        cardioSessionDao.deleteWithHeartRate(id)
        exportStore.remove(id)
    }

    suspend fun listSessions(): List<WorkoutSession> {
        val rows = sessionDao.listSessionsWithExercises()
        return rows.map { resolveSession(it) }
    }

    suspend fun getSession(id: String): WorkoutSession? {
        val row = sessionDao.getSessionWithExercises(id) ?: return null
        return resolveSession(row)
    }

    suspend fun insertSession(session: WorkoutSession) {
        val (sessionEntity, exercisesWithSets) = session.copy(updatedAt = now()).toEntities()
        sessionDao.insertFullSession(sessionEntity, exercisesWithSets)
        exportWorkout(session.id)
    }

    /** Leaves the stored completion alone, whatever [session] carries. */
    suspend fun updateSession(session: WorkoutSession) {
        val (sessionEntity, exercisesWithSets) = session.copy(updatedAt = now()).toEntities()
        sessionDao.replaceFullSession(sessionEntity, exercisesWithSets)
        exportWorkout(session.id)
    }

    suspend fun completeSession(id: String) {
        sessionDao.completeSessionDroppingSuggested(id, now())
        exportWorkout(id)
    }

    /** Copies [sourceId]'s exercises and logged sets into a new session; every copied set starts SUGGESTED. */
    suspend fun copySession(sourceId: String, date: java.time.LocalDate = java.time.LocalDate.now()): WorkoutSession? {
        val source = getSession(sourceId) ?: return null
        val copy = source.toTemplateCopy(
            id = UUID.randomUUID().toString(),
            date = date,
            createdAt = now(),
        )
        insertSession(copy)
        return copy
    }

    suspend fun deleteSession(id: String) {
        sessionDao.deleteSetsForSession(id)
        sessionDao.deleteExercisesForSession(id)
        sessionDao.deleteSessionById(id)
        exportStore.remove(id)
    }

    private suspend fun resolveSession(row: WorkoutSessionWithExercises): WorkoutSession {
        val exerciseIds = row.exercises.map { it.exercise.exerciseId }.distinct()
        val exerciseMap = exerciseDao.getByIds(exerciseIds).associateBy { it.id }
        val muscleGroupMap = muscleGroupDao.getAll().associateBy { it.id }

        return WorkoutSession(
            id = row.session.id,
            name = row.session.name,
            date = java.time.LocalDate.parse(row.session.date),
            createdAt = row.session.createdAt,
            updatedAt = row.session.updatedAt,
            completedAt = row.session.completedAt,
            exercises = row.exercises
                .sortedBy { it.exercise.orderIndex }
                .map { exerciseWithSets ->
                    val exerciseEntity = exerciseMap[exerciseWithSets.exercise.exerciseId]
                    val primaryGroup = exerciseEntity?.let { muscleGroupMap[it.primaryMuscleGroupId] }
                    val secondaryGroups = exerciseEntity
                        ?.secondaryMuscleGroupIds
                        ?.split(",")
                        ?.map { it.trim() }
                        ?.filter { it.isNotEmpty() }
                        ?.mapNotNull { muscleGroupMap[it] }
                        ?.map { MuscleGroup(id = it.id, name = it.name) }
                        ?: emptyList()
                    LoggedWeightExercise(
                        exerciseId = exerciseWithSets.exercise.exerciseId,
                        name = exerciseEntity?.name ?: exerciseWithSets.exercise.exerciseId,
                        muscleGroup = primaryGroup?.let { MuscleGroup(id = it.id, name = it.name) }
                            ?: MuscleGroup(id = "", name = "Unknown"),
                        secondaryMuscleGroups = secondaryGroups,
                        sets = exerciseWithSets.sets
                            .sortedBy { it.orderIndex }
                            .map {
                                WeightSet(
                                    reps = it.reps,
                                    weightKg = it.weightKg,
                                    status = setStatusFromStorage(it.status),
                                )
                            },
                    )
                },
        )
    }

    companion object {
        const val DATABASE_NAME = "training.db"

        @Volatile
        private var instance: TrainingRepository? = null

        internal fun getInstance(
            databaseProvider: () -> TrainingDatabase,
            exportStoreProvider: () -> SessionExportStore,
            dataStoreProvider: () -> DataStore<Preferences>,
        ): TrainingRepository {
            return instance ?: synchronized(this) {
                instance ?: TrainingRepository(databaseProvider(), exportStoreProvider(), dataStoreProvider())
                    .also { instance = it }
            }
        }
    }
}

private fun MuscleGroupEntity.toModel(): MuscleGroup = MuscleGroup(id = id, name = name)

private fun MuscleGroup.toEntity(): MuscleGroupEntity = MuscleGroupEntity(id = id, name = name)

private fun ExerciseEntity.toModel(): Exercise = Exercise(
    id = id,
    name = name,
    primaryMuscleGroupId = primaryMuscleGroupId,
    secondaryMuscleGroupIds = secondaryMuscleGroupIds
        .split(",")
        .map { it.trim() }
        .filter { it.isNotEmpty() },
    trackedFields = trackedFields
        .split(",")
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .mapNotNull { fieldName -> TrackedField.entries.firstOrNull { it.name == fieldName } }
        .toSet()
        .normalizeTrackedFields(),
)

private fun Exercise.toEntity(): ExerciseEntity = ExerciseEntity(
    id = id,
    name = name,
    primaryMuscleGroupId = primaryMuscleGroupId,
    secondaryMuscleGroupIds = secondaryMuscleGroupIds.joinToString(","),
    trackedFields = trackedFields.normalizeTrackedFields().joinToString(",") { it.name },
)

private fun IntervalPresetEntity.toModel(): IntervalScheme = IntervalScheme(
    id = id,
    name = name,
    workSeconds = workSeconds,
    restSeconds = restSeconds,
    rounds = rounds,
)

private fun IntervalScheme.toEntity(): IntervalPresetEntity = IntervalPresetEntity(
    id = id,
    name = name,
    workSeconds = workSeconds,
    restSeconds = restSeconds,
    rounds = rounds,
)

private fun CardioSessionEntity.toModel(): CardioSession = CardioSession(
    id = id,
    exerciseId = exerciseId,
    date = java.time.LocalDate.parse(date),
    durationSeconds = durationSeconds,
    distanceKm = distanceKm,
    pace = pace,
    createdAt = createdAt,
    updatedAt = updatedAt,
    completedAt = completedAt,
)

private fun CardioSession.toEntity(): CardioSessionEntity = CardioSessionEntity(
    id = id,
    exerciseId = exerciseId,
    date = date.toString(),
    durationSeconds = durationSeconds,
    distanceKm = distanceKm,
    pace = pace,
    createdAt = createdAt,
    updatedAt = updatedAt,
    completedAt = completedAt,
)

private fun WorkoutSession.toEntities(): Pair<WorkoutSessionEntity, List<Pair<LoggedWeightExerciseEntity, List<WeightSetEntity>>>> {
    val sessionEntity = WorkoutSessionEntity(
        id = id,
        name = name,
        date = date.toString(),
        createdAt = createdAt,
        updatedAt = updatedAt,
        completedAt = completedAt,
    )
    val exercisesWithSets = exercises.mapIndexed { exerciseIndex, exercise ->
        val exerciseEntity = LoggedWeightExerciseEntity(
            sessionId = id,
            exerciseId = exercise.exerciseId,
            orderIndex = exerciseIndex,
        )
        val setEntities = exercise.sets.mapIndexed { setIndex, set ->
            WeightSetEntity(
                loggedWeightExerciseId = 0,
                orderIndex = setIndex,
                reps = set.reps,
                weightKg = set.weightKg,
                status = set.status.name,
            )
        }
        exerciseEntity to setEntities
    }
    return sessionEntity to exercisesWithSets
}

private fun defaultMuscleGroups(): List<MuscleGroup> = listOf(
    MuscleGroup("chest", "Chest"),
    MuscleGroup("back", "Back"),
    MuscleGroup("shoulders", "Shoulders"),
    MuscleGroup("biceps", "Biceps"),
    MuscleGroup("triceps", "Triceps"),
    MuscleGroup("quads", "Quads"),
    MuscleGroup("hamstrings", "Hamstrings"),
    MuscleGroup("glutes", "Glutes"),
    MuscleGroup("calves", "Calves"),
    MuscleGroup("core", "Core"),
    MuscleGroup(CARDIO_MUSCLE_GROUP_ID, "Cardio"),
    MuscleGroup("full_body", "Full Body"),
)

private fun defaultExercises(): List<Exercise> = listOf(
    Exercise(
        id = "bench-press",
        name = "Bench Press",
        primaryMuscleGroupId = "chest",
        secondaryMuscleGroupIds = listOf("triceps", "shoulders"),
    ),
    Exercise(
        id = "overhead-press",
        name = "Overhead Press",
        primaryMuscleGroupId = "shoulders",
        secondaryMuscleGroupIds = listOf("triceps"),
    ),
    Exercise(
        id = "back-squat",
        name = "Back Squat",
        primaryMuscleGroupId = "quads",
        secondaryMuscleGroupIds = listOf("glutes", "hamstrings"),
    ),
    Exercise(
        id = "running",
        name = "Running",
        primaryMuscleGroupId = CARDIO_MUSCLE_GROUP_ID,
        trackedFields = setOf(TrackedField.DISTANCE),
    ),
    Exercise(id = "rowing", name = "Rowing", primaryMuscleGroupId = CARDIO_MUSCLE_GROUP_ID),
    Exercise(id = "cycling", name = "Cycling", primaryMuscleGroupId = CARDIO_MUSCLE_GROUP_ID),
    Exercise(id = "swimming", name = "Swimming", primaryMuscleGroupId = CARDIO_MUSCLE_GROUP_ID),
    Exercise(id = "jump-rope", name = "Jump Rope", primaryMuscleGroupId = CARDIO_MUSCLE_GROUP_ID),
)

private fun defaultIntervalSchemes(): List<IntervalScheme> = listOf(
    IntervalScheme(id = "tabata", name = "Tabata", workSeconds = 20, restSeconds = 10, rounds = 8),
    IntervalScheme(id = "nordic-4x4", name = "Nordic 4x4", workSeconds = 240, restSeconds = 180, rounds = 4),
    IntervalScheme(id = "hiit-30-30", name = "HIIT 30/30", workSeconds = 30, restSeconds = 30, rounds = 10),
)


private fun setStatusFromStorage(raw: String): SetStatus =
    SetStatus.entries.firstOrNull { it.name == raw } ?: SetStatus.LOGGED

