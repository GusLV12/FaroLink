package com.farolink.protocol

import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test

class PeerInfoTest {
    private val own = PeerInfo("1.0.0", 4, 6)

    @Test fun `both use the newest protocol that they share`() {
        assertEquals(6, own.agree(PeerInfo("1.1.0", 5, 9)))
        assertEquals(4, own.agree(PeerInfo("0.9.0", 2, 4)))
    }
    @Test fun `without a shared protocol it says which side to update`() {
        val old = assertThrows(ProtocolViolation::class.java) { own.agree(PeerInfo("0.5.0", 1, 3)) }.message!!
        assertTrue(old, old.contains("0.5.0") && old.contains("demasiado antiguo"))
        val new = assertThrows(ProtocolViolation::class.java) { own.agree(PeerInfo("2.0.0", 7, 8)) }.message!!
        assertTrue(new, new.contains("2.0.0") && new.contains("en este equipo"))
    }
    @Test fun `fields added later are ignored and damaged data is refused`() {
        assertEquals(own, PeerInfo.decode(own.encode() + byteArrayOf(1, 2, 3)))
        assertThrows(ProtocolViolation::class.java) { PeerInfo.decode(byteArrayOf(0, 1)) }
        assertThrows(ProtocolViolation::class.java) { PeerInfo.decode(SessionMessages.encode { writeUTF("a\nb"); writeInt(4); writeInt(4) }) }
        assertThrows(ProtocolViolation::class.java) { PeerInfo.decode(SessionMessages.encode { writeUTF("1"); writeInt(5); writeInt(4) }) }
    }
    @Test fun `this version still understands the protocol of the older ones`() = assertTrue(4 in PeerInfo.OWN.oldest..PeerInfo.OWN.newest)
    @Test fun `an unknown message is skipped only when both said their version`() {
        val wire = ByteBuffer.allocate(6 + 3 + 6).put(PROTOCOL_VERSION).put(99).putInt(3).put(byteArrayOf(1, 2, 3)).put(PROTOCOL_VERSION).put(FrameType.STOP.code).putInt(0).array()
        val received = mutableListOf<FrameType>()
        FrameAccumulator(skipUnknown = true).accept(ByteBuffer.wrap(wire)) { received += it.type }
        assertEquals(listOf(FrameType.STOP), received)
        assertThrows(ProtocolViolation::class.java) { FrameAccumulator().accept(ByteBuffer.wrap(wire)) {} }
    }
}
