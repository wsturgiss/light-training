package com.wsturgiss.training

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.lifecycle.viewModelScope
import com.thelightphone.sdk.LightViewModel
import com.thelightphone.sdk.SimpleLightScreen
import com.wsturgiss.training.heartrate.LiveHeartRatePoller
import com.wsturgiss.training.heartrate.LiveHeartRateSource
import com.wsturgiss.training.heartrate.LiveHeartRateState
import com.wsturgiss.training.model.Exercise
import com.wsturgiss.training.model.LoggedWeightExercise
import com.wsturgiss.training.model.MuscleGroup
import com.wsturgiss.training.model.SetStatus
import com.wsturgiss.training.model.TrainingPreferences
import com.wsturgiss.training.model.TrainingRepository
import com.wsturgiss.training.model.WeightSet
import com.wsturgiss.training.model.WorkoutSession
import com.wsturgiss.training.model.weightUnitFromStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SessionDetailViewModel(
    private val initialSessionId: String?,
    private val dataStore: DataStore<Preferences>,
    private val repository: TrainingRepository,
    /** The live heart-rate source, or null when no source is set up or live heart rate is off. */
    liveSource: suspend () -> LiveHeartRateSource? = { null },
    /** Asks the webhook to send what's due (see SessionWebhook.requestSend). */
    private val requestWebhookSend: suspend () -> Unit = {},
) : LightViewModel<Unit>() {

    private val livePoller = LiveHeartRatePoller(liveSource)

    /** Live heart rate for an in-progress workout; [LiveHeartRateState.Off] once it is complete. */
    val liveHeartRate: StateFlow<LiveHeartRateState> = livePoller.state

    /** Polls only while this screen is showing and the workout is in progress. */
    override fun onScreenShow(screen: SimpleLightScreen<Unit>) {
        super.onScreenShow(screen)
        if (_uiState.value.session?.isCompleted != true) livePoller.start(viewModelScope)
    }

    override fun onScreenHide(screen: SimpleLightScreen<Unit>) {
        super.onScreenHide(screen)
        livePoller.stop()
    }

    override fun onAppPause() {
        super.onAppPause()
        livePoller.stop()
    }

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
                if (session?.isCompleted == true) livePoller.stop()
            }
        }
    }

    fun startAddSet(exerciseIndex: Int) {
        val session = _uiState.value.session
        val sets = session?.exercises?.getOrNull(exerciseIndex)?.sets.orEmpty()
        val lastSet = sets.lastOrNull { it.status == SetStatus.LOGGED }
            ?: sets.lastOrNull().takeUnless { session?.isCompleted == true }
        val prefillReps = lastSet?.reps ?: DEFAULT_REPS
        val prefillWeight = InitialWeight.fromSet(lastSet)
        _uiState.update {
            it.copy(
                draftReps = prefillReps,
                draftWeight = prefillWeight,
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
                draftWeight = InitialWeight.fromSet(set),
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
        livePoller.stop()
        withContext(Dispatchers.IO) {
            persistence.complete(activeSessionId)
            requestWebhookSend()
        }
        _uiState.update { state ->
            state.copy(session = state.session?.withoutSuggestedSets())
        }
        return null
    }

    /** Also asks the webhook to send, which picks up edits to a workout that was already complete. */
    suspend fun flushPendingWrites() {
        withContext(Dispatchers.IO) {
            persistence.flushPending()
            requestWebhookSend()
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
