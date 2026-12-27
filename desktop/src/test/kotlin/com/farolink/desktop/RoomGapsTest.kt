package com.farolink.desktop

import org.junit.Assert.*
import org.junit.Test

class RoomGapsTest {
    private val size = PersonSegmenter.SIZE
    private val gaps = RoomGaps()
    private val nobody = IntArray(size * size)
    private fun body(u: Int, v: Int) = u in 40 until 150 && v >= 30
    private val person = IntArray(size * size) { if (body(it % size, it / size)) 250 else 0 }

    /** A grey room, a [clothes] person when [shown], and a piece of the colour of the room at 50..59, 80..89 moved by [right]. */
    private fun see(shown: Boolean, right: Int = 0, clothes: Float = 40f, room: Float = 120f) {
        for (i in 0 until size * size) { val u = i % size; val v = i / size
            for (colour in gaps.colour) colour[i] = if (shown && body(u, v) && !(u - right in 50 until 60 && v in 80 until 90)) clothes else room }
    }
    /** The room only counts after half a second of seeing it. */
    private fun settle(images: Int = 15) = repeat(images) { gaps.learn(nobody) }
    private fun cleared(faces: List<FaceMark> = emptyList()): Int { val left = person.copyOf(); gaps.learn(left); gaps.clear(left, faces); return person.indices.count { left[it] != person[it] } }

    @Test fun `a small piece that looks like the room did there is the room`() {
        see(false); settle(); see(true)
        assertEquals(100, cleared())
    }

    @Test fun `without having seen the room nothing is taken from the person`() {
        see(true); assertEquals(0, cleared())
        see(false); settle(); gaps.forget(); see(true)
        assertEquals(0, cleared())
    }

    @Test fun `another colour than the room had is part of the person`() {
        see(false, room = 160f); settle(); see(true)
        assertEquals(0, cleared())
    }

    @Test fun `a print far from the outline stays`() {
        see(false); settle(); see(true, right = 40)
        assertEquals(0, cleared())
    }

    @Test fun `clothes that hardly differ from the room stay whole`() {
        see(false); settle(); see(true, clothes = 108f)
        assertEquals(0, cleared())
        see(true, clothes = 134.5f)
        assertEquals("no contrast around the piece", 0, cleared())
    }

    @Test fun `nothing is taken from a face`() {
        see(false); settle(); see(true)
        assertEquals(0, cleared(listOf(FaceMark(45f / size, 70f / size, 20f / size, 30f / size, null))))
        // Below the cheek, in a corner of the frame around the face.
        assertEquals(100, cleared(listOf(FaceMark(52f / size, 30f / size, 60f / size, 58f / size, null))))
    }

    @Test fun `an arm that the model loses for a moment does not become the room`() {
        see(false); settle(); see(true, clothes = 200f)
        // The model misses the arm for a second, and then finds it in the same place.
        repeat(30) { gaps.learn(IntArray(size * size) { if (it % size in 40 until 70 && it / size in 70 until 130) 0 else person[it] }) }
        assertEquals("only the piece of the room", 100, cleared())
    }

    @Test fun `a room that changed is learned again`() {
        see(false); settle()
        see(false, room = 160f); settle(); see(true, room = 160f)
        assertEquals(100, cleared())
    }

    @Test fun `tells what is in front of the room, but not after the camera moved`() {
        see(false); settle(); see(true); gaps.learn(person)
        assertTrue(gaps.changed[100 * size + 100]); assertFalse(gaps.changed[85 * size + 55]); assertFalse(gaps.changed[100 * size + 170])
        see(true, room = 180f); gaps.learn(person)
        assertTrue(gaps.changed.none { it })
    }
}
