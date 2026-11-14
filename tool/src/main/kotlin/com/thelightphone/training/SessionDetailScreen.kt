package com.thelightphone.training

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.unit.dp
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.lifecycle.viewModelScope
import com.thelightphone.sdk.LightScreen
import com.thelightphone.sdk.LightViewModel
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightBottomBar
import com.thelightphone.sdk.ui.LightFullscreenModal
import com.thelightphone.sdk.ui.LightIcon
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightScrollView
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightTheme
import com.thelightphone.sdk.ui.LightThemeController
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.thelightphone.sdk.ui.lightClickable
import com.thelightphone.training.model.Exercise
import com.thelightphone.training.model.LoggedWeightExercise
import com.thelightphone.training.model.MuscleGroup
import com.thelightphone.training.model.TrainingPreferences
import com.thelightphone.training.model.SessionHeartRate
import com.thelightphone.training.model.TrainingRepository
import com.thelightphone.training.model.SetStatus
import com.thelightphone.training.model.WeightSet
import com.thelightphone.training.model.WeightUnit
import com.thelightphone.training.model.WorkoutSession
import com.thelightphone.training.model.heartRateConfigFrom
import com.thelightphone.training.model.trainingRepository
import com.thelightphone.training.model.weightUnitFromStorage
import com.thelightphone.training.webhook.CoachWebhook
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val detailDateFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM d, yyyy")
private val detailTimeFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a")
private const val CARDIO_MUSCLE_GROUP_NAME = "Cardio"

/** Which sub-screen of the session detail flow is currently shown. */
sealed class SessionDetailMode {
    /** Full breakdown of the session's exercises and sets. */
    data object Overview : SessionDetailMode()

    /** Pick an exercise from the library. */
    data object PickExercise : SessionDetailMode()

    /** Combined weight + reps entry for a new set, or to edit an existing one when
     * [editingSetIndex] is set. Editing preserves [SetStatus] (does not auto-promote). */
    data class AddSet(val exerciseIndex: Int, val editingSetIndex: Int? = null) : SessionDetailMode()

    /** List of exercises with reorder/delete controls. */
    data object ManageExercises : SessionDetailMode()

    /** Confirmation before deleting an exercise that already has logged sets. */
    data class ConfirmDeleteExercise(val exerciseIndex: Int) : SessionDetailMode()

    /** Confirmation before deleting the whole workout. */
    data object ConfirmDeleteWorkout : SessionDetailMode()
}

data class SessionDetailUiState(
    val mode: SessionDetailMode = SessionDetailMode.Overview,
    val weightUnit: WeightUnit = WeightUnit.KG,
    val session: WorkoutSession? = null,
    val loading: Boolean = true,
    val exerciseLibrary: List<Exercise> = emptyList(),
    val muscleGroups: List<MuscleGroup> = emptyList(),
    val draftReps: Int = DEFAULT_REPS,
    val draftWeightText: String = "",
    val errorModal: String? = null,
    // Bumped every time a new add-set flow starts; see AddSetContent's sessionKey parameter.
    val addSetSession: Long = 0L,
    // Set when an exercise was just added, so the overview scrolls it into view; consumed once handled.
    val scrollToLatestExercise: Boolean = false,
    val heartRate: SessionHeartRate? = null,
    val heartRateConfigured: Boolean = false,
) {
    val hasLoggedData: Boolean
        get() = session?.exercises?.any { it.sets.isNotEmpty() } ?: false

    val hasLoggedSets: Boolean
        get() = session?.exercises?.any { exercise -> exercise.sets.any { it.status == SetStatus.LOGGED } } ?: false
}

private const val DEFAULT_REPS = 10

