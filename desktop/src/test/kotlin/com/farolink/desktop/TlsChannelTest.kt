package com.farolink.desktop

import com.farolink.protocol.*
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.*
import org.junit.Test

class TlsChannelTest {
    private class Pipe : DuplexTransport {
        val queue = LinkedBlockingQueue<ByteArray>()
        lateinit var other: Pipe
        private val closed = AtomicBoolean()
        override fun read(destination: ByteArray): Int {
            if (closed.get()) return -1
            val data = queue.poll(20, TimeUnit.MILLISECONDS) ?: return 0
            if (data.isEmpty()) return -1
            data.copyInto(destination); return data.size
        }
        override fun write(bytes: ByteArray) {
            if (closed.get()) throw java.io.IOException("closed")
            bytes.asList().chunked(127).forEach { other.queue.put(it.toByteArray()) }
        }
        override fun close() { closed.set(true); other.queue.offer(byteArrayOf()) }
    }
    @Test fun `real TLS13 handshake exchanges consent frames over fragmented non socket stream`() {
        exercise(false)
    }
    @Test fun `wrong pinned identity never reaches authorization`() { exercise(true) }
    @Test fun `video completion is counted only after all fragments are written`() {
        val desktop = IdentityCertificates.create(); val phone = IdentityCertificates.create()
        val a = Pipe(); val b = Pipe(); a.other = b; b.other = a
        val server = SecureChannel(a, TlsEngines.create(desktop.tls, false, null))
        val client = SecureChannel(b, TlsEngines.create(phone.tls, true, KeyFingerprints.sha256(desktop.publicKey)))
        val written = CountDownLatch(1); val received = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            executor.submit { runCatching { server.run({}, { if (it.type == FrameType.VIDEO_DATA) received.countDown() }) } }
            executor.submit { runCatching { client.run({
                assertTrue(client.offerVideo(listOf(ProtocolFrame(FrameType.VIDEO_DATA, byteArrayOf(1)))) { written.countDown() })
            }, {}) } }
            assertTrue("Video was not written", written.await(5, TimeUnit.SECONDS))
            assertTrue("Video was not received", received.await(5, TimeUnit.SECONDS))
        } finally { client.close(); server.close(); executor.shutdownNow() }
    }
    @Test fun `rejected video profile can be followed by an accepted fallback`() {
        val desktop = IdentityCertificates.create(); val phone = IdentityCertificates.create()
        val a = Pipe(); val b = Pipe(); a.other = b; b.other = a
        val server = SecureChannel(a, TlsEngines.create(desktop.tls, false, null))
        val client = SecureChannel(b, TlsEngines.create(phone.tls, true, KeyFingerprints.sha256(desktop.publicKey)))
        val bad = VideoConfiguration(VideoProfile(1920, 1080, 60), 0)
        val fallback = VideoConfiguration(VideoProfile.DEFAULT, 0)
        val finished = CountDownLatch(1)
        val received = ConcurrentLinkedQueue<VideoConfigurationResult>()
        val executor = Executors.newFixedThreadPool(2)
        try {
            executor.submit { runCatching { server.run({}, { frame ->
                val configuration = VideoConfiguration.decode(frame.payload)
                server.send(ProtocolFrame(FrameType.VIDEO_CONFIG_RESULT, VideoConfigurationResult(configuration, configuration == fallback).encode()))
            }) } }
            executor.submit { runCatching { client.run({ client.send(ProtocolFrame(FrameType.VIDEO_CONFIG, bad.encode())) }, { frame ->
                val result = VideoConfigurationResult.decode(frame.payload); received.add(result)
                if (!result.accepted) client.send(ProtocolFrame(FrameType.VIDEO_CONFIG, fallback.encode())) else finished.countDown()
            }) } }
            assertTrue("Fallback response not received", finished.await(10, TimeUnit.SECONDS))
            assertEquals(listOf(VideoConfigurationResult(bad, false), VideoConfigurationResult(fallback, true)), received.toList())
        } finally { client.close(); server.close(); executor.shutdownNow() }
    }
    @Test fun `watchdog reports stalled writes independently of usb worker`() {
        val desktop = IdentityCertificates.create(); val phone = IdentityCertificates.create()
        val a = Pipe(); val b = Pipe(); a.other = b; b.other = a
        val blocked = CountDownLatch(1); val release = CountDownLatch(1); val timeout = CountDownLatch(1)
        val blockWrites = AtomicBoolean(false)
        val stalled = object : DuplexTransport {
            override fun read(destination: ByteArray) = b.read(destination)
            override fun write(bytes: ByteArray) {
                if (blockWrites.get()) { blocked.countDown(); release.await(3, TimeUnit.SECONDS); throw java.io.IOException("blocked write") }
                b.write(bytes)
            }
            override fun close() { release.countDown(); b.close() }
        }
        val server = SecureChannel(a, TlsEngines.create(desktop.tls, false, null))
        val client = SecureChannel(stalled, TlsEngines.create(phone.tls, true, KeyFingerprints.sha256(desktop.publicKey)), idleTimeoutMillis = 300, onIdleTimeout = { timeout.countDown() })
        val executor = Executors.newFixedThreadPool(2)
        try {
            executor.submit { runCatching { server.run({}, {}) } }
            executor.submit { runCatching { client.run({ blockWrites.set(true); client.send(ProtocolFrame(FrameType.HELLO)) }, {}) } }
            assertTrue("Expected blocked USB write", blocked.await(5, TimeUnit.SECONDS))
            assertTrue("Watchdog did not signal while write was blocked", timeout.await(2, TimeUnit.SECONDS))
        } finally { client.close(); server.close(); release.countDown(); executor.shutdownNow() }
    }
    private fun exercise(wrongPin: Boolean) {
        val desktop = IdentityCertificates.create(); val phone = IdentityCertificates.create()
        val a = Pipe(); val b = Pipe(); a.other = b; b.other = a
        val server = SecureChannel(a, TlsEngines.create(desktop.tls, false, null))
        val client = SecureChannel(b, TlsEngines.create(phone.tls, true, if (wrongPin) "0".repeat(64) else KeyFingerprints.sha256(desktop.publicKey)))
        val accepted = CountDownLatch(1)
        val authenticated = AtomicBoolean()
        val executor = Executors.newFixedThreadPool(2)
        try {
            val serverJob = executor.submit { runCatching { server.run({}, { server.send(ProtocolFrame(FrameType.AUTHORIZATION_RESULT, byteArrayOf(0))) }) } }
            val clientJob = executor.submit { runCatching { client.run({ authenticated.set(true); client.send(ProtocolFrame(FrameType.HELLO)) }, { assertArrayEquals(byteArrayOf(0), it.payload); accepted.countDown() }) } }
            if (wrongPin) { clientJob.get(5, TimeUnit.SECONDS); assertFalse(authenticated.get()); assertEquals(1L, accepted.count) }
            else assertTrue("No TLS response", accepted.await(5, TimeUnit.SECONDS))
            client.close(); server.close(); serverJob.get(5, TimeUnit.SECONDS); clientJob.get(5, TimeUnit.SECONDS)
        } finally { server.close(); client.close(); executor.shutdownNow() }
    }
}
