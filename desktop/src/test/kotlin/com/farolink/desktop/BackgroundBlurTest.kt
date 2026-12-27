package com.farolink.desktop

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.awt.Color
import java.awt.image.BufferedImage
import java.nio.ByteBuffer
import java.nio.FloatBuffer
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** A frame in the format of the decoder; [pixel] gives each colour as 0xRRGGBB. */
internal fun testFrame(width: Int = 64, height: Int = 48, pixel: (Int, Int) -> Int): ByteArray {
    val frame = ByteBuffer.allocate(8 + width * height * 4).putInt(width).putInt(height)
    for (y in 0 until height) for (x in 0 until width) frame.putInt(pixel(x, y) shl 8 or 255)
    return frame.array()
}
/** Fine detail, so a blurred copy cannot look like the original. */
internal fun detailedFrame() = testFrame { x, y -> if ((x + y) % 2 == 0) 0xFFFFFF else 0x000000 }

internal class FakeSegmenter(private val action: (FloatBuffer, IntArray) -> Unit) : PersonSegmenter {
    @Volatile var closed = false
    override fun segment(image: FloatBuffer, person: IntArray) = action(image, person)
    override fun close() { closed = true }
}

class BackgroundBlurTest {
    private val size = PersonSegmenter.SIZE
    private fun pixel(frame: ByteArray, x: Int, y: Int, width: Int = 64) = ByteBuffer.wrap(frame).getInt(8 + (y * width + x) * 4)

    @Test fun `keeps the person and blurs the rest in every orientation`() {
        // The person fills the upper half of the upright image; these are the sensor points where it and the room are.
        val places = mapOf(0 to ((32 to 8) to (32 to 40)), 90 to ((8 to 24) to (56 to 24)), 180 to ((32 to 40) to (32 to 8)), 270 to ((56 to 24) to (8 to 24)))
        val frame = detailedFrame()
        for ((rotation, points) in places) BackgroundBlur().use { blur ->
            val (person, room) = points
            val result = blur.apply(frame, rotation, FakeSegmenter { _, mask -> for (i in mask.indices) mask[i] = if (i / size < size / 2) 255 else 0 })
            for (offset in 0..1) {
                assertEquals("$rotation", pixel(frame, person.first + offset, person.second), pixel(result, person.first + offset, person.second))
                val level = pixel(result, room.first + offset, room.second) ushr 24
                assertTrue("$rotation: $level", level in 90..165)
            }
            assertArrayEquals(frame.copyOf(8), result.copyOf(8))
        }
    }

    @Test fun `the model sees an upright image`() {
        // The bright side of the sensor image that must end up on top.
        val bright = mapOf<Int, (Int, Int) -> Boolean>(0 to { _, y -> y < 24 }, 90 to { x, _ -> x < 32 }, 180 to { _, y -> y >= 24 }, 270 to { x, _ -> x >= 32 })
        for ((rotation, side) in bright) BackgroundBlur().use { blur ->
            blur.apply(testFrame { x, y -> if (side(x, y)) 0xFF0000 else 0 }, rotation, FakeSegmenter { image, _ ->
                assertEquals("$rotation", 1f, image.get(20 * size + 96), 0f)
                assertEquals("$rotation", -1f, image.get(170 * size + 96), 0f)
                assertEquals("only red", -1f, image.get(size * size + 20 * size + 96), 0f)
            })
        }
    }

    @Test fun `the colours of the person do not spread over the room`() {
        val frame = testFrame(640, 480) { x, _ -> if (x < 320) 0xFF0000 else 0x0000FF }
        BackgroundBlur().use { blur ->
            val result = blur.apply(frame, 0, FakeSegmenter { _, mask -> for (i in mask.indices) mask[i] = if (i % size < size / 2) 255 else 0 })
            for (x in 332 until 640) assertEquals("$x", 0x0000FFFF, pixel(result, x, 240, 640))
        }
    }

