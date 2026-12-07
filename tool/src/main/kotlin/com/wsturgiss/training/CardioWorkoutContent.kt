package com.wsturgiss.training

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import android.os.SystemClock
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightBottomBar
import com.thelightphone.sdk.ui.LightFullscreenModal
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightTheme
import com.thelightphone.sdk.ui.LightThemeController
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.wsturgiss.training.model.DistanceUnit
import com.wsturgiss.training.model.Exercise
import com.wsturgiss.training.model.TrackedField
import com.wsturgiss.training.model.TrainingPreferences
import com.wsturgiss.training.model.TrainingRepository
import com.wsturgiss.training.model.distanceUnitFromStorage
import com.wsturgiss.training.model.trainingRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val CARDIO_MUSCLE_GROUP_NAME = "Cardio"

private enum class CardioMode { SELECT_EXERCISE, LOG }

private enum class LogField { DURATION, DISTANCE }

/** Computes pace only when both Pace and Distance are tracked and both inputs are positive. */
internal fun computeCardioPace(
    trackedFields: Set<TrackedField>,
    durationSeconds: Int?,
    distanceTenths: Int?,
    distanceUnit: DistanceUnit,
): String? {
    if (TrackedField.PACE !in trackedFields || TrackedField.DISTANCE !in trackedFields) return null
    val duration = durationSeconds?.takeIf { it > 0 } ?: return null
    val tenths = distanceTenths?.takeIf { it > 0 } ?: return null
    return formatPace(duration, tenths / 10.0, distanceUnit.displayName)
}

internal data class CardioDurationState(
    val durationSeconds: Int? = null,
    val isTimerRunning: Boolean = false,
    val timerStartRealtimeMillis: Long = 0L,
    val timerBaseSecondsAtStart: Int = 0,
    val pickerBaselineSeconds: Int? = null,
) {
    val hasValidDuration: Boolean get() = (durationSeconds ?: 0) > 0
    val canSave: Boolean get() = !isTimerRunning && hasValidDuration

    /** Uses elapsedRealtime, not tick counting: ticks stall while the screen sleeps. */
    fun syncFromWallClock(nowMillis: Long): CardioDurationState {
        if (!isTimerRunning) return this
        val elapsedSeconds = ((nowMillis - timerStartRealtimeMillis).coerceAtLeast(0L) / 1000L).toInt()
        return copy(durationSeconds = timerBaseSecondsAtStart + elapsedSeconds)
    }

    fun openPicker(nowMillis: Long): CardioDurationState {
        val synced = syncFromWallClock(nowMillis)
        return synced.copy(pickerBaselineSeconds = synced.durationSeconds?.takeIf { it > 0 })
    }

    fun setWheelSeconds(seconds: Int): CardioDurationState {
        if (isTimerRunning) return this
        return copy(durationSeconds = seconds.coerceAtLeast(0))
    }

    fun toggleRunning(nowMillis: Long): CardioDurationState = if (isTimerRunning) {
        val synced = syncFromWallClock(nowMillis)
        val pausedDuration = synced.durationSeconds?.takeIf { it > 0 }
        synced.copy(
            isTimerRunning = false,
            durationSeconds = pausedDuration,
            pickerBaselineSeconds = pausedDuration,
        )
    } else {
        val base = (durationSeconds ?: 0).coerceAtLeast(0)
        copy(
            isTimerRunning = true,
            durationSeconds = base,
            timerBaseSecondsAtStart = base,
            timerStartRealtimeMillis = nowMillis,
        )
    }

    /** Leaves [pickerBaselineSeconds] unchanged so Cancel reverts an accidental reset. */
    fun resetTimer(nowMillis: Long): CardioDurationState = copy(
        durationSeconds = 0,
        timerBaseSecondsAtStart = 0,
        timerStartRealtimeMillis = nowMillis,
    )

    fun confirmPicker(nowMillis: Long): CardioDurationState {
        val synced = syncFromWallClock(nowMillis)
        val committed = synced.durationSeconds?.takeIf { it > 0 }
        return synced.copy(
            isTimerRunning = false,
            durationSeconds = committed,
            pickerBaselineSeconds = committed,
        )
    }

    fun cancelPicker(nowMillis: Long): CardioDurationState = if (isTimerRunning) {
        syncFromWallClock(nowMillis)
    } else {
        copy(durationSeconds = pickerBaselineSeconds?.takeIf { it > 0 })
    }
}

