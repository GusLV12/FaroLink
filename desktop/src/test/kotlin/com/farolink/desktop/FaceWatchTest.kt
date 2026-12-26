package com.farolink.desktop

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/** Keeps the clear bytes, so that a test can look for what must not be there. */
internal class MemoryVault : FaceVault {
    @Volatile var bytes: ByteArray? = null
    @Volatile var fail = false
    var writes = 0
    override fun read() = bytes?.clone()
    override fun write(clear: ByteArray) { writes++; if (fail) throw java.io.IOException("disk full"); bytes = clear.clone() }
    override fun erase() { if (fail) throw java.io.IOException("disk full"); bytes = null }
}

/** Each person is one direction; the test says who is in front of the camera. */
internal class FakeFaceReader : FaceReader {
    @Volatile var people = listOf<Int>()
    val described = AtomicInteger()
    @Volatile var closed = false
    override fun find(image: UprightImage) = people.mapIndexed { i, person -> Face(i * 300f, 0f, 200f, 200f, .95f, FloatArray(10) { person.toFloat() }) }
    override fun template(image: UprightImage, face: Face): FloatArray { described.incrementAndGet(); return templateOf(face.points[0].toInt()) }
    override fun close() { closed = true }
    companion object { fun templateOf(person: Int) = FloatArray(FaceMath.TEMPLATE) { if (it == person) 1f else 0f } }
}

class FaceWatchTest {
    private val frame = detailedFrame()
    private val vault = MemoryVault()
    private val reader = FakeFaceReader()
    private val now = AtomicLong(1_800_000_000_000)

    /** Every look is one second later. */
    private inner class Bench(open: () -> FaceReader = { reader }) : AutoCloseable {
        val log = java.util.Collections.synchronizedList(mutableListOf<String>())
        val looks = java.util.concurrent.Semaphore(0)
        val watch = FaceWatch(open, vault, now::get, interval = 0, log = { log += it }) { looks.release() }
        val state get() = watch.state
        fun look(times: Int = 1) = repeat(times) {
            now.addAndGet(1_000); looks.drainPermits()
            watch.submit(frame, 0)
            assertTrue(looks.tryAcquire(5, java.util.concurrent.TimeUnit.SECONDS))
        }
        fun register(person: Int, name: String) { reader.people = listOf(person); watch.enroll(name); look(FaceWatch.ENROLL_LOOKS); assertTrue(state.notice, state.people.any { it.name == name }) }
        override fun close() = watch.close()
    }

    @Test fun `without registered people it only counts and keeps nothing`() = Bench().use { bench ->
        bench.look0(); bench.watch.setEnabled(true)
        assertNull(bench.state.faces)
        reader.people = listOf(1, 2); bench.look(5)
        assertEquals(2, bench.state.faces)
        assertEquals("2 rostros en la imagen.", facesSummary(bench.state))
        assertEquals(0, reader.described.get()); assertNull(vault.bytes); assertEquals(0, vault.writes)
    }
    private fun Bench.look0() { watch.submit(frame, 0); assertFalse(state.enabled) }

    @Test fun `a registered person gets a visit and a stranger leaves no trace`() = Bench().use { bench ->
        bench.watch.setEnabled(true); bench.register(1, "Ana")
        reader.people = listOf(1, 2); bench.look(3)
        assertEquals(listOf("Ana"), bench.state.present)
        assertEquals("2 rostros en la imagen: Ana, 1 desconocido.", facesSummary(bench.state))
        val entered = bench.state.visits.single().entered
        reader.people = listOf(2); val last = now.get(); bench.look(9)
        assertTrue("a short absence does not end the visit", bench.state.visits.single().present)
        bench.look(3)
        val visit = bench.state.visits.single()
        assertFalse(visit.present); assertEquals(entered, visit.entered); assertEquals(last, visit.seen)
        val saved = FaceRegister(vault).also { it.load() }
        assertEquals(listOf("Ana"), saved.people.map { it.name }); assertEquals(1, saved.visits.size)
    }

    @Test fun `someone who left is not named in place of a stranger`() = Bench().use { bench ->
        bench.watch.setEnabled(true); bench.register(1, "Ana"); bench.look(3)
        assertEquals("1 rostro en la imagen: Ana.", facesSummary(bench.state))
        reader.people = listOf(2); bench.look()
        assertEquals("1 rostro en la imagen: 1 desconocido.", facesSummary(bench.state))
        reader.people = emptyList(); bench.look()
        assertEquals("Ningún rostro en la imagen.", facesSummary(bench.state))
        assertEquals("the visit is still open", listOf("Ana"), bench.state.present)
    }

