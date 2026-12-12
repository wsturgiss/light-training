package com.wsturgiss.training.whoop

import com.thelightphone.sdk.ble.LightBleException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** An open connection to a WHOOP 4.0 strap. Failures are thrown as [LightBleException]. */
interface Whoop4Connection {
    /** Notifications from the [Whoop4Protocol.NOTIFY_UUIDS] characteristics. Throws if the link drops. */
    val notifications: Flow<Whoop4Notification>

    /** Turns on notifications for [characteristic] and waits for the strap to confirm. */
    suspend fun subscribe(characteristic: UUID)

    /** Writes [frame] to the command characteristic and waits for the strap to confirm. */
    suspend fun writeCommand(frame: ByteArray)

    fun close()
}

class Whoop4Notification(val characteristic: UUID, val value: ByteArray)

sealed interface Whoop4HeartRateEvent {
    data object Connecting : Whoop4HeartRateEvent

    /** Connected, but no heart rate for [Whoop4StreamTiming.quiet] or since connecting. */
    data object Waiting : Whoop4HeartRateEvent

    data class HeartRate(val bpm: Int) : Whoop4HeartRateEvent
}

/** Intervals from whoop-poc's `whoop_live.py`. [commandGap] is from the STU-99 proof of concept. */
data class Whoop4StreamTiming(
    /** TOGGLE_REALTIME_HR is re-sent this often, because the strap stops streaming after a short burst. */
    val rearm: Duration = 3.seconds,
    /** After this long without heart rate, SEND_R10_R11_REALTIME is sent as well. */
    val quiet: Duration = 8.seconds,
    val commandGap: Duration = 250.milliseconds,
    /** The stream stops after this long, to save strap battery. */
    val limit: Duration = 30.minutes,
)

/**
 * Connects to a bonded WHOOP 4.0 strap and streams its heart rate. The flow
 * completes at [Whoop4StreamTiming.limit] and throws [LightBleException] if
 * the connection fails. However it ends, it turns the strap's stream off and
 * closes the connection.
 */
fun whoop4HeartRateStream(
    timing: Whoop4StreamTiming = Whoop4StreamTiming(),
    connect: suspend () -> Whoop4Connection,
): Flow<Whoop4HeartRateEvent> = channelFlow {
    send(Whoop4HeartRateEvent.Connecting)
    val connection = connect()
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
                            send(Whoop4HeartRateEvent.HeartRate(bpm))
                        }
                    }
                }

                Whoop4Protocol.NOTIFY_UUIDS.forEach { connection.subscribe(it) }
                send(Whoop4HeartRateEvent.Waiting)
                lastHeartRate = TimeSource.Monotonic.markNow()
                while (true) {
                    if (lastHeartRate.elapsedNow() > timing.quiet) {
                        commands.useR10R11 = true
                        if (!waiting) {
                            waiting = true
                            send(Whoop4HeartRateEvent.Waiting)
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
