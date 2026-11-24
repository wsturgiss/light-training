package com.thelightphone.training

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.lifecycle.viewModelScope
import com.thelightphone.sdk.LightScreen
import com.thelightphone.sdk.LightViewModel
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightBottomBar
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightScrollView
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightTheme
import com.thelightphone.sdk.ui.LightThemeController
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.thelightphone.training.heartrate.FetchResult
import com.thelightphone.training.heartrate.HeartRateConfig
import com.thelightphone.training.heartrate.HrPeriod
import com.thelightphone.training.heartrate.MatchResult
import com.thelightphone.training.heartrate.RecheckResult
import com.thelightphone.training.heartrate.SeriesResult
import com.thelightphone.training.heartrate.HrPoint
import com.thelightphone.training.heartrate.ZoneThreshold
import com.thelightphone.training.heartrate.SessionWindow
import com.thelightphone.training.heartrate.WHOOP_POC_SOURCE
import com.thelightphone.training.heartrate.WORKOUTS_MAX_WINDOW_SECONDS
import com.thelightphone.training.heartrate.WhoopPocClient
import com.thelightphone.training.heartrate.canRecheck
import com.thelightphone.training.heartrate.clockSpan
import com.thelightphone.training.heartrate.durationAverageLine
import com.thelightphone.training.heartrate.heartRateLine
import com.thelightphone.training.heartrate.isReadable
import com.thelightphone.training.heartrate.matchSession
import com.thelightphone.training.heartrate.overlaps
import com.thelightphone.training.heartrate.periodDetail
import com.thelightphone.training.heartrate.periodTitle
import com.thelightphone.training.heartrate.pickerOrder
import com.thelightphone.training.heartrate.recheckResult
import com.thelightphone.training.heartrate.sourceLine
import com.thelightphone.training.model.SessionHeartRate
import com.thelightphone.training.model.TrainingRepository
import com.thelightphone.training.model.heartRateConfigFrom
import com.thelightphone.training.webhook.CoachWebhook
import com.thelightphone.training.model.trainingRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.ZoneId

/** How far either side of a session the picker looks for periods. */
private const val PICKER_RANGE_SECONDS = 86400L

/** The picker's periods, or why there aren't any. */
sealed interface PeriodsState {
    data object Idle : PeriodsState
    data object NotConfigured : PeriodsState
    data object Loading : PeriodsState
    data class Unavailable(val result: FetchResult) : PeriodsState

    /** [match] is this session's result; [periods] the picker's rows in display order. */
    data class Loaded(val match: MatchResult, val periods: List<HrPeriod>) : PeriodsState
}

/** The attached view's graph, for the attached summary's span. */
sealed interface GraphState {
    data object Idle : GraphState
    data object Loading : GraphState

    /** [points] is never empty. */
    data class Loaded(
        val startUnix: Long,
        val endUnix: Long,
        val points: List<HrPoint>,
        val zones: List<ZoneThreshold>,
    ) : GraphState

    /** Not configured, out of `/v1/report`'s reach, a failed fetch, or nothing worn. */
    data object Unavailable : GraphState
}

data class HeartRateUiState(
    val loading: Boolean = true,
    val heartRate: SessionHeartRate? = null,
    val window: SessionWindow? = null,
    /** Choosing a different period for a session that already has one. */
    val changing: Boolean = false,
    val periods: PeriodsState = PeriodsState.Idle,
    /** What the last "Check again" found when it read this session's own window; null until then. */
    val recheck: RecheckResult? = null,
    val graph: GraphState = GraphState.Idle,
) {
    val attached: SessionHeartRate.Attached? get() = heartRate as? SessionHeartRate.Attached
    val showPicker: Boolean get() = !loading && (attached == null || changing)
}