    @Test fun `without new images nobody stays present`() = Bench().use { bench ->
        bench.watch.setEnabled(true); bench.register(1, "Ana"); bench.look(3); val last = now.get()
        now.addAndGet(FacePresence.ABSENT_MILLIS); bench.watch.checkStale()
        assertEquals(1, bench.state.faces)
        bench.watch.enroll("Eva"); now.addAndGet(1); bench.watch.checkStale()
        assertNull(bench.state.faces); assertTrue(bench.state.present.isEmpty()); assertEquals("", facesSummary(bench.state))
        assertEquals("", bench.state.enrolling); assertEquals(FaceWatch.CUT_OFF, bench.state.notice)
        val visit = bench.state.visits.single(); assertFalse(visit.present); assertEquals(last, visit.seen)
        bench.looks.drainPermits(); bench.watch.checkStale(); assertEquals("nothing new to report", 0, bench.looks.availablePermits())
        bench.look(3); assertEquals(listOf("Ana"), bench.state.present); assertEquals(2, bench.state.visits.size)
    }

    @Test fun `one mistaken look opens no visit`() = Bench().use { bench ->
        bench.watch.setEnabled(true); bench.register(1, "Ana")
        reader.people = emptyList(); bench.look(12); bench.watch.forgetVisits()
        reader.people = listOf(1); bench.look(2); reader.people = emptyList(); bench.look()
        assertTrue(bench.state.visits.isEmpty()); assertTrue(bench.state.present.isEmpty())
    }

    @Test fun `each face is marked with its own name`() = Bench().use { bench ->
        bench.watch.setEnabled(true); reader.people = listOf(1); bench.look()
        assertEquals("nobody to compare with", listOf<String?>(null), bench.state.marks.map { it.name })
        bench.register(1, "Ana")
        reader.people = listOf(2, 1); bench.look()
        assertEquals("one look is not enough", listOf("", null), bench.state.marks.map { it.name })
        bench.look(2)
        assertEquals(listOf("", "Ana"), bench.state.marks.map { it.name })
        assertTrue(bench.state.marks[0].left < bench.state.marks[1].left)
        reader.people = listOf(1, 2); bench.look()
        assertEquals("the name goes with the face", listOf("Ana", ""), bench.state.marks.map { it.name })
        bench.watch.sessionEnded(); assertTrue(bench.state.marks.isEmpty())
    }

    @Test fun `between two full looks the marks follow the faces and nobody is compared`() {
        val shift = java.util.concurrent.atomic.AtomicInteger(); val described = java.util.concurrent.atomic.AtomicInteger()
        val moving = object : FaceReader {
            override fun find(image: UprightImage) = listOf(Face(10f + shift.get(), 5f, 20f, 20f, .95f, FloatArray(10)))
            override fun template(image: UprightImage, face: Face): FloatArray { described.incrementAndGet(); return FakeFaceReader.templateOf(1) }
            override fun close() = Unit
        }
        FaceRegister(vault).run { load(); add(RegisteredFace("e", "Eva", 0, FakeFaceReader.templateOf(2))) }
        val looks = java.util.concurrent.Semaphore(0)
        FaceWatch({ moving }, vault, now::get, interval = 60_000) { looks.release() }.use { watch ->
            fun look() { looks.drainPermits(); watch.submit(frame, 0); assertTrue(looks.tryAcquire(5, java.util.concurrent.TimeUnit.SECONDS)) }
            watch.load(); watch.setEnabled(true); look()
            assertEquals("", watch.state.marks.single().name)
            shift.set(4); look()
            assertEquals(14f / 64, watch.state.marks.single().left, 1e-6f); assertEquals("", watch.state.marks.single().name)
            shift.set(40); look()
            assertNull("someone else may have appeared there", watch.state.marks.single().name)
            assertEquals(1, described.get()); assertEquals(1, watch.state.faces)
        }
    }

    @Test fun `registering needs one face and never mixes two people`() = Bench().use { bench ->
        bench.watch.setEnabled(true)
        reader.people = listOf(1, 2); bench.watch.enroll("Ana"); bench.look(6)
        assertTrue(bench.state.status.contains("solo esa persona")); assertTrue(bench.state.people.isEmpty())
        reader.people = listOf(1); bench.look(3); reader.people = listOf(2); bench.look(4)
        assertTrue(bench.state.people.isEmpty())
        bench.look()
        assertArrayEquals(FakeFaceReader.templateOf(2), FaceRegister(vault).also { it.load() }.people.single().template, 1e-6f)
        bench.watch.enroll("ana"); assertTrue(bench.state.notice.contains("Ya hay"))
        bench.watch.enroll("Otra"); bench.look(5)
        assertTrue(bench.state.notice.contains("ya parece registrada como Ana")); assertEquals(1, bench.state.people.size)
    }

