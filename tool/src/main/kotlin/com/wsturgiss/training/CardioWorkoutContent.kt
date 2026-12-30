package com.wsturgiss.training

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightBottomBar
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
import com.wsturgiss.training.heartrate.HeartRateSourceClient
import com.wsturgiss.training.heartrate.LiveHeartRatePoller
import com.wsturgiss.training.heartrate.liveHeartRateLine
import com.wsturgiss.training.model.distanceUnitFromStorage
import com.wsturgiss.training.model.isCardioExercise
import com.wsturgiss.training.model.liveHeartRateConfigFrom
import com.wsturgiss.training.model.trainingRepository
import com.wsturgiss.training.webhook.SessionWebhook
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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

/** Returns the chosen cardio [Exercise] via [goBack] so backing out of the log lands on Home. */
class CardioWorkoutScreen(
    sealedActivity: SealedLightActivity,
) : SimpleLightScreen<Exercise>(sealedActivity) {

    private val repository = lightContext.trainingRepository()
    private var cardioExercises by mutableStateOf<List<Exercise>>(emptyList())
    private var isLoadingExercises by mutableStateOf(true)

    @Composable
    override fun Content() {
        val themeColors by LightThemeController.colors.collectAsState()

        LaunchedEffect(Unit) {
            withContext(Dispatchers.IO) { repository.ensureSeeded() }
            cardioExercises = loadCardioExercises(repository)
            isLoadingExercises = false
        }

        LightTheme(colors = themeColors) {
            ExercisePickerContent(
                title = "Steady-State Cardio",
                exercises = cardioExercises,
                isLoading = isLoadingExercises,
                onBack = { goBack(null) },
                onSelect = { exercise -> goBack(exercise) },
            )
        }
    }
}

/** The timer runs on the duration wheel itself: running it is setting the duration. */
class CardioLogScreen(
    sealedActivity: SealedLightActivity,
    private val exercise: Exercise,
) : SimpleLightScreen<Unit>(sealedActivity) {

    private val repository = lightContext.trainingRepository()

    // Held on the screen so state survives pushing Duration/Distance sub-screens and sleep resyncs.
    private var durationState by mutableStateOf(CardioDurationState())
    private var distanceTenths by mutableStateOf<Int?>(null)
    private var isSaving by mutableStateOf(false)
    private var distanceUnit by mutableStateOf(DistanceUnit.KM)

    private fun syncDurationFromWallClock() {
        durationState = durationState.syncFromWallClock(SystemClock.elapsedRealtime())
    }

    private val heartRate = SessionHeartRate(lightContext)

    private val screenScope = MainScope()

    /** Polls only while this screen is showing; see [LiveHeartRatePoller]. */
    private val livePoller = LiveHeartRatePoller({
        liveHeartRateConfigFrom(lightContext.dataStore.data.first())?.let(::HeartRateSourceClient)
    })

    override fun willShow() {
        AppForeground.onScreenShow()
        syncDurationFromWallClock()
        livePoller.start(screenScope)
    }

    override fun willHide() {
        livePoller.stop()
    }

    override fun onAppPause() {
        AppForeground.onAppPause()
        livePoller.stop()
    }

    override fun onScreenDestroy() {
        heartRate.close()
        screenScope.cancel()
    }

    private fun openDurationPicker() {
        durationState = durationState.openPicker(SystemClock.elapsedRealtime())
        navigateTo(
            screenFactory = { activity ->
                SubScreen<Unit>(
                    sealedActivity = activity,
                    onWillShow = ::syncDurationFromWallClock,
                    onDismissWithoutResult = {
                        durationState = durationState.cancelPicker(SystemClock.elapsedRealtime())
                    },
                ) { pickerScreen ->
                    LaunchedEffect(durationState.isTimerRunning) {
                        while (durationState.isTimerRunning) {
                            delay(1000)
                            syncDurationFromWallClock()
                        }
                    }

                    DurationNudgeEntryContent(
                        title = "Duration",
                        seconds = durationState.durationSeconds ?: 0,
                        onSecondsChange = { durationState = durationState.setWheelSeconds(it) },
                        onDone = {
                            durationState = durationState.confirmPicker(SystemClock.elapsedRealtime())
                            pickerScreen.goBack(Unit)
                        },
                        onBack = { pickerScreen.goBack(null) },
                        timerControls = TimerControls(
                            isRunning = durationState.isTimerRunning,
                            hasElapsedTime = (durationState.durationSeconds ?: 0) > 0,
                            onToggleRunning = {
                                durationState = durationState.toggleRunning(SystemClock.elapsedRealtime())
                            },
                            onReset = {
                                durationState = durationState.resetTimer(SystemClock.elapsedRealtime())
                            },
                        ),
                    )
                }
            },
        )
    }

    private val hasUnsavedData: Boolean
        get() = durationState.isTimerRunning ||
            durationState.hasValidDuration ||
            (distanceTenths ?: 0) > 0

    /** Leaves at once when nothing has been entered; otherwise asks before discarding. */
    private fun leave() {
        if (!hasUnsavedData) {
            goBack(Unit)
            return
        }
        navigateTo(
            screenFactory = { activity ->
                SubScreen<Boolean>(activity) { confirmScreen ->
                    ConfirmDeleteContent(
                        title = exercise.name,
                        message = CARDIO_DISCARD_MESSAGE,
                        onCancel = { confirmScreen.goBack(null) },
                        onConfirm = { confirmScreen.goBack(true) },
                        confirmContentDescription = "Discard",
                    )
                }
            },
            resultCallback = { discard ->
                if (discard) goBack(Unit)
            },
        )
    }

    private fun openDistancePicker() {
        navigateTo(
            screenFactory = { activity ->
                SubScreen<Unit>(activity) { pickerScreen ->
                    DistanceNudgeEntryContent(
                        title = "Distance (${distanceUnit.displayName})",
                        initialTenths = distanceTenths,
                        onConfirm = {
                            distanceTenths = it
                            pickerScreen.goBack(Unit)
                        },
                        onBack = { pickerScreen.goBack(null) },
                    )
                }
            },
        )
    }

    @Composable
    override fun Content() {
        val themeColors by LightThemeController.colors.collectAsState()
        val liveHeartRate by livePoller.state.collectAsState()
        val coroutineScope = rememberCoroutineScope()

        LaunchedEffect(Unit) {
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
                    SessionWebhook.requestSend(lightContext)
                }
                goBack(Unit)
            }
        }

        LightTheme(colors = themeColors) {
            LogResultsContent(
                exerciseName = exercise.name,
                heartRateRow = { SessionHeartRateRow(heartRate, horizontalPadding = UiConstants.screenHorizontalMargin()) },
                trackedFields = exercise.trackedFields,
                durationSeconds = durationState.durationSeconds,
                distanceTenths = distanceTenths,
                distanceUnit = distanceUnit,
                isTimerRunning = durationState.isTimerRunning,
                liveHeartRate = liveHeartRateLine(liveHeartRate),
                onToggleTimer = {
                    durationState = durationState.toggleRunning(SystemClock.elapsedRealtime())
                },
                canSave = durationState.canSave && !isSaving,
                isSaving = isSaving,
                onEditDuration = ::openDurationPicker,
                onEditDistance = ::openDistancePicker,
                onBack = ::leave,
                onSave = {
                    when {
                        durationState.isTimerRunning -> showErrorModal("Pause the timer before saving.")
                        !durationState.hasValidDuration -> showErrorModal("Set a duration before saving.")
                        else -> saveAndFinish()
                    }
                },
            )
        }
    }
}

