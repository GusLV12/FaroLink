package com.farolink.desktop

import kotlin.math.abs

/**
 * The model is just as sure about a small piece of the room between an arm and the head as about the person around it.
 * This remembers, only in memory, the colour that each cell had while it showed the room: a small piece that looks the
 * same again, unlike what surrounds it, is the room. Works on the upright image; not thread-safe.
 */
internal class RoomGaps {
    /** Average colour of each cell of the upright image, from 0 to 255: the caller fills it. */
    val colour = Array(3) { FloatArray(CELLS) }
    private val room = Array(3) { FloatArray(CELLS) }
    private val known = BooleanArray(CELLS)
    private val same = BooleanArray(CELLS)
    /** Where the last image showed someone or something in front of the room that was seen there. */
    val changed = BooleanArray(CELLS)
    private val queue = IntArray(CELLS)
    /** A colour that may be the room, and for how many images in a row the model has said so. */
    private val seen = Array(3) { FloatArray(CELLS) }
    private val images = IntArray(CELLS)

    fun forget() { known.fill(false); images.fill(0) }

    /**
     * Learns the room from the answer of the model itself, before anyone who has not shown their face is taken out of it.
     * The model may lose an arm for a moment, so a new colour only counts after some images, and more of them to replace another.
     */
    fun learn(certainty: IntArray) {
        var places = 0; var different = 0
        for (i in 0 until CELLS) if (certainty[i] <= ROOM && known[i]) { places++; if (difference(colour, i, room, i) >= SAME) different++ }
        // The camera moved or the light changed: what is remembered is no longer there.
        val outdated = different > places * .25f
        for (i in 0 until CELLS) changed[i] = !outdated && known[i] && certainty[i] >= LIKELY && difference(colour, i, room, i) >= DIFFERENT
        val replace = if (outdated) FIRST else OTHER
        for (i in 0 until CELLS) {
            if (certainty[i] > ROOM) { images[i] = 0; continue }
            // The light changes little by little.
            if (known[i] && difference(colour, i, room, i) < SAME) { images[i] = 0; for (c in 0 until 3) room[c][i] = colour[c][i]; continue }
            if (images[i] > 0 && difference(colour, i, seen, i) >= SAME) images[i] = 0
            for (c in 0 until 3) seen[c][i] = colour[c][i]
            if (++images[i] < if (known[i]) replace else FIRST) continue
            for (c in 0 until 3) room[c][i] = colour[c][i]
            known[i] = true; images[i] = 0
        }
    }

    /** Clears from [certainty] the small pieces that show the room. Nothing is cleared inside [faces]. */
    fun clear(certainty: IntArray, faces: List<FaceMark>) {
        for (i in 0 until CELLS) same[i] = known[i] && certainty[i] >= LIKELY && difference(colour, i, room, i) < SAME
        for (start in 0 until CELLS) {
            if (!same[start]) continue
            val count = collect(start)
            if (count in SMALLEST..LARGEST && stands(certainty, count) && nearRoom(certainty, count) && faces.none { inside(it, count) }) for (place in 0 until count) certainty[queue[place]] = 0
        }
    }

    private fun collect(start: Int): Int {
        var count = 0; var place = 0
        queue[count++] = start; same[start] = false
        while (place < count) {
            val i = queue[place++]
            for (side in 0 until 4) { val near = step(i, side, 1); if (near >= 0 && same[near]) { same[near] = false; queue[count++] = near } }
        }
        return count
    }

    /** Whether the person around the piece has clearly other colours. If not, it is part of clothes or hair that look like the room. */
    private fun stands(certainty: IntArray, count: Int): Boolean {
        var edge = 0; var clear = 0
        for (place in 0 until count) for (side in 0 until 4) {
            val i = queue[place]; val next = step(i, side, 1)
            if (next < 0 || certainty[next] < LIKELY || known[next] && difference(colour, next, room, next) < SAME) continue
            // The first cell outside mixes both colours.
            val beyond = step(i, side, 2)
            if (beyond < 0 || certainty[beyond] < LIKELY) continue
            edge++
            if (difference(colour, i, colour, beyond) >= CONTRAST) clear++
        }
        return clear >= edge * .6f
    }

    /** A print on the clothes may have the colour of the wall too, but an arm is never this wide. */
    private fun nearRoom(certainty: IntArray, count: Int): Boolean {
        for (place in 0 until count) for (side in 0 until 4) for (distance in 1..REACH) { val near = step(queue[place], side, distance); if (near < 0) break; if (certainty[near] <= ROOM) return true }
        return false
    }

    private fun inside(face: FaceMark, count: Int): Boolean {
        var x = 0f; var y = 0f
        for (place in 0 until count) { x += queue[place] % N + .5f; y += queue[place] / N + .5f }
        // The corners of the frame around a face are not the face.
        val across = (x / count / N - face.left - face.width / 2) / (face.width / 2); val down = (y / count / N - face.top - face.height / 2) / (face.height / 2)
        return across * across + down * down < 1
    }

    private fun step(i: Int, side: Int, distance: Int): Int {
        val u = i % N + (if (side == 0) -distance else if (side == 1) distance else 0); val v = i / N + (if (side == 2) -distance else if (side == 3) distance else 0)
        return if (u in 0 until N && v in 0 until N) v * N + u else -1
    }

    private fun difference(a: Array<FloatArray>, i: Int, b: Array<FloatArray>, j: Int) = maxOf(abs(a[0][i] - b[0][j]), abs(a[1][i] - b[1][j]), abs(a[2][i] - b[2][j]))

    private companion object {
        const val N = PersonSegmenter.SIZE
        const val CELLS = N * N
        const val LIKELY = 128
        const val ROOM = 40
        const val SMALLEST = 3
        /** Half a second and three seconds of video. */
        const val FIRST = 15
        const val OTHER = 90
        /** Larger pieces are clothes with the colour of the wall. */
        const val LARGEST = 900
        const val SAME = 14f
        const val DIFFERENT = 20f
        const val CONTRAST = 15f
        const val REACH = 20
    }
}
