package com.wsturgiss.training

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
import com.wsturgiss.training.heartrate.HeartRateSourceClient
import com.wsturgiss.training.heartrate.HrPoint
import com.wsturgiss.training.heartrate.RecheckResult
import com.wsturgiss.training.heartrate.SessionWindow
import com.wsturgiss.training.heartrate.SourceFailure
import com.wsturgiss.training.heartrate.WindowResult
import com.wsturgiss.training.heartrate.canRecheck
import com.wsturgiss.training.heartrate.clockSpan
import com.wsturgiss.training.heartrate.durationAverageLine
import com.wsturgiss.training.heartrate.heartRateLine
import com.wsturgiss.training.heartrate.isReadable
import com.wsturgiss.training.heartrate.recheckResult
import com.wsturgiss.training.heartrate.sourceLine
import com.wsturgiss.training.model.HeartRateRepository
import com.wsturgiss.training.model.SessionHeartRate
import com.wsturgiss.training.model.heartRateConfigFrom
import com.wsturgiss.training.model.heartRateRepository
import com.wsturgiss.training.webhook.SessionWebhook
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.ZoneId

/** The attached view's graph, for the attached summary's span. */
sealed interface GraphState {
    data object Idle : GraphState
    data object Loading : GraphState

    /** [points] is never empty. */
    data class Loaded(val startUnix: Long, val endUnix: Long, val points: List<HrPoint>) : GraphState

    /** Not configured, a failed read, or the source sent no samples. */
    data object Unavailable : GraphState
}

data class HeartRateUiState(
    val loading: Boolean = true,
    val heartRate: SessionHeartRate? = null,
    val window: SessionWindow? = null,
    val sourceConfigured: Boolean = false,
    /** A "Check again" read is under way. */
    val checking: Boolean = false,
    /** What the last "Check again" found when it read this session's own window; null until then. */
    val recheck: RecheckResult? = null,
    val graph: GraphState = GraphState.Idle,
) {
    val attached: SessionHeartRate.Attached? get() = heartRate as? SessionHeartRate.Attached
}

class HeartRateViewModel(
    private val sessionId: String,
    private val dataStore: DataStore<Preferences>,
    private val heartRates: HeartRateRepository,
    /** Called after the session's heart rate changes; asks the webhook to send the update. */
    private val onHeartRateChanged: suspend () -> Unit = {},
) : LightViewModel<Unit>() {

    private val _uiState = MutableStateFlow(HeartRateUiState())
    val uiState: StateFlow<HeartRateUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch(Dispatchers.IO) {
            val heartRate = heartRates.heartRate(sessionId)
            val window = heartRates.sessionWindow(sessionId)
            val configured = heartRateConfigFrom(dataStore.data.first()) != null
            _uiState.update { it.copy(loading = false, heartRate = heartRate, window = window, sourceConfigured = configured) }
            if (heartRate is SessionHeartRate.Attached) loadGraph(heartRate) else if (heartRate == null) recheck(auto = true)
        }
    }

    private var graphJob: Job? = null

    /** Reads `/v1/hr/range`'s samples for [attached]'s span. Reads only; stores nothing. */
    private fun loadGraph(attached: SessionHeartRate.Attached) {
        val s = attached.summary
        val loaded = _uiState.value.graph
        if (loaded is GraphState.Loaded && loaded.startUnix == s.startUnix && loaded.endUnix == s.endUnix) return
        graphJob?.cancel()
        _uiState.update { it.copy(graph = GraphState.Loading) }
        graphJob = viewModelScope.launch(Dispatchers.IO) {
            val config = heartRateConfigFrom(dataStore.data.first())
            val result = config?.let { HeartRateSourceClient(it).heartRate(SessionWindow(sessionId, s.startUnix, s.endUnix)) }
            val graph = if (result is WindowResult.Ok && result.samples.isNotEmpty()) {
                GraphState.Loaded(s.startUnix, s.endUnix, result.samples)
            } else {
                GraphState.Unavailable
            }
            _uiState.update { it.copy(graph = graph) }
        }
    }

    /** "Check again": reads the session's own window, as auto-match would. */
    fun refresh() {
        viewModelScope.launch(Dispatchers.IO) { recheck(auto = false) }
    }

    fun decline() {
        _uiState.update { it.copy(heartRate = SessionHeartRate.Declined, recheck = null) }
        viewModelScope.launch(Dispatchers.IO) {
            heartRates.setHeartRate(sessionId, SessionHeartRate.Declined)
            onHeartRateChanged()
        }
    }

    /**
     * Reads the session's own window when it has no heart rate attached, and stores what
     * [recheckResult] decides. [auto] is the read on opening, which leaves no "Checked again" line.
     */
    private suspend fun recheck(auto: Boolean) {
        val state = _uiState.value
        val window = state.window ?: return
        if (state.checking || !canRecheck(state.heartRate) || !isReadable(window)) return
        val config = heartRateConfigFrom(dataStore.data.first()) ?: return
        _uiState.update { it.copy(checking = true) }
        val read = HeartRateSourceClient(config).heartRate(window)
        when (read) {
            is WindowResult.Ok -> heartRates.recordSourceAnswer(read.source, null)
            is WindowResult.Failed -> heartRates.recordSourceAnswer(null, read.failure)
        }
        val result = recheckResult(state.heartRate, window, read)
        if (result is RecheckResult.Store) {
            heartRates.setHeartRate(sessionId, result.value)
            onHeartRateChanged()
            _uiState.update { it.copy(heartRate = result.value) }
            (result.value as? SessionHeartRate.Attached)?.let(::loadGraph)
        }
        _uiState.update { it.copy(checking = false, recheck = if (auto) null else result) }
    }
}

