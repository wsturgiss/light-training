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
import kotlinx.coroutines.withContext
import java.time.format.DateTimeFormatter
import java.util.concurrent.atomic.AtomicInteger

private val weekFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM d")
private const val REORDER_ICON_SIZE_UNITS = 2f

data class PlanUiState(
    val loading: Boolean = true,
    val summary: PlanSummary? = null,
)

class PlanViewModel(
    private val repository: TrainingRepository,
) : LightViewModel<Unit>() {

    private val _uiState = MutableStateFlow(PlanUiState())
    val uiState: StateFlow<PlanUiState> = _uiState.asStateFlow()

    private val saveLock = Mutex()
    private val inFlightSaves = AtomicInteger(0)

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
        val revision = saveRevision
        viewModelScope.launch(Dispatchers.IO) {
            saveLock.withLock {
                repository.ensureSeeded()
                if (inFlightSaves.get() == 0 && revision == saveRevision) {
                    val summary = repository.planSummary()
                    _uiState.update { it.copy(summary = summary, loading = false) }
                }
            }
        }
    }

    private val plan: TrainingPlan? get() = _uiState.value.summary?.plan
    private val currentNextIndex: Int get() = _uiState.value.summary?.nextSlotIndex ?: 0

    /** Creates the default plan if none is saved so the editor always opens with a plan. */
    suspend fun ensurePlanExists(): Boolean = withContext(Dispatchers.IO) {
        val revision = ++saveRevision
        inFlightSaves.incrementAndGet()
        saveLock.withLock {
            try {
                if (repository.currentPlan() == null) {
                    repository.savePlan(TrainingPlan.default(System.currentTimeMillis()))
                }
                val summary = repository.planSummary()
                if (revision == saveRevision) {
                    _uiState.update { it.copy(summary = summary, loading = false) }
                }
                summary != null
            } finally {
                inFlightSaves.decrementAndGet()
            }
        }
    }

    fun submitSessionsPerWeek(value: Int) {
        val plan = plan ?: return
        save(plan.withSessionsPerWeek(value), nextSlotIndex = currentNextIndex)
    }

    /** [index] is null when adding a new slot; returns an error message when validation fails. */
    fun submitSlotName(index: Int?, raw: CharSequence): String? {
        val plan = plan ?: return null
        val name = raw.toString().trim()
        if (name.isEmpty()) {
            return "Please enter a name."
        }
        if (index == null) {
            val updated = plan.withSlotAdded(
                slot = PlanSlot(name, PlanSlotKind.STRENGTH),
                currentNextIndex = currentNextIndex,
                now = System.currentTimeMillis(),
            )
            save(updated, nextSlotIndex = updated.rotationStartIndex)
        } else {
            val updated = plan.withSlotRenamed(index, name)
            save(updated, nextSlotIndex = currentNextIndex)
        }
        return null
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

    /** Removes the slot at [index], returning an error message if it is the last remaining slot. */
    fun deleteSlot(index: Int): String? {
        val plan = plan ?: return null
        if (plan.rotation.size <= 1) {
            return "A plan needs at least one session in its rotation."
        }
        val updated = plan.withSlotDeleted(
            index = index,
            currentNextIndex = currentNextIndex,
            now = System.currentTimeMillis(),
        )
        save(updated, nextSlotIndex = updated.rotationStartIndex)
        return null
    }

    private fun save(plan: TrainingPlan, nextSlotIndex: Int) {
        val revision = ++saveRevision
        inFlightSaves.incrementAndGet()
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
                try {
                    repository.savePlan(plan)
                    val summary = repository.planSummary()
                    if (revision == saveRevision) {
                        _uiState.update { it.copy(summary = summary, loading = false) }
                    }
                } finally {
                    inFlightSaves.decrementAndGet()
                }
            }
        }
    }
}

