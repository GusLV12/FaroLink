package com.farolink.desktop

import com.farolink.protocol.PairedDevice
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.nio.file.Files

class WindowsDpapiSecureStoreTest {
    @Test fun `dpapi preserves identity and encrypts remembered devices`() {
        assumeTrue(System.getProperty("os.name").startsWith("Windows", ignoreCase = true))
        val directory = Files.createTempDirectory("farolink-dpapi-test")
        val file = directory.resolve("secure-store.bin")
        try {
            val store = WindowsDpapiSecureStore(file)
            val firstIdentity = store.loadIdentity()
            val key = java.util.Base64.getEncoder().encodeToString(firstIdentity.publicKey)
            val fingerprint = com.farolink.protocol.KeyFingerprints.sha256(firstIdentity.publicKey)
            val device = PairedDevice(fingerprint, "Teléfono privado", fingerprint, automaticallyApprove = true, publicKeyBase64 = key)
            store.savePairedDevices(listOf(device))

            val restored = WindowsDpapiSecureStore(file)
            assertArrayEquals(firstIdentity.publicKey, restored.loadIdentity().publicKey)
            assertEquals(listOf(device), restored.loadPairedDevices())
            assertFalse(containsSequence(Files.readAllBytes(file), "Teléfono privado".encodeToByteArray()))
            val damaged = Files.readAllBytes(file).also { it[it.lastIndex] = (it.last().toInt() xor 0x55).toByte() }
            Files.write(file, damaged)
            org.junit.Assert.assertThrows(SecurityException::class.java) { restored.loadIdentity() }
            assertArrayEquals(damaged, Files.readAllBytes(file))
        } finally {
            Files.deleteIfExists(file)
            Files.deleteIfExists(directory.resolve("secure-store.bin.lock"))
            Files.deleteIfExists(directory)
        }
    }

    @Test fun `legacy migration validates keys and retains encrypted recovery copy`() {
        assumeTrue(System.getProperty("os.name").startsWith("Windows", ignoreCase = true))
        val directory = Files.createTempDirectory("farolink-migration-test")
        val file = directory.resolve("secure-store.bin")
        val backup = directory.resolve("secure-store-v1.dpapi.bak")
        try {
            val keys = java.security.KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
            val clear = java.io.ByteArrayOutputStream().apply {
                java.io.DataOutputStream(this).use {
                    it.writeInt(0x464C4B53); it.writeInt(1)
                    it.writeInt(keys.public.encoded.size); it.write(keys.public.encoded)
                    it.writeInt(keys.private.encoded.size); it.write(keys.private.encoded)
                    it.writeInt(0)
                }
            }.toByteArray()
            val invalid = com.sun.jna.platform.win32.Crypt32Util.cryptProtectData(clear.copyOf(8))
            Files.write(file, invalid)
            org.junit.Assert.assertThrows(SecurityException::class.java) { WindowsDpapiSecureStore(file).loadIdentity() }
            assertArrayEquals(invalid, Files.readAllBytes(file))
            assertFalse(Files.exists(backup))
            val protected = com.sun.jna.platform.win32.Crypt32Util.cryptProtectData(clear)
            Files.write(file, protected)
            val migrated = WindowsDpapiSecureStore(file).loadIdentity()
            assertEquals("EC", migrated.tls.certificate.publicKey.algorithm)
            assertArrayEquals(protected, Files.readAllBytes(backup))
            assertArrayEquals(migrated.publicKey, WindowsDpapiSecureStore(file).loadIdentity().publicKey)
        } finally {
            Files.deleteIfExists(file); Files.deleteIfExists(backup)
            Files.deleteIfExists(directory.resolve("secure-store.bin.lock")); Files.deleteIfExists(directory)
        }
    }

    private fun containsSequence(haystack: ByteArray, needle: ByteArray): Boolean =
        haystack.indices.any { start ->
            start + needle.size <= haystack.size && needle.indices.all { offset -> haystack[start + offset] == needle[offset] }
        }
}
