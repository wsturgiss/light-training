package com.wsturgiss.training.whoop

import com.thelightphone.sdk.ble.LightBleException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** An open connection to a heart rate strap. Failures are thrown as [LightBleException]. */
sealed interface HeartRateConnection {
    fun close()
}

/** A strap with the standard Heart Rate service. It sends readings once subscribed, without commands. */
interface StandardHeartRateConnection : HeartRateConnection {
    /** [StandardHeartRate.MEASUREMENT_UUID] values. Throws if the link drops. */
    val measurements: Flow<ByteArray>

    suspend fun subscribe()
}

/** A WHOOP 4.0 strap. */
interface Whoop4Connection : HeartRateConnection {
    /** Notifications from the [Whoop4Protocol.NOTIFY_UUIDS] characteristics. Throws if the link drops. */
    val notifications: Flow<Whoop4Notification>

    /** Turns on notifications for [characteristic] and waits for the strap to confirm. */
    suspend fun subscribe(characteristic: UUID)

    /** Writes [frame] to the command characteristic and waits for the strap to confirm. */
    suspend fun writeCommand(frame: ByteArray)
}

class Whoop4Notification(val characteristic: UUID, val value: ByteArray)

sealed interface HeartRateEvent {
    data object Connecting : HeartRateEvent

    /** Connected, but no heart rate for [HeartRateStreamTiming.quiet] or since connecting. */
    data object Waiting : HeartRateEvent

    data class HeartRate(val bpm: Int) : HeartRateEvent
}

/**
 * [rearm] and [commandGap] only apply to a WHOOP. The intervals are from whoop-poc's
 * `whoop_live.py`, except [commandGap], which is from the STU-99 proof of concept.
 */
data class HeartRateStreamTiming(
    /** TOGGLE_REALTIME_HR is re-sent this often, because the strap stops streaming after a short burst. */
    val rearm: Duration = 3.seconds,
    /** After this long without heart rate the bpm is cleared, and a WHOOP is sent SEND_R10_R11_REALTIME as well. */
    val quiet: Duration = 8.seconds,
    val commandGap: Duration = 250.milliseconds,
    /** The stream stops after this long, to save strap battery. */
    val limit: Duration = 30.minutes,
)

/**
 * Connects to a strap and streams its heart rate. The flow completes at
 * [HeartRateStreamTiming.limit] and throws [LightBleException] if the
 * connection fails. However it ends, it turns a WHOOP's stream off and closes
 * the connection.
 */
fun heartRateStream(
    timing: HeartRateStreamTiming = HeartRateStreamTiming(),
    connect: suspend () -> HeartRateConnection,
): Flow<HeartRateEvent> = channelFlow {
    send(HeartRateEvent.Connecting)
    when (val connection = connect()) {
        is Whoop4Connection -> streamWhoop4(connection, timing)
        is StandardHeartRateConnection -> streamStandard(connection, timing)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
private suspend fun ProducerScope<HeartRateEvent>.streamStandard(
    connection: StandardHeartRateConnection,
    timing: HeartRateStreamTiming,
) {
    try {
        withTimeoutOrNull(timing.limit) {
            connection.subscribe()
            send(HeartRateEvent.Waiting)
            connection.measurements
                .mapNotNull(StandardHeartRate::bpm)
                .transformLatest { bpm ->
                    emit(HeartRateEvent.HeartRate(bpm))
                    delay(timing.quiet)
                    emit(HeartRateEvent.Waiting)
                }
                .collect { send(it) }
        }
    } finally {
        connection.close()
    }
}

private suspend fun ProducerScope<HeartRateEvent>.streamWhoop4(
    connection: Whoop4Connection,
    timing: HeartRateStreamTiming,
) {
    val commands = CommandSender(connection, timing.commandGap)
    try {
        withTimeoutOrNull(timing.limit) {
            coroutineScope {
                var lastHeartRate = TimeSource.Monotonic.markNow()
                var waiting = true
                val reassemblers = Whoop4Protocol.NOTIFY_UUIDS.associateWith { Whoop4Protocol.FrameReassembler() }
                launch(start = CoroutineStart.UNDISPATCHED) {
                    connection.notifications.collect { notification ->
                        val frames = reassemblers[notification.characteristic]?.feed(notification.value).orEmpty()
                        frames.mapNotNull(Whoop4Protocol::realtimeHeartRate).forEach { bpm ->
                            lastHeartRate = TimeSource.Monotonic.markNow()
                            waiting = false
                            send(HeartRateEvent.HeartRate(bpm))
                        }
                    }
                }

                Whoop4Protocol.NOTIFY_UUIDS.forEach { connection.subscribe(it) }
                send(HeartRateEvent.Waiting)
                lastHeartRate = TimeSource.Monotonic.markNow()
                while (true) {
                    if (lastHeartRate.elapsedNow() > timing.quiet) {
                        commands.useR10R11 = true
                        if (!waiting) {
                            waiting = true
                            send(HeartRateEvent.Waiting)
                        }
                    }
                    commands.turnOn()
                    delay(timing.rearm)
                }
            }
        }
    } finally {
        withContext(NonCancellable) {
            try {
                commands.turnOff()
            } catch (_: LightBleException) {
                // The link is already gone, and the strap stops streaming by itself without the re-sent command.
            }
            connection.close()
        }
    }
}

private class CommandSender(
    private val connection: Whoop4Connection,
    private val commandGap: Duration,
) {
    var useR10R11 = false
    private var seq = 1
    private var sentAny = false

    suspend fun turnOn() {
        sentAny = true
        send(on = true)
    }

    suspend fun turnOff() {
        if (sentAny) send(on = false)
    }

    private suspend fun send(on: Boolean) {
        connection.writeCommand(Whoop4Protocol.toggleRealtimeHeartRate(on, nextSeq()))
        if (useR10R11) {
            delay(commandGap)
            connection.writeCommand(Whoop4Protocol.sendR10R11Realtime(on, nextSeq()))
        }
    }

    private fun nextSeq(): Int = seq.also { seq = (seq + 1) and 0xFF }
}
