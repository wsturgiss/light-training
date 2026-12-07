package com.wsturgiss.training

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.thelightphone.sdk.LightScreen
import com.thelightphone.sdk.LightViewModel
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightBottomBar
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightTheme
import com.thelightphone.sdk.ui.LightThemeController
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.thelightphone.sdk.ui.LightIcons
import com.wsturgiss.training.model.CardioSession
import com.wsturgiss.training.model.DistanceUnit
import com.wsturgiss.training.model.TrackedField
import com.wsturgiss.training.model.TrainingPreferences
import com.wsturgiss.training.model.TrainingRepository
import com.wsturgiss.training.model.distanceUnitFromStorage
import com.wsturgiss.training.model.trainingRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

private val cardioDetailDateFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM d, yyyy")

data class CardioSessionDetailUiState(
    val session: CardioSession? = null,
    val exerciseName: String = "",
    val trackedFields: Set<TrackedField> = emptySet(),
    val loading: Boolean = true,
    val distanceUnit: DistanceUnit = DistanceUnit.KM,
    val draftDurationSeconds: Int? = null,
    val draftDistanceTenths: Int? = null,
) {
    val displayPace: String?
        get() {
            val current = session ?: return null
            if (TrackedField.PACE !in trackedFields || current.pace == null) return null
            return formatPaceFromKm(current.durationSeconds, current.distanceKm, distanceUnit) ?: current.pace
        }

    val draftPace: String?
        get() = computeCardioPace(
            trackedFields = trackedFields,
            durationSeconds = draftDurationSeconds,
            distanceTenths = draftDistanceTenths,
            distanceUnit = distanceUnit,
        )

    val canSaveEdit: Boolean get() = (draftDurationSeconds ?: 0) > 0
}

class CardioSessionDetailViewModel(
    private val sessionId: String,
    private val dataStore: DataStore<Preferences>,
    private val repository: TrainingRepository,
) : LightViewModel<Unit>() {

    private val _uiState = MutableStateFlow(CardioSessionDetailUiState())
    val uiState: StateFlow<CardioSessionDetailUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch(Dispatchers.IO) {
            val session = repository.getCardioSession(sessionId)
            val exercise = session?.let { s -> repository.exercises.first().find { it.id == s.exerciseId } }
            val unit = distanceUnitFromStorage(dataStore.data.first()[TrainingPreferences.DISTANCE_UNIT])
            _uiState.update {
                it.copy(
                    session = session,
                    exerciseName = exercise?.name ?: "Cardio",
                    trackedFields = exercise?.trackedFields.orEmpty(),
                    distanceUnit = unit,
                    loading = false,
                )
            }
        }
    }

    fun startEdit() {
        val session = _uiState.value.session ?: return
        val unit = _uiState.value.distanceUnit
        _uiState.update {
            it.copy(
                draftDurationSeconds = session.durationSeconds,
                draftDistanceTenths = session.distanceKm?.let { km -> (unit.fromKm(km) * 10).roundToInt() },
            )
        }
    }

    fun commitDraftDuration(seconds: Int) {
        _uiState.update {
            it.copy(draftDurationSeconds = seconds.takeIf { s -> s > 0 })
        }
    }

    fun commitDraftDistanceTenths(tenths: Int?) {
        _uiState.update {
            it.copy(draftDistanceTenths = tenths?.takeIf { t -> t > 0 })
        }
    }

    suspend fun saveEdit() {
        val state = _uiState.value
        val duration = state.draftDurationSeconds?.takeIf { it > 0 } ?: return
        val distanceKm = state.draftDistanceTenths?.takeIf { it > 0 }?.let { state.distanceUnit.toKm(it / 10.0) }
        val pace = state.draftPace
        withContext(Dispatchers.IO) {
            repository.updateCardioSession(id = sessionId, durationSeconds = duration, distanceKm = distanceKm, pace = pace)
        }
        _uiState.update {
            it.copy(
                session = it.session?.copy(durationSeconds = duration, distanceKm = distanceKm, pace = pace),
            )
        }
    }

    suspend fun confirmDelete() {
        withContext(Dispatchers.IO) {
            repository.deleteCardioSession(sessionId)
        }
    }
}

private enum class CardioManageResult { SAVED, DELETED }

