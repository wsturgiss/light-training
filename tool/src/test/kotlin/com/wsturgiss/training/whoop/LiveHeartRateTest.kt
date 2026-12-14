package com.wsturgiss.training.whoop

import com.thelightphone.sdk.ble.LightBleAvailability
import com.thelightphone.sdk.ble.LightBleException
import com.wsturgiss.training.sessionHeartRateLine
import com.wsturgiss.training.whoop.LiveHeartRateController.Companion as Status
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes

/** Runs the controller and [heartRateStream] against a simulated strap. */
class LiveHeartRateTest {

    private val timing = HeartRateStreamTiming(
        rearm = 10.milliseconds, quiet = 60.milliseconds, commandGap = 1.milliseconds, limit = 1.minutes,
    )

    /** Streams [bpm] after each TOGGLE_REALTIME_HR on, split over two notifications like a real strap. */
    private class FakeConnection(var bpm: Int?, var writeFailure: LightBleException? = null) : Whoop4Connection {
        val incoming = Channel<Whoop4Notification>(Channel.UNLIMITED)
        val subscribed = mutableListOf<UUID>()
        /** Each command as (command number, on). */
        val commands = mutableListOf<Pair<Int, Boolean>>()
        var closed = false
        var commandsAtClose = 0

        override val notifications = incoming.receiveAsFlow()

        override suspend fun subscribe(characteristic: UUID) {
            subscribed += characteristic
        }

        override suspend fun writeCommand(frame: ByteArray) {
            assertTrue(Whoop4Protocol.isValidFrame(frame))
            assertEquals(Whoop4Protocol.NOTIFY_UUIDS, subscribed, "commands come after every subscription")
            writeFailure?.let { throw it }
            val command = frame[6].toInt() to (frame[7].toInt() == 1)
            commands += command
            val bpm = bpm ?: return
            if (command != (Whoop4Protocol.CMD_TOGGLE_REALTIME_HR to true)) return
            val data = Whoop4Protocol.frame(byteArrayOf(40, 7, 0, 0, 0, 0, 0, 0, bpm.toByte(), 0, 0, 0))
            val characteristic = Whoop4Protocol.NOTIFY_UUIDS[2]
            incoming.trySend(Whoop4Notification(characteristic, data.copyOfRange(0, 9)))
            incoming.trySend(Whoop4Notification(characteristic, data.copyOfRange(9, data.size)))
        }

        override fun close() {
            closed = true
            commandsAtClose = commands.size
        }
    }

    private class FakeStraps(
        availability: LightBleAvailability = LightBleAvailability.Ready,
        var whoops: List<HeartRateStrap> = listOf(WHOOP),
        val connections: ArrayDeque<HeartRateConnection> = ArrayDeque(),
    ) : HeartRateStraps {
        private val current = MutableStateFlow(availability)
        override var availability by current::value
        override fun observeAvailability() = current
        /** How many collectors follow Bluetooth being switched on or off. */
        val watchers get() = current.subscriptionCount
        /** What a scan finds. */
        val advertising = MutableSharedFlow<HeartRateStrap>(replay = 8)
        val scanners get() = advertising.subscriptionCount
        val connectedTo = mutableListOf<HeartRateStrap>()
        val connectCalls get() = connectedTo.size
        var permissionRequests = 0
        override fun requestPermissions() {
            permissionRequests++
        }

        override fun bondedWhoops() = whoops.takeIf { availability == LightBleAvailability.Ready }.orEmpty()
        override fun scan() = advertising
        override suspend fun connect(strap: HeartRateStrap): HeartRateConnection {
            connectedTo += strap
            return connections.removeFirstOrNull() ?: throw LightBleException("connecting timed out")
        }
    }

    private class FakeRemembered(var strap: HeartRateStrap?) : RememberedStrap {
        override suspend fun load() = strap
        override suspend fun save(strap: HeartRateStrap) {
            this.strap = strap
        }
    }

