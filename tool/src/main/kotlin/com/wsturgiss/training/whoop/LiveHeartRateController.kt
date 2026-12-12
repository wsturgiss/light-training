package com.wsturgiss.training.whoop

import com.thelightphone.sdk.ble.LightBleAvailability
import com.thelightphone.sdk.ble.LightBleException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class LiveHeartRateAction { CONNECT, DISCONNECT }

data class LiveHeartRateState(
    val strapName: String? = null,
    val bpm: Int? = null,
    val status: String = "",
    /** The action the bottom bar offers, or null when there is nothing to connect to. */
    val action: LiveHeartRateAction? = null,
)

/** Connects to the bonded strap on request and reports what the live heart rate screen shows. */
class LiveHeartRateController(
    private val scope: CoroutineScope,
    private val straps: Whoop4Straps,
    private val timing: Whoop4StreamTiming = Whoop4StreamTiming(),
) {
    private val _state = MutableStateFlow(LiveHeartRateState())
    val state: StateFlow<LiveHeartRateState> = _state.asStateFlow()

    private var session: Job? = null
    private var connectAfterPermission = false

    /** Re-reads Bluetooth and the bonded strap. Call it whenever the screen comes to the front. */
    fun onShow() {
        if (_state.value.action == LiveHeartRateAction.DISCONNECT) return
        val askedForPermission = connectAfterPermission
        connectAfterPermission = false
        showIdle(
            status = STATUS_PERMISSION_DENIED.takeIf {
                askedForPermission && straps.availability == LightBleAvailability.PermissionMissing
            },
        )
        if (askedForPermission && _state.value.strapName != null) connect()
    }

    /** Connects to the strap. Without Bluetooth permission it asks for that, and connects once granted. */
    fun connect() {
        if (_state.value.action == LiveHeartRateAction.DISCONNECT) return
        if (straps.availability == LightBleAvailability.PermissionMissing) {
            connectAfterPermission = true
            straps.requestPermissions()
            return
        }
        val strap = straps.bondedStrap()
        if (strap == null) {
            showIdle()
            return
        }
        val previous = session
        _state.value = LiveHeartRateState(strap.name, status = STATUS_CONNECTING, action = LiveHeartRateAction.DISCONNECT)
        session = scope.launch {
            // The strap takes one connection at a time, so let the previous one finish closing.
            previous?.cancelAndJoin()
            val endStatus = try {
                whoop4HeartRateStream(timing) { straps.connect(strap) }.collect(::showEvent)
                STATUS_TIME_LIMIT
            } catch (e: LightBleException) {
                statusForFailure(e)
            }
            // After disconnect() the state belongs to the next session.
            ensureActive()
            showIdle(endStatus)
        }
    }

    /** Turns the strap's stream off and lets go of the strap. */
    fun disconnect() {
        if (_state.value.action != LiveHeartRateAction.DISCONNECT) return
        session?.cancel()
        showIdle()
    }

    private fun showEvent(event: Whoop4HeartRateEvent) {
        _state.value = when (event) {
            Whoop4HeartRateEvent.Connecting -> _state.value.copy(bpm = null, status = STATUS_CONNECTING)
            Whoop4HeartRateEvent.Waiting -> _state.value.copy(bpm = null, status = STATUS_WAITING)
            is Whoop4HeartRateEvent.HeartRate -> _state.value.copy(bpm = event.bpm, status = STATUS_LIVE)
        }
    }

    /** Shows the not-connected state. [status] replaces the usual line while Connect is possible. */
    private fun showIdle(status: String? = null) {
        _state.value = when (straps.availability) {
            LightBleAvailability.Unsupported -> LiveHeartRateState(status = STATUS_UNSUPPORTED)
            LightBleAvailability.Disabled -> LiveHeartRateState(status = STATUS_BLUETOOTH_OFF)
            LightBleAvailability.PermissionMissing ->
                LiveHeartRateState(status = status ?: STATUS_PERMISSION_NEEDED, action = LiveHeartRateAction.CONNECT)
            LightBleAvailability.Ready -> {
                val strap = straps.bondedStrap()
                if (strap == null) {
                    LiveHeartRateState(status = STATUS_NOT_PAIRED)
                } else {
                    LiveHeartRateState(strap.name, status = status ?: STATUS_IDLE, action = LiveHeartRateAction.CONNECT)
                }
            }
        }
    }

    internal companion object {
        const val STATUS_UNSUPPORTED = "This phone has no Bluetooth LE."
        const val STATUS_BLUETOOTH_OFF = "Bluetooth is off. Turn it on in LightOS Settings."
        const val STATUS_PERMISSION_NEEDED = "Connect asks for Bluetooth access first."
        const val STATUS_PERMISSION_DENIED = "Bluetooth access was not allowed."
        const val STATUS_NOT_PAIRED = "No WHOOP paired. Pair it in LightOS Settings, under Bluetooth."
        const val STATUS_IDLE = "Not connected"
        const val STATUS_CONNECTING = "Connecting"
        const val STATUS_WAITING = "Connected, waiting for heart rate"
        const val STATUS_LIVE = "Live"
        const val STATUS_TIME_LIMIT = "Stopped after 30 minutes to save strap battery."
        const val STATUS_NOT_BONDED = "The strap refused. Pair it again in LightOS Settings, under Bluetooth."

        /** GATT insufficient authentication and insufficient encryption: the link isn't bonded. */
        private val NOT_BONDED_STATUSES = setOf(5, 15)

        fun statusForFailure(e: LightBleException): String = when (e.gattStatus) {
            null -> "Connection failed: ${e.message}"
            in NOT_BONDED_STATUSES -> STATUS_NOT_BONDED
            else -> "Connection lost. Bluetooth status ${e.gattStatus}."
        }
    }
}