class SessionDetailViewModel(
    private val sessionId: String,
    private val dataStore: DataStore<Preferences>,
    private val repository: TrainingRepository,
    /** Asks the coach webhook to send what's due; see [CoachWebhook.requestSend]. */
    private val requestWebhookSend: suspend () -> Unit,
) : LightViewModel<Unit>() {

    private val _uiState = MutableStateFlow(SessionDetailUiState())
    val uiState: StateFlow<SessionDetailUiState> = _uiState.asStateFlow()

    /** Serialises writes, so "Complete workout" lands after any edit made just before it. */
    private val writeLock = Mutex()

    /** Whether the stored session is complete. Tracked separately from [uiState]'s copy, which
     * is only read once and so would miss a completion made from this screen. */
    @Volatile
    private var completed = false

    init {
        reload()
        viewModelScope.launch {
            repository.muscleGroups.collect { groups ->
                _uiState.update { it.copy(muscleGroups = groups) }
            }
        }
        viewModelScope.launch {
            repository.exercises.collect { library ->
                _uiState.update { it.copy(exerciseLibrary = library) }
            }
        }
    }

    private fun reload() {
        viewModelScope.launch(Dispatchers.IO) {
            val unit = weightUnitFromStorage(dataStore.data.first()[TrainingPreferences.WEIGHT_UNIT])
            val session = repository.getSession(sessionId)
            completed = session?.isCompleted == true
            _uiState.update { it.copy(weightUnit = unit, session = session, loading = false) }
        }
        reloadHeartRate()
    }

    /** Back from HeartRateScreen (or anywhere): the heart rate may have changed. */
    override fun onScreenShow(screen: SimpleLightScreen<Unit>) {
        super.onScreenShow(screen)
        reloadHeartRate()
    }

    private fun reloadHeartRate() {
        viewModelScope.launch(Dispatchers.IO) {
            val heartRate = repository.heartRate(sessionId)
            val configured = heartRateConfigFrom(dataStore.data.first()) != null
            _uiState.update { it.copy(heartRate = heartRate, heartRateConfigured = configured) }
        }
    }

    fun startAddSet(exerciseIndex: Int) {
        val sets = _uiState.value.session?.exercises?.getOrNull(exerciseIndex)?.sets.orEmpty()
        val lastSet = sets.lastOrNull { it.status == SetStatus.LOGGED } ?: sets.lastOrNull()
        val prefillReps = lastSet?.reps ?: DEFAULT_REPS
        val prefillWeightText = lastSet?.weightKg
            ?.let { formatWeight(_uiState.value.weightUnit.fromKg(it)) } ?: ""
        _uiState.update {
            it.copy(
                mode = SessionDetailMode.AddSet(exerciseIndex),
                draftReps = prefillReps,
                draftWeightText = prefillWeightText,
                addSetSession = it.addSetSession + 1,
            )
        }
    }

    fun startEditSet(exerciseIndex: Int, setIndex: Int) {
        val set = _uiState.value.session?.exercises?.getOrNull(exerciseIndex)?.sets?.getOrNull(setIndex)
            ?: return
        val prefillWeightText = set.weightKg
            ?.let { formatWeight(_uiState.value.weightUnit.fromKg(it)) } ?: ""
        _uiState.update {
            it.copy(
                mode = SessionDetailMode.AddSet(exerciseIndex, editingSetIndex = setIndex),
                draftReps = set.reps,
                draftWeightText = prefillWeightText,
                addSetSession = it.addSetSession + 1,
            )
        }
    }

    fun cancelAddSet() {
        _uiState.update { it.copy(mode = SessionDetailMode.Overview) }
    }

    fun submitSet(reps: Int, rawWeight: CharSequence) {
        val mode = _uiState.value.mode as? SessionDetailMode.AddSet ?: return
        val exerciseIndex = mode.exerciseIndex
        val trimmed = rawWeight.toString().trim()
        val unit = _uiState.value.weightUnit
        val weightKg: Double? = if (trimmed.isEmpty()) {
            null
        } else {
            val parsed = trimmed.toDoubleOrNull()
            if (parsed == null || parsed < 0) {
                _uiState.update { it.copy(errorModal = "Please enter a valid weight, or leave blank for bodyweight.") }
                return
            }
            unit.toKg(parsed)
        }
        val session = _uiState.value.session ?: return
        val updatedSession = if (mode.editingSetIndex != null) {
            val setIndex = mode.editingSetIndex
            session.copy(
                exercises = session.exercises.mapIndexed { index, exercise ->
                    if (index != exerciseIndex) {
                        exercise
                    } else {
                        exercise.copy(
                            sets = exercise.sets.mapIndexed { i, set ->
                                if (i == setIndex) {
                                    // Editing keeps status (suggested stays suggested).
                                    set.copy(reps = reps, weightKg = weightKg)
                                } else {
                                    set
                                }
                            },
                        )
                    }
                },
            )
        } else {
            // Manually adding a set mid-workout records what you did -> logged.
            val newSet = WeightSet(reps = reps, weightKg = weightKg, status = SetStatus.LOGGED)
            session.copy(
                exercises = session.exercises.mapIndexed { index, exercise ->
                    if (index == exerciseIndex) exercise.copy(sets = exercise.sets + newSet) else exercise
                },
            )
        }
        _uiState.update {
            it.copy(session = updatedSession, mode = SessionDetailMode.Overview)
        }
        persist(updatedSession)
    }

    /** Promotes a suggested set to logged, preserving weight/reps. */
    fun confirmSuggestedSet(exerciseIndex: Int, setIndex: Int) {
        val session = _uiState.value.session ?: return
        val updatedSession = session.copy(
            exercises = session.exercises.mapIndexed { index, exercise ->
                if (index != exerciseIndex) {
                    exercise
                } else {
                    exercise.copy(
                        sets = exercise.sets.mapIndexed { i, set ->
                            if (i == setIndex) set.copy(status = SetStatus.LOGGED) else set
                        },
                    )
                }
            },
        )
        _uiState.update { it.copy(session = updatedSession) }
        persist(updatedSession)
    }

    // --- Adding a whole new exercise to this past session ---

    fun startAddExercise() {
        _uiState.update { it.copy(mode = SessionDetailMode.PickExercise) }
    }

    fun cancelPickExercise() {
        _uiState.update { it.copy(mode = SessionDetailMode.Overview) }
    }

    fun selectLibraryExercise(exercise: Exercise) {
        val state = _uiState.value
        val session = state.session ?: return
        val primaryGroup = state.muscleGroups.find { it.id == exercise.primaryMuscleGroupId }
            ?: MuscleGroup(id = "", name = "Unknown")
        val secondaryGroups = exercise.secondaryMuscleGroupIds.mapNotNull { id ->
            state.muscleGroups.find { it.id == id }
        }
        val newExercise = LoggedWeightExercise(
            exerciseId = exercise.id,
            name = exercise.name,
            muscleGroup = primaryGroup,
            secondaryMuscleGroups = secondaryGroups,
            sets = emptyList(),
        )
        val updatedSession = session.copy(exercises = session.exercises + newExercise)
        _uiState.update {
            it.copy(session = updatedSession, mode = SessionDetailMode.Overview, scrollToLatestExercise = true)
        }
        persist(updatedSession)
    }

    fun consumeScrollToLatestExercise() {
        _uiState.update { it.copy(scrollToLatestExercise = false) }
    }

    fun deleteSet(exerciseIndex: Int, setIndex: Int) {
        val session = _uiState.value.session ?: return
        val updatedSession = session.copy(
            exercises = session.exercises.mapIndexed { index, exercise ->
                if (index == exerciseIndex) {
                    exercise.copy(sets = exercise.sets.filterIndexed { i, _ -> i != setIndex })
                } else {
                    exercise
                }
            },
        )
        _uiState.update { it.copy(session = updatedSession) }
        persist(updatedSession)
    }

    // --- Managing exercises (reorder, delete) ---

    fun startManageExercises() {
        _uiState.update { it.copy(mode = SessionDetailMode.ManageExercises) }
    }

    fun cancelManageExercises() {
        _uiState.update { it.copy(mode = SessionDetailMode.Overview) }
    }

    fun moveExerciseUp(index: Int) {
        if (index <= 0) return
        val session = _uiState.value.session ?: return
        val exercises = session.exercises.toMutableList()
        val temp = exercises[index - 1]
        exercises[index - 1] = exercises[index]
        exercises[index] = temp
        val updatedSession = session.copy(exercises = exercises)
        _uiState.update { it.copy(session = updatedSession) }
        persist(updatedSession)
    }

    fun moveExerciseDown(index: Int) {
        val session = _uiState.value.session ?: return
        if (index >= session.exercises.size - 1) return
        val exercises = session.exercises.toMutableList()
        val temp = exercises[index + 1]
        exercises[index + 1] = exercises[index]
        exercises[index] = temp
        val updatedSession = session.copy(exercises = exercises)
        _uiState.update { it.copy(session = updatedSession) }
        persist(updatedSession)
    }

    fun requestDeleteExercise(index: Int) {
        val exercise = _uiState.value.session?.exercises?.getOrNull(index) ?: return
        if (exercise.sets.isEmpty()) {
            deleteExerciseAt(index)
        } else {
            _uiState.update { it.copy(mode = SessionDetailMode.ConfirmDeleteExercise(index)) }
        }
    }

    fun cancelDeleteExercise() {
        _uiState.update { it.copy(mode = SessionDetailMode.ManageExercises) }
    }

    fun confirmDeleteExercise() {
        val index = (_uiState.value.mode as? SessionDetailMode.ConfirmDeleteExercise)?.exerciseIndex ?: return
        deleteExerciseAt(index)
        _uiState.update { it.copy(mode = SessionDetailMode.ManageExercises) }
    }

    private fun deleteExerciseAt(index: Int) {
        val session = _uiState.value.session ?: return
        val updatedSession = session.copy(
            exercises = session.exercises.filterIndexed { i, _ -> i != index },
        )
        _uiState.update { it.copy(session = updatedSession) }
        persist(updatedSession)
    }

    fun startDeleteWorkout() {
        _uiState.update { it.copy(mode = SessionDetailMode.ConfirmDeleteWorkout) }
    }

    fun cancelDeleteWorkout() {
        _uiState.update { it.copy(mode = SessionDetailMode.ManageExercises) }
    }

    suspend fun confirmDeleteWorkout() {
        val sessionId = _uiState.value.session?.id ?: return
        withContext(Dispatchers.IO) {
            repository.deleteSession(sessionId)
        }
    }

    fun dismissError() {
        _uiState.update { it.copy(errorModal = null) }
    }

    /**
     * Marks the session complete and sends it to the coach webhook (if one is set). Returns
     * false, showing why, when there's nothing to complete yet.
     */
    suspend fun completeWorkout(): Boolean {
        if (!_uiState.value.hasLoggedSets) {
            _uiState.update { it.copy(errorModal = "Log at least one set before completing the workout.") }
            return false
        }
        withContext(Dispatchers.IO) {
            writeLock.withLock {
                repository.completeSession(sessionId)
                completed = true
            }
            requestWebhookSend()
        }
        return true
    }

    private fun persist(session: WorkoutSession) {
        viewModelScope.launch(Dispatchers.IO) {
            writeLock.withLock { repository.updateSession(session) }
            // Editing a completed session re-sends it straight away; an in-progress one waits
            // for "Complete workout" or the webhook's idle fallback.
            if (completed) requestWebhookSend()
        }
    }
}