    @Test fun `the outline of the person has no stairs`() {
        // A diagonal body that the model gives in blocks of 2 x 2 cells; each cell is 4 pixels wide.
        fun body(x: Int, y: Int) = x / 8 < y / 8
        BackgroundBlur(views = exact).use { blur ->
            val result = blur.apply(testFrame(768, 768) { x, y -> if (x < y) 0xFFFFFF else 0 }, 0,
                FakeSegmenter { _, mask -> for (i in mask.indices) mask[i] = if (body(i % size * 4, i / size * 4)) 255 else 0 })
            val edge = (200 until 560).map { y -> (0 until 768).first { x -> (pixel(result, x, y, 768) ushr 24) < 128 } }
            val jump = edge.zipWithNext { a, b -> kotlin.math.abs(b - a) }.max()
            assertTrue("$jump", jump <= 3)
        }
    }

    /** Each cell of the model is exactly 4 pixels of a 768 x 768 image; the second view is the one from further away. */
    private val exact = { width: Int, height: Int -> listOf(BackgroundBlur.View(0f, 0f, width.toFloat(), height.toFloat()), BackgroundBlur.views(width, height).last()) }

    /** The model puts the edge some cells, of 4 pixels, away from column 384, where the colours change. */
    private fun shifted(cells: Int) = FakeSegmenter { _, mask -> for (i in mask.indices) mask[i] = if (i % size < size / 2 + cells) 255 else 0 }

    /** The model often takes a strip of the wall for the person. The opposite is corrected less, because it could uncover the room. */
    @Test fun `a strip of the room next to the person is cut where the colours change`() {
        val frame = testFrame(768, 768) { x, _ -> if (x < 384) 0xC08060 else 0x305070 }
        val picture = BackgroundPicture(BufferedImage(16, 16, BufferedImage.TYPE_INT_RGB).apply { for (y in 0 until 16) for (x in 0 until 16) setRGB(x, y, 0x00FF00) })
        for (cells in 0..1) BackgroundBlur(picture, exact).use { blur ->
            val result = blur.apply(frame, 0, shifted(cells))
            val edge = (0 until 768).first { (pixel(result, it, 400, 768) ushr 24) < 0x60 }
            assertTrue("$cells: $edge", edge in 382..386)
            assertEquals("person", 0xC08060FF.toInt(), pixel(result, 340, 400, 768)); assertEquals("picture", 0x00FF00FF, pixel(result, 390, 400, 768))
        }
        // A wider strip is only cut in part: at least half of its second cell is covered.
        val wide = BackgroundBlur(picture, exact).use { it.apply(frame, 0, shifted(2)) }
        assertTrue((pixel(wide, 390, 400, 768) ushr 16 and 255) > 0xB0)
    }

    @Test fun `without a change of colour the answer of the model stays`() = BackgroundBlur(BackgroundPicture(BufferedImage(16, 16, BufferedImage.TYPE_INT_RGB))).use { blur ->
        val result = blur.apply(testFrame(768, 768) { _, _ -> 0x808080 }, 0, shifted(0))
        assertEquals(0x808080FF.toInt(), pixel(result, 372, 400, 768)); assertEquals(0x000000FF, pixel(result, 396, 400, 768))
    }

    @Test fun `similar colours never uncover what the model takes for the room`() = BackgroundBlur(BackgroundPicture(BufferedImage(16, 16, BufferedImage.TYPE_INT_RGB))).use { blur ->
        // A shelf with the colour of the shirt, some cells away from the person.
        val result = blur.apply(testFrame(768, 768) { x, _ -> if (x < 384 || x in 408 until 450) 0xC08060 else 0x305070 }, 0, shifted(0))
        for (x in 400 until 768) assertEquals("$x", 0x000000FF, pixel(result, x, 400, 768))
    }

    @Test fun `an outline that trembles is steadied and a real movement counts at once`() {
        val frame = testFrame(768, 768) { _, _ -> 0x808080 }; val dark = BackgroundPicture(BufferedImage(16, 16, BufferedImage.TYPE_INT_RGB))
        fun outline(blur: BackgroundBlur, certainty: Int): List<Int> {
            val result = blur.apply(frame, 0, FakeSegmenter { _, mask -> for (i in mask.indices) mask[i] = when { i % size < 94 -> 255; i % size < 98 -> certainty; else -> 0 } })
            return (0 until 768).map { pixel(result, it, 400, 768) ushr 24 }
        }
        fun change(images: List<List<Int>>) = images.zipWithNext { a, b -> a.zip(b) { c, d -> kotlin.math.abs(c - d) }.sum() }.max()
        val alone = (0 until 6).map { i -> BackgroundBlur(dark).use { outline(it, if (i % 2 == 0) 150 else 200) } }
        val together = BackgroundBlur(dark).use { blur -> (0 until 6).map { outline(blur, if (it % 2 == 0) 150 else 200) } }
        assertTrue("${change(alone)} ${change(together)}", change(alone) > 0 && change(together) * 2 <= change(alone))
        BackgroundBlur(dark).use { blur ->
            blur.apply(frame, 0, FakeSegmenter { _, mask -> mask.fill(255) })
            assertEquals("the person left", 0x000000FF, pixel(blur.apply(frame, 0, FakeSegmenter { _, mask -> mask.fill(0) }), 400, 400, 768))
        }
    }