/** The timer runs on the duration wheel itself: running it is setting the duration. */
class CardioWorkoutScreen(
    sealedActivity: SealedLightActivity,
) : SimpleLightScreen<Unit>(sealedActivity) {

    private val repository = lightContext.trainingRepository()

    // On the screen, not in `remember`, so willShow() can resync it after sleep.
    private var durationState by mutableStateOf(CardioDurationState())

    private fun syncDurationFromWallClock() {
        durationState = durationState.syncFromWallClock(SystemClock.elapsedRealtime())
    }

    override fun willShow() {
        syncDurationFromWallClock()
    }

    @Composable
    override fun Content() {
        val themeColors by LightThemeController.colors.collectAsState()
        val coroutineScope = rememberCoroutineScope()
        var mode by remember { mutableStateOf(CardioMode.SELECT_EXERCISE) }
        var selectedExercise by remember { mutableStateOf<Exercise?>(null) }
        var cardioExercises by remember { mutableStateOf<List<Exercise>>(emptyList()) }
        var isLoadingExercises by remember { mutableStateOf(true) }
        var distanceTenths by remember { mutableStateOf<Int?>(null) }
        var editingField by remember { mutableStateOf<LogField?>(null) }
        var isSaving by remember { mutableStateOf(false) }
        var errorMessage by remember { mutableStateOf<String?>(null) }
        var distanceUnit by remember { mutableStateOf(DistanceUnit.KM) }

        LaunchedEffect(Unit) {
            withContext(Dispatchers.IO) { repository.ensureSeeded() }
            cardioExercises = loadCardioExercises(repository)
            isLoadingExercises = false
            distanceUnit = distanceUnitFromStorage(
                withContext(Dispatchers.IO) { lightContext.dataStore.data.first()[TrainingPreferences.DISTANCE_UNIT] },
            )
        }

        LaunchedEffect(durationState.isTimerRunning) {
            while (durationState.isTimerRunning) {
                delay(1000)
                syncDurationFromWallClock()
            }
        }

        fun saveAndFinish() {
            val exercise = selectedExercise ?: return
            val duration = durationState.durationSeconds?.takeIf { it > 0 } ?: return
            if (durationState.isTimerRunning || isSaving) return
            val distanceKm = if (TrackedField.DISTANCE in exercise.trackedFields) {
                distanceTenths?.takeIf { it > 0 }?.let { distanceUnit.toKm(it / 10.0) }
            } else {
                null
            }
            val pace = computeCardioPace(
                trackedFields = exercise.trackedFields,
                durationSeconds = duration,
                distanceTenths = distanceTenths,
                distanceUnit = distanceUnit,
            )
            isSaving = true
            coroutineScope.launch {
                withContext(Dispatchers.IO) {
                    repository.insertCardioSession(
                        exerciseId = exercise.id,
                        durationSeconds = duration,
                        distanceKm = distanceKm,
                        pace = pace,
                    )
                }
                goBack(Unit)
            }
        }

        LightTheme(colors = themeColors) {
            Box(modifier = Modifier.fillMaxSize()) {
                when (mode) {
                    CardioMode.SELECT_EXERCISE -> ExercisePickerContent(
                        title = "Steady-State Cardio",
                        exercises = cardioExercises,
                        isLoading = isLoadingExercises,
                        onBack = { goBack(Unit) },
                        onSelect = { exercise ->
                            selectedExercise = exercise
                            mode = CardioMode.LOG
                        },
                    )

                    CardioMode.LOG -> {
                        val fieldBeingEdited = editingField
                        if (fieldBeingEdited == null) {
                            LogResultsContent(
                                exerciseName = selectedExercise?.name ?: "Cardio",
                                trackedFields = selectedExercise?.trackedFields.orEmpty(),
                                durationSeconds = durationState.durationSeconds,
                                distanceTenths = distanceTenths,
                                distanceUnit = distanceUnit,
                                isTimerRunning = durationState.isTimerRunning,
                                canSave = durationState.canSave && !isSaving,
                                isSaving = isSaving,
                                onEditDuration = {
                                    durationState = durationState.openPicker(SystemClock.elapsedRealtime())
                                    editingField = LogField.DURATION
                                },
                                onEditDistance = { editingField = LogField.DISTANCE },
                                onBack = { goBack(Unit) },
                                onSave = {
                                    when {
                                        durationState.isTimerRunning -> errorMessage = "Pause the timer before saving."
                                        !durationState.hasValidDuration -> errorMessage = "Set a duration before saving."
                                        else -> saveAndFinish()
                                    }
                                },
                            )
                        } else if (fieldBeingEdited == LogField.DURATION) {
                            DurationNudgeEntryContent(
                                title = "Duration",
                                seconds = durationState.durationSeconds ?: 0,
                                onSecondsChange = { durationState = durationState.setWheelSeconds(it) },
                                onDone = {
                                    durationState = durationState.confirmPicker(SystemClock.elapsedRealtime())
                                    editingField = null
                                },
                                onBack = {
                                    durationState = durationState.cancelPicker(SystemClock.elapsedRealtime())
                                    editingField = null
                                },
                                timerControls = TimerControls(
                                    isRunning = durationState.isTimerRunning,
                                    onToggleRunning = {
                                        durationState = durationState.toggleRunning(SystemClock.elapsedRealtime())
                                    },
                                    onReset = {
                                        durationState = durationState.resetTimer(SystemClock.elapsedRealtime())
                                    },
                                ),
                            )
                        } else {
                            DistanceNudgeEntryContent(
                                title = "Distance (${distanceUnit.displayName})",
                                initialTenths = distanceTenths,
                                onConfirm = {
                                    distanceTenths = it
                                    editingField = null
                                },
                                onBack = { editingField = null },
                            )
                        }
                    }
                }

                errorMessage?.let { message ->
                    LightFullscreenModal(message = message, onClose = { errorMessage = null })
                }
            }
        }
    }
}

