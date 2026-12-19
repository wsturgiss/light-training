package com.wsturgiss.training.whoop

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import com.thelightphone.sdk.ble.LightBle
import com.thelightphone.sdk.ble.LightBleAvailability
import com.thelightphone.sdk.ble.LightBleConnection
import com.thelightphone.sdk.ble.LightBleException
import com.wsturgiss.training.model.TrainingPreferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import kotlin.time.Duration.Companion.seconds

data class HeartRateStrap(val address: String, val name: String) {
    /** A WHOOP only answers once it is bonded to this phone. Other straps don't need that. */
    val needsBond: Boolean get() = isWhoopName(name)
}

/** The heart rate straps this phone can connect to. */
interface HeartRateStraps {
    val availability: LightBleAvailability

    /** Emits [availability] when collected, then again when Bluetooth is switched on or off. */
    fun observeAvailability(): Flow<LightBleAvailability>

    /** Shows Android's Bluetooth permission prompt. */
    fun requestPermissions()

    /**
     * The WHOOP straps bonded to this phone. Looked up in the bonded devices
     * because a bonded strap is usually connected already and doesn't advertise.
     */
    fun bondedWhoops(): List<HeartRateStrap>

    /** Scans for straps advertising the standard Heart Rate service until cancelled. */
    fun scan(): Flow<HeartRateStrap>

    suspend fun connect(strap: HeartRateStrap): HeartRateConnection
}

class LightBleHeartRateStraps(private val ble: LightBle) : HeartRateStraps {
    override val availability: LightBleAvailability get() = ble.availability

    override fun observeAvailability(): Flow<LightBleAvailability> = ble.observeAvailability()

    override fun requestPermissions() {
        ble.requestPermissions()
    }

    override fun bondedWhoops(): List<HeartRateStrap> = ble.bondedDevices().mapNotNull { device ->
        device.name?.takeIf(::isWhoopName)?.let { HeartRateStrap(device.address, it) }
    }

    /** Leaves out an unbonded WHOOP broadcasting heart rate, because connecting to it would be refused. */
    override fun scan(): Flow<HeartRateStrap> = ble.scan(listOf(StandardHeartRate.SERVICE_UUID))
        .map { HeartRateStrap(it.address, it.name ?: it.address) }
        .filter { !it.needsBond }

    override suspend fun connect(strap: HeartRateStrap): HeartRateConnection {
        // Android needs to have seen an unbonded strap's advertisement to know its address type.
        if (ble.bondedDevices().none { it.address == strap.address }) {
            withTimeoutOrNull(FIND_TIMEOUT) { scan().first { it.address == strap.address } }
                ?: throw LightBleException("${strap.name} was not found")
        }
        val connection = ble.connect(strap.address)
        var ready = false
        try {
            val services = connection.discoverServices().map { it.uuid }
            val result = when {
                // A WHOOP 4.0 can list the standard service too, but never sends heart rate on it.
                Whoop4Protocol.SERVICE_UUID in services -> LightBleWhoop4Connection(connection)
                StandardHeartRate.SERVICE_UUID in services -> LightBleStandardConnection(connection)
                else -> throw LightBleException("${strap.name} has no heart rate service")
            }
            ready = true
            return result
        } finally {
            if (!ready) connection.close()
        }
    }

    private companion object {
        val FIND_TIMEOUT = 20.seconds
    }
}

internal fun isWhoopName(name: String): Boolean = name.startsWith("WHOOP", ignoreCase = true)

/** Keeps the strap the user chose, so it is only asked for once. */
interface RememberedStrap {
    suspend fun load(): HeartRateStrap?
    suspend fun save(strap: HeartRateStrap)
}

class DataStoreRememberedStrap(private val dataStore: DataStore<Preferences>) : RememberedStrap {
    override suspend fun load(): HeartRateStrap? {
        val stored = dataStore.data.first()
        val address = stored[TrainingPreferences.HEART_RATE_STRAP_ADDRESS] ?: return null
        return HeartRateStrap(address, stored[TrainingPreferences.HEART_RATE_STRAP_NAME] ?: address)
    }

    override suspend fun save(strap: HeartRateStrap) {
        dataStore.edit {
            it[TrainingPreferences.HEART_RATE_STRAP_ADDRESS] = strap.address
            it[TrainingPreferences.HEART_RATE_STRAP_NAME] = strap.name
        }
    }
}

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

private class LightBleStandardConnection(private val connection: LightBleConnection) : StandardHeartRateConnection {
    override val measurements: Flow<ByteArray> = connection.notifications
        .filter { it.characteristic == StandardHeartRate.MEASUREMENT_UUID }
        .map { it.value }

    override suspend fun subscribe() =
        connection.subscribe(StandardHeartRate.SERVICE_UUID, StandardHeartRate.MEASUREMENT_UUID)

    override fun close() = connection.close()
}
