package com.wsturgiss.training

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.ScrollState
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
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightBottomBar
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
import com.thelightphone.sdk.ui.gridUnitsAsDp
import com.thelightphone.sdk.ui.lightClickable
import com.wsturgiss.training.model.Exercise
import com.wsturgiss.training.model.LoggedWeightExercise
import com.wsturgiss.training.model.MuscleGroup
import com.wsturgiss.training.model.TrainingPreferences
import com.wsturgiss.training.model.TrainingRepository
import com.wsturgiss.training.model.SetStatus
import com.wsturgiss.training.model.WeightSet
import com.wsturgiss.training.model.WeightUnit
import com.wsturgiss.training.model.WorkoutSession
import com.wsturgiss.training.model.isCardioExercise
import com.wsturgiss.training.model.trainingRepository
import com.wsturgiss.training.model.weightUnitFromStorage
import java.util.Locale
import kotlin.math.roundToLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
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
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

private val detailDateFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM d, yyyy")
private val detailTimeFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a")

data class SessionDetailUiState(
    val weightUnit: WeightUnit = WeightUnit.KG,
    val session: WorkoutSession? = null,
    val loading: Boolean = true,
    val exerciseLibrary: List<Exercise> = emptyList(),
    val muscleGroups: List<MuscleGroup> = emptyList(),
    val draftReps: Int = DEFAULT_REPS,
    val draftWeightKg: Double? = null,
    // See AddSetContent's sessionKey.
    val addSetSession: Long = 0L,
    val scrollToLatestExercise: Boolean = false,
) {
    val hasLoggedData: Boolean
        get() = session?.exercises?.any { it.sets.isNotEmpty() } ?: false

    val hasLoggedSets: Boolean
        get() = session?.exercises?.any { exercise -> exercise.sets.any { it.status == SetStatus.LOGGED } } ?: false
}

private const val DEFAULT_REPS = 10

