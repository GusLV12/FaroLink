package com.farolink.desktop

import org.junit.Assert.*
import org.junit.Test

class CameraMotionTest {
    private val size = PersonSegmenter.SIZE
    private var time = 1_000L
    private val motion = CameraMotion { time }
    private val face = FaceMark(.3f, .2f, .2f, .25f, null)
    private val colour = Array(3) { FloatArray(size * size) }
    private val body: (Int, Int) -> Boolean = { u, v -> u in 40 until 120 && v >= 30 }

    /** A room of tiles seen [shift] cells to the side, with [person] in front of it. Returns whether the camera moved. */
    private fun image(shift: Int = 0, gain: Float = 1f, person: ((Int, Int) -> Boolean)? = body): Boolean {
        time += 33
        val certainty = IntArray(size * size)
        for (i in certainty.indices) { val u = i % size; val v = i / size; val seen = person?.invoke(u, v) == true
            if (seen) certainty[i] = 255
            for (c in 0 until 3) colour[c][i] = gain * if (seen) 150f + 20 * c else 40f + ((u + shift) / 16 * 37 + v / 16 * 59 + c * 23) % 120 }
        return motion.moved(colour, certainty)
    }

    @Test fun `a camera that turns is noticed at once`() {
        repeat(20) { assertFalse(image()) }
        assertTrue((1..4).any { image(shift = 40 * it) })
    }

    @Test fun `a camera that turns slowly is noticed too`() {
        repeat(20) { assertFalse(image()) }
        assertTrue((1..45).any { image(shift = it) })
    }

    @Test fun `someone who moves or a change of light is not the camera`() {
        repeat(90) { n -> assertFalse("$n", image(person = { u, v -> body(u - n % 50, v) })) }
        repeat(60) { n -> assertFalse("$n", image(gain = 1 + .4f * kotlin.math.sin(n * .3f))) }
    }

    @Test fun `with hardly any room in sight nothing is said`() {
        repeat(20) { image(person = { u, _ -> u < 180 }) }
        repeat(10) { assertFalse(image(shift = 40 * it, person = { u, _ -> u < 180 })) }
    }

    @Test fun `a face of the scene before does not count in the new one`() {
        val faces = listOf(face)
        repeat(20) { image(); assertEquals(faces, motion.trusted(faces, colour)) }
        repeat(4) { image(shift = 40 + 40 * it, person = null); if (it > 0) assertTrue(motion.trusted(faces, colour).isEmpty()) }
        // This look also started before the camera moved.
        image(shift = 160, person = null); assertTrue(motion.trusted(listOf(face), colour).isEmpty())
        repeat(20) { image(shift = 160) }
        assertEquals(1, motion.trusted(listOf(face), colour).size)
    }

    @Test fun `with the phone in the hand a face that stays keeps counting`() {
        repeat(20) { image(); motion.trusted(listOf(face), colour) }
        var moved = 0
        repeat(60) { if (image(shift = 24 * (it / 2 % 2))) moved++; assertEquals("$it", 1, motion.trusted(listOf(face), colour).size) }
        assertTrue(moved > 0)
    }

    @Test fun `after a pause nothing of the scene before is left`() {
        repeat(20) { image() }; motion.forget()
        assertFalse(image(shift = 40)); assertFalse(image(shift = 40))
    }
}