internal const val CARDIO_DISCARD_MESSAGE = "Discard this cardio session?"

private suspend fun loadCardioExercises(repository: TrainingRepository): List<Exercise> {
    val muscleGroups = repository.muscleGroups.first()
    return repository.exercises.first().filter { isCardioExercise(it, muscleGroups) }
}

@Composable
private fun LogResultsContent(
    exerciseName: String,
    heartRateRow: @Composable () -> Unit,
    trackedFields: Set<TrackedField>,
    durationSeconds: Int?,
    distanceTenths: Int?,
    distanceUnit: DistanceUnit,
    isTimerRunning: Boolean,
    liveHeartRate: String?,
    onToggleTimer: () -> Unit,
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

        heartRateRow()

        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = UiConstants.screenHorizontalMargin(), vertical = 16.dp),
        ) {
            LightText(
                text = "Log results",
                variant = LightTextVariant.Detail,
                lighten = true,
                modifier = Modifier.padding(bottom = if (liveHeartRate == null) 16.dp else 4.dp),
            )
            liveHeartRate?.let { LiveHeartRateText(it) }
            LightEditableRow(
                superscript = "Duration",
                label = (durationSeconds?.let { formatDuration(it) } ?: "Not set") +
                    if (isTimerRunning) " · Running" else "",
                lightenLabel = durationSeconds == null && !isTimerRunning,
                onClick = onEditDuration,
            )
            if (TrackedField.DISTANCE in trackedFields) {
                LightEditableRow(
                    superscript = "Distance",
                    label = distanceTenths?.let { "%.1f %s".format(it / 10.0, distanceUnit.displayName) } ?: "Not set",
                    lightenLabel = distanceTenths == null,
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
                DetailRow(
                    label = "Pace",
                    value = pace ?: "Add duration and distance to see pace",
                    lightenValue = pace == null,
                )
            }
        }

        LightBottomBar(
            items = listOf(
                LightBarButton.LightIcon(
                    icon = if (isTimerRunning) LightIcons.PAUSE else LightIcons.PLAY,
                    onClick = if (isSaving) null else onToggleTimer,
                    contentDescription = when {
                        isTimerRunning -> "Pause"
                        (durationSeconds ?: 0) > 0 -> "Resume"
                        else -> "Start"
                    },
                ),
                acceptBarButton(
                    ready = canSave,
                    contentDescription = "Save cardio session",
                    onClick = if (isSaving) null else onSave,
                ),
            ),
        )
    }
}