    private class FakeStandardConnection : StandardHeartRateConnection {
        val incoming = Channel<ByteArray>(Channel.UNLIMITED)
        var closed = false
        override val measurements = incoming.receiveAsFlow()
        override suspend fun subscribe() = Unit
        override fun close() {
            closed = true
        }
    }

    private fun controllerTest(
        straps: FakeStraps,
        timing: HeartRateStreamTiming = this.timing,
        remembered: FakeRemembered = FakeRemembered(WHOOP),
        body: suspend CoroutineScope.(LiveHeartRateController) -> Unit,
    ) = runBlocking {
        val sessions = Job(coroutineContext.job)
        val controller = LiveHeartRateController(CoroutineScope(coroutineContext + sessions), straps, remembered, timing)
        yield()
        controller.onShow()
        withTimeout(5_000) { body(controller) }
        sessions.cancelAndJoin()
    }

    private suspend fun LiveHeartRateController.awaitStatus(status: String) = state.first { it.status == status }

    @Test
    fun `connect shows live bpm, disconnect turns the stream off and closes`() {
        val connection = FakeConnection(bpm = 72)
        controllerTest(FakeStraps(connections = ArrayDeque(listOf(connection)))) { controller ->
            assertEquals(LiveHeartRateState("WHOOP TEST", null, Status.STATUS_IDLE, LiveHeartRateAction.CONNECT), controller.state.value)
            controller.connect()
            assertEquals(LiveHeartRateAction.DISCONNECT, controller.state.value.action)
            assertEquals(72, controller.awaitStatus(Status.STATUS_LIVE).bpm)

            controller.disconnect()
            assertEquals(LiveHeartRateState("WHOOP TEST", null, Status.STATUS_IDLE, LiveHeartRateAction.CONNECT), controller.state.value)
            while (!connection.closed) delay(5)
        }
        assertTrue(connection.closed)
        assertEquals(Whoop4Protocol.CMD_TOGGLE_REALTIME_HR to false, connection.commands.last())
        assertEquals(connection.commands.size, connection.commandsAtClose)
        assertTrue(connection.commands.none { it.first == Whoop4Protocol.CMD_SEND_R10_R11_REALTIME })
    }

    @Test
    fun `quiet strap also gets R10 R11, and both are turned off`() {
        val connection = FakeConnection(bpm = null)
        controllerTest(FakeStraps(connections = ArrayDeque(listOf(connection)))) { controller ->
            controller.connect()
            controller.awaitStatus(Status.STATUS_WAITING)
            while (connection.commands.none { it.first == Whoop4Protocol.CMD_SEND_R10_R11_REALTIME }) delay(5)
            controller.disconnect()
        }
        assertEquals(
            listOf(Whoop4Protocol.CMD_TOGGLE_REALTIME_HR to false, Whoop4Protocol.CMD_SEND_R10_R11_REALTIME to false),
            connection.commands.takeLast(2),
        )
        assertTrue(connection.closed)
    }

    @Test
    fun `bpm is cleared when readings stop`() {
        val connection = FakeConnection(bpm = 80)
        controllerTest(FakeStraps(connections = ArrayDeque(listOf(connection)))) { controller ->
            controller.connect()
            controller.awaitStatus(Status.STATUS_LIVE)
            connection.bpm = null
            assertNull(controller.awaitStatus(Status.STATUS_WAITING).bpm)
        }
    }

    @Test
    fun `time limit ends the session`() {
        val connection = FakeConnection(bpm = 72)
        controllerTest(
            FakeStraps(connections = ArrayDeque(listOf(connection))),
            timing.copy(limit = 50.milliseconds),
        ) { controller ->
            controller.connect()
            val ended = controller.awaitStatus(Status.STATUS_TIME_LIMIT)
            assertNull(ended.bpm)
            assertEquals(LiveHeartRateAction.CONNECT, ended.action)
        }
        assertTrue(connection.closed)
        assertFalse(connection.commands.last().second)
    }

