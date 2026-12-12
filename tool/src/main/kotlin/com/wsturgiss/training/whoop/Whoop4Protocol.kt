package com.wsturgiss.training.whoop

import java.util.UUID
import java.util.zip.CRC32

/**
 * WHOOP 4.0 frame format, as implemented by NOOP's linux-capture `whoop_frame.py`
 * and used by whoop-poc's `whoop_live.py`.
 *
 * Frame: `[0xAA][len u16 LE][crc8(len bytes)][type][seq][cmd or data...][crc32 LE]`,
 * where `len` = inner length + 4, crc8 is poly 0x07 over the two length bytes, and
 * crc32 is zlib CRC-32 over the inner bytes.
 *
 * Live heart rate: write TOGGLE_REALTIME_HR (command 3, payload `01`) to
 * [COMMAND_UUID]. The strap then sends REALTIME_DATA frames (type 40) on the
 * [NOTIFY_UUIDS] characteristics, with bpm as a u8 at frame offset 12. The
 * stream stops after a short burst, so the command is re-sent every few seconds.
 */
object Whoop4Protocol {
    val SERVICE_UUID: UUID = UUID.fromString("61080001-8d6d-82b8-614a-1c8cb0f8dcc6")
    val COMMAND_UUID: UUID = UUID.fromString("61080002-8d6d-82b8-614a-1c8cb0f8dcc6")
    val NOTIFY_UUIDS: List<UUID> = listOf(
        UUID.fromString("61080003-8d6d-82b8-614a-1c8cb0f8dcc6"),
        UUID.fromString("61080004-8d6d-82b8-614a-1c8cb0f8dcc6"),
        UUID.fromString("61080005-8d6d-82b8-614a-1c8cb0f8dcc6"),
    )

    const val PACKET_TYPE_COMMAND = 35
    const val PACKET_TYPE_REALTIME_DATA = 40
    const val CMD_TOGGLE_REALTIME_HR = 3
    const val CMD_SEND_R10_R11_REALTIME = 63
    private const val REALTIME_HR_OFFSET = 12
    private const val MAX_FRAME_BYTES = 4096

    /** TOGGLE_REALTIME_HR command frame; [on] true starts the stream, false stops it. */
    fun toggleRealtimeHeartRate(on: Boolean, seq: Int): ByteArray =
        commandFrame(CMD_TOGGLE_REALTIME_HR, seq, byteArrayOf(if (on) 1 else 0))

    /** SEND_R10_R11_REALTIME command frame: adds R-R and raw IMU to the realtime stream. */
    fun sendR10R11Realtime(on: Boolean, seq: Int): ByteArray =
        commandFrame(CMD_SEND_R10_R11_REALTIME, seq, byteArrayOf(if (on) 1 else 0))

    fun commandFrame(command: Int, seq: Int, payload: ByteArray): ByteArray {
        val inner = byteArrayOf(PACKET_TYPE_COMMAND.toByte(), seq.toByte(), command.toByte()) + payload
        return frame(inner)
    }

    fun frame(inner: ByteArray): ByteArray {
        val length = inner.size + 4
        val lengthBytes = byteArrayOf((length and 0xFF).toByte(), (length shr 8 and 0xFF).toByte())
        val trailer = crc32(inner)
        return byteArrayOf(0xAA.toByte()) + lengthBytes + byteArrayOf(crc8(lengthBytes).toByte()) + inner +
            byteArrayOf(
                (trailer and 0xFF).toByte(),
                (trailer shr 8 and 0xFF).toByte(),
                (trailer shr 16 and 0xFF).toByte(),
                (trailer shr 24 and 0xFF).toByte(),
            )
    }

    /** True if the frame's declared length, crc8 header and crc32 trailer all match. */
    fun isValidFrame(frame: ByteArray): Boolean {
        if (frame.size < 8 || frame[0] != 0xAA.toByte()) return false
        val total = u16(frame, 1) + 4
        if (total != frame.size) return false
        if (crc8(frame.copyOfRange(1, 3)) != (frame[3].toInt() and 0xFF)) return false
        val inner = frame.copyOfRange(4, total - 4)
        val wire = (frame[total - 4].toLong() and 0xFF) or
            ((frame[total - 3].toLong() and 0xFF) shl 8) or
            ((frame[total - 2].toLong() and 0xFF) shl 16) or
            ((frame[total - 1].toLong() and 0xFF) shl 24)
        return crc32(inner) == wire
    }

    /** Bpm from a valid REALTIME_DATA frame, or null for other frames and a zero reading. */
    fun realtimeHeartRate(frame: ByteArray): Int? {
        if (frame.size <= REALTIME_HR_OFFSET + 4) return null
        if ((frame[4].toInt() and 0xFF) != PACKET_TYPE_REALTIME_DATA) return null
        if (!isValidFrame(frame)) return null
        return (frame[REALTIME_HR_OFFSET].toInt() and 0xFF).takeIf { it > 0 }
    }

    internal fun crc8(data: ByteArray): Int {
        var crc = 0
        for (b in data) {
            crc = crc xor (b.toInt() and 0xFF)
            repeat(8) {
                crc = if (crc and 0x80 != 0) ((crc shl 1) xor 0x07) and 0xFF else (crc shl 1) and 0xFF
            }
        }
        return crc
    }

    internal fun crc32(data: ByteArray): Long = CRC32().apply { update(data) }.value

    private fun u16(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8)

    /**
     * Splits a notification byte stream into whole frames. A frame can span
     * several notifications; keep one reassembler per characteristic. A 0xAA byte
     * whose length bytes fail crc8 is skipped, so it can't hold back later frames.
     */
    class FrameReassembler {
        private var buffer = ByteArray(0)

        fun feed(bytes: ByteArray): List<ByteArray> {
            buffer += bytes
            val frames = mutableListOf<ByteArray>()
            while (true) {
                val start = buffer.indexOf(0xAA.toByte())
                if (start < 0) {
                    buffer = ByteArray(0)
                    return frames
                }
                if (start > 0) buffer = buffer.copyOfRange(start, buffer.size)
                if (buffer.size < 4) return frames
                val total = u16(buffer, 1) + 4
                val headerValid = crc8(buffer.copyOfRange(1, 3)) == (buffer[3].toInt() and 0xFF)
                if (!headerValid || total > MAX_FRAME_BYTES || total < 8) {
                    buffer = buffer.copyOfRange(1, buffer.size)
                    continue
                }
                if (buffer.size < total) return frames
                frames += buffer.copyOfRange(0, total)
                buffer = buffer.copyOfRange(total, buffer.size)
            }
        }
    }
}
