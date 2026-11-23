package com.farolink.protocol

import java.nio.ByteBuffer
import java.io.*
import org.junit.Assert.*
import org.junit.Test

class FramesTest {
    @Test fun `usb polling shortens only during recent video`() {
        assertEquals(20L, videoReadTimeoutMillis(0, 1_000_000_000))
        assertEquals(2L, videoReadTimeoutMillis(1_000_000_000, 1_100_000_000))
        assertEquals(20L, videoReadTimeoutMillis(1_000_000_000, 1_250_000_000))
        assertEquals(20L, videoReadTimeoutMillis(1_000_000_000, 999_999_999))
    }
    @Test fun `fragmented TLS plaintext preserves messages`() {
        val payload = ByteArray(65536) { (it % 251).toByte() }
        val wire = ByteArrayOutputStream().also { ProtocolFrameCodec.write(DataOutputStream(it), ProtocolFrame(FrameType.VIDEO_DATA, payload)) }.toByteArray()
        val accumulator = FrameAccumulator(); val received = mutableListOf<ProtocolFrame>()
        wire.asList().chunked(37).forEach { accumulator.accept(ByteBuffer.wrap(it.toByteArray()), received::add) }
        assertEquals(1, received.size); assertArrayEquals(payload, received.single().payload)
    }
    @Test fun `oversized and truncated records fail`() {
        val oversized = ByteBuffer.allocate(6).put(PROTOCOL_VERSION).put(1).putInt(65537).array()
        assertThrows(ProtocolViolation::class.java) { FrameAccumulator().accept(ByteBuffer.wrap(oversized)) {} }
        assertThrows(EOFException::class.java) { ProtocolFrameCodec.read(DataInputStream(ByteArrayInputStream(byteArrayOf(PROTOCOL_VERSION, 1, 0)))) }
    }
    @Test fun `older protocol version is rejected before frame dispatch`() {
        val oldFrame = ByteBuffer.allocate(6).put(1).put(FrameType.HELLO.code).putInt(0).flip()
        var called = false
        val error = assertThrows(ProtocolViolation::class.java) { FrameAccumulator().accept(oldFrame) { called = true } }
        assertFalse(called)
        assertTrue(error.message.orEmpty().contains("Actualiza"))
    }
    @Test fun `video samples reassemble and missing fragments fail`() {
        val sample = VideoSample(7, 90000, 1, ByteArray(200000) { (it % 253).toByte() })
        val chunks = VideoFragments.split(sample)
        val assembler = VideoAssembler()
        var complete: VideoSample? = null
        chunks.forEach { complete = assembler.accept(it.payload) }
        assertArrayEquals(sample.bytes, complete!!.bytes)
        val invalid = VideoAssembler(); invalid.accept(chunks.first().payload)
        assertThrows(ProtocolViolation::class.java) { invalid.accept(chunks.last().payload) }
        assertThrows(IllegalArgumentException::class.java) { VideoFragments.split(sample.copy(bytes = ByteArray(VideoFragments.MAX_SAMPLE + 1))) }
    }
    @Test fun `renewing qr invalidates the previous token`() {
        val registry = PairingTicketRegistry()
        val previous = registry.issue(byteArrayOf(1)); val current = registry.issue(byteArrayOf(1))
        assertFalse(registry.consume(previous)); assertTrue(registry.consume(current)); assertFalse(registry.consume(current))
    }
}