    @Test
    fun `dropped link ends the session and it can reconnect`() {
        val first = FakeConnection(bpm = 72)
        val second = FakeConnection(bpm = 90)
        controllerTest(FakeStraps(connections = ArrayDeque(listOf(first, second)))) { controller ->
            controller.connect()
            controller.awaitStatus(Status.STATUS_LIVE)
            first.incoming.close(LightBleException("connection lost: status 8", 8))
            val ended = controller.awaitStatus(Status.STATUS_LINK_LOST)
            assertNull(ended.bpm)
            assertTrue(first.closed)
            controller.connect()
            assertEquals(90, controller.awaitStatus(Status.STATUS_LIVE).bpm)
        }
        assertTrue(second.closed)
    }

    /** Switches Bluetooth off the way [LightBleAvailability] and an open connection report it. */
    private fun FakeStraps.switchOff(connection: FakeConnection) {
        val reason = LightBleException("Bluetooth is off")
        connection.writeFailure = reason
        connection.incoming.close(reason)
        availability = LightBleAvailability.Disabled
    }

    @Test
    fun `Bluetooth switched on while the screen is open offers Connect without connecting`() {
        val straps = FakeStraps(LightBleAvailability.Disabled, connections = ArrayDeque(listOf(FakeConnection(72))))
        controllerTest(straps) { controller ->
            assertEquals(LiveHeartRateState("WHOOP TEST", status = Status.STATUS_BLUETOOTH_OFF), controller.state.value)
            straps.watchers.first { it == 1 }
            straps.availability = LightBleAvailability.Ready
            assertEquals(LiveHeartRateAction.CONNECT, controller.awaitStatus(Status.STATUS_IDLE).action)
            delay(50)
            assertEquals(0, straps.connectCalls)

            controller.connect()
            assertEquals(72, controller.awaitStatus(Status.STATUS_LIVE).bpm)
        }
    }

    @Test
    fun `Bluetooth switched off while live clears bpm and closes, then back on reconnects`() {
        val first = FakeConnection(bpm = 72)
        val second = FakeConnection(bpm = 90)
        val straps = FakeStraps(connections = ArrayDeque(listOf(first, second)))
        controllerTest(straps) { controller ->
            controller.connect()
            controller.awaitStatus(Status.STATUS_LIVE)

            straps.switchOff(first)
            assertEquals(
                LiveHeartRateState("WHOOP TEST", status = Status.STATUS_BLUETOOTH_OFF, isOn = true),
                controller.state.first { it.action != LiveHeartRateAction.DISCONNECT },
            )
            while (!first.closed) delay(5)
            delay(50)
            assertEquals(LiveHeartRateState("WHOOP TEST", status = Status.STATUS_BLUETOOTH_OFF, isOn = true), controller.state.value)
            assertEquals(1, straps.connectCalls)

            straps.availability = LightBleAvailability.Ready
            controller.awaitStatus(Status.STATUS_RECONNECTING)
            assertEquals(90, controller.awaitStatus(Status.STATUS_LIVE).bpm)
        }
    }

    @Test
    fun `Bluetooth off ends the session even when the connection reports nothing`() {
        val connection = FakeConnection(bpm = 72)
        val straps = FakeStraps(connections = ArrayDeque(listOf(connection)))
        controllerTest(straps) { controller ->
            controller.connect()
            controller.awaitStatus(Status.STATUS_LIVE)
            straps.availability = LightBleAvailability.Disabled
            assertNull(controller.awaitStatus(Status.STATUS_BLUETOOTH_OFF).bpm)
            while (!connection.closed) delay(5)
        }
    }

    @Test
    fun `lost link message stays until Bluetooth changes`() {
        val straps = FakeStraps()
        controllerTest(straps) { controller ->
            straps.watchers.first { it == 1 }
            controller.connect()
            val failed = controller.awaitStatus("Connection failed: connecting timed out")
            delay(50)
            assertEquals(failed, controller.state.value)
            assertEquals(1, straps.connectCalls)
            straps.availability = LightBleAvailability.Disabled
            controller.awaitStatus(Status.STATUS_BLUETOOTH_OFF)
        }
    }