class SessionDetailScreen(
    sealedActivity: SealedLightActivity,
    private val sessionId: String,
) : LightScreen<Unit, SessionDetailViewModel>(sealedActivity) {

    override val viewModelClass: Class<SessionDetailViewModel>
        get() = SessionDetailViewModel::class.java

    private val repository = lightContext.trainingRepository()

    override fun createViewModel(): SessionDetailViewModel =
        SessionDetailViewModel(sessionId, lightContext.dataStore, repository) {
            CoachWebhook.requestSend(lightContext)
        }

    @Composable
    override fun Content() {
        val state by viewModel.uiState.collectAsState()
        val themeColors by LightThemeController.colors.collectAsState()

        LightTheme(colors = themeColors) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(LightThemeTokens.colors.background),
            ) {
                when (val mode = state.mode) {
                    SessionDetailMode.Overview -> SessionOverviewContent(
                        state = state,
                        onBack = { goBack(Unit) },
                        onAddSet = viewModel::startAddSet,
                        onEditSet = viewModel::startEditSet,
                        onDeleteSet = viewModel::deleteSet,
                        onConfirmSuggestedSet = viewModel::confirmSuggestedSet,
                        onAddExercise = viewModel::startAddExercise,
                        onManageExercises = viewModel::startManageExercises,
                        onComplete = {
                            viewModel.viewModelScope.launch {
                                if (viewModel.completeWorkout()) goBack(Unit)
                            }
                        },
                        onScrolledToLatestExercise = viewModel::consumeScrollToLatestExercise,
                        onOpenHeartRate = { navigateTo(screenFactory = { HeartRateScreen(it, sessionId) }) },
                    )

                    SessionDetailMode.PickExercise -> SessionPickExerciseContent(
                        state = state,
                        onBack = viewModel::cancelPickExercise,
                        onSelectExercise = viewModel::selectLibraryExercise,
                    )

                    is SessionDetailMode.AddSet -> AddSetContent(
                        title = state.session?.exercises?.getOrNull(mode.exerciseIndex)?.name ?: "Add set",
                        weightUnit = state.weightUnit,
                        initialReps = state.draftReps,
                        initialWeightText = state.draftWeightText,
                        onConfirm = viewModel::submitSet,
                        onBack = viewModel::cancelAddSet,
                        sessionKey = state.addSetSession,
                    )

                    SessionDetailMode.ManageExercises -> ManageExercisesContent(
                        state = state,
                        onBack = viewModel::cancelManageExercises,
                        onMoveUp = viewModel::moveExerciseUp,
                        onMoveDown = viewModel::moveExerciseDown,
                        onDeleteExercise = viewModel::requestDeleteExercise,
                        onDeleteWorkout = {
                            if (state.hasLoggedData) {
                                viewModel.startDeleteWorkout()
                            } else {
                                viewModel.viewModelScope.launch {
                                    viewModel.confirmDeleteWorkout()
                                    goBack(Unit)
                                }
                            }
                        },
                    )

                    is SessionDetailMode.ConfirmDeleteExercise -> ConfirmDeleteExerciseContent(
                        exerciseName = state.session
                            ?.exercises?.getOrNull(mode.exerciseIndex)?.name ?: "this exercise",
                        onCancel = viewModel::cancelDeleteExercise,
                        onConfirm = viewModel::confirmDeleteExercise,
                    )

                    SessionDetailMode.ConfirmDeleteWorkout -> {
                        ConfirmDeleteWorkoutContent(
                            onCancel = viewModel::cancelDeleteWorkout,
                            onConfirmAndNavigate = {
                                viewModel.viewModelScope.launch {
                                    viewModel.confirmDeleteWorkout()
                                    goBack(Unit)
                                }
                            },
                        )
                    }
                }

                state.errorModal?.let { message ->
                    LightFullscreenModal(message = message, onClose = viewModel::dismissError)
                }
            }
        }
    }
}

