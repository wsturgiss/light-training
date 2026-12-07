package com.wsturgiss.training

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import com.thelightphone.sdk.LightScreen
import com.thelightphone.sdk.LightViewModel
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.rememberKeyboardOptions
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightBottomBar
import com.thelightphone.sdk.ui.LightFullscreenModal
import com.thelightphone.sdk.ui.LightIcon
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightScrollView
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextInputEditor
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightTheme
import com.thelightphone.sdk.ui.LightThemeController
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.thelightphone.sdk.ui.gridUnitsAsDp
import com.thelightphone.sdk.ui.lightClickable
import com.wsturgiss.training.model.PlanProgress
import com.wsturgiss.training.model.PlanSlot
import com.wsturgiss.training.model.PlanSlotKind
import com.wsturgiss.training.model.PlanSummary
import com.wsturgiss.training.model.TrainingPlan
import com.wsturgiss.training.model.TrainingRepository
import com.wsturgiss.training.model.trainingRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.format.DateTimeFormatter

private val weekFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM d")
private const val REORDER_ICON_SIZE_UNITS = 2f

sealed class PlanMode {
    data object Overview : PlanMode()

    data object Edit : PlanMode()

    data object SessionsPerWeek : PlanMode()

    data class SlotDetail(val index: Int) : PlanMode()

    /** [index] is null when adding a new slot. */
    data class SlotName(val index: Int?) : PlanMode()
}

data class PlanUiState(
    val mode: PlanMode = PlanMode.Overview,
    val loading: Boolean = true,
    val summary: PlanSummary? = null,
    val errorModal: String? = null,
    val wheelSession: Long = 0L,
)