    @Test fun `a registration that is cancelled, late or cut off saves nothing`() = Bench().use { bench ->
        bench.watch.setEnabled(true); reader.people = listOf(1)
        bench.watch.enroll("Ana"); bench.look(3); bench.watch.cancelEnroll(); bench.look(5)
        assertTrue(bench.state.notice.contains("cancelado"))
        reader.people = emptyList(); bench.watch.enroll("Ana"); now.addAndGet(FaceWatch.ENROLL_MILLIS); bench.look()
        assertEquals("", bench.state.enrolling); assertTrue(bench.state.notice.contains("No se pudo registrar"))
        reader.people = listOf(1); bench.watch.enroll("Ana"); bench.look(3); bench.watch.sessionEnded(); bench.look(5)
        assertTrue(bench.state.people.isEmpty()); assertNull(vault.bytes)
    }

    @Test fun `deleting a person removes the template and the history`() = Bench().use { bench ->
        bench.watch.setEnabled(true); bench.register(1, "Ana"); bench.look(3)
        assertEquals(1, bench.state.visits.size)
        vault.fail = true; bench.watch.remove(bench.state.people.single().id)
        assertTrue(bench.state.notice.contains("siguen guardados")); assertEquals(1, bench.state.people.size)
        vault.fail = false; bench.watch.remove(bench.state.people.single().id); bench.look(4)
        assertTrue(bench.state.people.isEmpty()); assertTrue(bench.state.visits.isEmpty()); assertTrue(bench.state.present.isEmpty())
        assertFalse(String(vault.bytes!!, Charsets.ISO_8859_1).contains("Ana"))
        bench.register(1, "Ana"); bench.watch.eraseAll(); assertNull(vault.bytes)
    }

    @Test fun `visits disappear after thirty days`() {
        Bench().use { bench ->
            bench.watch.setEnabled(true); bench.register(1, "Ana"); bench.look(3); bench.watch.setEnabled(false)
            assertEquals(1, bench.state.visits.size); assertFalse(bench.state.visits.single().present)
            now.addAndGet(FaceWatch.KEEP_MILLIS - 1_000); bench.watch.purge(); assertEquals(1, bench.state.visits.size)
        }
        now.addAndGet(2_000)
        Bench().use { bench ->
            bench.watch.load()
            assertTrue(bench.state.visits.isEmpty()); assertEquals(listOf("Ana"), bench.state.people.map { it.name })
            assertTrue(FaceRegister(vault).also { it.load() }.visits.isEmpty())
        }
    }

    @Test fun `the end of the session closes the visits and drops older images`() = Bench().use { bench ->
        bench.watch.setEnabled(true); bench.register(1, "Ana"); bench.look(3)
        bench.watch.sessionEnded()
        assertTrue(bench.state.present.isEmpty()); assertNull(bench.state.faces)
        assertFalse(FaceRegister(vault).also { it.load() }.visits.isEmpty()); assertFalse(bench.state.visits.single().present)
        assertTrue(bench.state.enabled)
    }

    @Test fun `a history that cannot be saved is reported once a minute`() = Bench().use { bench ->
        bench.watch.setEnabled(true); bench.register(1, "Ana")
        reader.people = emptyList(); bench.look(12); vault.fail = true; val writes = vault.writes
        reader.people = listOf(1); bench.look(20)
        assertEquals(writes + 1, vault.writes); assertTrue(bench.state.notice.contains("No se pudo guardar el historial"))
        assertFalse(bench.log.joinToString().contains("Ana"))
        vault.fail = false; bench.look(60); assertTrue(bench.state.visits.single { it.present }.entered > 0)
    }

    @Test fun `a visit that ends while saving fails is saved later`() = Bench().use { bench ->
        bench.watch.setEnabled(true); bench.register(1, "Ana")
        reader.people = emptyList(); bench.look(12); val before = bench.state.visits.size
        vault.fail = true; reader.people = listOf(1); bench.look(3); reader.people = emptyList(); bench.look(12)
        bench.watch.setEnabled(false); assertEquals(before, bench.state.visits.size)
        vault.fail = false; bench.watch.checkStale(); assertEquals("it waits a minute", before, bench.state.visits.size)
        now.addAndGet(60_000); bench.watch.checkStale()
        assertEquals(before + 1, bench.state.visits.size); assertFalse(bench.state.visits.first().present); assertEquals("", bench.state.notice)
        assertEquals(before + 1, FaceRegister(vault).also { it.load() }.visits.size)
        val writes = vault.writes; now.addAndGet(60_000); bench.watch.checkStale(); assertEquals(writes, vault.writes)
    }