class HeartRateViewModel(
    private val sessionId: String,
    private val dataStore: DataStore<Preferences>,
    private val repository: TrainingRepository,
    /** Called after the session's heart rate changes; asks the coach webhook to send the update. */
    private val onHeartRateChanged: suspend () -> Unit = {},
) : LightViewModel<Unit>() {

    private val _uiState = MutableStateFlow(HeartRateUiState())
    val uiState: StateFlow<HeartRateUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch(Dispatchers.IO) {
            val heartRate = repository.heartRate(sessionId)
            val window = repository.sessionWindow(sessionId)
            _uiState.update { it.copy(loading = false, heartRate = heartRate, window = window) }
            if (heartRate is SessionHeartRate.Attached) loadGraph(heartRate) else loadPeriods()
        }
    }

    private var graphJob: Job? = null

    /** Fetches the graph's points for [attached]'s span. Reads only; stores nothing. */
    private fun loadGraph(attached: SessionHeartRate.Attached) {
        val s = attached.summary
        val loaded = _uiState.value.graph
        if (loaded is GraphState.Loaded && loaded.startUnix == s.startUnix && loaded.endUnix == s.endUnix) return
        graphJob?.cancel()
        _uiState.update { it.copy(graph = GraphState.Loading) }
        graphJob = viewModelScope.launch(Dispatchers.IO) {
            val config = heartRateConfigFrom(dataStore.data.first())
            val result = config?.let { WhoopPocClient(it).series(s.startUnix, s.endUnix) }
            val graph = if (result is SeriesResult.Ok && result.points.isNotEmpty()) {
                GraphState.Loaded(s.startUnix, s.endUnix, result.points, result.zones)
            } else {
                GraphState.Unavailable
            }
            _uiState.update { it.copy(graph = graph) }
        }
    }

    fun startChange() {
        _uiState.update { it.copy(changing = true) }
        viewModelScope.launch(Dispatchers.IO) { loadPeriods() }
    }

    fun cancelChange() {
        _uiState.update { it.copy(changing = false) }
    }

    /** "Check again": re-fetches the periods and, for a session with no heart rate attached
     * (none yet, or none recorded), reads its own window again. */
    fun refresh() {
        viewModelScope.launch(Dispatchers.IO) { loadPeriods(recheck = true) }
    }

    fun pick(period: HrPeriod) {
        set(SessionHeartRate.Attached(period.toSummary(), auto = false))
    }

    fun decline() {
        set(SessionHeartRate.Declined)
    }

    /** Declining shows the picker, so its periods are fetched if they haven't been yet. */
    private fun set(value: SessionHeartRate) {
        _uiState.update { it.copy(heartRate = value, changing = false) }
        if (value is SessionHeartRate.Attached) loadGraph(value)
        viewModelScope.launch(Dispatchers.IO) {
            repository.setHeartRate(sessionId, value)
            onHeartRateChanged()
            if (value == SessionHeartRate.Declined && _uiState.value.periods == PeriodsState.Idle) loadPeriods()
        }
    }

    /**
     * Fetches the periods around this session, then reads the session's own window as auto-match
     * would (see [com.thelightphone.training.heartrate.HeartRateAutoMatch]) when it has no heart
     * rate yet, or, with [recheck], when none was recorded. [recheckResult] decides what is stored.
     */
    private suspend fun loadPeriods(recheck: Boolean = false) {
        val config: HeartRateConfig? = heartRateConfigFrom(dataStore.data.first())
        if (config == null) {
            _uiState.update { it.copy(periods = PeriodsState.NotConfigured) }
            return
        }
        _uiState.update { it.copy(periods = PeriodsState.Loading, recheck = null) }
        val state = _uiState.value
        val nowUnix = System.currentTimeMillis() / 1000
        val window = state.window
        val until = window?.let { minOf(nowUnix, it.endUnix + PICKER_RANGE_SECONDS) } ?: nowUnix
        val since = window?.let { it.startUnix - PICKER_RANGE_SECONDS } ?: (until - 7 * 86400)
        val result = WhoopPocClient(config).fetch(since.coerceAtLeast(until - WORKOUTS_MAX_WINDOW_SECONDS + 60), until)
        if (result !is FetchResult.Ok) {
            _uiState.update { it.copy(periods = PeriodsState.Unavailable(result)) }
            return
        }
        val own = state.attached?.summary?.sourceId
        val claimed = repository.claimedSourceIds(WHOOP_POC_SOURCE) - setOfNotNull(own)
        val match = window?.let { matchSession(it, result.periods, result.newestUnix, claimed) } ?: MatchResult.NoMatch
        _uiState.update { it.copy(periods = PeriodsState.Loaded(match, pickerOrder(window, result.periods, claimed))) }
        val current = state.heartRate
        if ((current == null || recheck) && canRecheck(current) && window != null && isReadable(window)) {
            val result = recheckResult(current, window, WhoopPocClient(config).heartRate(window))
            if (result is RecheckResult.Store) {
                repository.setHeartRate(sessionId, result.value)
                onHeartRateChanged()
                _uiState.update { it.copy(heartRate = result.value) }
                (result.value as? SessionHeartRate.Attached)?.let(::loadGraph)
            }
            if (recheck) _uiState.update { it.copy(recheck = result) }
        }
    }
}