/** By group name, not a hardcoded id. */
private suspend fun loadCardioExercises(repository: TrainingRepository): List<Exercise> {
    val cardioGroupIds = repository.muscleGroups.first()
        .filter { it.name.equals(CARDIO_MUSCLE_GROUP_NAME, ignoreCase = true) }
        .map { it.id }
        .toSet()
    return repository.exercises.first().filter { it.primaryMuscleGroupId in cardioGroupIds }
}

@Composable
private fun LogResultsContent(
    exerciseName: String,
    trackedFields: Set<TrackedField>,
    durationSeconds: Int?,
    distanceTenths: Int?,
    distanceUnit: DistanceUnit,
    isTimerRunning: Boolean,
    canSave: Boolean,
    isSaving: Boolean,
    onEditDuration: () -> Unit,
    onEditDistance: () -> Unit,
    onBack: () -> Unit,
    onSave: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(LightThemeTokens.colors.background),
    ) {
        LightTopBar(
            leftButton = LightBarButton.LightIcon(
                icon = LightIcons.BACK,
                onClick = onBack,
                contentDescription = "Cancel",
            ),
            center = LightTopBarCenter.Text(exerciseName),
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 32.dp, vertical = 16.dp),
        ) {
            LightText(
                text = "Log results",
                variant = LightTextVariant.Detail,
                lighten = true,
                modifier = Modifier.padding(bottom = 16.dp),
            )
            LightEditableRow(
                superscript = "Duration",
                label = (durationSeconds?.let { formatDuration(it) } ?: "Not set") +
                    if (isTimerRunning) " · Running" else "",
                onClick = onEditDuration,
            )
            if (TrackedField.DISTANCE in trackedFields) {
                LightEditableRow(
                    superscript = "Distance",
                    label = distanceTenths?.let { "%.1f %s".format(it / 10.0, distanceUnit.displayName) } ?: "Not set",
                    onClick = onEditDistance,
                )
            }
            if (TrackedField.PACE in trackedFields && TrackedField.DISTANCE in trackedFields) {
                val pace = computeCardioPace(
                    trackedFields = trackedFields,
                    durationSeconds = durationSeconds,
                    distanceTenths = distanceTenths,
                    distanceUnit = distanceUnit,
                )
                DetailRow(label = "Pace", value = pace ?: "Add duration and distance to see pace")
            }
        }

        LightBottomBar(
            items = listOf(
                acceptBarButton(
                    ready = canSave,
                    contentDescription = "Save cardio session",
                    onClick = if (isSaving) null else onSave,
                ),
            ),
        )
    }
}
