package com.wsturgiss.training

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewModelScope
import com.thelightphone.sdk.LightScreen
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.ui.LightTheme
import com.thelightphone.sdk.ui.LightThemeController
import com.thelightphone.sdk.ui.LightThemeTokens
import com.wsturgiss.training.heartrate.HeartRateSourceClient
import com.wsturgiss.training.model.liveHeartRateConfigFrom
import com.wsturgiss.training.model.trainingRepository
import com.wsturgiss.training.webhook.SessionWebhook
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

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
        SessionDetailViewModel(
            sessionId,
            lightContext.dataStore,
            repository,
            liveSource = { liveHeartRateConfigFrom(lightContext.dataStore.data.first())?.let(::HeartRateSourceClient) },
            requestWebhookSend = { SessionWebhook.requestSend(lightContext) },
        )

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
                        initialWeight = state.draftWeight,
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
                    val exerciseName = state.session
                        ?.exercises?.getOrNull(exerciseIndex)?.name ?: "this exercise"
                    ConfirmDeleteContent(
                        title = "Delete exercise",
                        message = "Are you sure you want to delete $exerciseName and its logged sets? This cannot be undone.",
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
                    ConfirmDeleteContent(
                        title = "Delete workout",
                        message = "Are you sure you want to delete this workout? This cannot be undone.",
                        onCancel = { confirmScreen.goBack(null) },
                        onConfirm = {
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
        val liveHeartRate by viewModel.liveHeartRate.collectAsState()
        val themeColors by LightThemeController.colors.collectAsState()

        LightTheme(colors = themeColors) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(LightThemeTokens.colors.background),
            ) {
                SessionOverviewContent(
                    state = state,
                    liveHeartRate = liveHeartRate,
                    scrollState = overviewScrollState,
                    heartRateRow = { SessionHeartRateRow(heartRate, horizontalPadding = UiConstants.screenHorizontalMargin()) },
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