    @Test fun `behind a picture the outline does not keep the light of the room`() {
        // One soft column of cells between a dark person and a white wall.
        val frame = testFrame(768, 768) { x, _ -> val far = ((x - 372) / 24f).coerceIn(0f, 1f); val level = (0x20 + far * (0xFF - 0x20)).toInt(); level * 0x010101 }
        val result = BackgroundBlur(BackgroundPicture(BufferedImage(16, 16, BufferedImage.TYPE_INT_RGB))).use { it.apply(frame, 0, shifted(0)) }
        val brightest = (0 until 768).maxOf { pixel(result, it, 400, 768) ushr 24 }
        assertTrue("$brightest", brightest < 0x70)
    }

    /** Answers with [near] for the image and with [further] for the same image seen from further away, by its cells. */
    private fun twoViews(near: (Int, Int) -> Boolean, further: (Int, Int) -> Boolean) = FakeSegmenter { image, mask ->
        // The white side of the frame reaches this column only from further away.
        val far = image.get(100 * size + 60) > .5f
        for (i in mask.indices) {
            val u = i % size; val v = i / size
            mask[i] = if (if (far) further((-.3f * size + (u + .5f) * 1.6f).toInt(), (-.1f * size + (v + .5f) * 1.6f).toInt()) else near(u, v)) 255 else 0
        }
    }
    private val twoSides = testFrame(768, 768) { x, _ -> if (x < 192) 0xFFFFFF else 0x808080 }
    private fun black() = BackgroundPicture(BufferedImage(16, 16, BufferedImage.TYPE_INT_RGB))

    @Test fun `the body of someone close to the camera is not lost`() = BackgroundBlur(black()).use { blur ->
        // The model only sees the head; from further away, the whole body, which ends at column 160.
        val result = blur.apply(twoSides, 0, twoViews({ u, v -> v < 96 && u < 160 }, { u, _ -> u < 160 }))
        for (y in listOf(100, 500, 700)) assertEquals("$y", 0x808080FF.toInt(), pixel(result, 400, y, 768))
        assertEquals("room", 0x000000FF, pixel(result, 700, 600, 768))
    }

    @Test fun `a gap of the room inside the person is hidden in every rotation`() {
        fun body(x: Int) = x in 200 until 568
        fun gap(x: Int, y: Int) = x in 240 until 280 && y in 380 until 420
        for (rotation in listOf(0, 90, 180, 270)) BackgroundBlur(black()).use { blur ->
            var shown = false
            val model = FakeSegmenter { image, mask -> for (i in mask.indices) mask[i] = if (shown && image.get(2 * size * size + i) > 0f || shown && image.get(i) > 0f && image.get(size * size + i) < -.5f) 255 else 0 }
            // The room is orange, the person blue, and the model takes the red gap for the person.
            val room = testFrame(768, 768) { x, y -> if (gap(x, y)) 0xC01010 else 0xA05A2D }
            repeat(15) { blur.apply(room, rotation, model) }
            shown = true
            val result = blur.apply(testFrame(768, 768) { x, y -> if (gap(x, y)) 0xC01010 else if (body(x)) 0x203CC8 else 0xA05A2D }, rotation, model)
            assertEquals("$rotation", 0x000000FF, pixel(result, 260, 400, 768))
            assertEquals("$rotation", 0x203CC8FF, pixel(result, 260, 480, 768)); assertEquals("$rotation", 0x203CC8FF, pixel(result, 400, 400, 768))
        }
    }

