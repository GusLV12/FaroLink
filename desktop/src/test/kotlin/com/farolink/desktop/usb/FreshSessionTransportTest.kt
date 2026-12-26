package com.farolink.desktop.usb

import com.farolink.desktop.IdentityCertificates
import com.farolink.protocol.*
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.*

class FreshSessionTransportTest {
    private class Cable(val incoming: BlockingQueue<ByteArray>, val outgoing: BlockingQueue<ByteArray>) : DuplexTransport {
        override fun read(destination: ByteArray): Int { val bytes = incoming.poll(20, TimeUnit.MILLISECONDS) ?: return 0; bytes.copyInto(destination); return bytes.size }
        override fun write(bytes: ByteArray) { outgoing += bytes }
        override fun close() = Unit
    }
    private val desktop = IdentityCertificates.create()
    private val phone = IdentityCertificates.create()

    /** Connects after [stale] was left in the cable. Returns what the phone could send, or the failure of Desktop. */
    private fun connect(stale: List<ByteArray>, joined: Boolean = false, fresh: Boolean = true): String {
        val toDesktop = LinkedBlockingQueue(stale); val toPhone = LinkedBlockingQueue<ByteArray>()
        val result = LinkedBlockingQueue<String>()
        val pc = Cable(toDesktop, toPhone).let { if (fresh) FreshSessionTransport(it) else it }
        val server = SecureChannel(pc, TlsEngines.create(desktop.tls, false, null))
        val pin = KeyFingerprints.sha256(desktop.publicKey)
        val sender = if (!joined) Cable(toPhone, toDesktop) else object : DuplexTransport by Cable(toPhone, toDesktop) {
            var first = true
            // USB joins two writes when the first one filled its packets.
            override fun write(bytes: ByteArray) { toDesktop += if (first) old(512) + bytes else bytes; first = false }
        }
        val client = SecureChannel(sender, TlsEngines.create(phone.tls, true, pin))
        val threads = listOf(
            Thread { try { server.run({}) { result += it.type.name } } catch (e: Exception) { result += e.message ?: "?" } },
            Thread { try { client.run({ client.send(ProtocolFrame(FrameType.STREAM_STARTED)) }) {} } catch (_: Exception) { } },
        ).onEach { it.isDaemon = true; it.start() }
        try { return result.poll(10, TimeUnit.SECONDS) ?: "nothing" } finally { server.close(); client.close(); threads.forEach { it.join(2_000) } }
    }
    private fun old(size: Int) = ByteArray(size).also { java.util.Random(size.toLong()).nextBytes(it); it[0] = 0x17; it[1] = 3; it[2] = 3 }

    @Test fun `a clean cable connects as before`() = assertEquals("STREAM_STARTED", connect(emptyList()))
    @Test fun `what the previous session left is skipped`() {
        assertTrue("this is the failure that it avoids", connect(listOf(old(700)), fresh = false) != "STREAM_STARTED")
        assertEquals("STREAM_STARTED", connect(listOf(old(65_536), old(16_384), byteArrayOf(0x16), old(700))))
        assertEquals("STREAM_STARTED", connect(listOf(old(16_384)), joined = true))
    }
    /** The greeting of a phone that gave up before Desktop answered. */
    private fun abandonedGreeting(): ByteArray {
        val sent = LinkedBlockingQueue<ByteArray>()
        val client = SecureChannel(Cable(LinkedBlockingQueue(), sent), TlsEngines.create(phone.tls, true, KeyFingerprints.sha256(desktop.publicKey)))
        val thread = Thread { try { client.run({}) {} } catch (_: Exception) { } }.also { it.isDaemon = true; it.start() }
        try { return sent.poll(10, TimeUnit.SECONDS)!! } finally { client.close(); thread.join(2_000) }
    }
    @Test fun `the greetings of attempts that expired are not answered`() {
        assertEquals("STREAM_STARTED", connect(listOf(abandonedGreeting())))
        assertEquals("STREAM_STARTED", connect(listOf(old(700), abandonedGreeting(), abandonedGreeting())))
    }
    @Test fun `a greeting split between reads arrives whole and in order`() {
        val greeting = byteArrayOf(0x16, 3, 1, 0, 8, 1, 0, 0, 4, 3, 3, 7, 9)
        for (cut in 1 until greeting.size) {
            val reads = LinkedBlockingQueue(listOf(old(40) + greeting.copyOf(cut), greeting.copyOfRange(cut, greeting.size), byteArrayOf(5)))
            val transport = FreshSessionTransport(Cable(reads, LinkedBlockingQueue())); val buffer = ByteArray(64); var received = ByteArray(0)
            repeat(60) { if (received.size <= greeting.size) received += buffer.copyOf(transport.read(buffer)) }
            assertArrayEquals("$cut", greeting + 5, received)
        }
    }
    @Test fun `a disconnection is still reported`() {
        val gone = object : DuplexTransport { override fun read(destination: ByteArray) = -1; override fun write(bytes: ByteArray) = Unit; override fun close() = Unit }
        assertEquals(-1, FreshSessionTransport(gone).read(ByteArray(8)))
    }
}
