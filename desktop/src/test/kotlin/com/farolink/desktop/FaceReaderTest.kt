package com.farolink.desktop

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

class FaceReaderTest {
    private fun face(left: Float, score: Float) = Face(left, 0f, 100f, 100f, score, FloatArray(10))

    @Test fun `the image is read upright in every rotation`() {
        // Red marks the top left corner of the sensor image.
        val frame = testFrame(4, 2) { x, y -> if (x == 0 && y == 0) 0xFF0000 else 0 }
        val rgb = FloatArray(3)
        for ((rotation, corner) in listOf(0 to (0 to 0), 90 to (1 to 0), 180 to (3 to 1), 270 to (0 to 3))) {
            val image = UprightImage(frame, rotation)
            assertEquals("$rotation", if (rotation % 180 == 0) 4 to 2 else 2 to 4, image.width to image.height)
            for (y in 0 until image.height) for (x in 0 until image.width) {
                image.read(x.toFloat(), y.toFloat(), rgb)
                assertEquals("$rotation: $x, $y", if (x to y == corner) 255f else 0f, rgb[0], 0f)
            }
        }
        UprightImage(frame, 0).read(-5f, 90f, rgb); assertArrayEquals(FloatArray(3), rgb, 0f)
        assertThrows(IllegalArgumentException::class.java) { UprightImage(frame.copyOf(20), 0) }
        assertThrows(IllegalArgumentException::class.java) { UprightImage(byteArrayOf(1), 0) }
    }

    @Test fun `one answer per face remains`() {
        val kept = FaceMath.distinct(listOf(face(0f, .8f), face(10f, .9f), face(300f, .75f)))
        assertEquals(listOf(10f, 300f), kept.map { it.left })
        assertEquals(1f, FaceMath.overlap(face(0f, 1f), face(0f, 1f)), 1e-6f)
    }

    @Test fun `the grid of the detector is turned into pixels`() {
        // Cell 6 of a 4 x 4 grid: third column, second row.
        val faces = FaceMath.decode(16, 64, 2f, .7f, { if (it == 6) 1f else 0f }, { if (it == 6) .81f else 1f }, { 0f }, { 0f })
        val only = faces.single()
        assertEquals(.9f, only.score, 1e-6f)
        assertEquals(48f, only.left, 1e-4f); assertEquals(16f, only.top, 1e-4f); assertEquals(32f, only.width, 1e-4f)
        assertEquals(64f, only.points[0], 1e-4f); assertEquals(32f, only.points[1], 1e-4f)
    }

    @Test fun `a turned, larger face is brought to the place that the model expects`() {
        val c = 3 * cos(.5f); val s = 3 * sin(.5f)
        val seen = FloatArray(10)
        for (i in 0 until 5) {
            val x = FaceMath.EXPECTED[2 * i]; val y = FaceMath.EXPECTED[2 * i + 1]
            seen[2 * i] = c * x - s * y + 40; seen[2 * i + 1] = s * x + c * y - 7
        }
        val back = FaceMath.align(seen)
        for (i in 0 until 5) {
            val x = FaceMath.EXPECTED[2 * i]; val y = FaceMath.EXPECTED[2 * i + 1]
            assertEquals(seen[2 * i], back[0] * x + back[1] * y + back[2], .01f)
            assertEquals(seen[2 * i + 1], back[3] * x + back[4] * y + back[5], .01f)
        }
        assertThrows(IllegalArgumentException::class.java) { FaceMath.align(FloatArray(10)) }
    }

    @Test fun `templates have length one and damaged ones are refused`() {
        val unit = FaceMath.unit(FloatArray(128) { it.toFloat() })
        assertEquals(1f, FaceMath.likeness(unit, unit), 1e-5f)
        assertEquals(1f, sqrt(unit.sumOf { (it * it).toDouble() }).toFloat(), 1e-5f)
        assertThrows(IllegalArgumentException::class.java) { FaceMath.unit(FloatArray(128)) }
        assertThrows(IllegalArgumentException::class.java) { FaceMath.unit(FloatArray(128) { Float.NaN }) }
    }
}
