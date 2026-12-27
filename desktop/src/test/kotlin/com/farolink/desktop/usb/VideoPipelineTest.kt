package com.farolink.desktop.usb

import com.farolink.desktop.IdentityCertificates
import com.farolink.protocol.*
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Test

class VideoPipelineTest {
    @Test fun `only the sizes that a decoder opens are offered to the phone`() {
        val open = AtomicInteger()
        fun codec(most: Int) = object : VideoCodec {
            override fun create(profile: VideoProfile): Long { if (profile.width > most) throw java.io.IOException("no"); open.incrementAndGet(); return 1 }
            override fun decode(handle: Long, sample: VideoSample): ByteArray? = null
            override fun destroy(handle: Long) { open.decrementAndGet() }
        }
        val support = videoSupport(codec(1280))!!
        assertTrue(support.accepts(VideoProfile(1280, 720, 60))); assertFalse(support.accepts(VideoProfile(1920, 1080, 30)))
        assertNull(videoSupport(codec(100))); assertEquals("every decoder is released", 0, open.get())
    }

    private open class FakeCodec : VideoCodec {
        val decoded = CopyOnWriteArrayList<Long>()
        val threads = ConcurrentHashMap.newKeySet<String>()
        val destroyed = CountDownLatch(1)
        override fun create(profile: VideoProfile): Long { threads.add(Thread.currentThread().name); return 7 }
        override fun decode(handle: Long, sample: VideoSample): ByteArray? { threads.add(Thread.currentThread().name); decoded.add(sample.id); return byteArrayOf(1) }
        override fun destroy(handle: Long) { threads.add(Thread.currentThread().name); destroyed.countDown() }
    }
    private class SlowCodec : FakeCodec() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        override fun decode(handle: Long, sample: VideoSample): ByteArray? { started.countDown(); release.await(20, TimeUnit.SECONDS); return super.decode(handle, sample) }
    }
    private val configuration = VideoConfiguration(VideoProfile.DEFAULT, 90, 3)
    private fun sample(id: Long, key: Boolean = false) = VideoSample(id, id * 33_000, if (key) 1 else 0, byteArrayOf(1))

    @Test fun `confirms the profile and announces only its first frame`() {
        val codec = FakeCodec(); val replies = CopyOnWriteArrayList<ProtocolFrame>(); val rotations = CopyOnWriteArrayList<Int>(); val shown = CountDownLatch(2)
        val pipeline = VideoPipeline(codec, { replies.add(it) }, { _, rotation -> rotations.add(rotation); shown.countDown() }, { throw AssertionError(it) })
        pipeline.configure(configuration)
        pipeline.accept(sample(1, key = true)); pipeline.accept(sample(2))
        assertTrue(shown.await(5, TimeUnit.SECONDS))
        pipeline.close()
        assertTrue(codec.destroyed.await(5, TimeUnit.SECONDS))
        assertEquals(listOf(FrameType.VIDEO_CONFIG_RESULT, FrameType.VIDEO_CONFIG_READY), replies.map { it.type })
        assertTrue(VideoConfigurationResult.decode(replies[0].payload).accepted)
        assertEquals(listOf(90, 90), rotations.toList())
        assertEquals("The native decoder must stay on one thread", setOf("farolink-video"), codec.threads.toSet())
    }

    @Test fun `a rejected profile is reported and its video is ignored`() {
        val result = LinkedBlockingQueue<ProtocolFrame>()
        val codec = object : FakeCodec() { override fun create(profile: VideoProfile): Long = throw java.io.IOException("no") }
        VideoPipeline(codec, { result.add(it) }, { _, _ -> fail("No frame expected") }, { throw AssertionError(it) }).use {
            it.configure(configuration); it.accept(sample(1, key = true))
            assertFalse(VideoConfigurationResult.decode(result.poll(5, TimeUnit.SECONDS)!!.payload).accepted)
        }
        assertTrue(codec.decoded.isEmpty())
    }

    @Test fun `a slow decoder never blocks and resumes at a key frame`() {
        val codec = SlowCodec(); val last = CountDownLatch(1)
        val pipeline = VideoPipeline(codec, {}, { _, _ -> if (201L in codec.decoded) last.countDown() }, { throw AssertionError(it) })
        pipeline.configure(configuration); pipeline.accept(sample(1, key = true))
        assertTrue(codec.started.await(5, TimeUnit.SECONDS))
        val before = System.nanoTime()
        for (id in 2L..199L) pipeline.accept(sample(id))
        assertTrue("accept waited for the decoder", System.nanoTime() - before < 2_000_000_000L)
        pipeline.accept(sample(200, key = true)); pipeline.accept(sample(201))
        codec.release.countDown()
        assertTrue(last.await(5, TimeUnit.SECONDS)); pipeline.close()
        assertEquals(listOf(1L, 200L, 201L), codec.decoded.toList())
    }

    @Test fun `a decoder error is reported`() {
        val failure = AtomicReference<Exception>(); val reported = CountDownLatch(1)
        val codec = object : FakeCodec() { override fun decode(handle: Long, sample: VideoSample): ByteArray? = throw java.io.IOException("decoder") }
        VideoPipeline(codec, {}, { _, _ -> }, { failure.set(it); reported.countDown() }).use {
            it.configure(configuration); it.accept(sample(1, key = true))
            assertTrue(reported.await(5, TimeUnit.SECONDS)); assertEquals("decoder", failure.get().message)
        }
    }

    @Test fun `the phone keeps its session while the PC decoder is stuck`() {
        val desktop = IdentityCertificates.create(); val phone = IdentityCertificates.create()
        val a = Pipe(); val b = Pipe(); a.other = b; b.other = a
        val timedOut = AtomicBoolean()
        val server = SecureChannel(a, TlsEngines.create(desktop.tls, false, null))
        val client = SecureChannel(b, TlsEngines.create(phone.tls, true, KeyFingerprints.sha256(desktop.publicKey)), idleTimeoutMillis = 2_000, onIdleTimeout = { timedOut.set(true) })
        val codec = SlowCodec(); val assembler = VideoAssembler()
        val pipeline = VideoPipeline(codec, server::send, { _, _ -> }, {})
        pipeline.configure(configuration)
        val executor = Executors.newFixedThreadPool(2)
        try {
            executor.submit { runCatching { server.run({}, { frame -> if (frame.type == FrameType.VIDEO_DATA) assembler.accept(frame.payload)?.let(pipeline::accept) }) } }
            executor.submit { runCatching { client.run({ client.offerVideo(VideoFragments.split(sample(1, key = true))) }, {}) } }
            assertTrue("Video never reached the decoder", codec.started.await(5, TimeUnit.SECONDS))
            Thread.sleep(3_500)
            assertFalse("The phone ended the session", timedOut.get())
        } finally { codec.release.countDown(); pipeline.close(); client.close(); server.close(); executor.shutdownNow() }
    }

    private class Pipe : DuplexTransport {
        val queue = LinkedBlockingQueue<ByteArray>()
        lateinit var other: Pipe
        private val closed = AtomicBoolean()
        override fun read(destination: ByteArray): Int {
            if (closed.get()) return -1
            val data = queue.poll(20, TimeUnit.MILLISECONDS) ?: return 0
            data.copyInto(destination); return data.size
        }
        override fun write(bytes: ByteArray) {
            if (closed.get()) throw java.io.IOException("closed")
            other.queue.put(bytes.copyOf())
        }
        override fun close() { closed.set(true) }
    }
}