class PlanViewModel(
    private val repository: TrainingRepository,
) : LightViewModel<Unit>() {

    private val _uiState = MutableStateFlow(PlanUiState())
    val uiState: StateFlow<PlanUiState> = _uiState.asStateFlow()

    private val saveLock = Mutex()

    @Volatile
    private var saveRevision = 0L

    init {
        reload()
    }

    override fun onScreenShow(screen: SimpleLightScreen<Unit>) {
        super.onScreenShow(screen)
        reload()
    }

    private fun reload() {
        viewModelScope.launch(Dispatchers.IO) {
            saveLock.withLock {
                repository.ensureSeeded()
                val summary = repository.planSummary()
                _uiState.update { it.copy(summary = summary, loading = false) }
            }
        }
    }

    private val plan: TrainingPlan? get() = _uiState.value.summary?.plan
    private val currentNextIndex: Int get() = _uiState.value.summary?.nextSlotIndex ?: 0

    /** Opens the editor, creating the default plan first if none is saved. */
    fun startEdit() {
        val state = _uiState.value
        if (state.loading) return
        if (state.summary != null) {
            setMode(PlanMode.Edit)
            return
        }
        val revision = ++saveRevision
        viewModelScope.launch(Dispatchers.IO) {
            saveLock.withLock {
                if (repository.currentPlan() == null) {
                    repository.savePlan(TrainingPlan.default(System.currentTimeMillis()))
                }
                val summary = repository.planSummary()
                if (revision == saveRevision) {
                    _uiState.update { it.copy(summary = summary, mode = PlanMode.Edit) }
                }
            }
        }
    }

    fun backToOverview() = setMode(PlanMode.Overview)

    fun backToEdit() = setMode(PlanMode.Edit)

    fun startEditSessionsPerWeek() {
        _uiState.update { it.copy(mode = PlanMode.SessionsPerWeek, wheelSession = it.wheelSession + 1) }
    }

    fun submitSessionsPerWeek(value: Int) {
        val plan = plan ?: return
        save(plan.withSessionsPerWeek(value), nextSlotIndex = currentNextIndex)
        setMode(PlanMode.Edit)
    }

    fun openSlot(index: Int) = setMode(PlanMode.SlotDetail(index))

    fun startAddSlot() = setMode(PlanMode.SlotName(index = null))

    fun startRenameSlot(index: Int) = setMode(PlanMode.SlotName(index))

    fun cancelSlotName() {
        val mode = _uiState.value.mode as? PlanMode.SlotName ?: return
        setMode(mode.index?.let { PlanMode.SlotDetail(it) } ?: PlanMode.Edit)
    }

    fun submitSlotName(raw: CharSequence) {
        val mode = _uiState.value.mode as? PlanMode.SlotName ?: return
        val plan = plan ?: return
        val name = raw.toString().trim()
        if (name.isEmpty()) {
            _uiState.update { it.copy(errorModal = "Please enter a name.") }
            return
        }
        if (mode.index == null) {
            val updated = plan.withSlotAdded(
                slot = PlanSlot(name, PlanSlotKind.STRENGTH),
                currentNextIndex = currentNextIndex,
                now = System.currentTimeMillis(),
            )
            save(updated, nextSlotIndex = updated.rotationStartIndex)
            setMode(PlanMode.Edit)
        } else {
            val updated = plan.withSlotRenamed(mode.index, name)
            save(updated, nextSlotIndex = currentNextIndex)
            setMode(PlanMode.SlotDetail(mode.index))
        }
    }

    fun toggleSlotKind(index: Int) {
        val plan = plan ?: return
        val updated = plan.withSlotKindToggled(
            index = index,
            currentNextIndex = currentNextIndex,
            now = System.currentTimeMillis(),
        )
        save(updated, nextSlotIndex = updated.rotationStartIndex)
    }

    fun makeSlotNext(index: Int) {
        val plan = plan ?: return
        val updated = plan.withNextSlot(index = index, now = System.currentTimeMillis())
        save(updated, nextSlotIndex = updated.rotationStartIndex)
        setMode(PlanMode.Edit)
    }

    fun moveSlot(index: Int, delta: Int) {
        val plan = plan ?: return
        val updated = plan.withSlotMoved(
            index = index,
            delta = delta,
            currentNextIndex = currentNextIndex,
            now = System.currentTimeMillis(),
        )
        if (updated === plan) return
        save(updated, nextSlotIndex = updated.rotationStartIndex)
    }

    fun deleteSlot(index: Int) {
        val plan = plan ?: return
        if (plan.rotation.size <= 1) {
            _uiState.update { it.copy(errorModal = "A plan needs at least one session in its rotation.") }
            return
        }
        val updated = plan.withSlotDeleted(
            index = index,
            currentNextIndex = currentNextIndex,
            now = System.currentTimeMillis(),
        )
        save(updated, nextSlotIndex = updated.rotationStartIndex)
        setMode(PlanMode.Edit)
    }

    fun dismissError() {
        _uiState.update { it.copy(errorModal = null) }
    }

    private fun save(plan: TrainingPlan, nextSlotIndex: Int) {
        val revision = ++saveRevision
        _uiState.update { state ->
            state.copy(
                summary = state.summary?.copy(
                    plan = plan,
                    nextSlotIndex = nextSlotIndex.coerceIn(0, plan.rotation.lastIndex),
                ),
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            saveLock.withLock {
                repository.savePlan(plan)
                val summary = repository.planSummary()
                if (revision == saveRevision) {
                    _uiState.update { it.copy(summary = summary) }
                }
            }
        }
    }

    private fun setMode(mode: PlanMode) {
        _uiState.update { it.copy(mode = mode) }
    }
}

class PlanScreen(
    sealedActivity: SealedLightActivity,
) : LightScreen<Unit, PlanViewModel>(sealedActivity) {

    private val repository = lightContext.trainingRepository()

    override val viewModelClass: Class<PlanViewModel>
        get() = PlanViewModel::class.java

    override fun createViewModel(): PlanViewModel = PlanViewModel(repository)

    @Composable
    override fun Content() {
        val state by viewModel.uiState.collectAsState()
        val themeColors by LightThemeController.colors.collectAsState()
        val keyboardOptionsFlow = rememberKeyboardOptions()

        LightTheme(colors = themeColors) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(LightThemeTokens.colors.background),
            ) {
                val summary = state.summary
                when (val mode = state.mode) {
                    PlanMode.Overview -> PlanOverviewContent(
                        state = state,
                        onBack = { goBack(Unit) },
                        onEdit = viewModel::startEdit,
                    )

                    PlanMode.Edit -> if (summary != null) {
                        PlanEditContent(
                            summary = summary,
                            onBack = viewModel::backToOverview,
                            onEditSessionsPerWeek = viewModel::startEditSessionsPerWeek,
                            onOpenSlot = viewModel::openSlot,
                            onMoveSlot = viewModel::moveSlot,
                            onAddSlot = viewModel::startAddSlot,
                        )
                    }

                    PlanMode.SessionsPerWeek -> if (summary != null) {
                        SessionsPerWeekContent(
                            initial = summary.plan.sessionsPerWeek,
                            sessionKey = state.wheelSession,
                            onConfirm = viewModel::submitSessionsPerWeek,
                            onBack = viewModel::backToEdit,
                        )
                    }

                    is PlanMode.SlotDetail -> {
                        val slot = summary?.plan?.rotation?.getOrNull(mode.index)
                        if (summary != null && slot != null) {
                            SlotDetailContent(
                                slot = slot,
                                isNext = summary.nextSlotIndex == mode.index,
                                onBack = viewModel::backToEdit,
                                onRename = { viewModel.startRenameSlot(mode.index) },
                                onToggleKind = { viewModel.toggleSlotKind(mode.index) },
                                onMakeNext = { viewModel.makeSlotNext(mode.index) },
                                onDelete = { viewModel.deleteSlot(mode.index) },
                            )
                        }
                    }

                    is PlanMode.SlotName -> {
                        val initialName = mode.index?.let { summary?.plan?.rotation?.getOrNull(it)?.name }.orEmpty()
                        val fieldState = remember(mode) { TextFieldState(initialName) }
                        LightTextInputEditor(
                            title = if (mode.index == null) "New session" else "Rename session",
                            state = fieldState,
                            keyboardOptionsFlow = keyboardOptionsFlow,
                            onSubmit = viewModel::submitSlotName,
                            onBack = viewModel::cancelSlotName,
                            singleLine = true,
                            modifier = Modifier.fillMaxSize(),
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
private fun PlanOverviewContent(
    state: PlanUiState,
    onBack: () -> Unit,
    onEdit: () -> Unit,
) {
    val summary = state.summary
    Column(modifier = Modifier.fillMaxSize()) {
        LightTopBar(
            leftButton = LightBarButton.LightIcon(
                icon = LightIcons.BACK,
                onClick = onBack,
                contentDescription = "Back",
            ),
            center = LightTopBarCenter.Text("Weekly Plan"),
        )

        Column(modifier = Modifier.weight(1f)) {
            if (summary == null) {
                if (!state.loading) {
                    Column(modifier = Modifier.fillMaxSize().padding(32.dp)) {
                        LightText(text = "No weekly plan yet", variant = LightTextVariant.Copy, lighten = true)
                        LightText(
                            text = "Tap the pencil below to set a rotation and a weekly target.",
                            variant = LightTextVariant.Detail,
                            lighten = true,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                }
            } else {
                LightScrollView(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(UiConstants.SpacedScrollPadding),
                ) {
                    LightText(text = "Next", variant = LightTextVariant.Detail, lighten = true)
                    LightText(
                        text = summary.nextSlot.name,
                        variant = LightTextVariant.Copy,
                        modifier = Modifier.padding(top = 4.dp, bottom = 16.dp),
                    )
                    LightText(text = "This week", variant = LightTextVariant.Detail, lighten = true)
                    LightText(
                        text = "${summary.thisWeek.sessions} of ${summary.plan.sessionsPerWeek}",
                        variant = LightTextVariant.Copy,
                        modifier = Modifier.padding(top = 4.dp, bottom = 24.dp),
                    )
                    LightText(
                        text = "Last ${PlanProgress.HISTORY_WEEKS} weeks",
                        variant = LightTextVariant.Detail,
                        lighten = true,
                        modifier = Modifier.padding(bottom = 4.dp),
                    )
                    summary.recentWeeks.forEachIndexed { index, week ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 6.dp),
                        ) {
                            val label = if (index == 0) "This week" else "Week of ${week.weekStart.format(weekFormatter)}"
                            LightText(text = label, variant = LightTextVariant.Copy, modifier = Modifier.weight(1f))
                            LightText(
                                text = "${week.sessions}/${summary.plan.sessionsPerWeek}",
                                variant = LightTextVariant.Copy,
                                lighten = week.sessions < summary.plan.sessionsPerWeek,
                            )
                        }
                    }
                }
            }
        }

        LightBottomBar(
            items = listOf(
                LightBarButton.LightIcon(
                    icon = LightIcons.PENCIL,
                    onClick = onEdit,
                    contentDescription = if (summary == null) "Set up plan" else "Edit plan",
                ),
            ),
        )
    }
}

@Composable
private fun PlanEditContent(
    summary: PlanSummary,
    onBack: () -> Unit,
    onEditSessionsPerWeek: () -> Unit,
    onOpenSlot: (Int) -> Unit,
    onMoveSlot: (index: Int, delta: Int) -> Unit,
    onAddSlot: () -> Unit,
) {
    val plan = summary.plan
    val reorderSlotSize = REORDER_ICON_SIZE_UNITS.gridUnitsAsDp()
    Column(modifier = Modifier.fillMaxSize()) {
        LightTopBar(
            leftButton = LightBarButton.LightIcon(
                icon = LightIcons.BACK,
                onClick = onBack,
                contentDescription = "Back",
            ),
            center = LightTopBarCenter.Text("Edit Plan"),
        )

        LightScrollView(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(UiConstants.SpacedScrollPadding),
        ) {
            LightEditableRow(
                superscript = "Sessions per week",
                label = plan.sessionsPerWeek.toString(),
                onClick = onEditSessionsPerWeek,
            )
            LightText(
                text = "Rotation",
                variant = LightTextVariant.Detail,
                lighten = true,
                modifier = Modifier.padding(top = 20.dp, bottom = 4.dp),
            )
            plan.rotation.forEachIndexed { index, slot ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .lightClickable(onClick = { onOpenSlot(index) }),
                    ) {
                        LightText(text = "${index + 1}. ${slot.name}", variant = LightTextVariant.Copy)
                        val subtitle = if (index == summary.nextSlotIndex) "${slot.kind.displayName} · Next" else slot.kind.displayName
                        LightText(
                            text = subtitle,
                            variant = LightTextVariant.Detail,
                            lighten = true,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .padding(horizontal = 8.dp)
                            .size(reorderSlotSize),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (index > 0) {
                            LightIcon(
                                icon = LightIcons.ARROW_DOWN,
                                size = REORDER_ICON_SIZE_UNITS,
                                contentDescription = "Move up",
                                modifier = Modifier
                                    .rotate(180f)
                                    .lightClickable(onClick = { onMoveSlot(index, -1) }),
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .padding(horizontal = 8.dp)
                            .size(reorderSlotSize),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (index < plan.rotation.lastIndex) {
                            LightIcon(
                                icon = LightIcons.ARROW_DOWN,
                                size = REORDER_ICON_SIZE_UNITS,
                                contentDescription = "Move down",
                                modifier = Modifier
                                    .lightClickable(onClick = { onMoveSlot(index, 1) }),
                            )
                        }
                    }
                }
            }
        }

        LightBottomBar(
            items = listOf(
                LightBarButton.LightIcon(
                    icon = LightIcons.ADD,
                    onClick = onAddSlot,
                    contentDescription = "Add session to rotation",
                ),
            ),
        )
    }
}

@Composable
private fun SlotDetailContent(
    slot: PlanSlot,
    isNext: Boolean,
    onBack: () -> Unit,
    onRename: () -> Unit,
    onToggleKind: () -> Unit,
    onMakeNext: () -> Unit,
    onDelete: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        LightTopBar(
            leftButton = LightBarButton.LightIcon(
                icon = LightIcons.BACK,
                onClick = onBack,
                contentDescription = "Back",
            ),
            center = LightTopBarCenter.Text(slot.name),
        )

        LightScrollView(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(UiConstants.SpacedScrollPadding),
        ) {
            LightEditableRow(superscript = "Name", label = slot.name, onClick = onRename)
            LightEditableRow(
                superscript = "Counts",
                label = "${slot.kind.displayName} sessions",
                subscript = "Tap to switch",
                editable = false,
                onClick = onToggleKind,
            )
            if (isNext) {
                LightText(
                    text = "This is the next session.",
                    variant = LightTextVariant.Detail,
                    lighten = true,
                    modifier = Modifier.padding(top = 16.dp),
                )
            } else {
                LightEditableRow(
                    label = "Make this next",
                    subscript = "The rotation continues from here",
                    editable = false,
                    onClick = onMakeNext,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }

        LightBottomBar(
            items = listOf(
                LightBarButton.LightIcon(
                    icon = LightIcons.TRASH,
                    onClick = onDelete,
                    contentDescription = "Remove from rotation",
                ),
            ),
        )
    }
}

@Composable
private fun SessionsPerWeekContent(
    initial: Int,
    sessionKey: Any,
    onConfirm: (Int) -> Unit,
    onBack: () -> Unit,
) {
    val range = TrainingPlan.MIN_SESSIONS_PER_WEEK..TrainingPlan.MAX_SESSIONS_PER_WEEK
    var draftValue by remember(sessionKey) { mutableStateOf(initial.coerceIn(range)) }
    val fieldState = remember(sessionKey) { TextFieldState(draftValue.toString()) }
    NudgeWheelEntryContent(
        title = "Sessions per week",
        fields = listOf(
            NudgeFieldConfig(
                label = "Sessions",
                fieldState = fieldState,
                wheelRange = range,
                wheelValue = draftValue,
                onWheelValueChange = {
                    draftValue = it
                    setIntField(fieldState, it)
                },
            ),
        ),
        onConfirm = { onConfirm(draftValue) },
        onBack = onBack,
    )
}