class PlanScreen(
    sealedActivity: SealedLightActivity,
) : LightScreen<Unit, PlanViewModel>(sealedActivity) {

    private val repository = lightContext.trainingRepository()
    private var openingEdit = false

    override val viewModelClass: Class<PlanViewModel>
        get() = PlanViewModel::class.java

    override fun createViewModel(): PlanViewModel = PlanViewModel(repository)

    private fun handleStartEdit() {
        val state = viewModel.uiState.value
        if (state.loading || openingEdit) return
        if (state.summary != null) {
            openEdit()
            return
        }
        openingEdit = true
        viewModel.viewModelScope.launch {
            try {
                if (viewModel.ensurePlanExists()) {
                    openEdit()
                }
            } finally {
                openingEdit = false
            }
        }
    }

    private fun openEdit() {
        navigateTo(
            screenFactory = { activity ->
                SubScreen<Unit>(activity) { editScreen ->
                    val state by viewModel.uiState.collectAsState()
                    val summary = state.summary
                    if (summary != null) {
                        PlanEditContent(
                            summary = summary,
                            onBack = { editScreen.goBack(null) },
                            onEditSessionsPerWeek = { openSessionsPerWeek(editScreen) },
                            onOpenSlot = { index -> openSlotDetail(editScreen, index) },
                            onMoveSlot = viewModel::moveSlot,
                            onAddSlot = { openSlotName(editScreen, index = null, initialName = "") },
                        )
                    }
                }
            },
        )
    }

    private fun openSessionsPerWeek(editScreen: SubScreen<Unit>) {
        val initial = viewModel.uiState.value.summary?.plan?.sessionsPerWeek ?: return
        editScreen.navigateTo(
            screenFactory = { activity ->
                SubScreen<Unit>(activity) { wheelScreen ->
                    SessionsPerWeekContent(
                        initial = initial,
                        onConfirm = { value ->
                            viewModel.submitSessionsPerWeek(value)
                            wheelScreen.goBack(Unit)
                        },
                        onBack = { wheelScreen.goBack(null) },
                    )
                }
            },
        )
    }

    private fun openSlotDetail(editScreen: SubScreen<Unit>, index: Int) {
        editScreen.navigateTo(
            screenFactory = { activity ->
                SubScreen<Unit>(activity) { detailScreen ->
                    val state by viewModel.uiState.collectAsState()
                    val summary = state.summary
                    val slot = summary?.plan?.rotation?.getOrNull(index)
                    if (summary != null && slot != null) {
                        SlotDetailContent(
                            slot = slot,
                            isNext = summary.nextSlotIndex == index,
                            onBack = { detailScreen.goBack(null) },
                            onRename = { openSlotName(detailScreen, index = index, initialName = slot.name) },
                            onToggleKind = { viewModel.toggleSlotKind(index) },
                            onMakeNext = {
                                viewModel.makeSlotNext(index)
                                detailScreen.goBack(Unit)
                            },
                            onDelete = {
                                val error = viewModel.deleteSlot(index)
                                if (error != null) {
                                    detailScreen.showErrorModal(error)
                                } else {
                                    detailScreen.goBack(Unit)
                                }
                            },
                        )
                    }
                }
            },
        )
    }

    private fun openSlotName(parentScreen: SimpleLightScreen<*>, index: Int?, initialName: String) {
        val fieldState = TextFieldState(initialName)
        parentScreen.navigateTo(
            screenFactory = { activity ->
                SubScreen<Unit>(activity) { nameScreen ->
                    val keyboardOptionsFlow = rememberKeyboardOptions()
                    LightTextInputEditor(
                        title = if (index == null) "New session" else "Rename session",
                        state = fieldState,
                        keyboardOptionsFlow = keyboardOptionsFlow,
                        onSubmit = { raw ->
                            val error = viewModel.submitSlotName(index, raw)
                            if (error != null) {
                                nameScreen.showErrorModal(error)
                            } else {
                                nameScreen.goBack(Unit)
                            }
                        },
                        onBack = { nameScreen.goBack(null) },
                        singleLine = true,
                        modifier = Modifier.fillMaxSize(),
                    )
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
                PlanOverviewContent(
                    state = state,
                    onBack = { goBack(Unit) },
                    onEdit = ::handleStartEdit,
                )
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
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = UiConstants.screenHorizontalMargin(), vertical = 24.dp),
                    ) {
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
                        .padding(UiConstants.scrollViewPadding()),
                ) {
                    LightText(text = "Next", variant = LightTextVariant.Detail, lighten = true)
                    LightText(
                        text = summary.nextSlot.name,
                        variant = LightTextVariant.Copy,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    LightText(
                        text = summary.nextSlot.kind.displayName,
                        variant = LightTextVariant.Detail,
                        lighten = true,
                        modifier = Modifier.padding(top = 2.dp, bottom = 16.dp),
                    )
                    LightText(text = "This week", variant = LightTextVariant.Detail, lighten = true)
                    LightText(
                        text = "${summary.thisWeek.sessions} of ${summary.plan.sessionsPerWeek}",
                        variant = LightTextVariant.Copy,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    val previousWeeks = summary.recentWeeks.drop(1)
                    if (previousWeeks.isNotEmpty()) {
                        LightDivider(modifier = Modifier.padding(vertical = 16.dp))
                        LightText(
                            text = "Previous ${previousWeeks.size} weeks",
                            variant = LightTextVariant.Detail,
                            lighten = true,
                            modifier = Modifier.padding(bottom = 4.dp),
                        )
                        previousWeeks.forEach { week ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                LightText(
                                    text = "Week of ${week.weekStart.format(weekFormatter)}",
                                    variant = LightTextVariant.Copy,
                                    modifier = Modifier.weight(1f),
                                )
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
    val reorderTargetSize = REORDER_ICON_SIZE_UNITS.gridUnitsAsDp() + 16.dp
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
                .padding(UiConstants.scrollViewPadding()),
        ) {
            LightEditableRow(
                superscript = "Sessions per week",
                label = plan.sessionsPerWeek.toString(),
                onClick = onEditSessionsPerWeek,
            )
            LightText(
                text = "Rotation · Tap to edit",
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
                            .lightClickable(onClick = { onOpenSlot(index) })
                            .padding(end = 8.dp),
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
                            .size(reorderTargetSize)
                            .let { m -> if (index > 0) m.lightClickable(onClick = { onMoveSlot(index, -1) }) else m },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (index > 0) {
                            LightIcon(
                                icon = LightIcons.ARROW_DOWN,
                                size = REORDER_ICON_SIZE_UNITS,
                                contentDescription = "Move up",
                                modifier = Modifier.rotate(180f),
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .size(reorderTargetSize)
                            .let { m ->
                                if (index < plan.rotation.lastIndex) {
                                    m.lightClickable(onClick = { onMoveSlot(index, 1) })
                                } else {
                                    m
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (index < plan.rotation.lastIndex) {
                            LightIcon(
                                icon = LightIcons.ARROW_DOWN,
                                size = REORDER_ICON_SIZE_UNITS,
                                contentDescription = "Move down",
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
                .padding(UiConstants.scrollViewPadding()),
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
    onConfirm: (Int) -> Unit,
    onBack: () -> Unit,
) {
    val range = TrainingPlan.MIN_SESSIONS_PER_WEEK..TrainingPlan.MAX_SESSIONS_PER_WEEK
    var draftValue by remember { mutableStateOf(initial.coerceIn(range)) }
    val fieldState = remember { TextFieldState(draftValue.toString()) }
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