class SessionDetailViewModel(
    private val initialSessionId: String?,
    private val dataStore: DataStore<Preferences>,
    private val repository: TrainingRepository,
) : LightViewModel<Unit>() {

    private val _uiState = MutableStateFlow(
        if (initialSessionId == null) {
            SessionDetailUiState(session = newDraftWorkoutSession(), loading = false)
        } else {
            SessionDetailUiState(loading = true)
        },
    )
    val uiState: StateFlow<SessionDetailUiState> = _uiState.asStateFlow()

    /** Serialises writes and defers inserting empty draft sessions until an exercise is added. */
    private val persistence = SessionPersistenceCoordinator(
        initiallyPersisted = initialSessionId != null,
        sink = object : SessionPersistenceSink {
            override suspend fun insertSession(session: WorkoutSession) = repository.insertSession(session)
            override suspend fun updateSession(session: WorkoutSession) = repository.updateSession(session)
            override suspend fun completeSession(id: String) = repository.completeSession(id)
            override suspend fun deleteSession(id: String) = repository.deleteSession(id)
        },
    )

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
            repository.ensureSeeded()
            val unit = weightUnitFromStorage(dataStore.data.first()[TrainingPreferences.WEIGHT_UNIT])
            if (initialSessionId == null) {
                _uiState.update { it.copy(weightUnit = unit) }
            } else {
                val session = repository.getSession(initialSessionId)
                _uiState.update { it.copy(weightUnit = unit, session = session, loading = false) }
            }
        }
    }

    fun startAddSet(exerciseIndex: Int) {
        val session = _uiState.value.session
        val sets = session?.exercises?.getOrNull(exerciseIndex)?.sets.orEmpty()
        val lastSet = sets.lastOrNull { it.status == SetStatus.LOGGED }
            ?: sets.lastOrNull().takeUnless { session?.isCompleted == true }
        val prefillReps = lastSet?.reps ?: DEFAULT_REPS
        val prefillWeightKg = normalizeWeightKg(lastSet?.weightKg)
        _uiState.update {
            it.copy(
                draftReps = prefillReps,
                draftWeightKg = prefillWeightKg,
                addSetSession = it.addSetSession + 1,
            )
        }
    }

    fun startEditSet(exerciseIndex: Int, setIndex: Int): Boolean {
        val set = _uiState.value.session?.exercises?.getOrNull(exerciseIndex)?.sets?.getOrNull(setIndex)
            ?: return false
        _uiState.update {
            it.copy(
                draftReps = set.reps,
                draftWeightKg = normalizeWeightKg(set.weightKg),
                addSetSession = it.addSetSession + 1,
            )
        }
        return true
    }

    fun submitSet(exerciseIndex: Int, editingSetIndex: Int?, reps: Int, weightKg: Double?) {
        val normalizedWeightKg = normalizeWeightKg(weightKg)
        val session = _uiState.value.session ?: return
        val updatedSession = if (editingSetIndex != null) {
            session.copy(
                exercises = session.exercises.mapIndexed { index, exercise ->
                    if (index != exerciseIndex) {
                        exercise
                    } else {
                        exercise.copy(
                            sets = editOrPromoteSet(
                                sets = exercise.sets,
                                setIndex = editingSetIndex,
                                reps = reps,
                                weightKg = normalizedWeightKg,
                            ),
                        )
                    }
                },
            )
        } else {
            val newSet = WeightSet(reps = reps, weightKg = normalizedWeightKg, status = SetStatus.LOGGED)
            session.copy(
                exercises = session.exercises.mapIndexed { index, exercise ->
                    if (index == exerciseIndex) {
                        exercise.copy(sets = appendLoggedSet(exercise.sets, newSet))
                    } else {
                        exercise
                    }
                },
            )
        }
        _uiState.update { it.copy(session = updatedSession) }
        persist(updatedSession)
    }

    fun confirmSuggestedSet(exerciseIndex: Int, setIndex: Int) {
        val session = _uiState.value.session ?: return
        val updatedSession = session.copy(
            exercises = session.exercises.mapIndexed { index, exercise ->
                if (index != exerciseIndex) {
                    exercise
                } else {
                    exercise.copy(sets = promoteSuggestedSet(exercise.sets, setIndex))
                }
            },
        )
        _uiState.update { it.copy(session = updatedSession) }
        persist(updatedSession)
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
            it.copy(session = updatedSession, scrollToLatestExercise = true)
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

    fun deleteExerciseAt(index: Int) {
        val session = _uiState.value.session ?: return
        val updatedSession = session.copy(
            exercises = session.exercises.filterIndexed { i, _ -> i != index },
        )
        _uiState.update { it.copy(session = updatedSession) }
        persist(updatedSession)
    }

    suspend fun confirmDeleteWorkout() {
        val activeSessionId = _uiState.value.session?.id ?: return
        withContext(Dispatchers.IO) {
            persistence.delete(activeSessionId)
        }
    }

    /** Returns an error message if no set is logged yet, or null after completing. */
    suspend fun completeWorkout(): String? {
        val activeSessionId = _uiState.value.session?.id
        if (activeSessionId == null || !_uiState.value.hasLoggedSets) {
            return "Log at least one set before completing the workout."
        }
        withContext(Dispatchers.IO) {
            persistence.complete(activeSessionId)
        }
        _uiState.update { state ->
            state.copy(session = state.session?.withoutSuggestedSets())
        }
        return null
    }

    suspend fun flushPendingWrites() {
        withContext(Dispatchers.IO) {
            persistence.flushPending()
        }
    }

    private fun persist(session: WorkoutSession) {
        persistence.recordMutation(session)
        // NonCancellable so a fast system Back can't abort an in-flight insert/update/delete.
        viewModelScope.launch(Dispatchers.IO + NonCancellable) {
            persistence.flushPending()
        }
    }
}

