package com.farolink.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.farolink.app.usb.AndroidIdentity
import com.farolink.protocol.*
import org.conscrypt.Conscrypt
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.*
import javax.net.ssl.X509KeyManager

@RunWith(AndroidJUnit4::class)
class SecureIdentityTest {
    @Test fun privateKeyIsNotExportable() {
        val identity = AndroidIdentity.load()
        val manager = identity.keyManagers().single() as X509KeyManager
        assertNull(manager.getPrivateKey("farolink").encoded)
        identity.certificate.verify(identity.certificate.publicKey)
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest("FaroLink TLS test".toByteArray())
        val proof = java.security.Signature.getInstance("NONEwithECDSA").run { initSign(manager.getPrivateKey("farolink")); update(digest); sign() }
        assertTrue(java.security.Signature.getInstance("NONEwithECDSA").run { initVerify(identity.certificate.publicKey); update(digest); verify(proof) })
    }
    @Test fun conscryptTls13SignsWithAndroidKeystoreWithoutNetwork() {
        val identity = AndroidIdentity.load()
        val provider = Conscrypt.newProvider()
        val a = Pipe(); val b = Pipe(); a.other = b; b.other = a
        val engines = listOf(TlsEngines.create(identity, false, null, provider), TlsEngines.create(identity, true, KeyFingerprints.sha256(identity.publicKey), provider))
        engines.forEach { Conscrypt.setApplicationProtocols(it, arrayOf(VersionGreeting.NAME)) }
        val versions = ConcurrentLinkedQueue<String>()
        val (server, client) = engines.zip(listOf(a, b)) { engine, pipe ->
            SecureChannel(pipe, engine, greeted = { Conscrypt.getApplicationProtocol(engine) == VersionGreeting.NAME }, onPeer = { versions += it?.app ?: "old" })
        }
        val executor = Executors.newFixedThreadPool(2)
        val received = CountDownLatch(1)
        val errors = ConcurrentLinkedQueue<Throwable>()
        try {
            executor.submit { try { server.run({}, { received.countDown() }) } catch (t: Throwable) { errors += t } }
            executor.submit { try { client.run({ client.send(ProtocolFrame(FrameType.HELLO)) }, {}) } catch (t: Throwable) { errors += t } }
            val completed = received.await(8, TimeUnit.SECONDS)
            if (!completed && errors.isNotEmpty()) throw AssertionError("TLS failed", errors.first())
            assertTrue("TLS did not complete", completed)
            assertEquals(BuildInfo.VERSION, versions.first())
        } finally { server.close(); client.close(); executor.shutdownNow(); executor.awaitTermination(3, TimeUnit.SECONDS) }
    }
    private class Pipe : DuplexTransport {
        val queue = LinkedBlockingQueue<ByteArray>()
        lateinit var other: Pipe
        @Volatile var closed = false
        override fun read(destination: ByteArray): Int {
            if (closed) return -1
            val data = queue.poll(20, TimeUnit.MILLISECONDS) ?: return 0
            if (data.isEmpty()) return -1
            data.copyInto(destination); return data.size
        }
        override fun write(bytes: ByteArray) { other.queue.put(bytes) }
        override fun close() { closed = true; other.queue.offer(byteArrayOf()) }
    }
}