/** A cardio session's heart rate: what is attached and its graph, or why there is none. */
class HeartRateScreen(
    sealedActivity: SealedLightActivity,
    private val sessionId: String,
) : LightScreen<Unit, HeartRateViewModel>(sealedActivity) {

    override val viewModelClass: Class<HeartRateViewModel>
        get() = HeartRateViewModel::class.java

    override fun createViewModel(): HeartRateViewModel =
        HeartRateViewModel(sessionId, lightContext.dataStore, lightContext.heartRateRepository()) {
            SessionWebhook.requestSend(lightContext)
        }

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
                        onClick = { goBack(Unit) },
                        contentDescription = "Back",
                    ),
                    center = LightTopBarCenter.Text("Heart rate"),
                )

                Column(modifier = Modifier.weight(1f)) {
                    val attached = state.attached
                    when {
                        state.loading -> Unit
                        attached != null -> AttachedContent(attached, state.graph, zone)
                        else -> MissingContent(state, onDecline = viewModel::decline)
                    }
                }

                LightBottomBar(
                    items = when {
                        state.loading -> emptyList()
                        state.attached != null -> listOf(
                            LightBarButton.LightIcon(
                                icon = LightIcons.TRASH,
                                onClick = viewModel::decline,
                                contentDescription = "No heart rate for this session",
                            ),
                        )
                        state.sourceConfigured -> listOf(
                            LightBarButton.LightIcon(
                                icon = LightIcons.REFRESH,
                                onClick = if (state.checking) null else viewModel::refresh,
                                contentDescription = "Check again",
                            ),
                        )
                        else -> emptyList()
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
            .padding(UiConstants.scrollViewPadding(vertical = 16.dp)),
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
                HeartRateGraph(graph.points, graph.startUnix, graph.endUnix, zone, Modifier.padding(bottom = 16.dp))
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
private fun MissingContent(state: HeartRateUiState, onDecline: () -> Unit) {
    LightScrollView(
        modifier = Modifier
            .fillMaxSize()
            .padding(UiConstants.scrollViewPadding(vertical = 16.dp)),
    ) {
        LightText(
            text = statusMessage(state),
            variant = LightTextVariant.Detail,
            lighten = true,
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
        )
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

/** What the screen says when no heart rate is attached. */
internal fun statusMessage(state: HeartRateUiState): String {
    val checked = recheckLine(state.recheck)
    val body = when {
        !state.sourceConfigured -> "Set up a heart-rate source in Settings → Heart Rate."
        state.window == null -> "This session has no recorded start time, so its heart rate can't be read."
        state.checking -> "Reading heart rate…"
        state.heartRate == SessionHeartRate.Declined -> "Marked as no heart rate. Check again to read it from the source."
        state.heartRate is SessionHeartRate.NoData -> "The source recorded no heart rate during this session."
        else -> "Waiting for the source to have this session's heart rate. It is checked again automatically."
    }
    return listOfNotNull(checked, body).joinToString(" ")
}

/** The line "Check again" leaves above the status, or null when it didn't read the window. */
private fun recheckLine(recheck: RecheckResult?): String? = when (recheck) {
    null, RecheckResult.NotEligible, is RecheckResult.Store -> null
    RecheckResult.Unchanged -> "Checked again: no heart rate in this session's time."
    RecheckResult.NotSynced -> "Checked again: the source doesn't have this session's time yet."
    is RecheckResult.Failed -> when (val f = recheck.failure) {
        SourceFailure.Unreachable -> "Checked again: can't reach the source."
        SourceFailure.Unauthorized -> "Checked again: the source refused the token."
        SourceFailure.NotSupported -> "Checked again: the source only serves live heart rate."
        is SourceFailure.Failed -> "Checked again: ${f.message}."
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
