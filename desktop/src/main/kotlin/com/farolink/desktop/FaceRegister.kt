package com.farolink.desktop

import com.sun.jna.platform.win32.Crypt32Util
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/** Keeps one block of bytes that only this Windows user can read. */
interface FaceVault {
    fun read(): ByteArray?
    fun write(clear: ByteArray)
    fun erase()
}

object UnavailableFaceVault : FaceVault {
    override fun read(): ByteArray? = null
    override fun write(clear: ByteArray) = throw UnsupportedOperationException("No hay almacenamiento cifrado disponible")
    override fun erase() = Unit
}

internal class DpapiFaceVault(private val file: Path = Path.of(System.getenv("LOCALAPPDATA") ?: throw SecurityException("LOCALAPPDATA no está disponible"), "FaroLink", "faces.dpapi")) : FaceVault {
    override fun read(): ByteArray? {
        runCatching { removeUnfinished() }
        if (Files.notExists(file)) return null
        if (Files.size(file) > MAX_BYTES) throw SecurityException("Registro de rostros demasiado grande")
        return Crypt32Util.cryptUnprotectData(Files.readAllBytes(file))
    }

    override fun write(clear: ByteArray) {
        val protected = Crypt32Util.cryptProtectData(clear)
        Files.createDirectories(file.parent)
        removeUnfinished()
        val temporary = Files.createTempFile(file.parent, ".faces-", ".tmp")
        try {
            Files.write(temporary, protected)
            try { Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING) }
            catch (_: AtomicMoveNotSupportedException) { Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING) }
        } finally { Files.deleteIfExists(temporary) }
    }

    override fun erase() { removeUnfinished(); Files.deleteIfExists(file) }

    /** A save that was cut off leaves an encrypted copy. Only one FaroLink runs at a time, so none of them is in use. */
    private fun removeUnfinished() {
        if (Files.notExists(file.parent)) return
        Files.newDirectoryStream(file.parent, ".faces-*.tmp").use { copies -> copies.forEach { Files.deleteIfExists(it) } }
    }

    private companion object { const val MAX_BYTES = 8L * 1024 * 1024 }
}

/** Someone who agreed to be recognized. [template] is a description of the face in numbers; no photo is kept. */
internal class RegisteredFace(val id: String, val name: String, val since: Long, val template: FloatArray)
/** [seen] is the last moment this person was in the image. */
internal data class FaceVisit(val person: String, val entered: Long, val seen: Long)

/**
 * People who agreed to be recognized and when they were seen. Every change is saved before it counts, so what the window
 * shows as deleted is no longer on the disk. Not safe for several threads: [FaceWatch] guards it.
 */
internal class FaceRegister(private val vault: FaceVault) {
    var people: List<RegisteredFace> = emptyList(); private set
    var visits: List<FaceVisit> = emptyList(); private set
    /** The saved data could not be read. It is kept as it is until the user decides to erase it. */
    var unreadable = false; private set
    private var loaded = false

    fun load() {
        if (loaded) return
        loaded = true
        try { vault.read()?.let { clear -> try { decode(clear) } finally { clear.fill(0) } } }
        catch (_: Exception) { people = emptyList(); visits = emptyList(); unreadable = true }
    }

    fun add(person: RegisteredFace) = save(people + person, visits)

    /** Removes the template and the whole history of this person. */
    fun remove(id: String) = save(people.filterNot { it.id == id }, visits.filterNot { it.person == id })

    fun forgetVisits() = save(people, emptyList())

    /** Adds the visit or moves its end; a visit is known by who and when it began. */
    fun record(changed: List<FaceVisit>) {
        val keys = changed.map { it.person to it.entered }.toSet()
        save(people, (visits.filterNot { it.person to it.entered in keys } + changed).sortedBy { it.entered }.takeLast(MAX_VISITS))
    }

    /** Returns whether something was old enough to be removed. */
    fun forgetOlderThan(moment: Long): Boolean {
        if (visits.none { it.seen < moment }) return false
        save(people, visits.filter { it.seen >= moment })
        return true
    }

    fun eraseAll() { vault.erase(); people = emptyList(); visits = emptyList(); unreadable = false }

    private fun save(newPeople: List<RegisteredFace>, newVisits: List<FaceVisit>) {
        check(!unreadable) { "El registro guardado no se puede leer" }
        val clear = encode(newPeople, newVisits)
        try { vault.write(clear) } finally { clear.fill(0) }
        people = newPeople; visits = newVisits
    }

    private fun encode(people: List<RegisteredFace>, visits: List<FaceVisit>): ByteArray = ByteArrayOutputStream().also { bytes ->
        DataOutputStream(bytes).use { output ->
            output.writeInt(MAGIC); output.writeInt(VERSION)
            output.writeInt(people.size)
            people.forEach { person ->
                output.writeUTF(person.id); output.writeUTF(person.name); output.writeLong(person.since)
                person.template.forEach(output::writeFloat)
            }
            output.writeInt(visits.size)
            visits.forEach { output.writeUTF(it.person); output.writeLong(it.entered); output.writeLong(it.seen) }
        }
    }.toByteArray()

    private fun decode(clear: ByteArray) = DataInputStream(ByteArrayInputStream(clear)).use { input ->
        check(input.readInt() == MAGIC && input.readInt() == VERSION)
        val count = input.readInt(); check(count in 0..MAX_PEOPLE)
        val people = List(count) { RegisteredFace(input.readUTF(), input.readUTF(), input.readLong(), FaceMath.unit(FloatArray(FaceMath.TEMPLATE) { input.readFloat() })) }
        val known = people.map { it.id }.toSet(); check(known.size == count)
        val entries = input.readInt(); check(entries in 0..MAX_VISITS)
        val visits = List(entries) { FaceVisit(input.readUTF(), input.readLong(), input.readLong()).also { visit -> check(visit.person in known) } }
        check(input.available() == 0)
        this.people = people; this.visits = visits
    }

    companion object {
        const val MAX_PEOPLE = 50
        private const val MAX_VISITS = 20_000
        private const val MAGIC = 0x464C4643
        private const val VERSION = 1
    }
}