    @Test fun `the view from further away is asked all the time only while it helps`() {
        val looks = java.util.concurrent.atomic.AtomicInteger()
        fun count(blur: BackgroundBlur, images: Int, model: FakeSegmenter): Int { looks.set(0); repeat(images) { blur.apply(twoSides, 0, model) }; return looks.get() }
        fun counted(model: FakeSegmenter) = FakeSegmenter { image, mask -> looks.incrementAndGet(); model.segment(image, mask) }
        val normal = counted(twoViews({ u, _ -> u < 96 }, { u, _ -> u < 96 })); val near = counted(twoViews({ u, v -> v < 96 && u < 160 }, { u, _ -> u < 160 }))
        BackgroundBlur(black(), exact).use { blur ->
            assertEquals("the first image", 2, count(blur, 1, normal))
            assertEquals(10, count(blur, 8, normal))
            count(blur, 4, near)
            assertEquals("someone came close", 12, count(blur, 8, near))
            assertEquals(0x808080FF.toInt(), pixel(blur.apply(twoSides, 0, near), 400, 700, 768))
        }
    }

    @Test fun `while somebody close moves the view from further away is asked for every image`() {
        val looks = java.util.concurrent.atomic.AtomicInteger(); val near = twoViews({ u, v -> v < 96 && u < 160 }, { u, _ -> u < 160 })
        val model = FakeSegmenter { image, mask -> looks.incrementAndGet(); near.segment(image, mask) }
        val frames = List(2) { n -> testFrame(768, 768) { x, _ -> if ((x / 64 + n) % 2 == 0) 0xC08060 else 0x305070 } }
        BackgroundBlur(black(), exact).use { blur ->
            repeat(8) { blur.apply(frames[it % 2], 0, model) }; looks.set(0)
            repeat(8) { blur.apply(frames[it % 2], 0, model) }
            assertEquals(16, looks.get())
        }
    }

    @Test fun `while nobody shows a face the model rests and a face counts at once`() {
        val looks = java.util.concurrent.atomic.AtomicInteger(); val model = FakeSegmenter { _, mask -> looks.incrementAndGet(); mask.fill(255) }
        val frame = testFrame(768, 768) { _, _ -> 0xC08060 }; val face = FaceMark(.4f, .3f, .2f, .3f, null)
        for (picture in listOf(black(), null)) BackgroundBlur(picture, exact).use { blur ->
            looks.set(0)
            repeat(40) { val seen = blur.apply(frame, 0, model, emptyList()); if (picture != null) for (x in 0 until 768 step 50) assertEquals("$it", 0x000000FF, pixel(seen, x, 400, 768)); assertTrue(blur.nobody) }
            assertTrue("${looks.get()}", looks.get() in 1..14)
            assertEquals(pixel(frame, 380, 380, 768), pixel(blur.apply(frame, 0, model, listOf(face)), 380, 380, 768)); assertFalse(blur.nobody)
        }
    }

    @Test fun `what is handed out while nobody is there can be changed without harm`() = BackgroundBlur(black(), exact).use { blur ->
        val frame = testFrame(768, 768) { _, _ -> 0xC08060 }; val model = FakeSegmenter { _, mask -> mask.fill(0) }
        repeat(9) { blur.apply(frame, 0, model, emptyList()).fill(7, 8) }
        assertEquals(0x000000FF, pixel(blur.apply(frame, 0, model, emptyList()), 300, 300, 768))
    }

    @Test fun `a small part of the wall that is only seen from further away stays hidden`() = BackgroundBlur(black(), exact).use { blur ->
        val result = blur.apply(twoSides, 0, twoViews({ u, _ -> u < 96 }, { u, v -> u < 96 || u < 116 && v in 100 until 130 }))
        assertEquals("person", 0x808080FF.toInt(), pixel(result, 300, 460, 768))
        for (x in 400 until 768) assertEquals("$x", 0x000000FF, pixel(result, x, 460, 768))
    }

    @Test fun `a body that the model sees without full certainty stays solid`() = BackgroundBlur(black()).use { blur ->
        val frame = testFrame(768, 768) { x, _ -> if (x < 384) 0xC08060 else 0x305070 }
        val result = blur.apply(frame, 0, FakeSegmenter { _, mask -> for (i in mask.indices) mask[i] = if (i % size < size / 2) 200 else 0 })
        for (x in 200 until 360) assertEquals("$x", pixel(frame, x, 400, 768), pixel(result, x, 400, 768))
    }

