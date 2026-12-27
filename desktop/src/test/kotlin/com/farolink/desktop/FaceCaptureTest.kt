package com.farolink.desktop

import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

class FaceCaptureTest {
    private class MemoryAlbum : FaceAlbum {
        val files = LinkedHashMap<String, FaceCapture>(); var fail = false
        private fun check() { if (fail) throw java.io.IOException("disk full") }
        override fun load() = files.values.toList()
        override fun save(capture: FaceCapture) { check(); files[capture.id] = capture }
        override fun delete(id: String) { check(); files.remove(id) }
        override fun clear() { check(); files.clear() }
    }
    private class Reader : FaceReader {
        @Volatile var people = listOf<Int>(); @Volatile var ahead = true; @Volatile var score = .95f; @Volatile var photoIsClear = true
        override fun find(image: UprightImage) = if (image.width == 320 && !photoIsClear) emptyList() else people.mapIndexed { i, person ->
            val nose = if (ahead) 100f else 170f
            Face(i * 300f, 0f, 200f, 200f, score, floatArrayOf(60f, 80f, 140f, 80f, nose, 120f, 70f, 150f, 130f, person.toFloat()))
        }
        override fun template(image: UprightImage, face: Face) = FakeFaceReader.templateOf(face.points[9].toInt())
        override fun close() = Unit
    }
    private val vault = MemoryVault(); private val album = MemoryAlbum(); private val reader = Reader()
    private val now = AtomicLong(1_800_000_000_000); private val looks = Semaphore(0); private val frame = testFrame(640, 480) { x, y -> x * 77 + y }
    private val watch = FaceWatch({ reader }, vault, now::get, interval = 0, album = album) { looks.release() }
    private fun look(times: Int = 1) = repeat(times) {
        now.addAndGet(1_000); looks.drainPermits(); watch.submit(frame, 0); assertTrue(looks.tryAcquire(5, TimeUnit.SECONDS))
    }

    @Test fun `without asking for it no photo is taken`() = watch.use {
        watch.setCapturing(true); assertFalse("needs the detection", watch.state.capturing)
        watch.setEnabled(true); reader.people = listOf(1); look(6)
        assertTrue(album.files.isEmpty())
    }

    @Test fun `each new face is captured once and a registered one never`() = watch.use {
        watch.setEnabled(true); reader.people = listOf(1); watch.enroll("Ana"); look(FaceWatch.ENROLL_LOOKS)
        watch.setCapturing(true); look(5); assertTrue(album.files.isEmpty())
        reader.people = listOf(1, 2); look(2); assertTrue("one look may be wrong", album.files.isEmpty())
        look(10); assertEquals(1, album.files.size)
        reader.people = emptyList(); look(20); reader.people = listOf(2); look(5); assertEquals("the same person came back", 1, album.files.size)
        reader.people = emptyList(); look(2); reader.people = listOf(3); look(5); assertEquals(2, album.files.size)
        val photo = javax.imageio.ImageIO.read(watch.state.captures.first().jpeg.inputStream()); assertEquals(320, photo.width)
        assertEquals("newest first", watch.state.captures.map { it.taken }.sortedDescending(), watch.state.captures.map { it.taken })
    }

    @Test fun `who moves or changes the light is still the same person`() = watch.use {
        watch.setEnabled(true); watch.setCapturing(true); reader.people = listOf(2); look(3); assertEquals(1, album.files.size)
        // Nothing alike to the model, but in the same place and without leaving.
        for (pose in 10..14) { reader.people = listOf(pose); look(4) }
        reader.ahead = false; look(5); reader.ahead = true; reader.people = listOf(15); look(4); assertEquals(1, album.files.size)
        reader.people = emptyList(); look(20); reader.people = listOf(12); look(5); assertEquals("a pose that was learned", 1, album.files.size)
        watch.nameCapture(watch.state.captures.single().id, "Eva"); assertArrayEquals(FakeFaceReader.templateOf(2), FaceRegister(vault).also { it.load() }.people.single().template, 1e-6f)
    }