class CardioSessionDetailScreen(
    sealedActivity: SealedLightActivity,
    private val sessionId: String,
) : LightScreen<Unit, CardioSessionDetailViewModel>(sealedActivity) {

    override val viewModelClass: Class<CardioSessionDetailViewModel>
        get() = CardioSessionDetailViewModel::class.java

    private val repository = lightContext.trainingRepository()

    override fun createViewModel(): CardioSessionDetailViewModel =
        CardioSessionDetailViewModel(sessionId, lightContext.dataStore, repository)

    private fun openManage() {
        navigateTo(
            screenFactory = { activity ->
                SubScreen<CardioManageResult>(activity) { manageScreen ->
                    ManageCardioSessionContent(
                        onBack = { manageScreen.goBack(null) },
                        onEdit = {
                            viewModel.startEdit()
                            openEdit(manageScreen)
                        },
                        onDelete = { openConfirmDelete(manageScreen) },
                    )
                }
            },
            resultCallback = { result ->
                if (result == CardioManageResult.DELETED) {
                    goBack(Unit)
                }
            },
        )
    }

    private fun openEdit(manageScreen: SubScreen<CardioManageResult>) {
        manageScreen.navigateTo(
            screenFactory = { activity ->
                SubScreen<Boolean>(activity) { editScreen ->
                    val state by viewModel.uiState.collectAsState()
                    EditCardioSessionContent(
                        state = state,
                        onEditDuration = { openEditDuration(editScreen) },
                        onEditDistance = { openEditDistance(editScreen) },
                        onBack = { editScreen.goBack(null) },
                        onSave = {
                            if (!state.canSaveEdit) {
                                editScreen.showErrorModal("Set a duration before saving.")
                            } else {
                                viewModel.viewModelScope.launch {
                                    viewModel.saveEdit()
                                    editScreen.goBack(true)
                                }
                            }
                        },
                    )
                }
            },
            resultCallback = { saved ->
                if (saved) {
                    manageScreen.goBack(CardioManageResult.SAVED)
                }
            },
        )
    }

    private fun openEditDuration(editScreen: SubScreen<Boolean>) {
        editScreen.navigateTo(
            screenFactory = { activity ->
                SubScreen<Unit>(activity) { durationScreen ->
                    val state by viewModel.uiState.collectAsState()
                    var pickerSeconds by remember(state.draftDurationSeconds) {
                        mutableStateOf(state.draftDurationSeconds ?: 0)
                    }
                    DurationNudgeEntryContent(
                        title = "Duration",
                        seconds = pickerSeconds,
                        onSecondsChange = { pickerSeconds = it },
                        onDone = {
                            viewModel.commitDraftDuration(pickerSeconds)
                            durationScreen.goBack(Unit)
                        },
                        onBack = { durationScreen.goBack(null) },
                    )
                }
            },
        )
    }

    private fun openEditDistance(editScreen: SubScreen<Boolean>) {
        editScreen.navigateTo(
            screenFactory = { activity ->
                SubScreen<Unit>(activity) { distanceScreen ->
                    val state by viewModel.uiState.collectAsState()
                    DistanceNudgeEntryContent(
                        title = "Distance (${state.distanceUnit.displayName})",
                        initialTenths = state.draftDistanceTenths,
                        onConfirm = {
                            viewModel.commitDraftDistanceTenths(it)
                            distanceScreen.goBack(Unit)
                        },
                        onBack = { distanceScreen.goBack(null) },
                    )
                }
            },
        )
    }

    private fun openConfirmDelete(manageScreen: SubScreen<CardioManageResult>) {
        manageScreen.navigateTo(
            screenFactory = { activity ->
                SubScreen<Boolean>(activity) { confirmScreen ->
                    val state by viewModel.uiState.collectAsState()
                    ConfirmDeleteCardioSessionContent(
                        exerciseName = state.exerciseName,
                        onCancel = { confirmScreen.goBack(null) },
                        onConfirm = {
                            viewModel.viewModelScope.launch {
                                viewModel.confirmDelete()
                                confirmScreen.goBack(true)
                            }
                        },
                    )
                }
            },
            resultCallback = { deleted ->
                if (deleted) {
                    manageScreen.goBack(CardioManageResult.DELETED)
                }
            },
        )
    }

    @Composable
    override fun Content() {
        val state by viewModel.uiState.collectAsState()
        val themeColors by LightThemeController.colors.collectAsState()

        LightTheme(colors = themeColors) {
            CardioSessionOverviewContent(
                state = state,
                onBack = { goBack(Unit) },
                onManage = ::openManage,
            )
        }
    }
}