    @Test fun `in a wide image one view is a mirror and a mistake of only one of them is hidden`() {
        // The person is white at the left. One view also takes a strip next to them for the person.
        val frame = testFrame(768, 768) { x, _ -> if (x < 300) 0xFFFFFF else 0x305070 }
        fun result(mistaken: Boolean?) = BackgroundBlur(black()).use { blur -> blur.apply(frame, 0, FakeSegmenter { image, mask ->
            // From further away the person reaches this column; that view makes no mistakes here.
            val mirrored = image.get(100 * size) < .5f; val far = !mirrored && image.get(100 * size + 81) > .5f
            for (i in mask.indices) { val u = if (mirrored) size - 1 - i % size else i % size; mask[i] = if (image.get(i) > .5f || !far && mirrored == mistaken && u < 130) 255 else 0 }
        }) }
        for (mistaken in listOf(null, true, false)) { val image = result(mistaken)
            assertEquals("$mistaken", 0xFFFFFFFF.toInt(), pixel(image, 200, 400, 768))
            for (x in 330 until 768) assertEquals("$mistaken $x", 0x000000FF, pixel(image, x, 400, 768)) }
    }

    @Test fun `a tall image is seen twice and a wide one twice with a margin`() {
        val wide = BackgroundBlur.views(1280, 720).filter { !it.fills }
        assertEquals(listOf(false, true), wide.map { it.mirror }); assertTrue(wide.all { it.left < 0 && it.top < 0 && it.left + it.width > 1280 && it.top + it.height > 720 })
        val (lower, whole) = BackgroundBlur.views(720, 1280)
        assertEquals(320f, lower.top, 0f); assertEquals(960f, lower.height, 0f)
        assertEquals(-280f, whole.left, 0f); assertEquals(1280f, whole.width, 0f)
        val answer = IntArray(size * size) { if (it % size < size / 2) 200 else 0 }
        assertEquals(200, whole.read(answer, 100f, 640f)); assertEquals(0, whole.read(answer, 700f, 640f))
        assertEquals("outside the view", 0, lower.read(answer, 100f, 319f))
    }

    @Test fun `in a tall image a patch that only one view sees is blurred`() {
        val frame = detailedFrame(); val looks = java.util.concurrent.atomic.AtomicInteger()
        BackgroundBlur().use { blur ->
            // Both views see a body in the lower half; the second one also takes a corner of the wall for a person.
            val result = blur.apply(frame, 90, FakeSegmenter { image, mask ->
                looks.incrementAndGet()
                // Beyond the side of the image the second view repeats its edge.
                val whole = (0 until 20).all { image.get(100 * size + it) == image.get(100 * size) }
                for (i in mask.indices) mask[i] = if (i / size > size / 2 || whole && i / size < size / 4) 255 else 0
            })
            assertEquals(2, looks.get())
            assertEquals("body", pixel(frame, 56, 24), pixel(result, 56, 24))
            assertTrue("wall", (pixel(result, 4, 24) ushr 24) in 90..165)
        }
    }

    @Test fun `while faces are looked for only a shape with a face stays, in every orientation`() {
        // The model takes both sides of the upright image for people; the face is on the left.
        for (rotation in listOf(0, 90, 180, 270)) for (faces in listOf(null, emptyList(), listOf(FaceMark(.15f, .2f, .1f, .2f, null)))) BackgroundBlur(black()).use { blur ->
            val frame = testFrame(768, 768) { _, _ -> 0x808080 }
            val result = blur.apply(frame, rotation, FakeSegmenter { _, mask -> for (i in mask.indices) mask[i] = if (i % size !in 80 until 112) 255 else 0 }, faces)
            fun shown(u: Int): Boolean { val cell = BackgroundBlur.sensorCell(u, 96, rotation); return pixel(result, cell % size * 4 + 2, cell / size * 4 + 2, 768) == 0x808080FF.toInt() }
            assertEquals("$rotation $faces", faces == null || faces.isNotEmpty(), shown(40)); assertEquals("$rotation $faces", faces == null, shown(150))
        }
    }

