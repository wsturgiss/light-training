package com.wsturgiss.training.whoop

import java.util.UUID

/** The Bluetooth SIG Heart Rate service (0x180D), used by straps other than WHOOP. */
object StandardHeartRate {
    val SERVICE_UUID: UUID = UUID.fromString("0000180d-0000-1000-8000-00805f9b34fb")
    val MEASUREMENT_UUID: UUID = UUID.fromString("00002a37-0000-1000-8000-00805f9b34fb")

    /** Flags bit 0: bpm is a little-endian u16 instead of a u8. */
    private const val FLAG_BPM_U16 = 0x01

    /** Bpm from a Heart Rate Measurement (0x2A37) value, or null for a short value or a zero reading. */
    fun bpm(value: ByteArray): Int? {
        if (value.size < 2) return null
        val low = value[1].toInt() and 0xFF
        val bpm = if (value[0].toInt() and FLAG_BPM_U16 == 0) {
            low
        } else {
            if (value.size < 3) return null
            low or ((value[2].toInt() and 0xFF) shl 8)
        }
        return bpm.takeIf { it > 0 }
    }
}