class SessionDetailScreen(
    sealedActivity: SealedLightActivity,
    private val sessionId: String? = null,
) : LightScreen<Unit, SessionDetailViewModel>(sealedActivity) {

    private var navigatingBack = false

    /**
     * Owned by the screen so the Exercises list keeps its position while [Content] is out of
     * composition under a [SubScreen] (Add set, Edit set, Delete set).
     */
    private val overviewScrollState = ScrollState(0)

    override val viewModelClass: Class<SessionDetailViewModel>
        get() = SessionDetailViewModel::class.java

    private val repository = lightContext.trainingRepository()

    private val heartRate = SessionHeartRate(lightContext)

    override fun willShow() = AppForeground.onScreenShow()

    override fun onAppPause() = AppForeground.onAppPause()

    override fun onScreenDestroy() = heartRate.close()

    override fun createViewModel(): SessionDetailViewModel =
        SessionDetailViewModel(sessionId, lightContext.dataStore, repository)

    private fun openPickExercise() {
        navigateTo(
            screenFactory = { activity ->
                SubScreen<Unit>(activity) { pickScreen ->
                    val state by viewModel.uiState.collectAsState()
                    SessionPickExerciseContent(
                        state = state,
                        onBack = { pickScreen.goBack(null) },
                        onSelectExercise = { exercise ->
                            viewModel.selectLibraryExercise(exercise)
                            pickScreen.goBack(Unit)
                        },
                    )
                }
            },
        )
    }

    private fun openAddSet(exerciseIndex: Int, editingSetIndex: Int?) {
        navigateTo(
            screenFactory = { activity ->
                SubScreen<Unit>(activity) { addSetScreen ->
                    val state by viewModel.uiState.collectAsState()
                    AddSetContent(
                        title = state.session?.exercises?.getOrNull(exerciseIndex)?.name ?: "Add set",
                        weightUnit = state.weightUnit,
                        initialReps = state.draftReps,
                        initialWeightKg = state.draftWeightKg,
                        onConfirm = { reps, weightKg ->
                            viewModel.submitSet(exerciseIndex, editingSetIndex, reps, weightKg)
                            addSetScreen.goBack(Unit)
                        },
                        onBack = { addSetScreen.goBack(null) },
                        sessionKey = state.addSetSession,
                    )
                }
            },
        )
    }

    private fun openManageExercises() {
        navigateTo(
            screenFactory = { activity ->
                SubScreen<Boolean>(activity) { manageScreen ->
                    val state by viewModel.uiState.collectAsState()
                    ManageExercisesContent(
                        state = state,
                        onBack = { manageScreen.goBack(null) },
                        onMoveUp = viewModel::moveExerciseUp,
                        onMoveDown = viewModel::moveExerciseDown,
                        onDeleteExercise = { index ->
                            val exercise = state.session?.exercises?.getOrNull(index) ?: return@ManageExercisesContent
                            if (exercise.sets.isEmpty()) {
                                viewModel.deleteExerciseAt(index)
                            } else {
                                openConfirmDeleteExercise(manageScreen, index)
                            }
                        },
                        onDeleteWorkout = {
                            if (state.hasLoggedData) {
                                openConfirmDeleteWorkout(manageScreen)
                            } else {
                                viewModel.viewModelScope.launch {
                                    viewModel.confirmDeleteWorkout()
                                    manageScreen.goBack(true)
                                }
                            }
                        },
                    )
                }
            },
            resultCallback = { deletedWorkout ->
                if (deletedWorkout) {
                    goBack(Unit)
                }
            },
        )
    }

    private fun openConfirmDeleteExercise(manageScreen: SubScreen<Boolean>, exerciseIndex: Int) {
        manageScreen.navigateTo(
            screenFactory = { activity ->
                SubScreen<Unit>(activity) { confirmScreen ->
                    val state by viewModel.uiState.collectAsState()
                    ConfirmDeleteExerciseContent(
                        exerciseName = state.session
                            ?.exercises?.getOrNull(exerciseIndex)?.name ?: "this exercise",
                        onCancel = { confirmScreen.goBack(null) },
                        onConfirm = {
                            viewModel.deleteExerciseAt(exerciseIndex)
                            confirmScreen.goBack(Unit)
                        },
                    )
                }
            },
        )
    }

    private fun openConfirmDeleteWorkout(manageScreen: SubScreen<Boolean>) {
        manageScreen.navigateTo(
            screenFactory = { activity ->
                SubScreen<Boolean>(activity) { confirmScreen ->
                    ConfirmDeleteWorkoutContent(
                        onCancel = { confirmScreen.goBack(null) },
                        onConfirmAndNavigate = {
                            viewModel.viewModelScope.launch {
                                viewModel.confirmDeleteWorkout()
                                confirmScreen.goBack(true)
                            }
                        },
                    )
                }
            },
            resultCallback = { deleted ->
                if (deleted) {
                    manageScreen.goBack(true)
                }
            },
        )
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
                SessionOverviewContent(
                    state = state,
                    scrollState = overviewScrollState,
                    heartRateRow = { SessionHeartRateRow(heartRate, horizontalPadding = 16.dp) },
                    onBack = {
                        if (!navigatingBack) {
                            navigatingBack = true
                            viewModel.viewModelScope.launch {
                                viewModel.flushPendingWrites()
                                goBack(Unit)
                            }
                        }
                    },
                    onAddSet = { exerciseIndex ->
                        viewModel.startAddSet(exerciseIndex)
                        openAddSet(exerciseIndex = exerciseIndex, editingSetIndex = null)
                    },
                    onEditSet = { exerciseIndex, setIndex ->
                        if (viewModel.startEditSet(exerciseIndex, setIndex)) {
                            openAddSet(exerciseIndex = exerciseIndex, editingSetIndex = setIndex)
                        }
                    },
                    onDeleteSet = { exerciseIndex, setIndex, label ->
                        showConfirmDelete(
                            title = "Delete set",
                            message = "Are you sure you want to delete $label? This cannot be undone.",
                            onConfirm = { viewModel.deleteSet(exerciseIndex, setIndex) },
                        )
                    },
                    onConfirmSuggestedSet = viewModel::confirmSuggestedSet,
                    onAddExercise = ::openPickExercise,
                    onManageExercises = ::openManageExercises,
                    onComplete = {
                        viewModel.viewModelScope.launch {
                            val error = viewModel.completeWorkout()
                            if (error != null) {
                                showErrorModal(error)
                            } else {
                                goBack(Unit)
                            }
                        }
                    },
                    onScrolledToLatestExercise = viewModel::consumeScrollToLatestExercise,
                )
            }
        }
    }
}

