package com.farolink.desktop

import com.farolink.protocol.*
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.*

class VersionCompatibilityTest {
    private class Cable(val incoming: BlockingQueue<ByteArray>, val outgoing: BlockingQueue<ByteArray>) : DuplexTransport {
        override fun read(destination: ByteArray): Int { val bytes = incoming.poll(20, TimeUnit.MILLISECONDS) ?: return 0; bytes.copyInto(destination); return bytes.size }
        override fun write(bytes: ByteArray) { outgoing += bytes }
        override fun close() = Unit
    }
    private val desktop = IdentityCertificates.create()
    private val phone = IdentityCertificates.create()

    /** A side without [PeerInfo] behaves like 0.2.25: it offers nothing and refuses what it does not know. Returns what each side saw. */
    private fun session(pc: PeerInfo?, mobile: PeerInfo?): Pair<List<String>, List<String>> {
        val toPc = LinkedBlockingQueue<ByteArray>(); val toPhone = LinkedBlockingQueue<ByteArray>()
        val seen = List(2) { CopyOnWriteArrayList<String>() }
        fun side(info: PeerInfo?, cable: Cable, client: Boolean, log: MutableList<String>): SecureChannel {
            val engine = TlsEngines.create(if (client) phone.tls else desktop.tls, client, if (client) KeyFingerprints.sha256(desktop.publicKey) else null)
            if (info == null) return SecureChannel(cable, engine)
            VersionGreeting.offer(engine)
            return SecureChannel(cable, engine, own = info, greeted = { VersionGreeting.accepted(engine) }, onPeer = { log += "peer ${it?.app}${it?.video?.let { video -> " ${video.profiles.size}" }.orEmpty()}" })
        }
        val channels = listOf(side(pc, Cable(toPc, toPhone), false, seen[0]), side(mobile, Cable(toPhone, toPc), true, seen[1]))
        val threads = channels.mapIndexed { i, channel -> Thread {
            try { channel.run({ channel.send(ProtocolFrame(if (i == 0) FrameType.PAIRED else FrameType.HELLO)) }) { seen[i] += it.type.name } }
            catch (e: Exception) { seen[i] += e.message ?: "?" }
        }.apply { isDaemon = true; start() } }
        val expected = listOf(pc, mobile).map { if (it == null) 1 else 2 }
        val limit = System.nanoTime() + 10_000_000_000
        while (System.nanoTime() < limit && seen.indices.any { seen[it].size < expected[it] }) Thread.sleep(5)
        channels.forEach { it.close() }; threads.forEach { it.join(2_000) }
        return seen[0].take(expected[0]) to seen[1].take(expected[1])
    }

    @Test fun `two current versions tell each other theirs before anything else`() =
        assertEquals(listOf("peer 0.3.1", "HELLO") to listOf("peer 0.3.0", "PAIRED"), session(PeerInfo("0.3.0", 4, 4), PeerInfo("0.3.1", 4, 5)))
    @Test fun `the phone learns what the PC can receive`() {
        val video = VideoSupport(setOf(VideoSupport.H264), setOf(VideoProfile.DEFAULT, VideoProfile(640, 480, 30)))
        assertEquals(listOf("peer 0.3.1", "HELLO") to listOf("peer 0.3.0 2", "PAIRED"), session(PeerInfo("0.3.0", 4, 4, video), PeerInfo("0.3.1", 4, 4)))
    }
    @Test fun `an older phone still connects`() = assertEquals(listOf("peer null", "HELLO") to listOf("PAIRED"), session(PeerInfo.OWN, null))
    @Test fun `an older PC still connects`() = assertEquals(listOf("HELLO") to listOf("peer null", "PAIRED"), session(null, PeerInfo.OWN))
    @Test fun `when they share no protocol each side says what to update`() {
        val (pc, mobile) = session(PeerInfo("0.9.0", 7, 8), PeerInfo("0.3.0", 4, 5))
        assertTrue("$pc", pc.first().contains("0.3.0") && pc.first().contains("demasiado antiguo"))
        assertTrue("$mobile", mobile.first().contains("0.9.0") && mobile.first().contains("en este equipo"))
        assertFalse((pc + mobile).any { it == "HELLO" || it == "PAIRED" })
    }
}