/** A cardio session's heart rate: what is attached, or the periods to pick from. */
class HeartRateScreen(
    sealedActivity: SealedLightActivity,
    private val sessionId: String,
) : LightScreen<Unit, HeartRateViewModel>(sealedActivity) {

    override val viewModelClass: Class<HeartRateViewModel>
        get() = HeartRateViewModel::class.java

    private val repository = lightContext.trainingRepository()

    override fun createViewModel(): HeartRateViewModel =
        HeartRateViewModel(sessionId, lightContext.dataStore, repository) { CoachWebhook.requestSend(lightContext) }

    @Composable
    override fun Content() {
        val state by viewModel.uiState.collectAsState()
        val themeColors by LightThemeController.colors.collectAsState()
        val zone = ZoneId.systemDefault()

        LightTheme(colors = themeColors) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(LightThemeTokens.colors.background),
            ) {
                LightTopBar(
                    leftButton = LightBarButton.LightIcon(
                        icon = LightIcons.BACK,
                        onClick = { if (state.changing) viewModel.cancelChange() else goBack(Unit) },
                        contentDescription = "Back",
                    ),
                    center = LightTopBarCenter.Text(if (state.changing) "Pick heart rate" else "Heart rate"),
                )

                Column(modifier = Modifier.weight(1f)) {
                    val attached = state.attached
                    when {
                        state.loading -> Unit
                        attached != null && !state.changing -> AttachedContent(attached, state.graph, zone)
                        else -> PickerContent(state, zone, onPick = viewModel::pick, onDecline = viewModel::decline)
                    }
                }

                LightBottomBar(
                    items = when {
                        state.loading -> emptyList()
                        state.showPicker -> listOf(
                            LightBarButton.LightIcon(
                                icon = LightIcons.REFRESH,
                                onClick = viewModel::refresh,
                                contentDescription = "Check again",
                            ),
                        )
                        else -> listOf(
                            LightBarButton.LightIcon(
                                icon = LightIcons.PENCIL,
                                onClick = viewModel::startChange,
                                contentDescription = "Pick a different period",
                            ),
                            LightBarButton.LightIcon(
                                icon = LightIcons.TRASH,
                                onClick = viewModel::decline,
                                contentDescription = "No heart rate for this session",
                            ),
                        )
                    },
                )
            }
        }
    }
}

/** The attached summary as one line, its clock span, and the graph of the span. */
@Composable
private fun AttachedContent(attached: SessionHeartRate.Attached, graph: GraphState, zone: ZoneId) {
    val s = attached.summary
    LightScrollView(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp, vertical = 16.dp),
    ) {
        LightText(text = durationAverageLine(s), variant = LightTextVariant.Copy)
        LightText(
            text = clockSpan(s.startUnix, s.endUnix, zone),
            variant = LightTextVariant.Detail,
            lighten = true,
            modifier = Modifier.padding(top = 4.dp, bottom = 16.dp),
        )
        when (graph) {
            is GraphState.Loaded ->
                HeartRateGraph(graph.points, graph.zones, graph.startUnix, graph.endUnix, zone, Modifier.padding(bottom = 16.dp))
            GraphState.Idle, GraphState.Loading -> GraphNote("Loading graph…")
            GraphState.Unavailable -> GraphNote("Graph unavailable")
        }
        LightText(
            text = sourceLine(attached),
            variant = LightTextVariant.Detail,
            lighten = true,
        )
    }
}