    @Test
    fun `hiding closes the session, and showing again reconnects to the same strap`() {
        val first = FakeConnection(bpm = 72)
        val second = FakeConnection(bpm = 90)
        val straps = FakeStraps(connections = ArrayDeque(listOf(first, second)))
        controllerTest(straps) { controller ->
            controller.connect()
            controller.awaitStatus(Status.STATUS_LIVE)
            controller.onHide()
            assertEquals(
                LiveHeartRateState("WHOOP TEST", null, Status.STATUS_RECONNECTING, LiveHeartRateAction.DISCONNECT, isOn = true),
                controller.state.value,
            )
            straps.watchers.first { it == 0 }
            while (!first.closed) delay(5)
            delay(50)
            assertEquals(1, straps.connectCalls)

            controller.onShow()
            assertEquals(Status.STATUS_RECONNECTING, controller.state.value.status)
            assertEquals(90, controller.state.first { it.bpm != null }.bpm)
            assertEquals(listOf(WHOOP, WHOOP), straps.connectedTo)
        }
    }

    @Test
    fun `hiding and showing quickly never holds two connections`() {
        val connections = List(3) { FakeConnection(bpm = 70 + it) }
        val straps = FakeStraps(connections = ArrayDeque(connections))
        controllerTest(straps) { controller ->
            controller.connect()
            controller.awaitStatus(Status.STATUS_LIVE)
            repeat(3) {
                controller.onHide()
                controller.onShow()
            }
            assertEquals(71, controller.state.first { it.bpm != null }.bpm)
            assertTrue(connections[0].closed)
            assertEquals(2, straps.connectCalls)
        }
    }

    @Test
    fun `Bluetooth switched off while hidden shows as off, then reconnects once it is on`() {
        val connection = FakeConnection(bpm = 72)
        val straps = FakeStraps(connections = ArrayDeque(listOf(connection, FakeConnection(90))))
        controllerTest(straps) { controller ->
            controller.connect()
            controller.awaitStatus(Status.STATUS_LIVE)
            controller.onHide()
            straps.availability = LightBleAvailability.Disabled
            controller.onShow()
            assertEquals(Status.STATUS_BLUETOOTH_OFF, controller.state.value.status)
            straps.watchers.first { it == 1 }
            straps.availability = LightBleAvailability.Ready
            assertEquals(90, controller.awaitStatus(Status.STATUS_LIVE).bpm)
        }
    }

    @Test
    fun `turned off stays off after hiding and showing`() {
        val straps = FakeStraps(connections = ArrayDeque(listOf(FakeConnection(72), FakeConnection(90))))
        controllerTest(straps) { controller ->
            controller.connect()
            controller.awaitStatus(Status.STATUS_LIVE)
            controller.disconnect()
            controller.onHide()
            controller.onShow()
            delay(50)
            assertEquals(Status.STATUS_IDLE, controller.state.value.status)
            assertEquals(1, straps.connectCalls)
        }
    }

    @Test
    fun `a failed connection is tried again when shown, not before`() {
        val straps = FakeStraps()
        controllerTest(straps) { controller ->
            controller.connect()
            val failed = controller.awaitStatus("Connection failed: connecting timed out")
            assertTrue(failed.isOn)
            delay(50)
            assertEquals(1, straps.connectCalls)
            straps.connections += FakeConnection(72)
            controller.onHide()
            controller.onShow()
            assertEquals(72, controller.awaitStatus(Status.STATUS_LIVE).bpm)
        }
    }

    @Test
    fun `first use asks which strap even with one paired, then remembers it`() {
        val straps = FakeStraps(connections = ArrayDeque(listOf(FakeConnection(72))))
        val remembered = FakeRemembered(null)
        controllerTest(straps, remembered = remembered) { controller ->
            controller.connect()
            assertEquals(listOf(WHOOP), controller.state.first { it.choices != null }.choices)
            assertEquals(0, straps.connectCalls)
            controller.choose(WHOOP)
            assertNull(controller.state.value.choices)
            assertEquals(72, controller.awaitStatus(Status.STATUS_LIVE).bpm)
            assertEquals(WHOOP, remembered.strap)
        }
    }