    @Test fun `hiding removes the detail and keeps a plain colour`() = BackgroundBlur().use { blur ->
        val hidden = blur.hide(detailedFrame())
        for (y in 0 until 48) for (x in 0 until 64) assertTrue((pixel(hidden, x, y) ushr 24) in 90..165)
        val plain = testFrame { _, _ -> 0x64C832 }
        assertArrayEquals(plain, blur.hide(plain))
    }

    @Test fun `a stronger blur leaves less of the large shapes`() {
        // Stripes of one tenth of the width.
        val frame = testFrame(1280, 720) { x, _ -> if (x / 128 % 2 == 0) 0xFFFFFF else 0 }
        val left = BlurStrength.entries.map { strength -> BackgroundBlur().use { blur ->
            blur.strength = strength; val hidden = blur.hide(frame)
            (pixel(hidden, 576, 360, 1280) ushr 24) - (pixel(hidden, 704, 360, 1280) ushr 24)
        }.let(Math::abs) }
        println("contrast $left")
        assertTrue("$left", left[0] > left[1] + 60 && left[1] > left[2] + 10 && left[2] < 40)
        val plain = testFrame { _, _ -> 0x64C832 }
        BackgroundBlur().use { it.strength = BlurStrength.MAXIMUM; assertArrayEquals(plain, it.hide(plain)) }
        BackgroundBlur().use { it.strength = BlurStrength.MAXIMUM; val white = testFrame(1920, 1080) { _, _ -> 0xFFFFFF }; assertArrayEquals(white, it.hide(white)) }
    }

    @Test fun `a doubtful cell counts as background`() = BackgroundBlur().use { blur ->
        val frame = detailedFrame()
        assertArrayEquals(blur.hide(frame), blur.apply(frame, 0, FakeSegmenter { _, mask -> mask.fill(100) }))
    }

    @Test fun `a slow model skips to the newest frame`() {
        val started = CountDownLatch(1); val release = CountDownLatch(1)
        val results = LinkedBlockingQueue<BackgroundStage.Result>()
        val model = FakeSegmenter { _, mask -> started.countDown(); release.await(10, TimeUnit.SECONDS); mask.fill(255) }
        val stage = BackgroundStage({ model }) { _, result -> results.add(result) }
        stage.submit(1, detailedFrame(), 0)
        assertTrue(started.await(5, TimeUnit.SECONDS))
        for (session in 2L..9L) stage.submit(session, detailedFrame(), 0)
        release.countDown()
        assertEquals(1L, results.poll(5, TimeUnit.SECONDS)!!.session)
        assertEquals(9L, results.poll(5, TimeUnit.SECONDS)!!.session)
        stage.close()
        stage.submit(10, detailedFrame(), 0)
        assertNull(results.poll(200, TimeUnit.MILLISECONDS))
        assertTrue(model.closed)
    }

    @Test fun `without a working model the whole image is blurred`() {
        val broken = FakeSegmenter { _, _ -> throw IllegalStateException("model") }
        for (open in listOf<() -> PersonSegmenter>({ broken }, { throw UnsatisfiedLinkError("library") })) {
            val results = LinkedBlockingQueue<BackgroundStage.Result>()
            BackgroundStage(open) { _, result -> results.add(result) }.use { stage ->
                stage.submit(1, detailedFrame(), 90)
                val result = results.poll(5, TimeUnit.SECONDS)!!
                assertFalse(result.recognized)
                BackgroundBlur().use { assertArrayEquals(it.hide(detailedFrame()), result.rgba) }
            }
        }
        assertTrue(broken.closed)
    }

    @Test fun `after a momentary failure the person is separated again`() {
        val results = LinkedBlockingQueue<BackgroundStage.Result>(); val calls = java.util.concurrent.atomic.AtomicInteger(); var opened = 0
        // The first image asks the model three times and the second one twice; one of them fails.
        BackgroundStage({ opened++; FakeSegmenter { _, mask -> if (calls.incrementAndGet() == 4) error("once"); mask.fill(255) } }, retryMillis = 0) { _, result -> results.add(result) }.use { stage ->
            val seen = (1L..4L).map { stage.submit(it, detailedFrame(), 0); results.poll(5, TimeUnit.SECONDS)!! }
            assertEquals(listOf(true, false, true, true), seen.map { it.recognized })
            assertEquals("IllegalStateException: once", seen[1].problem); assertEquals("", seen[2].problem); assertEquals(2, opened)
            BackgroundBlur().use { assertArrayEquals("the room stays hidden", it.hide(detailedFrame()), seen[1].rgba) }
        }
    }

