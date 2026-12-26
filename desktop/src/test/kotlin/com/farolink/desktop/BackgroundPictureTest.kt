package com.farolink.desktop

import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO

class BackgroundPictureTest {
    private val folder: Path = Files.createTempDirectory("farolink-picture-test")
    @After fun clean() { Files.list(folder).use { files -> files.forEach(Files::delete) }; Files.delete(folder) }

    /** Red above, blue below. */
    private fun halves(width: Int, height: Int) = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB).apply {
        createGraphics().apply { color = Color.RED; fillRect(0, 0, width, height / 2); color = Color.BLUE; fillRect(0, height / 2, width, height - height / 2); dispose() }
    }
    private fun colour(frame: ByteArray, x: Int, y: Int, width: Int) = ByteBuffer.wrap(frame).getInt(8 + (y * width + x) * 4) ushr 8
    private fun isRed(rgb: Int) = (rgb shr 16 and 255) > 200 && (rgb and 255) < 60
    private fun isBlue(rgb: Int) = (rgb and 255) > 200 && (rgb shr 16 and 255) < 60

    @Test fun `the picture is upright behind the person in every orientation`() {
        // Sensor points that are above and below once the image is upright.
        val places = mapOf(0 to ((32 to 4) to (32 to 44)), 90 to ((4 to 24) to (60 to 24)), 180 to ((32 to 44) to (32 to 4)), 270 to ((60 to 24) to (4 to 24)))
        for ((rotation, points) in places) BackgroundBlur(BackgroundPicture(halves(90, 60))).use { blur ->
            val frame = detailedFrame()
            for (result in listOf(blur.apply(frame, rotation, FakeSegmenter { _, mask -> mask.fill(0) }), blur.hide(frame, rotation))) {
                assertTrue("$rotation", isRed(colour(result, points.first.first, points.first.second, 64)))
                assertTrue("$rotation", isBlue(colour(result, points.second.first, points.second.second, 64)))
            }
            assertArrayEquals("the person stays as it is", frame, blur.apply(frame, rotation, FakeSegmenter { _, mask -> mask.fill(255) }))
        }
    }

    @Test fun `the picture is cut instead of stretched`() {
        // A tall picture in a wide image: only its middle is seen, so the colours still meet halfway.
        val result = BackgroundBlur(BackgroundPicture(halves(60, 600))).use { it.hide(testFrame { _, _ -> 0 }) }
        assertTrue(isRed(colour(result, 32, 21, 64))); assertTrue(isBlue(colour(result, 32, 26, 64)))
    }

    @Test fun `a copy is kept, reduced, and survives the original`() {
        val source = folder.resolve("large.png"); val file = folder.resolve("kept.jpg")
        ImageIO.write(halves(5000, 2500), "png", source.toFile())
        val pictures = FileBackgroundPictures(file)
        assertNull(pictures.load())
        val chosen = pictures.choose(source)
        assertEquals(1920 to 960, chosen.image.width to chosen.image.height)
        Files.delete(source)
        val kept = FileBackgroundPictures(file).load()!!
        assertEquals(1920 to 960, kept.image.width to kept.image.height)
        assertTrue(isRed(kept.image.getRGB(900, 200) and 0xFFFFFF)); assertTrue(isBlue(kept.image.getRGB(900, 800) and 0xFFFFFF))
    }

    @Test fun `a file that is not an image keeps the previous one`() {
        val source = folder.resolve("good.png"); val file = folder.resolve("kept.jpg"); val bad = folder.resolve("bad.jpg")
        ImageIO.write(halves(40, 20), "png", source.toFile()); Files.writeString(bad, "text")
        val pictures = FileBackgroundPictures(file); pictures.choose(source)
        assertThrows(IOException::class.java) { pictures.choose(bad) }
        assertThrows(IOException::class.java) { pictures.choose(folder.resolve("missing.jpg")) }
        assertEquals(40, pictures.load()!!.image.width)
        assertFalse(Files.exists(folder.resolve("kept.jpg.tmp")))
    }

    @Test fun `photos of a phone are turned as the file says`() {
        // Where the red half of the stored photo must end for each value of the tag.
        val expected = mapOf(1 to "top", 3 to "bottom", 6 to "right", 8 to "left")
        for ((value, side) in expected) {
            val photo = folder.resolve("photo$value.jpg"); Files.write(photo, tagged(halves(80, 40), value))
            assertEquals(value, FileBackgroundPictures.orientation(photo))
            val image = FileBackgroundPictures(folder.resolve("kept.jpg")).choose(photo).image
            assertEquals(if (value > 4) 40 to 80 else 80 to 40, image.width to image.height)
            val (x, y) = when (side) { "top" -> image.width / 2 to 5; "bottom" -> image.width / 2 to image.height - 6; "left" -> 5 to image.height / 2; else -> image.width - 6 to image.height / 2 }
            assertTrue(side, isRed(image.getRGB(x, y) and 0xFFFFFF))
        }
    }

    /** Adds the orientation right after the start of the file, as cameras do. */
    private fun tagged(image: BufferedImage, orientation: Int): ByteArray {
        val plain = ByteArrayOutputStream().also { ImageIO.write(image, "jpg", it) }.toByteArray()
        val tag = ByteBuffer.allocate(36).putShort(0xFFE1.toShort()).putShort(34).put("Exif".toByteArray()).putShort(0)
            .put("MM".toByteArray()).putShort(42).putInt(8).putShort(1).putShort(0x0112).putShort(3).putInt(1).putShort(orientation.toShort()).putShort(0).putInt(0)
        return plain.copyOf(2) + tag.array() + plain.copyOfRange(2, plain.size)
    }
}
