package com.wsturgiss.training.whoop

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Whoop4ProtocolTest {
    private fun hex(s: String): ByteArray = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    // Both vectors come from NOOP linux-capture whoop_frame.py: build_command_frame(3, seq=1, payload=b"\x01"),
    // and a type-40 frame with bpm 72 at offset 12 that verify_whoop4_frame accepts.
    private val toggleOnSeq1 = hex("aa0800a823010301aed62bce")
    private val realtime72 = hex("aa1000572807c0dd396900004800000097e7280b")

    @Test
    fun toggleRealtimeHeartRateMatchesNoopFrame() {
        assertContentEquals(toggleOnSeq1, Whoop4Protocol.toggleRealtimeHeartRate(on = true, seq = 1))
    }

    @Test
    fun sendR10R11RealtimeMatchesNoopFrame() {
        // whoop_frame.build_command_frame(63, seq=5, payload=b"\x01")
        assertContentEquals(hex("aa0800a823053f018d07d1ba"), Whoop4Protocol.sendR10R11Realtime(on = true, seq = 5))
    }

    @Test
    fun toggleOffChangesPayloadAndStaysValid() {
        val off = Whoop4Protocol.toggleRealtimeHeartRate(on = false, seq = 1)
        assertEquals(0, off[7].toInt())
        assertTrue(Whoop4Protocol.isValidFrame(off))
    }

    @Test
    fun realtimeFrameDecodesBpm() {
        assertTrue(Whoop4Protocol.isValidFrame(realtime72))
        assertEquals(72, Whoop4Protocol.realtimeHeartRate(realtime72))
    }

    @Test
    fun corruptedFrameIsRejected() {
        val bad = realtime72.copyOf().also { it[12] = 73 }
        assertFalse(Whoop4Protocol.isValidFrame(bad))
        assertNull(Whoop4Protocol.realtimeHeartRate(bad))
    }

    @Test
    fun zeroBpmAndOtherTypesGiveNull() {
        val zero = hex("2807c0dd3969000000000000")   // inner record with bpm 0
        assertNull(Whoop4Protocol.realtimeHeartRate(Whoop4Protocol.frame(zero)))
        assertNull(Whoop4Protocol.realtimeHeartRate(toggleOnSeq1))
    }

    @Test
    fun reassemblerJoinsSplitFramesAndSkipsJunk() {
        val r = Whoop4Protocol.FrameReassembler()
        assertTrue(r.feed(byteArrayOf(0x01, 0x02) + realtime72.copyOfRange(0, 7)).isEmpty())
        val frames = r.feed(realtime72.copyOfRange(7, realtime72.size) + toggleOnSeq1)
        assertEquals(2, frames.size)
        assertContentEquals(realtime72, frames[0])
        assertContentEquals(toggleOnSeq1, frames[1])
    }

    @Test
    fun reassemblerSkipsImplausibleLength() {
        val r = Whoop4Protocol.FrameReassembler()
        val frames = r.feed(hex("aaffff00") + realtime72)
        assertEquals(listOf(72), frames.mapNotNull(Whoop4Protocol::realtimeHeartRate))
    }

    @Test
    fun reassemblerSkipsStartByteWithBadHeaderCrc() {
        val r = Whoop4Protocol.FrameReassembler()
        // Declares a plausible 260-byte frame, but the crc8 is wrong.
        val frames = r.feed(hex("aa000100") + realtime72)
        assertEquals(listOf(72), frames.mapNotNull(Whoop4Protocol::realtimeHeartRate))
    }
}