@Composable
private fun CardioSessionOverviewContent(
    state: CardioSessionDetailUiState,
    onBack: () -> Unit,
    onManage: () -> Unit,
) {
    val session = state.session

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(LightThemeTokens.colors.background),
    ) {
        LightTopBar(
            leftButton = LightBarButton.LightIcon(
                icon = LightIcons.BACK,
                onClick = onBack,
                contentDescription = "Back",
            ),
            center = LightTopBarCenter.Text(state.exerciseName),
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
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 32.dp, vertical = 16.dp),
                ) {
                    LightText(
                        text = session.date.format(cardioDetailDateFormatter),
                        variant = LightTextVariant.Detail,
                        lighten = true,
                        modifier = Modifier.padding(bottom = 16.dp),
                    )
                    DetailRow(label = "Duration", value = formatDuration(session.durationSeconds))
                    session.distanceKm?.let {
                        DetailRow(
                            label = "Distance",
                            value = "${formatDistance(state.distanceUnit.fromKm(it))} ${state.distanceUnit.displayName}",
                        )
                    }
                    state.displayPace?.let { DetailRow(label = "Pace", value = it) }
                }
            }
        }

        if (session != null) {
            LightBottomBar(
                items = listOf(
                    null,
                    LightBarButton.LightIcon(
                        icon = LightIcons.SETTINGS,
                        onClick = onManage,
                        contentDescription = "Manage session",
                    ),
                ),
            )
        }
    }
}

@Composable
private fun ManageCardioSessionContent(
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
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
                contentDescription = "Back",
            ),
            center = LightTopBarCenter.Text("Manage session"),
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 32.dp, vertical = 8.dp),
        ) {
            LightEditableRow(
                label = "Edit session",
                onClick = onEdit,
                editable = false,
            )
        }

        LightBottomBar(
            items = listOf(
                LightBarButton.LightIcon(
                    icon = LightIcons.TRASH,
                    onClick = onDelete,
                    contentDescription = "Delete session",
                ),
            ),
        )
    }
}

@Composable
private fun EditCardioSessionContent(
    state: CardioSessionDetailUiState,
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
            center = LightTopBarCenter.Text(state.exerciseName),
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 32.dp, vertical = 16.dp),
        ) {
            LightEditableRow(
                superscript = "Duration",
                label = state.draftDurationSeconds?.let { formatDuration(it) } ?: "Not set",
                onClick = onEditDuration,
            )
            if (TrackedField.DISTANCE in state.trackedFields) {
                LightEditableRow(
                    superscript = "Distance",
                    label = state.draftDistanceTenths?.let { "%.1f %s".format(it / 10.0, state.distanceUnit.displayName) }
                        ?: "Not set",
                    onClick = onEditDistance,
                )
            }
            if (TrackedField.PACE in state.trackedFields && TrackedField.DISTANCE in state.trackedFields) {
                DetailRow(label = "Pace", value = state.draftPace ?: "Add duration and distance to see pace")
            }
        }

        LightBottomBar(
            items = listOf(
                acceptBarButton(
                    ready = state.canSaveEdit,
                    contentDescription = "Save changes",
                    onClick = onSave,
                ),
            ),
        )
    }
}

@Composable
internal fun DetailRow(label: String, value: String) {
    Column(modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
        LightText(
            text = label,
            variant = LightTextVariant.Detail,
            lighten = true,
            modifier = Modifier.padding(bottom = 4.dp),
        )
        LightText(text = value, variant = LightTextVariant.Copy)
    }
}

@Composable
private fun ConfirmDeleteCardioSessionContent(
    exerciseName: String,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(LightThemeTokens.colors.background),
    ) {
        LightTopBar(
            leftButton = LightBarButton.LightIcon(
                icon = LightIcons.BACK,
                onClick = onCancel,
                contentDescription = "Cancel",
            ),
            center = LightTopBarCenter.Text("Delete session"),
        )

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(32.dp),
            contentAlignment = Alignment.Center,
        ) {
            LightText(
                text = "Are you sure you want to delete this $exerciseName session? This cannot be undone.",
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
