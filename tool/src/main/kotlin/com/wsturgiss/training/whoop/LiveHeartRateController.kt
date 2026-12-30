package com.wsturgiss.training.whoop

import com.thelightphone.sdk.ble.LightBleAvailability
import com.thelightphone.sdk.ble.LightBleException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class LiveHeartRateAction { CONNECT, DISCONNECT }

data class LiveHeartRateState(
    val strapName: String? = null,
    val bpm: Int? = null,
    val status: String = "",
    /** What tapping would do now, or null when there is nothing to do. */
    val action: LiveHeartRateAction? = null,
    /** The user turned live heart rate on. Stays true while the strap is out of reach or Bluetooth is off. */
    val isOn: Boolean = false,
    /** The straps to choose from, or null when no choice is needed. */
    val choices: List<HeartRateStrap>? = null,
)

/**
 * Connects to the user's heart rate strap and reports what the screens show.
 *
 * [connect] turns live heart rate on and [disconnect] turns it off. In between it lets go of the
 * strap in [onHide], and reconnects in [onShow] and when Bluetooth comes back on. A link that
 * drops or can't be made is not retried until one of those happens or [connect] is called.
 */
class LiveHeartRateController(
    private val scope: CoroutineScope,
    private val straps: HeartRateStraps,
    private val rememberedStrap: RememberedStrap,
    private val timing: HeartRateStreamTiming = HeartRateStreamTiming(),
) {
    private val _state = MutableStateFlow(LiveHeartRateState())
    val state: StateFlow<LiveHeartRateState> = _state.asStateFlow()

    private var isOn = false

    /** Ask which strap to use, even if one is remembered, until [choose] or [disconnect]. */
    private var isChoosing = false

    /** The strap the user chose, once [loadStrap] has finished. */
    private var strap: HeartRateStrap? = null
    private val loadStrap: Job = scope.launch {
        strap = rememberedStrap.load()
        _state.update { it.copy(strapName = strap?.name) }
    }

    /** Connecting, streaming, or scanning for straps to choose from. */
    private var session: Job? = null
    private var connectAfterPermission = false
    private var availabilityWatch: Job? = null

    /** What [showIdle] last found, so that [onAvailability] only acts on a change. */
    private var idleAvailability: LightBleAvailability? = null

    private val isSessionActive get() = session?.isActive == true

    /** Calls [onShow] and [onHide] as [isForeground] changes, until cancelled. */
    suspend fun follow(isForeground: Flow<Boolean>) {
        isForeground.collect { if (it) onShow() else onHide() }
    }

    /**
     * Re-reads Bluetooth, reconnects if live heart rate is on, then follows Bluetooth being
     * switched on or off until [onHide]. Call it whenever the app comes to the front.
     */
    fun onShow() {
        refresh()
        availabilityWatch?.cancel()
        availabilityWatch = scope.launch { straps.observeAvailability().collect(::onAvailability) }
    }

    /** Lets go of the strap and stops following Bluetooth. Call it whenever the app leaves the front. */
    fun onHide() {
        availabilityWatch?.cancel()
        availabilityWatch = null
        session?.cancel()
        if (isOn) {
            // Already in place when the app comes back, before the new connection starts.
            _state.update {
                it.copy(bpm = null, status = STATUS_RECONNECTING, action = LiveHeartRateAction.DISCONNECT)
            }
        }
    }

    private fun onAvailability(availability: LightBleAvailability) {
        if (isSessionActive) {
            if (availability != LightBleAvailability.Ready) {
                session?.cancel()
                showIdle()
            }
        } else if (availability != idleAvailability) {
            if (isOn && availability == LightBleAvailability.Ready) startSession(STATUS_RECONNECTING) else showIdle()
        }
    }

    private fun refresh() {
        if (isSessionActive) return
        val askedForPermission = connectAfterPermission
        connectAfterPermission = false
        val availability = straps.availability
        if (askedForPermission && availability != LightBleAvailability.PermissionMissing) {
            connect()
        } else if (isOn && availability == LightBleAvailability.Ready) {
            startSession(STATUS_RECONNECTING)
        } else {
            showIdle(STATUS_PERMISSION_DENIED.takeIf { askedForPermission })
        }
    }

    /**
     * Turns live heart rate on, or tries again after a failure. Without Bluetooth permission it
     * asks for that, and turns on once granted.
     */
    fun connect() {
        if (isSessionActive) return
        when (straps.availability) {
            LightBleAvailability.PermissionMissing -> {
                connectAfterPermission = true
                straps.requestPermissions()
            }
            LightBleAvailability.Unsupported -> showIdle()
            LightBleAvailability.Disabled -> {
                isOn = true
                showIdle()
            }
            LightBleAvailability.Ready -> {
                isOn = true
                startSession(STATUS_CONNECTING)
            }
        }
    }

    /** Turns live heart rate on, asking which strap to use even if one is remembered. */
    fun changeStrap() {
        isChoosing = true
        connect()
    }

    /** Uses [chosen] from [LiveHeartRateState.choices], and remembers it. */
    fun choose(chosen: HeartRateStrap) {
        strap = chosen
        isChoosing = false
        scope.launch { rememberedStrap.save(chosen) }
        session?.cancel()
        // With Bluetooth off, onAvailability connects once it is back.
        if (straps.availability == LightBleAvailability.Ready) startSession(STATUS_CONNECTING) else showIdle()
    }

    /** Turns live heart rate off: turns the strap's stream off and lets go of the strap. */
    fun disconnect() {
        isOn = false
        isChoosing = false
        connectAfterPermission = false
        session?.cancel()
        showIdle()
    }

    /** Connects to the remembered strap, or offers [LiveHeartRateState.choices] if there isn't a usable one. */
    private fun startSession(connectingStatus: String) {
        val previous = session
        _state.value = LiveHeartRateState(
            strap?.name, status = connectingStatus, action = LiveHeartRateAction.DISCONNECT, isOn = true,
        )
        session = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            // The strap takes one connection at a time, so let the previous one finish closing.
            // Not cancellable, so that a later session waiting for this one waits for that too.
            withContext(NonCancellable) { previous?.cancelAndJoin() }
            loadStrap.join()
            val bondedWhoops = straps.bondedWhoops()
            val strap = strap?.takeIf { chosen ->
                !isChoosing && (!chosen.needsBond || bondedWhoops.any { it.address == chosen.address })
            }
            if (strap == null) {
                isChoosing = true
                offerChoices(bondedWhoops)
                return@launch
            }
            _state.update { it.copy(strapName = strap.name) }
            val endStatus = try {
                heartRateStream(timing) { straps.connect(strap) }.collect { showEvent(it, connectingStatus) }
                STATUS_TIME_LIMIT
            } catch (e: LightBleException) {
                statusForFailure(e)
            }
            // After a cancel the state belongs to the next session.
            ensureActive()
            if (endStatus == STATUS_TIME_LIMIT) isOn = false
            showIdle(endStatus)
        }
    }

    /** Lists [bondedWhoops], then adds other straps as the scan finds them. Runs until cancelled. */
    private suspend fun offerChoices(bondedWhoops: List<HeartRateStrap>) {
        _state.value = LiveHeartRateState(status = STATUS_CHOOSE, isOn = true, choices = bondedWhoops)
        try {
            straps.scan().collect { found ->
                _state.update { state ->
                    val choices = state.choices.orEmpty()
                    if (choices.any { it.address == found.address }) state else state.copy(choices = choices + found)
                }
            }
        } catch (e: LightBleException) {
            _state.update { it.copy(status = "Looking for straps failed: ${e.message}") }
        }
    }

    private fun showEvent(event: HeartRateEvent, connectingStatus: String) {
        _state.update {
            when (event) {
                HeartRateEvent.Connecting -> it.copy(bpm = null, status = connectingStatus)
                HeartRateEvent.Waiting -> it.copy(bpm = null, status = STATUS_WAITING)
                is HeartRateEvent.HeartRate -> it.copy(bpm = event.bpm, status = STATUS_LIVE)
            }
        }
    }

    /** Shows the not-connected state. [status] replaces the usual line while Connect is possible. */
    private fun showIdle(status: String? = null) {
        val availability = straps.availability
        idleAvailability = availability
        val (line, action) = when (availability) {
            LightBleAvailability.Unsupported -> STATUS_UNSUPPORTED to null
            LightBleAvailability.Disabled -> STATUS_BLUETOOTH_OFF to null
            LightBleAvailability.PermissionMissing ->
                (status ?: STATUS_PERMISSION_NEEDED) to LiveHeartRateAction.CONNECT
            LightBleAvailability.Ready -> (status ?: STATUS_IDLE) to LiveHeartRateAction.CONNECT
        }
        _state.value = LiveHeartRateState(strap?.name, status = line, action = action, isOn = isOn)
    }

    internal companion object {
        const val STATUS_UNSUPPORTED = "This phone has no Bluetooth LE."
        const val STATUS_BLUETOOTH_OFF = "Bluetooth is off. Turn it on in LightOS Settings for live heart rate."
        const val STATUS_PERMISSION_NEEDED = "Tap Connect to allow Bluetooth."
        const val STATUS_PERMISSION_DENIED = "Bluetooth access was not allowed."
        const val STATUS_CHOOSE = "Looking for straps…"
        const val STATUS_IDLE = "Not connected"
        const val STATUS_CONNECTING = "Connecting…"
        const val STATUS_RECONNECTING = "Reconnecting…"
        const val STATUS_WAITING = "Connected, waiting for heart rate"
        const val STATUS_LIVE = "Live"
        const val STATUS_TIME_LIMIT = "Stopped after 30 minutes to save strap battery."
        const val STATUS_LINK_LOST = "The strap disconnected or is out of range."
        const val STATUS_NOT_BONDED = "The strap refused. Pair it again in LightOS Settings, under Bluetooth."

        /** GATT insufficient authentication and insufficient encryption: the link isn't bonded. */
        private val NOT_BONDED_STATUSES = setOf(5, 15)

        fun statusForFailure(e: LightBleException): String = when (e.gattStatus) {
            null -> "Connection failed: ${e.message}"
            in NOT_BONDED_STATUSES -> STATUS_NOT_BONDED
            else -> STATUS_LINK_LOST
        }
    }
}
