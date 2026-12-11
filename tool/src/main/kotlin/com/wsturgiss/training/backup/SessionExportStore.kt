package com.wsturgiss.training.backup

import com.thelightphone.toolmanager.LightFileProvider
import com.wsturgiss.training.model.CardioSession
import com.wsturgiss.training.model.LoggedWeightExercise
import com.wsturgiss.training.model.PlanProgress
import com.wsturgiss.training.model.SetStatus
import com.wsturgiss.training.model.TrainingPlan
import com.wsturgiss.training.model.WorkoutSession
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest
import java.time.Instant

/**
 * One JSON file per session in the Tool Manager shared directory, which LightOS backups copy
 * by modification time. Why files and not the database: tool/PERSISTENCE.md.
 */
internal class SessionExportStore(
    private val root: File,
    /** Same filesystem as [root] but outside it, so LightOS never sees a half-written file. */
    private val scratchDir: File = root,
) {

    fun writeWorkout(session: WorkoutSession) {
        val payload = WorkoutJson(
            id = session.id,
            name = session.name,
            date = session.date.toString(),
            loggedAt = isoOrNull(session.createdAt),
            updatedAt = isoOrNull(session.updatedAt),
            totalSets = session.exercises.sumOf { exercise -> exercise.loggedSets().size },
            exercises = session.exercises.map { exercise ->
                ExerciseJson(
                    name = exercise.name,
                    muscleGroup = exercise.muscleGroup.name,
                    secondaryMuscleGroups = exercise.secondaryMuscleGroups.map { it.name },
                    sets = exercise.loggedSets().map { SetJson(reps = it.reps, weightKg = it.weightKg) },
                )
            },
        )
        write(
            id = session.id,
            fileName = fileNameFor(KIND_WEIGHTS, session.date.toString(), session.id),
            body = json.encodeToString(payload),
            modifiedAt = session.updatedAt,
        )
    }

    fun writeCardio(session: CardioSession, exerciseName: String) {
        val payload = CardioJson(
            id = session.id,
            exercise = exerciseName,
            date = session.date.toString(),
            loggedAt = isoOrNull(session.createdAt),
            updatedAt = isoOrNull(session.updatedAt),
            durationSeconds = session.durationSeconds,
            duration = formatDuration(session.durationSeconds),
            distanceKm = session.distanceKm,
            pace = session.pace,
        )
        write(
            id = session.id,
            fileName = fileNameFor(KIND_CARDIO, session.date.toString(), session.id),
            body = json.encodeToString(payload),
            modifiedAt = session.updatedAt,
        )
    }

    fun writePlan(plan: TrainingPlan) {
        val payload = PlanJson(
            updatedAt = isoOrNull(plan.updatedAt),
            sessionsPerWeek = plan.sessionsPerWeek,
            rotation = plan.rotation.map { PlanSlotJson(name = it.name, kind = it.kind.name.lowercase()) },
        )
        write(
            id = PLAN_FILE_ID,
            fileName = PLAN_FILE_NAME,
            body = json.encodeToString(payload),
            modifiedAt = plan.updatedAt,
        )
    }

    fun isPlanUpToDate(updatedAt: Long): Boolean =
        planFile().takeIf { it.isFile }?.lastModified() == updatedAt

    /** Exact match on purpose: a coarse filesystem clock only costs a redundant rewrite. */
    fun isUpToDate(id: String, updatedAt: Long): Boolean =
        exportsFor(id).singleOrNull()?.lastModified() == updatedAt

    fun remove(id: String) {
        exportsFor(id).forEach { it.delete() }
    }

    fun removeAllExcept(keepIds: Set<String>) {
        exportFiles()
            .filter { sessionIdOf(it) !in keepIds }
            .forEach { it.delete() }
    }

    /** `(lowerBound, upperBound]`, so a file is never reported for two windows. */
    fun filesModifiedIn(lowerBound: Long, upperBound: Long): List<File> =
        backedUpFiles()
            .filter { it.lastModified() > lowerBound && it.lastModified() <= upperBound }
            .sortedBy { it.name }

    fun earliestTimestamp(): Long? = backedUpFiles().minOfOrNull { it.lastModified() }

    fun allFiles(): List<File> = backedUpFiles().sortedBy { it.name }

    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(DIGEST_BUFFER_BYTES)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }

    // Concurrent writes of one session would share a scratch file name.
    @Synchronized
    private fun write(id: String, fileName: String, body: String, modifiedAt: Long) {
        root.mkdirs()
        scratchDir.mkdirs()

        // Write then rename, so a crash never leaves truncated JSON for the backup to upload.
        val scratch = File(scratchDir, "$fileName$SCRATCH_SUFFIX")
        val target = File(root, fileName)
        scratch.writeText(body)
        if (!scratch.renameTo(target)) {
            scratch.delete()
            error("could not move $fileName into place in $root")
        }

        // The date is in the filename and editable: drop the old name once the new one is in place.
        exportsFor(id).filter { it.name != fileName }.forEach { it.delete() }

        // Best effort; if refused, the file is just backed up in the current window.
        target.setLastModified(modifiedAt)
    }

    /** Session exports only; excludes [PLAN_FILE_NAME] so session pruning leaves it intact. */
    private fun exportFiles(): List<File> =
        root.listFiles()
            ?.filter { it.isFile && it.name.endsWith(FILE_SUFFIX) && it.name != PLAN_FILE_NAME }
            .orEmpty()

    private fun planFile(): File = File(root, PLAN_FILE_NAME)

    private fun backedUpFiles(): List<File> =
        exportFiles() + listOfNotNull(planFile().takeIf { it.isFile })

    private fun exportsFor(id: String): List<File> =
        exportFiles().filter { it.name.endsWith("$PART_SEPARATOR$id$FILE_SUFFIX") }

    private fun sessionIdOf(file: File): String =
        file.name.removeSuffix(FILE_SUFFIX).substringAfterLast(PART_SEPARATOR)

    private fun fileNameFor(kind: String, date: String, id: String): String =
        "$date$PART_SEPARATOR$kind$PART_SEPARATOR$id$FILE_SUFFIX"

    private fun isoOrNull(epochMillis: Long): String? =
        if (epochMillis <= 0) null else Instant.ofEpochMilli(epochMillis).toString()

    internal companion object {
        /** Also declared as backed up in ToolEntryPoint. */
        const val SHARED_PATH = "sessions"

        /** No [PART_SEPARATOR] in filename, so session bookkeeping never matches it. */
        const val PLAN_FILE_NAME = "training-plan.json"
        private const val PLAN_FILE_ID = "training-plan"

        private const val LEGACY_DIRECTORY_NAME = "backup"
        private const val SCRATCH_DIRECTORY_NAME = "export-scratch"

        /** Also deletes the old pre-Tool-Manager export folder; syncExports() rewrites exports. */
        fun inSharedFiles(filesDir: File): SessionExportStore {
            File(filesDir, LEGACY_DIRECTORY_NAME).deleteRecursively()
            return SessionExportStore(
                root = File(File(filesDir, LightFileProvider.SHARED_DIR), SHARED_PATH),
                scratchDir = File(filesDir, SCRATCH_DIRECTORY_NAME),
            )
        }

        private const val KIND_WEIGHTS = "weights"
        private const val KIND_CARDIO = "cardio"
        private const val FILE_SUFFIX = ".json"
        private const val SCRATCH_SUFFIX = ".partial"

        // Not "-": UUIDs and dates contain hyphens, and removeAllExcept parses the id back out.
        private const val PART_SEPARATOR = "__"
        private const val DIGEST_BUFFER_BYTES = 8 * 1024
        private const val SECONDS_PER_MINUTE = 60
        private const val SECONDS_PER_HOUR = 3600

        private val json = Json {
            prettyPrint = true
            encodeDefaults = true
            explicitNulls = false
        }

        /** "41:30" / "1:05:02". */
        fun formatDuration(totalSeconds: Int): String {
            val hours = totalSeconds / SECONDS_PER_HOUR
            val minutes = (totalSeconds % SECONDS_PER_HOUR) / SECONDS_PER_MINUTE
            val seconds = totalSeconds % SECONDS_PER_MINUTE
            return if (hours > 0) {
                "%d:%02d:%02d".format(hours, minutes, seconds)
            } else {
                "%d:%02d".format(minutes, seconds)
            }
        }
    }
}

