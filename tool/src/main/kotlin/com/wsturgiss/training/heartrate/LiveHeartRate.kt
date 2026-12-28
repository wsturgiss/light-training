package com.wsturgiss.training.heartrate

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.coroutines.CoroutineContext

/** What the workout screens show for live heart rate. */
sealed interface LiveHeartRateState {
    /** No source set up, or live heart rate turned off: nothing is shown and nothing is polled. */
    data object Off : LiveHeartRateState

    /** Polling has started; no answer yet. */
    data object Connecting : LiveHeartRateState

    data class Reading(val bpm: Int) : LiveHeartRateState

    /** The source answered but has no current live reading. */
    data object NoReading : LiveHeartRateState

    data class Unavailable(val failure: SourceFailure) : LiveHeartRateState
}

/** How often a visible workout screen asks for live heart rate. */
const val LIVE_POLL_INTERVAL_MS = 5_000L

/** The state a [LiveResult] puts the display in. */
fun liveState(result: LiveResult): LiveHeartRateState = when (result) {
    is LiveResult.Reading -> result.bpm?.let { LiveHeartRateState.Reading(it) } ?: LiveHeartRateState.NoReading
    is LiveResult.Failed -> LiveHeartRateState.Unavailable(result.failure)
}

/** The workout screens' live heart-rate line, or null when nothing should be shown. */
fun liveHeartRateLine(state: LiveHeartRateState): String? = when (state) {
    LiveHeartRateState.Off -> null
    LiveHeartRateState.Connecting -> "Heart rate: connecting…"
    is LiveHeartRateState.Reading -> "Heart rate: ${state.bpm} bpm"
    LiveHeartRateState.NoReading -> "Heart rate: no live reading"
    is LiveHeartRateState.Unavailable -> when (state.failure) {
        SourceFailure.Unreachable -> "Heart rate unavailable: can't reach the source"
        SourceFailure.Unauthorized -> "Heart rate unavailable: the source refused the token"
        SourceFailure.NotSupported -> "Heart rate unavailable: the source has no live endpoint"
        is SourceFailure.Failed -> "Heart rate unavailable"
    }
}

/**
 * Polls a [LiveHeartRateSource] every [intervalMs] between [start] and [stop]. Screens call
 * [start] when they are shown and [stop] when they are hidden or the app is paused, so nothing
 * is polled in the background. [sourceProvider] returns null when live heart rate is off.
 * Requests run on [context] (IO by default: [HeartRateSourceClient] blocks).
 */
class LiveHeartRatePoller(
    private val sourceProvider: suspend () -> LiveHeartRateSource?,
    private val intervalMs: Long = LIVE_POLL_INTERVAL_MS,
    private val context: CoroutineContext = Dispatchers.IO,
) {
    private val _state = MutableStateFlow<LiveHeartRateState>(LiveHeartRateState.Off)
    val state: StateFlow<LiveHeartRateState> = _state.asStateFlow()

    private var job: Job? = null

    /** Starts polling in [scope] unless it already is. */
    @Synchronized
    fun start(scope: CoroutineScope) {
        if (job?.isActive == true) return
        job = scope.launch(context) {
            val source = sourceProvider()
            if (source == null) {
                _state.value = LiveHeartRateState.Off
                return@launch
            }
            if (_state.value == LiveHeartRateState.Off) _state.value = LiveHeartRateState.Connecting
            while (isActive) {
                _state.value = liveState(source.live())
                delay(intervalMs)
            }
        }
    }

    /** Stops polling. The last state stays on screen until the next [start]. */
    @Synchronized
    fun stop() {
        job?.cancel()
        job = null
    }

    val isPolling: Boolean @Synchronized get() = job?.isActive == true
}