    @Test
    fun `remembered strap is used when several are paired, and asked for again once unpaired`() {
        val other = HeartRateStrap("AA:AA:AA:AA:AA:AA", "WHOOP OTHER")
        val straps = FakeStraps(whoops = listOf(other, WHOOP), connections = ArrayDeque(listOf(FakeConnection(72))))
        controllerTest(straps) { controller ->
            controller.connect()
            controller.awaitStatus(Status.STATUS_LIVE)
            assertEquals(listOf(WHOOP), straps.connectedTo)
            controller.disconnect()
            straps.whoops = listOf(other)
            controller.connect()
            assertEquals(listOf(other), controller.state.first { it.choices != null }.choices)
        }
    }

    @Test
    fun `scan adds straps once, and stops while hidden and after leaving the choice`() {
        val straps = FakeStraps(whoops = emptyList())
        controllerTest(straps, remembered = FakeRemembered(null)) { controller ->
            controller.connect()
            straps.advertising.emit(CHEST_STRAP)
            straps.advertising.emit(CHEST_STRAP)
            assertEquals(listOf(CHEST_STRAP), controller.state.first { it.choices?.isNotEmpty() == true }.choices)

            controller.onHide()
            straps.scanners.first { it == 0 }
            controller.onShow()
            straps.scanners.first { it == 1 }
            controller.disconnect()
            straps.scanners.first { it == 0 }
            assertFalse(controller.state.value.isOn)
            assertNull(controller.state.value.choices)
        }
    }

    @Test
    fun `changing strap keeps asking after hiding, and cancelling keeps the remembered one`() {
        val straps = FakeStraps(connections = ArrayDeque(listOf(FakeConnection(72))))
        val remembered = FakeRemembered(WHOOP)
        controllerTest(straps, remembered = remembered) { controller ->
            controller.changeStrap()
            controller.state.first { it.choices != null }
            controller.onHide()
            controller.onShow()
            controller.state.first { it.choices != null }
            assertEquals(0, straps.connectCalls)
            controller.disconnect()
            assertEquals(WHOOP, remembered.strap)
            controller.connect()
            controller.awaitStatus(Status.STATUS_LIVE)
        }
    }

    @Test
    fun `standard strap streams bpm, clears it when readings stop, and closes`() {
        val connection = FakeStandardConnection()
        val straps = FakeStraps(whoops = emptyList(), connections = ArrayDeque(listOf(connection)))
        controllerTest(straps, remembered = FakeRemembered(CHEST_STRAP)) { controller ->
            controller.connect()
            controller.awaitStatus(Status.STATUS_WAITING)
            connection.incoming.send(byteArrayOf(0, 120))
            assertEquals(120, controller.awaitStatus(Status.STATUS_LIVE).bpm)
            assertNull(controller.awaitStatus(Status.STATUS_WAITING).bpm)
            connection.incoming.close(LightBleException("connection lost: status 8", 8))
            controller.awaitStatus(Status.STATUS_LINK_LOST)
        }
        assertTrue(connection.closed)
    }

    @Test
    fun `standard heart rate measurement formats`() {
        assertEquals(200, StandardHeartRate.bpm(byteArrayOf(0x10, 200.toByte(), 1, 2)))
        assertEquals(300, StandardHeartRate.bpm(byteArrayOf(0x01, 0x2C, 0x01)))
        assertNull(StandardHeartRate.bpm(byteArrayOf(0, 0)))
        assertNull(StandardHeartRate.bpm(byteArrayOf(1, 60)))
        assertNull(StandardHeartRate.bpm(byteArrayOf()))
    }