@Composable
private fun SessionOverviewContent(
    state: SessionDetailUiState,
    scrollState: ScrollState,
    heartRateRow: @Composable () -> Unit,
    onBack: () -> Unit,
    onAddSet: (Int) -> Unit,
    onEditSet: (Int, Int) -> Unit,
    onDeleteSet: (Int, Int, String) -> Unit,
    onConfirmSuggestedSet: (Int, Int) -> Unit,
    onAddExercise: () -> Unit,
    onManageExercises: () -> Unit,
    onComplete: () -> Unit,
    onScrolledToLatestExercise: () -> Unit,
) {
    val session = state.session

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

        if (session != null && !session.isCompleted) heartRateRow()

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
                            variant = LightTextVariant.Detail,
                            lighten = true,
                            modifier = Modifier.padding(bottom = 16.dp),
                        )
                    }

                    if (session.exercises.isEmpty()) {
                        Column(modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp)) {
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

                            val sections = partitionExerciseSets(
                                sets = exercise.sets,
                                isSessionCompleted = session.isCompleted,
                            )

                            if (sections.logged.isEmpty() && sections.suggested.isEmpty()) {
                                LightText(
                                    text = "No sets yet",
                                    variant = LightTextVariant.Detail,
                                    lighten = true,
                                )
                            } else {
                                if (sections.logged.isNotEmpty()) {
                                    LightText(
                                        text = "Logged",
                                        variant = LightTextVariant.Detail,
                                        lighten = true,
                                        modifier = Modifier.padding(top = 4.dp, bottom = 2.dp),
                                    )
                                    sections.logged.forEach { row ->
                                        val label = setRowLabel(row.displayNumber, row.set, state.weightUnit)
                                        SetRow(
                                            label = label,
                                            muted = false,
                                            showConfirm = false,
                                            onEdit = { onEditSet(exerciseIndex, row.setIndex) },
                                            onConfirm = {},
                                            onDelete = { onDeleteSet(exerciseIndex, row.setIndex, label) },
                                        )
                                    }
                                }

                                if (sections.suggested.isNotEmpty()) {
                                    LightText(
                                        text = "From last time",
                                        variant = LightTextVariant.Detail,
                                        lighten = true,
                                        modifier = Modifier.padding(
                                            top = if (sections.logged.isNotEmpty()) 10.dp else 4.dp,
                                            bottom = 2.dp,
                                        ),
                                    )
                                    sections.suggested.forEach { row ->
                                        val label = setRowLabel(row.displayNumber, row.set, state.weightUnit)
                                        SetRow(
                                            label = label,
                                            muted = true,
                                            showConfirm = true,
                                            onEdit = { onEditSet(exerciseIndex, row.setIndex) },
                                            onConfirm = { onConfirmSuggestedSet(exerciseIndex, row.setIndex) },
                                            onDelete = { onDeleteSet(exerciseIndex, row.setIndex, label) },
                                        )
                                    }
                                }
                            }

                            val addSetLabel = if (sections.suggested.isNotEmpty()) "Log set" else "Add set"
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
                LightBarButton.LightIcon(
                    icon = LightIcons.ACCEPT,
                    onClick = onComplete,
                    contentDescription = "Complete workout",
                ).takeIf { session != null && !session.isCompleted },
            ),
        )
    }
}