@Composable
private fun SessionOverviewContent(
    state: SessionDetailUiState,
    onBack: () -> Unit,
    onAddSet: (Int) -> Unit,
    onEditSet: (Int, Int) -> Unit,
    onDeleteSet: (Int, Int) -> Unit,
    onConfirmSuggestedSet: (Int, Int) -> Unit,
    onAddExercise: () -> Unit,
    onManageExercises: () -> Unit,
    onComplete: () -> Unit,
    onScrolledToLatestExercise: () -> Unit,
    onOpenHeartRate: () -> Unit,
) {
    val session = state.session
    val scrollState = rememberScrollState()

    LaunchedEffect(state.scrollToLatestExercise) {
        if (state.scrollToLatestExercise) {
            withFrameMillis { }
            scrollState.animateScrollTo(scrollState.maxValue)
            onScrolledToLatestExercise()
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        LightTopBar(
            leftButton = LightBarButton.LightIcon(
                icon = LightIcons.BACK,
                onClick = onBack,
                contentDescription = "Back",
            ),
            center = LightTopBarCenter.Text("Exercises"),
        )

        Column(modifier = Modifier.weight(1f)) {
            if (session == null) {
                if (!state.loading) {
                    Column(modifier = Modifier.fillMaxSize().padding(32.dp)) {
                        LightText(
                            text = "This session couldn't be found.",
                            variant = LightTextVariant.Copy,
                            lighten = true,
                        )
                    }
                }
            } else {
                LightScrollView(
                    scrollState = scrollState,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(UiConstants.SpacedScrollPadding),
                ) {
                    LightText(
                        text = session.date.format(detailDateFormatter),
                        variant = LightTextVariant.Detail,
                        lighten = true,
                        modifier = Modifier.padding(bottom = if (session.isCompleted) 4.dp else 16.dp),
                    )
                    completionSummary(session)?.let { summary ->
                        LightText(
                            text = summary,
                            variant = LightTextVariant.Fine,
                            lighten = true,
                            modifier = Modifier.padding(bottom = 16.dp),
                        )
                    }
                    HeartRateRow(state.heartRate, state.heartRateConfigured, onOpenHeartRate)

                    if (session.exercises.isEmpty()) {
                        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 32.dp)) {
                            LightText(
                                text = "No exercises added yet",
                                variant = LightTextVariant.Copy,
                                lighten = true,
                            )
                            LightText(
                                text = "Tap the add button below to log your first exercise.",
                                variant = LightTextVariant.Detail,
                                lighten = true,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                        }
                    }

                    session.exercises.forEachIndexed { exerciseIndex, exercise ->
                        Column(modifier = Modifier.fillMaxWidth().padding(bottom = 20.dp)) {
                            Row(modifier = Modifier.fillMaxWidth()) {
                                LightText(
                                    text = exercise.name,
                                    variant = LightTextVariant.Copy,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            LightText(
                                text = muscleGroupSummary(exercise),
                                variant = LightTextVariant.Detail,
                                lighten = true,
                                modifier = Modifier.padding(top = 2.dp, bottom = 8.dp),
                            )

                            if (exercise.sets.isEmpty()) {
                                LightText(
                                    text = "No sets yet",
                                    variant = LightTextVariant.Detail,
                                    lighten = true,
                                )
                            } else {
                                val loggedSets = exercise.sets.withIndex()
                                    .filter { it.value.status == SetStatus.LOGGED }
                                val suggestedSets = exercise.sets.withIndex()
                                    .filter { it.value.status == SetStatus.SUGGESTED }

                                if (loggedSets.isNotEmpty()) {
                                    LightText(
                                        text = "Logged",
                                        variant = LightTextVariant.Fine,
                                        lighten = true,
                                        modifier = Modifier.padding(top = 4.dp, bottom = 2.dp),
                                    )
                                    loggedSets.forEachIndexed { _, (setIndex, set) ->
                                        SetRow(
                                            label = setRowLabel(setIndex + 1, set, state.weightUnit),
                                            muted = false,
                                            showConfirm = false,
                                            onEdit = { onEditSet(exerciseIndex, setIndex) },
                                            onConfirm = {},
                                            onDelete = { onDeleteSet(exerciseIndex, setIndex) },
                                        )
                                    }
                                }

                                if (suggestedSets.isNotEmpty()) {
                                    LightText(
                                        text = "Suggested",
                                        variant = LightTextVariant.Fine,
                                        lighten = true,
                                        modifier = Modifier.padding(
                                            top = if (loggedSets.isNotEmpty()) 10.dp else 4.dp,
                                            bottom = 2.dp,
                                        ),
                                    )
                                    suggestedSets.forEachIndexed { _, (setIndex, set) ->
                                        SetRow(
                                            label = setRowLabel(setIndex + 1, set, state.weightUnit),
                                            muted = true,
                                            showConfirm = true,
                                            onEdit = { onEditSet(exerciseIndex, setIndex) },
                                            onConfirm = { onConfirmSuggestedSet(exerciseIndex, setIndex) },
                                            onDelete = { onDeleteSet(exerciseIndex, setIndex) },
                                        )
                                    }
                                }
                            }

                            val hasSuggestedSets = exercise.sets.any { it.status == SetStatus.SUGGESTED }
                            val addSetLabel = if (hasSuggestedSets) "Log set" else "Add set"
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .lightClickable(onClick = { onAddSet(exerciseIndex) })
                                    .padding(top = 8.dp, start = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                LightIcon(
                                    icon = LightIcons.ADD,
                                    size = 2f,
                                    contentDescription = addSetLabel,
                                )
                                LightText(
                                    text = addSetLabel,
                                    variant = LightTextVariant.Detail,
                                    lighten = true,
                                    modifier = Modifier.padding(start = 8.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        LightBottomBar(
            items = listOf(
                LightBarButton.LightIcon(
                    icon = LightIcons.ADD,
                    onClick = onAddExercise,
                    contentDescription = "Add exercise",
                ),
                LightBarButton.LightIcon(
                    icon = LightIcons.SETTINGS,
                    onClick = onManageExercises,
                    contentDescription = "Manage Session",
                ),
            ) + listOfNotNull(
                // Once complete there's nothing left to complete: edits re-send by themselves.
                LightBarButton.LightIcon(
                    icon = LightIcons.ACCEPT,
                    onClick = onComplete,
                    contentDescription = "Complete workout",
                ).takeIf { session != null && !session.isCompleted },
            ),
        )
    }
}

/** "Completed 6:42 PM", plus when the coach webhook last took it; null while in progress. */
private fun completionSummary(session: WorkoutSession): String? {
    val completedAt = session.completedAt ?: return null
    val completed = "Completed ${formatLocalTime(completedAt)}"
    val sent = session.lastSentAt?.let { " - sent to coach ${formatLocalTime(it)}" }.orEmpty()
    return completed + sent
}

private fun formatLocalTime(epochMillis: Long): String =
    Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault()).format(detailTimeFormatter)

@Composable
private fun SessionPickExerciseContent(
    state: SessionDetailUiState,
    onBack: () -> Unit,
    onSelectExercise: (Exercise) -> Unit,
) {
    // Cardio exercises are logged through the dedicated Steady-State/Interval flows (see
    // CardioWorkoutContent.kt / IntervalWorkoutContent.kt), which track duration/distance/pace
    // instead of sets -- so they're excluded from this strength-session picker.
    val cardioGroupIds = state.muscleGroups
        .filter { it.name.equals(CARDIO_MUSCLE_GROUP_NAME, ignoreCase = true) }
        .map { it.id }
        .toSet()
    val strengthExercises = state.exerciseLibrary.filter { it.primaryMuscleGroupId !in cardioGroupIds }

    Column(modifier = Modifier.fillMaxSize()) {
        LightTopBar(
            leftButton = LightBarButton.LightIcon(
                icon = LightIcons.BACK,
                onClick = onBack,
                contentDescription = "Cancel",
            ),
            center = LightTopBarCenter.Text("Pick exercise"),
        )

        Column(modifier = Modifier.weight(1f)) {
            if (strengthExercises.isEmpty()) {
                Column(modifier = Modifier.fillMaxSize().padding(32.dp)) {
                    LightText(
                        text = "No exercises in your library yet",
                        variant = LightTextVariant.Copy,
                        lighten = true,
                    )
                    LightText(
                        text = "Add exercises in Settings first.",
                        variant = LightTextVariant.Detail,
                        lighten = true,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            } else {
                LightScrollView(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(UiConstants.DenseScrollPadding),
                ) {
                    strengthExercises.forEach { exercise ->
                        val primaryName = state.muscleGroups
                            .find { it.id == exercise.primaryMuscleGroupId }
                            ?.name
                        val secondaryNames = exercise.secondaryMuscleGroupIds
                            .mapNotNull { id -> state.muscleGroups.find { it.id == id }?.name }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .lightClickable(onClick = { onSelectExercise(exercise) })
                                .padding(vertical = 6.dp),
                        ) {
                            LightText(text = exercise.name, variant = LightTextVariant.Copy)
                            if (primaryName != null) {
                                val subtitle = if (secondaryNames.isEmpty()) primaryName
                                    else "$primaryName, Also: ${secondaryNames.joinToString(", ")}"
                                LightText(
                                    text = subtitle,
                                    variant = LightTextVariant.Detail,
                                    lighten = true,
                                    modifier = Modifier.padding(top = 4.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ManageExercisesContent(
    state: SessionDetailUiState,
    onBack: () -> Unit,
    onMoveUp: (Int) -> Unit,
    onMoveDown: (Int) -> Unit,
    onDeleteExercise: (Int) -> Unit,
    onDeleteWorkout: () -> Unit,
) {
    val session = state.session

    Column(modifier = Modifier.fillMaxSize()) {
        LightTopBar(
            leftButton = LightBarButton.LightIcon(
                icon = LightIcons.BACK,
                onClick = onBack,
                contentDescription = "Back",
            ),
            center = LightTopBarCenter.Text("Manage exercises"),
        )

        Column(modifier = Modifier.weight(1f)) {
            if (session == null || session.exercises.isEmpty()) {
                Column(modifier = Modifier.fillMaxSize().padding(32.dp)) {
                    LightText(
                        text = "No exercises to manage",
                        variant = LightTextVariant.Copy,
                        lighten = true,
                    )
                }
            } else {
                LightScrollView(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(UiConstants.DenseScrollPadding),
                ) {
                    session.exercises.forEachIndexed { index, exercise ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 12.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                LightText(
                                    text = exercise.name,
                                    variant = LightTextVariant.Copy,
                                )
                                LightText(
                                    text = muscleGroupSummary(exercise),
                                    variant = LightTextVariant.Detail,
                                    lighten = true,
                                    modifier = Modifier.padding(top = 4.dp),
                                )
                            }

                            // Reorder controls
                            if (index > 0) {
                                LightIcon(
                                    icon = LightIcons.ARROW_DOWN,
                                    size = 2f,
                                    contentDescription = "Move up",
                                    modifier = Modifier
                                        .align(Alignment.CenterVertically)
                                        .padding(horizontal = 8.dp)
                                        .rotate(180f)
                                        .lightClickable(onClick = { onMoveUp(index) }),
                                )
                            } else {
                                Box(modifier = Modifier.size(24.dp)) // Spacer for alignment
                            }

                            if (index < session.exercises.size - 1) {
                                LightIcon(
                                    icon = LightIcons.ARROW_DOWN,
                                    size = 2f,
                                    contentDescription = "Move down",
                                    modifier = Modifier
                                        .align(Alignment.CenterVertically)
                                        .padding(horizontal = 8.dp)
                                        .lightClickable(onClick = { onMoveDown(index) }),
                                )
                            } else {
                                Box(modifier = Modifier.size(24.dp)) // Spacer for alignment
                            }

                            // Delete exercise
                            LightIcon(
                                icon = LightIcons.TRASH,
                                size = 2f,
                                contentDescription = "Delete exercise",
                                modifier = Modifier
                                    .align(Alignment.CenterVertically)
                                    .padding(horizontal = 8.dp)
                                    .lightClickable(onClick = { onDeleteExercise(index) }),
                            )
                        }
                    }
                }
            }
        }

        LightBottomBar(
            items = listOf(
                LightBarButton.LightIcon(
                    icon = LightIcons.TRASH,
                    onClick = onDeleteWorkout,
                    contentDescription = "Delete workout",
                ),
            ),
        )
    }
}

@Composable
private fun ConfirmDeleteExerciseContent(
    exerciseName: String,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        LightTopBar(
            leftButton = LightBarButton.LightIcon(
                icon = LightIcons.BACK,
                onClick = onCancel,
                contentDescription = "Cancel",
            ),
            center = LightTopBarCenter.Text("Delete exercise"),
        )

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(32.dp),
            contentAlignment = Alignment.Center,
        ) {
            LightText(
                text = "Are you sure you want to delete $exerciseName and its logged sets? This cannot be undone.",
                variant = LightTextVariant.Copy,
            )
        }

        LightBottomBar(
            items = listOf(
                LightBarButton.LightIcon(
                    icon = LightIcons.DENY,
                    onClick = onCancel,
                    contentDescription = "Cancel",
                ),
                LightBarButton.LightIcon(
                    icon = LightIcons.ACCEPT,
                    onClick = onConfirm,
                    contentDescription = "Delete",
                ),
            ),
        )
    }
}

@Composable
private fun ConfirmDeleteWorkoutContent(
    onCancel: () -> Unit,
    onConfirmAndNavigate: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        LightTopBar(
            leftButton = LightBarButton.LightIcon(
                icon = LightIcons.BACK,
                onClick = onCancel,
                contentDescription = "Cancel",
            ),
            center = LightTopBarCenter.Text("Delete workout"),
        )

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(32.dp),
            contentAlignment = Alignment.Center,
        ) {
            LightText(
                text = "Are you sure you want to delete this workout? This cannot be undone.",
                variant = LightTextVariant.Copy,
            )
        }

        LightBottomBar(
            items = listOf(
                LightBarButton.LightIcon(
                    icon = LightIcons.DENY,
                    onClick = onCancel,
                    contentDescription = "Cancel",
                ),
                LightBarButton.LightIcon(
                    icon = LightIcons.ACCEPT,
                    onClick = onConfirmAndNavigate,
                    contentDescription = "Delete",
                ),
            ),
        )
    }
}


@Composable
private fun SetRow(
    label: String,
    muted: Boolean,
    showConfirm: Boolean,
    onEdit: () -> Unit,
    onConfirm: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp, horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LightText(
            text = label,
            variant = LightTextVariant.Detail,
            lighten = muted,
            modifier = Modifier
                .weight(1f)
                .lightClickable(onClick = onEdit),
        )
        if (showConfirm) {
            LightIcon(
                icon = LightIcons.ACCEPT,
                size = 2f,
                contentDescription = "Accept suggested set",
                modifier = Modifier
                    .padding(end = 8.dp)
                    .lightClickable(onClick = onConfirm),
            )
        }
        LightIcon(
            icon = LightIcons.TRASH,
            size = 2f,
            contentDescription = "Delete set",
            modifier = Modifier.lightClickable(onClick = onDelete),
        )
    }
}

private fun setRowLabel(number: Int, set: WeightSet, unit: WeightUnit): String {
    val weightText = set.weightKg?.let { kg ->
        val displayValue = unit.fromKg(kg)
        "${formatWeight(displayValue)} ${unit.displayName}"
    } ?: "bodyweight"
    return "Set $number: ${set.reps} reps @ $weightText"
}

private fun muscleGroupSummary(exercise: LoggedWeightExercise): String {
    val primary = exercise.muscleGroup.name
    return if (exercise.secondaryMuscleGroups.isEmpty()) primary
    else "$primary, Also: ${exercise.secondaryMuscleGroups.joinToString(", ") { it.name }}"
}

private fun formatWeight(value: Double): String =
    if (value == value.toLong().toDouble()) value.toLong().toString() else "%.1f".format(value)