    @Test
    fun `session row shows bpm, progress, and how to retry`() {
        assertNull(sessionHeartRateLine(LiveHeartRateState(status = Status.STATUS_IDLE, action = LiveHeartRateAction.CONNECT)))
        assertEquals("72 bpm", sessionHeartRateLine(LiveHeartRateState(bpm = 72, status = Status.STATUS_LIVE, isOn = true)))
        assertEquals(
            Status.STATUS_RECONNECTING,
            sessionHeartRateLine(
                LiveHeartRateState(status = Status.STATUS_RECONNECTING, action = LiveHeartRateAction.DISCONNECT, isOn = true),
            ),
        )
        assertEquals(
            "${Status.STATUS_LINK_LOST} Tap to reconnect.",
            sessionHeartRateLine(
                LiveHeartRateState(status = Status.STATUS_LINK_LOST, action = LiveHeartRateAction.CONNECT, isOn = true),
            ),
        )
        assertEquals(Status.STATUS_TIME_LIMIT, sessionHeartRateLine(LiveHeartRateState(status = Status.STATUS_TIME_LIMIT)))
    }

    @Test
    fun `reconnecting straight after disconnect waits for the first connection to close`() {
        val first = FakeConnection(bpm = 72)
        val second = FakeConnection(bpm = 90)
        controllerTest(FakeStraps(connections = ArrayDeque(listOf(first, second)))) { controller ->
            controller.connect()
            controller.awaitStatus(Status.STATUS_LIVE)
            controller.disconnect()
            controller.connect()
            assertEquals(90, controller.state.first { it.bpm != null }.bpm)
            assertTrue(first.closed)
        }
    }

    @Test
    fun `rejected command says to pair again`() {
        val connection = FakeConnection(bpm = null, writeFailure = LightBleException("writing failed: status 5", 5))
        controllerTest(FakeStraps(connections = ArrayDeque(listOf(connection)))) { controller ->
            controller.connect()
            controller.awaitStatus(Status.STATUS_NOT_BONDED)
        }
        assertTrue(connection.closed)
    }

    @Test
    fun `failed connection shows why`() = controllerTest(FakeStraps()) { controller ->
        controller.connect()
        controller.awaitStatus("Connection failed: connecting timed out")
    }

    @Test
    fun `Bluetooth off and no Bluetooth offer no action`() {
        controllerTest(FakeStraps(LightBleAvailability.Disabled)) { controller ->
            assertEquals(LiveHeartRateState("WHOOP TEST", status = Status.STATUS_BLUETOOTH_OFF), controller.state.value)
        }
        controllerTest(FakeStraps(LightBleAvailability.Unsupported)) { controller ->
            assertEquals(LiveHeartRateState("WHOOP TEST", status = Status.STATUS_UNSUPPORTED), controller.state.value)
        }
    }

    @Test
    fun `granting permission connects, denying it does not`() {
        val straps = FakeStraps(LightBleAvailability.PermissionMissing, connections = ArrayDeque(listOf(FakeConnection(72))))
        controllerTest(straps) { controller ->
            assertEquals(Status.STATUS_PERMISSION_NEEDED, controller.state.value.status)
            controller.connect()
            assertEquals(1, straps.permissionRequests)
            controller.onHide()   // the prompt pauses the app
            controller.onShow()
            assertEquals(Status.STATUS_PERMISSION_DENIED, controller.state.value.status)

            controller.connect()
            controller.onHide()
            straps.availability = LightBleAvailability.Ready
            controller.onShow()
            assertEquals(72, controller.awaitStatus(Status.STATUS_LIVE).bpm)
        }
    }

    @Test
    fun `strap is picked by name`() {
        assertTrue(isWhoopName("WHOOP 4C0667867"))
        assertFalse(isWhoopName("Headphones"))
    }

    private companion object {
        val WHOOP = HeartRateStrap("00:11:22:33:44:55", "WHOOP TEST")
        val CHEST_STRAP = HeartRateStrap("66:77:88:99:AA:BB", "Chest strap")
    }
}
