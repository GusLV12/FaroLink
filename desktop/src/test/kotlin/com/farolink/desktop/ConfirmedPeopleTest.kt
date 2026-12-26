package com.farolink.desktop

import org.junit.Assert.*
import org.junit.Test

class ConfirmedPeopleTest {
    private val size = PersonSegmenter.SIZE
    private var time = 1_000L
    private val people = ConfirmedPeople { time }
    private val face = FaceMark(.25f, .2f, .1f, .15f, null)
    private val person: (Int, Int) -> Boolean = { u, v -> u in 30 until 90 && v >= 35 }
    private val chair: (Int, Int) -> Boolean = { u, v -> u in 140 until 180 && v >= 120 }

    private fun look(faces: List<FaceMark>, light: (Int) -> Float = { 80f }, shape: (Int, Int) -> Boolean): IntArray {
        time += 100
        return IntArray(size * size) { if (shape(it % size, it / size)) 250 else 0 }.also { people.keep(it, faces, light) }
    }
    private fun IntArray.at(u: Int, v: Int) = this[v * PersonSegmenter.SIZE + u]
    private val both: (Int, Int) -> Boolean = { u, v -> person(u, v) || chair(u, v) }

    @Test fun `without a face a thing in the room is never shown`() {
        repeat(5) { assertTrue(look(emptyList(), shape = chair).all { it == 0 }) }
    }

    @Test fun `next to a person a thing in the room stays hidden`() {
        val seen = look(listOf(face), shape = both)
        assertEquals(250, seen.at(60, 100)); assertEquals(0, seen.at(160, 150))
    }

    @Test fun `a head that a microphone separates from the body keeps the body`() {
        val seen = look(listOf(face), shape = { u, v -> person(u, v) && v !in 78 until 88 })
        assertEquals(250, seen.at(60, 50)); assertEquals(250, seen.at(60, 110))
    }

    @Test fun `someone who turns around stays while they move`() {
        look(listOf(face), shape = person)
        repeat(400) { n -> val seen = look(emptyList(), { if ((it % size + n / 5) % 32 < 16) 60f else 90f }, person); assertEquals("$n", 250, seen.at(60, 100)) }
    }

    @Test fun `what stays still after the person left is hidden, also when the light changes`() {
        look(listOf(face), shape = { u, v -> person(u, v) || u in 88 until 180 && v >= 120 })
        var last = IntArray(0)
        repeat(110) { n -> last = look(emptyList(), { 60f + n / 2 }, chair) }
        assertTrue(last.all { it == 0 })
    }

    @Test fun `the soft outline of a person is kept`() {
        time += 100
        val certainty = IntArray(size * size) { val u = it % size; if (u in 30 until 90) 250 else if (u == 90 || u == 150) 90 else 0 }
        people.keep(certainty, listOf(face)) { 80f }
        assertEquals(90, certainty.at(90, 100)); assertEquals(0, certainty.at(150, 100))
    }
}