    @Test fun `someone registered who turns away is not a new face`() = watch.use {
        watch.setEnabled(true); reader.people = listOf(1); watch.enroll("Ana"); look(FaceWatch.ENROLL_LOOKS)
        watch.setCapturing(true); look(1); reader.people = listOf(20); look(6); assertTrue(album.files.isEmpty())
        reader.people = emptyList(); look(3); reader.people = listOf(20); look(4); assertEquals("nobody links them after leaving", 1, album.files.size)
    }

    @Test fun `a photo without a clear face is not kept`() = watch.use {
        watch.setEnabled(true); watch.setCapturing(true); reader.photoIsClear = false; reader.people = listOf(2); look(8); assertTrue(album.files.isEmpty())
        reader.photoIsClear = true; look(3); assertEquals(1, album.files.size)
    }

    @Test fun `a face from the side or a doubtful one is not captured`() = watch.use {
        watch.setEnabled(true); watch.setCapturing(true); reader.people = listOf(1)
        reader.ahead = false; look(5); reader.ahead = true; reader.score = .6f; look(5); assertTrue(album.files.isEmpty())
    }

    @Test fun `a capture can get a name and then its photo goes away`() = watch.use {
        watch.setEnabled(true); watch.setCapturing(true); reader.people = listOf(2); look(3)
        val capture = watch.state.captures.single(); assertTrue(capture.nameable)
        watch.nameCapture(capture.id, "Eva"); assertTrue(album.files.isEmpty()); assertEquals(listOf("Eva"), watch.state.people.map { it.name })
        look(3); assertEquals("1 rostro en la imagen: Eva.", facesSummary(watch.state)); assertTrue(album.files.isEmpty())
    }

    @Test fun `turning the detection off stops the captures and forgets the faces`() = watch.use {
        watch.setEnabled(true); watch.setCapturing(true); reader.people = listOf(2); look(3)
        watch.setEnabled(false); assertFalse(watch.state.capturing); assertFalse(watch.state.captures.single().nameable)
        watch.setEnabled(true); look(5); assertEquals(1, album.files.size)
        assertNull("no numbers of a stranger on the disk", vault.bytes)
    }

    @Test fun `captures expire, can be deleted and a failure is said`() = watch.use {
        watch.setEnabled(true); watch.setCapturing(true); album.fail = true; reader.people = listOf(2); look(4)
        assertEquals(FaceWatch.UNCAPTURED, watch.state.notice); assertTrue(watch.state.captures.isEmpty())
        album.fail = false; look(3); assertEquals(1, watch.state.captures.size); assertEquals("", watch.state.notice)
        album.fail = true; watch.deleteCaptures(); assertEquals("still there", 1, watch.state.captures.size); album.fail = false
        now.addAndGet(FaceWatch.KEEP_MILLIS + 1); watch.purge(); assertTrue(album.files.isEmpty()); assertTrue(watch.state.captures.isEmpty())
        reader.people = listOf(3); look(3); assertEquals(1, album.files.size); watch.eraseAll(); assertTrue(album.files.isEmpty()); assertTrue(watch.state.captures.isEmpty())
    }

    @Test fun `the files are encrypted and a damaged one can still be deleted`() {
        val folder = Files.createTempDirectory("farolink-faces-test")
        try {
            val flip = { bytes: ByteArray -> ByteArray(bytes.size) { (bytes[it].toInt() xor 0x5A).toByte() } }
            val files = DpapiFaceAlbum(folder, flip, flip); val photo = byteArrayOf(1, 2, 3)
            files.save(FaceCapture("1800000000000-a", 1_800_000_000_000, photo))
            val read = DpapiFaceAlbum(folder, flip, flip).load().single(); assertArrayEquals(photo, read.jpeg); assertEquals(1_800_000_000_000, read.taken)
            assertFalse(Files.readAllBytes(folder.resolve("1800000000000-a.dpapi")).contentEquals(photo))
            assertEquals(0, DpapiFaceAlbum(folder, flip) { throw SecurityException() }.load().single().jpeg.size)
            Files.write(folder.resolve("cut.tmp"), photo); files.clear(); assertEquals(0L, Files.list(folder).use { it.count() })
        } finally { Files.list(folder).use { it.forEach(Files::delete) }; Files.delete(folder) }
    }
}