private fun completionSummary(session: WorkoutSession): String? =
    session.completedAt?.let { "Completed ${formatLocalTime(it)}" }

private fun formatLocalTime(epochMillis: Long): String =
    Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault()).format(detailTimeFormatter)

@Composable
private fun SessionPickExerciseContent(
    state: SessionDetailUiState,
    onBack: () -> Unit,
    onSelectExercise: (Exercise) -> Unit,
) {
    // Cardio has its own flow, so it's left out of this picker.
    val strengthExercises = state.exerciseLibrary.filterNot { isCardioExercise(it, state.muscleGroups) }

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
                val actionIconSizeUnits = 2f
                val actionIconSize = actionIconSizeUnits.gridUnitsAsDp()
                val actionIconHorizontalPadding = 8.dp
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

                            if (index > 0) {
                                LightIcon(
                                    icon = LightIcons.ARROW_DOWN,
                                    size = actionIconSizeUnits,
                                    contentDescription = "Move up",
                                    modifier = Modifier
                                        .align(Alignment.CenterVertically)
                                        .padding(horizontal = actionIconHorizontalPadding)
                                        .rotate(180f)
                                        .lightClickable(onClick = { onMoveUp(index) }),
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.CenterVertically)
                                        .padding(horizontal = actionIconHorizontalPadding)
                                        .size(actionIconSize),
                                )
                            }

                            if (index < session.exercises.size - 1) {
                                LightIcon(
                                    icon = LightIcons.ARROW_DOWN,
                                    size = actionIconSizeUnits,
                                    contentDescription = "Move down",
                                    modifier = Modifier
                                        .align(Alignment.CenterVertically)
                                        .padding(horizontal = actionIconHorizontalPadding)
                                        .lightClickable(onClick = { onMoveDown(index) }),
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.CenterVertically)
                                        .padding(horizontal = actionIconHorizontalPadding)
                                        .size(actionIconSize),
                                )
                            }

                            LightIcon(
                                icon = LightIcons.TRASH,
                                size = actionIconSizeUnits,
                                contentDescription = "Delete exercise",
                                modifier = Modifier
                                    .align(Alignment.CenterVertically)
                                    .padding(horizontal = actionIconHorizontalPadding)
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
                contentDescription = "Accept set from last time",
                modifier = Modifier
                    .padding(start = 12.dp, end = 20.dp)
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

internal data class DisplaySetRow(
    val displayNumber: Int,
    val setIndex: Int,
    val set: WeightSet,
)

internal data class ExerciseSetSections(
    val logged: List<DisplaySetRow>,
    val suggested: List<DisplaySetRow>,
)

internal fun partitionExerciseSets(
    sets: List<WeightSet>,
    isSessionCompleted: Boolean,
): ExerciseSetSections {
    val logged = sets.withIndex()
        .filter { it.value.status == SetStatus.LOGGED }
        .mapIndexed { displayIndex, indexed ->
            DisplaySetRow(
                displayNumber = displayIndex + 1,
                setIndex = indexed.index,
                set = indexed.value,
            )
        }
    val suggested = if (isSessionCompleted) {
        emptyList()
    } else {
        sets.withIndex()
            .filter { it.value.status == SetStatus.SUGGESTED }
            .mapIndexed { displayIndex, indexed ->
                DisplaySetRow(
                    displayNumber = displayIndex + 1,
                    setIndex = indexed.index,
                    set = indexed.value,
                )
            }
    }
    return ExerciseSetSections(logged = logged, suggested = suggested)
}

/**
 * Appends [newSet] (always [SetStatus.LOGGED]) right after any existing [SetStatus.LOGGED] sets,
 * keeping logged sets ordered chronologically ahead of remaining suggestions.
 */
internal fun appendLoggedSet(sets: List<WeightSet>, newSet: WeightSet): List<WeightSet> {
    val logged = sets.filter { it.status == SetStatus.LOGGED }
    val suggested = sets.filter { it.status == SetStatus.SUGGESTED }
    return logged + newSet.copy(status = SetStatus.LOGGED) + suggested
}

/**
 * Updates the set at [setIndex]. Editing an already-[SetStatus.LOGGED] set keeps its position;
 * editing a [SetStatus.SUGGESTED] set promotes it to [SetStatus.LOGGED] at the end of the logged sets.
 */
internal fun editOrPromoteSet(
    sets: List<WeightSet>,
    setIndex: Int,
    reps: Int,
    weightKg: Double?,
): List<WeightSet> {
    val target = sets.getOrNull(setIndex) ?: return sets
    val updated = target.copy(reps = reps, weightKg = weightKg, status = SetStatus.LOGGED)
    if (target.status == SetStatus.LOGGED) {
        return sets.mapIndexed { i, set -> if (i == setIndex) updated else set }
    }
    val remaining = sets.filterIndexed { i, _ -> i != setIndex }
    return appendLoggedSet(remaining, updated)
}

/**
 * Confirms the [SetStatus.SUGGESTED] set at [setIndex], moving it to the end of the [SetStatus.LOGGED] sets.
 */
internal fun promoteSuggestedSet(sets: List<WeightSet>, setIndex: Int): List<WeightSet> {
    val target = sets.getOrNull(setIndex) ?: return sets
    if (target.status == SetStatus.LOGGED) return sets
    val remaining = sets.filterIndexed { i, _ -> i != setIndex }
    return appendLoggedSet(remaining, target.copy(status = SetStatus.LOGGED))
}

internal fun setRowLabel(number: Int, set: WeightSet, unit: WeightUnit): String {
    val weightText = normalizeWeightKg(set.weightKg)?.let { kg ->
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

internal fun newDraftWorkoutSession(
    id: String = UUID.randomUUID().toString(),
    date: LocalDate = LocalDate.now(),
    createdAt: Long = System.currentTimeMillis(),
): WorkoutSession = WorkoutSession(
    id = id,
    name = "Workout $date",
    date = date,
    exercises = emptyList(),
    createdAt = createdAt,
    updatedAt = createdAt,
)

/** Uncompleted sessions with no exercises stay in memory and aren't persisted to Room or backups. */
internal fun shouldPersistSession(session: WorkoutSession): Boolean =
    session.exercises.isNotEmpty() || session.isCompleted

internal interface SessionPersistenceSink {
    suspend fun insertSession(session: WorkoutSession)
    suspend fun updateSession(session: WorkoutSession)
    suspend fun completeSession(id: String)
    suspend fun deleteSession(id: String)
}

internal class SessionPersistenceCoordinator(
    initiallyPersisted: Boolean,
    private val sink: SessionPersistenceSink,
) {
    private data class PendingWrite(
        val revision: Long,
        val session: WorkoutSession,
    )

    private val stateLock = Any()
    private val writeLock = Mutex()
    private var nextRevision = 0L
    private var latestPending: PendingWrite? = null
    private var persistedRevision = 0L
    private var persisted = initiallyPersisted
    private var deleted = false

    val isPersisted: Boolean
        get() = persisted

    fun recordMutation(session: WorkoutSession) {
        synchronized(stateLock) {
            nextRevision += 1L
            latestPending = PendingWrite(revision = nextRevision, session = session)
        }
    }

    suspend fun flushPending() {
        writeLock.withLock {
            flushPendingLocked()
        }
    }

    suspend fun complete(sessionId: String) {
        writeLock.withLock {
            if (deleted) return@withLock
            flushPendingLocked()
            if (persisted) {
                sink.completeSession(sessionId)
            }
        }
    }

    suspend fun delete(sessionId: String) {
        writeLock.withLock {
            if (deleted) return@withLock
            deleted = true
            if (persisted) {
                sink.deleteSession(sessionId)
                persisted = false
            }
        }
    }

    private suspend fun flushPendingLocked() {
        while (!deleted) {
            val pending = synchronized(stateLock) { latestPending } ?: return
            if (pending.revision <= persistedRevision) return

            if (shouldPersistSession(pending.session)) {
                if (!persisted) {
                    sink.insertSession(pending.session)
                    persisted = true
                } else {
                    sink.updateSession(pending.session)
                }
            } else if (persisted) {
                sink.deleteSession(pending.session.id)
                persisted = false
            }
            persistedRevision = pending.revision
        }
    }
}

internal fun formatWeight(value: Double): String {
    val roundedTenths = (value * 10.0).roundToLong()
    return if (roundedTenths % 10L == 0L) {
        (roundedTenths / 10L).toString()
    } else {
        "%.1f".format(Locale.US, roundedTenths / 10.0)
    }
}
