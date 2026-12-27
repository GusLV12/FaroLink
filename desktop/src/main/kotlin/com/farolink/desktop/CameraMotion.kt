package com.farolink.desktop

import kotlin.math.abs

/**
 * Notices that the camera points somewhere else, because then the place where a person was shows the room. The person
 * moves too, so only what the model takes for the room tells. A face found in an older image does not count for the
 * new scene unless the same face is still there. Works on the upright image; not thread-safe.
 */
internal class CameraMotion(private val clock: () -> Long = { System.nanoTime() / 1_000_000 }) {
    /** The average colour of each block, and which blocks only showed the room. */
    private class Scene(val time: Long, val colour: Array<FloatArray>, val room: BooleanArray)
    private class Seen(val face: FaceMark, val patch: FloatArray, val counts: Boolean)

    private val scenes = ArrayDeque<Scene>()
    private var movedAt: Long? = null
    private var different = 0
    private var list: List<FaceMark>? = null
    private var seen = emptyList<Seen>()

    fun forget() { scenes.clear(); movedAt = null; different = 0; list = null; seen = emptyList() }

    /** Whether the camera moved since one of the last images. [colour] has the three channels of each cell and [certainty] is the answer of the model. */
    fun moved(colour: Array<FloatArray>, certainty: IntArray): Boolean {
        val time = clock()
        val now = scene(time, colour, certainty)
        while (scenes.isNotEmpty() && time - scenes.first().time > REMEMBER) scenes.removeFirst()
        // Someone who comes close quickly may look like this in a single image.
        if (scenes.any { differs(it, now) }) different++ else different = 0
        val moved = different >= 2
        if (moved) { scenes.clear(); movedAt = time; different = 0 }
        if (different == 1) return false
        if (scenes.isEmpty() || time - scenes.last().time >= EVERY) scenes.addLast(now)
        return moved
    }

    /** The faces of the newest look that still tell where somebody is. Call it after [moved]. */
    fun trusted(faces: List<FaceMark>, colour: Array<FloatArray>): List<FaceMark> {
        val settled = movedAt.let { it == null || clock() - it > SETTLED }
        if (faces !== list) {
            val before = seen
            // The look may have started before the camera moved. Then a face only counts if the look before found the same one.
            seen = faces.map { face -> val patch = patch(face, colour); Seen(face, patch, settled || before.any { near(it.face, face) && alike(it.patch, patch) }) }
            list = faces
        }
        return seen.filter { it.counts && (settled || alike(it.patch, patch(it.face, colour))) }.map { it.face }
    }

    private fun scene(time: Long, colour: Array<FloatArray>, certainty: IntArray): Scene {
        val average = Array(3) { FloatArray(BLOCKS * BLOCKS) }; val cells = IntArray(BLOCKS * BLOCKS)
        for (i in 0 until N * N) {
            val block = i / N / SIDE * BLOCKS + i % N / SIDE
            for (c in 0 until 3) average[c][block] += colour[c][i] / (SIDE * SIDE)
            if (certainty[i] <= ROOM) cells[block]++
        }
        return Scene(time, average, BooleanArray(cells.size) { cells[it] >= SIDE * SIDE * 3 / 4 })
    }

    private fun differs(before: Scene, now: Scene): Boolean {
        val blocks = now.room.indices.filter { now.room[it] && before.room[it] }
        if (blocks.size < FEWEST) return false
        // A lamp or the camera adapting to the light changes everything by the same factor.
        val gain = FloatArray(3) { c -> blocks.map { (now.colour[c][it] + 8) / (before.colour[c][it] + 8) }.sorted()[blocks.size / 2] }
        return blocks.count { block -> (0 until 3).any { c -> abs(now.colour[c][block] + 8 - (before.colour[c][block] + 8) * gain[c]) >= CHANGE } } >= blocks.size * .6f
    }

    /** Average colours of the nine parts of a face. */
    private fun patch(face: FaceMark, colour: Array<FloatArray>): FloatArray {
        val sums = FloatArray(27); val counts = IntArray(9)
        val left = (face.left * N).toInt(); val top = (face.top * N).toInt(); val width = maxOf(3, (face.width * N).toInt()); val height = maxOf(3, (face.height * N).toInt())
        for (v in maxOf(0, top) until minOf(N, top + height)) for (u in maxOf(0, left) until minOf(N, left + width)) {
            val part = (v - top) * 3 / height * 3 + (u - left) * 3 / width
            counts[part]++; for (c in 0 until 3) sums[part * 3 + c] += colour[c][v * N + u]
        }
        return FloatArray(27) { if (counts[it / 3] == 0) 0f else sums[it] / counts[it / 3] }
    }

    private fun alike(a: FloatArray, b: FloatArray) = a.indices.sumOf { abs(a[it] - b[it]).toDouble() } / a.size < ALIKE

    private fun near(a: FaceMark, b: FaceMark) = abs(a.left + a.width / 2 - b.left - b.width / 2) < a.width / 2 && abs(a.top + a.height / 2 - b.top - b.height / 2) < a.height / 2

    private companion object {
        const val N = PersonSegmenter.SIZE
        const val SIDE = 8
        const val BLOCKS = N / SIDE
        const val ROOM = 40
        /** With less of the room in sight than this nothing can be told. */
        const val FEWEST = 60
        const val CHANGE = 10f
        const val ALIKE = 22.0
        const val EVERY = 100L
        const val REMEMBER = 1_500L
        /** Longer than it takes to look for faces. */
        const val SETTLED = 400L
    }
}
