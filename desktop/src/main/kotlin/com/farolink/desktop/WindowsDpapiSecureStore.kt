package com.farolink.desktop

import com.farolink.protocol.PairedDevice
import com.sun.jna.platform.win32.Crypt32Util
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.security.KeyPairGenerator

/** Chooses an OS-backed store; unsupported platforms remain fail-closed. */
object DesktopSecureStores {
    fun forCurrentPlatform(): DesktopSecureStore =
        if (System.getProperty("os.name").startsWith("Windows", ignoreCase = true)) WindowsDpapiSecureStore()
        else UnavailableSecureStore
}

/**
 * Persists FaroLink's desktop identity and remembered devices with Windows DPAPI
 * in the current-user scope. The outer file may be copied, but it cannot be
 * decrypted by a different Windows user. No pairing token is persisted.
 */
class WindowsDpapiSecureStore(
    private val storeFile: Path = defaultStoreFile(),
) : DesktopSecureStore {
    override fun loadIdentity(): DesktopIdentity = locked {
        readStore()?.identity ?: newIdentity().also { identity -> writeStore(Store(identity, emptyList())) }
    }

    override fun loadPairedDevices(): List<PairedDevice> = locked {
        readStore()?.devices.orEmpty()
    }

    override fun savePairedDevices(devices: List<PairedDevice>) = locked {
        validateDevices(devices)
        val current = readStore()
        val identity = current?.identity ?: newIdentity()
        writeStore(Store(identity, devices.toList()))
    }

    private fun readStore(): Store? {
        if (Files.notExists(storeFile)) return null
        if (Files.size(storeFile) > MAX_PROTECTED_BYTES) throw SecurityException("Almacén DPAPI demasiado grande")
        val protected = Files.readAllBytes(storeFile)
        if (protected.isEmpty() || protected.size > MAX_PROTECTED_BYTES) throw SecurityException("Almacén DPAPI inválido")
        val clear = try {
            Crypt32Util.cryptUnprotectData(protected)
        } catch (error: RuntimeException) {
            throw SecurityException("No se pudo descifrar el almacén seguro de Windows", error)
        }
        try {
            val header = DataInputStream(ByteArrayInputStream(clear))
            if (header.readInt() != MAGIC) throw SecurityException("Almacén no válido")
            if (header.readInt() == 1) {
                validateLegacy(header)
                // Keep the original encrypted identity recoverable; invalidate experimental links.
                val backup = storeFile.resolveSibling("secure-store-v1.dpapi.bak")
                if (Files.notExists(backup)) Files.copy(storeFile, backup)
                else if (!Files.readAllBytes(backup).contentEquals(protected)) throw SecurityException("La copia de identidad anterior no coincide; conserva ambos archivos para recuperarlos")
                val migrated = Store(newIdentity(), emptyList())
                writeStore(migrated)
                return migrated
            }
            return decode(clear)
        } catch (error: Exception) {
            throw SecurityException("Almacén inválido; se ha conservado sin reemplazar", error)
        } finally { clear.fill(0) }
    }

    private fun <T> locked(block: () -> T): T {
        Files.createDirectories(storeFile.parent)
        val lockFile = storeFile.resolveSibling(storeFile.fileName.toString() + ".lock")
        return java.nio.channels.FileChannel.open(lockFile, StandardOpenOption.CREATE, StandardOpenOption.WRITE).use { channel ->
            val lock = channel.tryLock() ?: throw SecurityException("Otra instancia está usando la identidad de FaroLink")
            lock.use { block() }
        }
    }

    /** Parse and prove the old key pair before replacing any valid experimental identity. */
    private fun validateLegacy(input: DataInputStream) {
        val publicBytes = input.readByteArray()
        val privateBytes = input.readByteArray()
        try {
            val factory = java.security.KeyFactory.getInstance("Ed25519")
            val publicKey = factory.generatePublic(java.security.spec.X509EncodedKeySpec(publicBytes))
            val privateKey = factory.generatePrivate(java.security.spec.PKCS8EncodedKeySpec(privateBytes))
            val proof = java.security.Signature.getInstance("Ed25519").run { initSign(privateKey); update(publicBytes); sign() }
            if (!java.security.Signature.getInstance("Ed25519").run { initVerify(publicKey); update(publicBytes); verify(proof) }) throw SecurityException("Identidad anterior inconsistente")
            val count = input.readInt()
            if (count !in 0..MAX_DEVICES) throw SecurityException("Lista anterior inválida")
            val ids = mutableSetOf<String>()
            repeat(count) {
                val id = input.readBoundedString()
                val name = input.readBoundedString()
                val fingerprint = input.readBoundedString()
                input.readBoolean()
                if (id.isBlank() || name.isBlank() || !ids.add(id) || !fingerprint.matches(Regex("[0-9a-f]{64}"))) throw SecurityException("Vínculo anterior inválido")
            }
            if (input.available() != 0) throw SecurityException("Datos adicionales en el almacén anterior")
        } finally { privateBytes.fill(0) }
    }

    private fun writeStore(store: Store) {
        val clear = encode(store)
        val protected = try {
            Crypt32Util.cryptProtectData(clear)
        } catch (error: RuntimeException) {
            throw SecurityException("No se pudo cifrar el almacén seguro de Windows", error)
        } finally { clear.fill(0) }
        val parent = storeFile.parent ?: throw SecurityException("Ruta de almacenamiento no válida")
        Files.createDirectories(parent)
        val temporary = Files.createTempFile(parent, ".farolink-", ".tmp")
        try {
            Files.write(temporary, protected, StandardOpenOption.TRUNCATE_EXISTING)
            try {
                Files.move(temporary, storeFile, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temporary, storeFile, StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    private fun newIdentity(): DesktopIdentity {
        return IdentityCertificates.create()
    }

    private fun encode(store: Store): ByteArray = ByteArrayOutputStream().use { bytes ->
        DataOutputStream(bytes).use { output ->
            output.writeInt(MAGIC)
            output.writeInt(SCHEMA_VERSION)
            output.writeByteArray(store.identity.tls.certificate.encoded)
            output.writeByteArray(store.identity.encodedPrivateKey)
            output.writeInt(store.devices.size)
            store.devices.forEach { device ->
                output.writeBoundedString(device.id)
                output.writeBoundedString(device.displayName)
                output.writeBoundedString(device.publicKeyFingerprint)
                output.writeBoolean(device.automaticallyApprove)
                output.writeBoundedString(device.publicKeyBase64)
            }
        }
        bytes.toByteArray()
    }

    private fun decode(bytes: ByteArray): Store = DataInputStream(ByteArrayInputStream(bytes)).use { input ->
        if (input.readInt() != MAGIC || input.readInt() != SCHEMA_VERSION) throw SecurityException("Formato de almacén no admitido")
        val certificate = java.security.cert.CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(input.readByteArray())) as java.security.cert.X509Certificate
        certificate.checkValidity()
        certificate.verify(certificate.publicKey)
        val privateBytes = input.readByteArray()
        val privateKey = java.security.KeyFactory.getInstance("EC").generatePrivate(java.security.spec.PKCS8EncodedKeySpec(privateBytes))
        val proof = java.security.Signature.getInstance("SHA256withECDSA").run { initSign(privateKey); update(byteArrayOf(1, 2, 3)); sign() }
        if (!java.security.Signature.getInstance("SHA256withECDSA").run { initVerify(certificate.publicKey); update(byteArrayOf(1, 2, 3)); verify(proof) }) throw SecurityException("Identidad inconsistente")
        val identity = DesktopIdentity(com.farolink.protocol.TlsIdentity(certificate, privateKey), privateBytes)
        val deviceCount = input.readInt()
        if (deviceCount !in 0..MAX_DEVICES) throw SecurityException("Lista de dispositivos inválida")
        val devices = List(deviceCount) {
            PairedDevice(input.readBoundedString(), input.readBoundedString(), input.readBoundedString(), input.readBoolean(), input.readBoundedString())
        }
        if (input.available() != 0) throw SecurityException("Datos adicionales en el almacén")
        validateDevices(devices)
        Store(identity, devices)
    }

    private fun validateDevices(devices: List<PairedDevice>) {
        if (devices.size > MAX_DEVICES || devices.map { it.id }.toSet().size != devices.size) throw SecurityException("Lista de dispositivos no válida")
        devices.forEach { device ->
            val key = runCatching { java.util.Base64.getDecoder().decode(device.publicKeyBase64) }.getOrElse { throw SecurityException("Clave inválida") }
            if (com.farolink.protocol.KeyFingerprints.sha256(key) != device.publicKeyFingerprint || device.id != device.publicKeyFingerprint) throw SecurityException("Identidad vinculada inválida")
            if (device.id.length !in 1..MAX_TEXT_BYTES || device.displayName.length !in 1..MAX_TEXT_BYTES ||
                !device.publicKeyFingerprint.matches(Regex("[0-9a-f]{64}"))) {
                throw SecurityException("Dispositivo recordado no válido")
            }
        }
    }

    private data class Store(val identity: DesktopIdentity, val devices: List<PairedDevice>)

    private fun DataOutputStream.writeByteArray(value: ByteArray) {
        require(value.isNotEmpty() && value.size <= MAX_KEY_BYTES) { "Material de clave inválido" }
        writeInt(value.size)
        write(value)
    }

    private fun DataInputStream.readByteArray(): ByteArray {
        val size = readInt()
        if (size !in 1..MAX_KEY_BYTES) throw SecurityException("Material de clave inválido")
        return ByteArray(size).also(::readFully)
    }

    private fun DataOutputStream.writeBoundedString(value: String) {
        val bytes = value.toByteArray(StandardCharsets.UTF_8)
        require(bytes.size <= MAX_TEXT_BYTES) { "Texto demasiado largo" }
        writeInt(bytes.size)
        write(bytes)
    }

    private fun DataInputStream.readBoundedString(): String {
        val size = readInt()
        if (size !in 0..MAX_TEXT_BYTES) throw SecurityException("Texto inválido")
        return ByteArray(size).also(::readFully).toString(StandardCharsets.UTF_8)
    }

    companion object {
        private const val MAGIC = 0x464C4B53 // FLKS
        private const val SCHEMA_VERSION = 2
        private const val MAX_PROTECTED_BYTES = 1024 * 1024
        private const val MAX_KEY_BYTES = 16 * 1024
        private const val MAX_TEXT_BYTES = 256
        private const val MAX_DEVICES = 256

        private fun defaultStoreFile(): Path {
            val localAppData = System.getenv("LOCALAPPDATA")
                ?: throw SecurityException("LOCALAPPDATA no está disponible")
            return Path.of(localAppData, "FaroLink", "secure-store.bin")
        }
    }
}