@Serializable
private data class SetJson(val reps: Int, val weightKg: Double? = null)

@Serializable
private data class ExerciseJson(
    val name: String,
    val muscleGroup: String,
    val secondaryMuscleGroups: List<String> = emptyList(),
    val sets: List<SetJson>,
)

@Serializable
private data class WorkoutJson(
    val kind: String = "weights",
    val id: String,
    val name: String,
    val date: String,
    val loggedAt: String?,
    val updatedAt: String?,
    val totalSets: Int,
    val exercises: List<ExerciseJson>,
)

@Serializable
private data class PlanSlotJson(val name: String, val kind: String)

@Serializable
private data class PlanJson(
    val kind: String = "plan",
    val updatedAt: String?,
    val sessionsPerWeek: Int,
    val weekStartsOn: String = "monday",
    val timeZone: String = PlanProgress.ZONE.id,
    val rotation: List<PlanSlotJson>,
)

@Serializable
private data class CardioJson(
    val kind: String = "cardio",
    val id: String,
    val exercise: String,
    val date: String,
    val loggedAt: String?,
    val updatedAt: String?,
    val durationSeconds: Int,
    val duration: String,
    val distanceKm: Double? = null,
    val pace: String? = null,
)

/** SUGGESTED sets ("From last time") weren't done, so they aren't exported. */
private fun LoggedWeightExercise.loggedSets() = sets.filter { it.status == SetStatus.LOGGED }