    @Test fun `erased history does not come back with a late save`() = Bench().use { bench ->
        bench.watch.setEnabled(true); bench.register(1, "Ana")
        reader.people = emptyList(); bench.look(12)
        vault.fail = true; reader.people = listOf(1); bench.look(3); bench.watch.setEnabled(false)
        vault.fail = false; bench.watch.forgetVisits(); now.addAndGet(60_000); bench.watch.checkStale()
        assertTrue(bench.state.visits.isEmpty()); assertTrue(FaceRegister(vault).also { it.load() }.visits.isEmpty())
    }

    @Test fun `without the models it turns off and says so`() = Bench(open = { throw UnsatisfiedLinkError("missing") }).use { bench ->
        bench.watch.setEnabled(true)
        val limit = System.nanoTime() + 5_000_000_000
        while (bench.state.enabled && System.nanoTime() < limit) Thread.sleep(5)
        assertFalse(bench.state.enabled); assertTrue(bench.state.status.contains("se desactivó"))
        assertTrue(bench.log.any { it.contains("UnsatisfiedLinkError") })
    }

    @Test fun `unreadable data is kept until the user erases it`() = Bench().use { bench ->
        val damaged = byteArrayOf(1, 2, 3); vault.bytes = damaged
        bench.watch.load(); bench.watch.setEnabled(true)
        assertTrue(bench.state.unreadable)
        reader.people = listOf(1); bench.watch.enroll("Ana"); bench.look(6); bench.watch.purge()
        assertArrayEquals(damaged, vault.bytes); assertEquals(1, bench.state.faces)
        bench.watch.eraseAll(); assertFalse(bench.state.unreadable); bench.register(1, "Ana")
    }

    @Test fun `a doubtful likeness stays unknown and a person is recognized once`() {
        val ana = RegisteredFace("a", "Ana", 0, FakeFaceReader.templateOf(1)); val eva = RegisteredFace("e", "Eva", 0, FakeFaceReader.templateOf(2))
        fun between(a: Float, b: Float) = FaceMath.unit(FloatArray(FaceMath.TEMPLATE) { when (it) { 1 -> a; 2 -> b; else -> 0f } })
        assertEquals(setOf("a"), FaceWatch.recognize(listOf(between(1f, .2f), between(1f, 0f)), listOf(ana, eva)))
        assertEquals(emptySet<String>(), FaceWatch.recognize(listOf(between(1f, .99f)), listOf(ana, eva)))
        assertEquals(emptySet<String>(), FaceWatch.recognize(listOf(FakeFaceReader.templateOf(3)), listOf(ana, eva)))
        assertEquals(emptySet<String>(), FaceWatch.recognize(listOf(FakeFaceReader.templateOf(1)), emptyList()))
    }

    @Test fun `a save that was cut off leaves no copy behind`() {
        assumeTrue(System.getProperty("os.name").startsWith("Windows", ignoreCase = true))
        val directory = Files.createTempDirectory("farolink-faces-test"); val file = directory.resolve("faces.dpapi")
        val copy = directory.resolve(".faces-1.tmp"); val other = directory.resolve("secure-store.bin")
        try {
            val vault = DpapiFaceVault(file); Files.write(other, byteArrayOf(1))
            for (action in listOf<() -> Unit>({ vault.write(byteArrayOf(1)) }, { vault.read() }, { vault.erase() })) {
                Files.write(copy, byteArrayOf(1)); action(); assertTrue(Files.notExists(copy))
            }
            assertTrue(Files.notExists(file)); assertTrue("other data stays", Files.exists(other))
        } finally { listOf(copy, other, file, directory).forEach { Files.deleteIfExists(it) } }
    }

    @Test fun `windows encrypts the register`() {
        assumeTrue(System.getProperty("os.name").startsWith("Windows", ignoreCase = true))
        val directory = Files.createTempDirectory("farolink-faces-test"); val file = directory.resolve("faces.dpapi")
        try {
            val vault = DpapiFaceVault(file); assertNull(vault.read())
            FaceRegister(vault).run { load(); add(RegisteredFace("a", "Persona de prueba", 5, FakeFaceReader.templateOf(1))); record(listOf(FaceVisit("a", 6, 7))) }
            assertFalse(String(Files.readAllBytes(file), Charsets.ISO_8859_1).contains("Persona de prueba"))
            val restored = FaceRegister(DpapiFaceVault(file)).also { it.load() }
            assertEquals("Persona de prueba", restored.people.single().name); assertEquals(FaceVisit("a", 6, 7), restored.visits.single())
            Files.list(directory).use { assertEquals("no temporary files", 1L, it.count()) }
            Files.write(file, Files.readAllBytes(file).also { it[it.lastIndex] = (it.last() + 1).toByte() })
            assertTrue(FaceRegister(DpapiFaceVault(file)).also { it.load() }.unreadable)
            vault.erase(); assertTrue(Files.notExists(file))
        } finally { Files.deleteIfExists(file); Files.deleteIfExists(directory) }
    }
}