    @Test fun `the choice is remembered and a damaged file hides the room`() {
        val directory = Files.createTempDirectory("farolink-blur-test"); val file = directory.resolve("background-blur.txt")
        try {
            val choice = FileBackgroundChoice(file); assertEquals(BackgroundMode.REAL, choice.read())
            for (mode in BackgroundMode.entries) { choice.write(mode); assertEquals(mode, FileBackgroundChoice(file).read()) }
            Files.write(file, byteArrayOf(-1, 0)); assertEquals(BackgroundMode.BLUR, choice.read())
            assertEquals(BlurStrength.NORMAL, choice.readStrength())
            for (strength in BlurStrength.entries) { choice.writeStrength(strength); assertEquals(strength, FileBackgroundChoice(file).readStrength()) }
            Files.write(directory.resolve("background-strength.txt"), byteArrayOf(-1, 0)); assertEquals(BlurStrength.MAXIMUM, choice.readStrength())
        } finally { Files.deleteIfExists(file); Files.deleteIfExists(directory.resolve("background-strength.txt")); Files.deleteIfExists(directory) }
    }

    @Test fun `running out of memory does not stop the later images`() {
        val results = LinkedBlockingQueue<BackgroundStage.Result>()
        BackgroundStage({ FakeSegmenter { _, _ -> throw OutOfMemoryError("full") } }) { _, result ->
            results.add(result)
            throw IllegalStateException("observer")
        }.use { stage ->
            for (session in 1L..2L) {
                stage.submit(session, detailedFrame(), 0)
                val result = results.poll(5, TimeUnit.SECONDS)!!
                assertEquals(session, result.session); assertFalse(result.recognized)
                assertEquals("OutOfMemoryError: full", result.problem)
            }
        }
    }

    @Test fun `a damaged frame is not shown`() {
        val results = LinkedBlockingQueue<BackgroundStage.Result>()
        BackgroundStage({ FakeSegmenter { _, _ -> } }) { _, result -> results.add(result) }.use { stage ->
            stage.submit(1, byteArrayOf(1), 0)
            assertNull(results.poll(5, TimeUnit.SECONDS)!!.rgba)
        }
    }

    /** Needs the model that scripts/build-native.ps1 downloads. */
    @Test fun `the real model finds a drawn person`() {
        val model = Path.of("..", "build", "native", "Release", OnnxPersonSegmenter.FILE)
        assumeTrue("Falta el modelo: ejecuta scripts/build-native.ps1", Files.isRegularFile(model))
        val drawing = BufferedImage(1280, 720, BufferedImage.TYPE_INT_RGB)
        drawing.createGraphics().apply {
            color = Color(190, 198, 205); fillRect(0, 0, 1280, 720)
            color = Color(40, 60, 120); fillRoundRect(270, 470, 740, 340, 300, 190)
            color = Color(205, 150, 120); fillRect(560, 375, 160, 130); fillOval(440, 150, 400, 295)
            color = Color(50, 32, 22); fillArc(415, 120, 450, 240, 0, 180)
            color = Color.BLACK; fillOval(535, 270, 45, 20); fillOval(700, 270, 45, 20); fillArc(560, 345, 160, 38, 180, 180)
            dispose()
        }
        val frame = testFrame(1280, 720) { x, y -> (drawing.getRGB(x, y) and 0xFFFFFF) xor (if ((x + y) % 2 == 0) 0x080808 else 0) }
        OnnxPersonSegmenter(model, Path.of("build", "onnxruntime")).use { segmenter -> BackgroundBlur().use { blur ->
            val result = blur.apply(frame, 0, segmenter)
            assertEquals("face", pixel(frame, 640, 320, 1280), pixel(result, 640, 320, 1280))
            assertEquals("body", pixel(frame, 640, 620, 1280), pixel(result, 640, 620, 1280))
            assertEquals("room", pixel(result, 100, 100, 1280), pixel(result, 101, 100, 1280))
            assertNotEquals("room", pixel(frame, 100, 100, 1280), pixel(frame, 101, 100, 1280))
        } }
    }
}