@Composable
private fun PickerContent(
    state: HeartRateUiState,
    zone: ZoneId,
    onPick: (HrPeriod) -> Unit,
    onDecline: () -> Unit,
) {
    LightScrollView(
        modifier = Modifier
            .fillMaxSize()
            .padding(UiConstants.SpacedScrollPadding),
    ) {
        val periods = state.periods
        StatusText(statusMessage(state))
        if (periods is PeriodsState.Loaded) {
            val (fit, rest) = periods.periods.partition { p -> state.window?.let { overlaps(p, it) } == true }
            PeriodSection("Overlapping this session", fit, zone, onPick)
            PeriodSection(if (fit.isEmpty()) "Recent periods" else "Other recent periods", rest, zone, onPick)
        }
        if (state.heartRate != SessionHeartRate.Declined) {
            LightEditableRow(
                label = "No heart rate for this session",
                onClick = onDecline,
                editable = false,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

@Composable
private fun PeriodSection(title: String, periods: List<HrPeriod>, zone: ZoneId, onPick: (HrPeriod) -> Unit) {
    if (periods.isEmpty()) return
    LightText(
        text = title,
        variant = LightTextVariant.Fine,
        lighten = true,
        modifier = Modifier.padding(top = 12.dp, bottom = 2.dp),
    )
    periods.forEach { p ->
        LightEditableRow(
            label = periodTitle(p, zone),
            subscript = periodDetail(p),
            onClick = { onPick(p) },
            editable = false,
        )
    }
}

@Composable
private fun StatusText(text: String?) {
    if (text == null) return
    LightText(
        text = text,
        variant = LightTextVariant.Detail,
        lighten = true,
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
    )
}

/**
 * The "Heart rate" row on a cardio session's overview. Hidden when no source is configured and the
 * session has no heart rate, so people who don't use one never see it.
 */
@Composable
internal fun HeartRateRow(heartRate: SessionHeartRate?, sourceConfigured: Boolean, onClick: () -> Unit) {
    if (!sourceConfigured && heartRate == null) return
    LightEditableRow(
        superscript = "Heart rate",
        label = heartRateLine(heartRate),
        onClick = onClick,
        editable = false,
        modifier = Modifier.padding(bottom = 12.dp),
    )
}

/** What the picker says above its rows. */
internal fun statusMessage(state: HeartRateUiState): String? {
    val declined = recheckLine(state.recheck) ?: when (state.heartRate) {
        SessionHeartRate.Declined -> "Marked as no heart rate. "
        is SessionHeartRate.NoData -> "Whoop recorded no heart rate during this session. "
        else -> ""
    }
    val body = when (val p = state.periods) {
        PeriodsState.Idle, PeriodsState.Loading -> "Looking for heart-rate periods…"
        PeriodsState.NotConfigured -> "Set the whoop-poc address and token in Settings → Heart Rate."
        is PeriodsState.Unavailable -> when (p.result) {
            FetchResult.Unreachable -> "Can't reach whoop-poc. It needs home Wi-Fi and the laptop's API in LAN mode. Try again later."
            FetchResult.Unauthorized -> "whoop-poc refused the token. Check it in Settings → Heart Rate."
            is FetchResult.Failed -> p.result.message
            is FetchResult.Ok -> null
        }
        is PeriodsState.Loaded -> when {
            state.window == null -> "This session has no recorded start time. Pick its period."
            p.match is MatchResult.Pending -> "Whoop hasn't synced past this session yet, so it may change. Pick one now or check again later."
            p.match is MatchResult.Ambiguous -> "${p.match.periods.size} heart-rate periods overlap this session. Pick one."
            p.match is MatchResult.Single && state.changing -> "Pick a different period."
            p.periods.isEmpty() -> "No heart-rate periods around this session."
            else -> "No heart-rate period overlaps this session. Pick one if it belongs here."
        }
    }
    return body?.let { declined + it }
}

/** The line "Check again" leaves above the picker's status, or null when it didn't read the window. */
private fun recheckLine(recheck: RecheckResult?): String? = when (recheck) {
    null, RecheckResult.NotEligible -> null
    RecheckResult.Unchanged -> "Checked again: no heart rate in this session's time. "
    is RecheckResult.Store -> when (recheck.value) {
        is SessionHeartRate.NoData -> "Checked again: no heart rate in this session's time. "
        else -> null
    }
    RecheckResult.NotSynced -> "Checked again: Whoop hasn't synced past this session yet. "
    is RecheckResult.Failed -> when (val r = recheck.result) {
        FetchResult.Unreachable -> "Checked again: can't reach whoop-poc. "
        FetchResult.Unauthorized -> "Checked again: whoop-poc refused the token. "
        is FetchResult.Failed -> "Checked again: ${r.message}. "
        is FetchResult.Ok -> null
    }
}

@Composable
private fun GraphNote(text: String) {
    LightText(
        text = text,
        variant = LightTextVariant.Fine,
        lighten = true,
        modifier = Modifier.padding(bottom = 16.dp),
    )
}
