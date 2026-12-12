package com.wsturgiss.training.whoop

import com.thelightphone.sdk.ble.LightBle
import com.thelightphone.sdk.ble.LightBleAvailability
import com.thelightphone.sdk.ble.LightBleConnection
import com.thelightphone.sdk.ble.LightBleException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import java.util.UUID

data class Whoop4Strap(val address: String, val name: String)

/** The WHOOP 4.0 straps this phone can connect to. */
interface Whoop4Straps {
    val availability: LightBleAvailability

    /** Emits [availability] when collected, then again when Bluetooth is switched on or off. */
    fun observeAvailability(): Flow<LightBleAvailability>

    /** Shows Android's Bluetooth permission prompt. */
    fun requestPermissions()

    /**
     * A strap bonded to this phone, or null. Looked up in the bonded devices
     * because a bonded strap is usually connected already and doesn't advertise.
     */
    fun bondedStrap(): Whoop4Strap?

    suspend fun connect(strap: Whoop4Strap): Whoop4Connection
}

class LightBleWhoop4Straps(private val ble: LightBle) : Whoop4Straps {
    override val availability: LightBleAvailability get() = ble.availability

    override fun observeAvailability(): Flow<LightBleAvailability> = ble.observeAvailability()

    override fun requestPermissions() {
        ble.requestPermissions()
    }

    override fun bondedStrap(): Whoop4Strap? = ble.bondedDevices()
        .firstNotNullOfOrNull { device ->
            device.name?.takeIf(::isWhoopName)?.let { Whoop4Strap(device.address, it) }
        }

    override suspend fun connect(strap: Whoop4Strap): Whoop4Connection {
        val connection = ble.connect(strap.address)
        var ready = false
        try {
            if (connection.discoverServices().none { it.uuid == Whoop4Protocol.SERVICE_UUID }) {
                throw LightBleException("${strap.name} is not a WHOOP 4.0")
            }
            ready = true
            return LightBleWhoop4Connection(connection)
        } finally {
            if (!ready) connection.close()
        }
    }
}

internal fun isWhoopName(name: String): Boolean = name.startsWith("WHOOP", ignoreCase = true)

private class LightBleWhoop4Connection(private val connection: LightBleConnection) : Whoop4Connection {
    override val notifications: Flow<Whoop4Notification> = connection.notifications
        .filter { it.service == Whoop4Protocol.SERVICE_UUID }
        .map { Whoop4Notification(it.characteristic, it.value) }

    override suspend fun subscribe(characteristic: UUID) =
        connection.subscribe(Whoop4Protocol.SERVICE_UUID, characteristic)

    override suspend fun writeCommand(frame: ByteArray) =
        connection.write(Whoop4Protocol.SERVICE_UUID, Whoop4Protocol.COMMAND_UUID, frame, withResponse = true)

    override fun close() = connection.close()
}
