package com.farolink.desktop

import kotlin.math.abs

/**
 * The model that separates the person is just as sure about a chair or a bag in a dark room. While faces are looked for,
 * a shape only counts as a person once a face was seen in it. Someone who turns around stays for as long as they move;
 * what has stood still for [STILL_MILLIS] without a face is the room again. A hand close to the camera is a shape of its own,
 * without a face: something that just came in front of the known room counts while somebody is there. Works on the upright image; not thread-safe.
 */
internal class ConfirmedPeople(private val clock: () -> Long = { System.nanoTime() / 1_000_000 }) {
    /** Until when each cell belongs to someone, or 0. */
    private var until = LongArray(CELLS)
    private var next = LongArray(CELLS)
    private val part = IntArray(CELLS)
    private val queue = IntArray(CELLS)
    private val blocks = IntArray(BLOCKS * BLOCKS)
    private val before = FloatArray(BLOCKS * BLOCKS)
    private val now = FloatArray(BLOCKS * BLOCKS)
    private var comparedAt: Long? = null
    /** For how many images in a row each cell has shown something in front of the room. */
    private val age = IntArray(CELLS)
    private val arrived = ArrayList<Int>()
    /** Whether the last image was left without anyone. */
    var nobody = false; private set

    fun forget() { until.fill(0); age.fill(0); comparedAt = null; nobody = false }

    /** The camera points somewhere else: only a face counts now. */
    fun elsewhere() { until.fill(0); age.fill(0) }

    /** Clears from [certainty] whatever nobody confirms. [light] gives the brightness of each cell, from 0 to 255, and [changed] tells where the room is known to look different. */
    fun keep(certainty: IntArray, faces: List<FaceMark>, light: (Int) -> Float, changed: BooleanArray? = null) {
        val time = clock()
        val moved = movement(time, light)
        part.fill(0); next.fill(0); arrived.clear()
        for (i in 0 until CELLS) age[i] = if (changed != null && changed[i]) age[i] + 1 else 0
        var parts = 0
        for (start in 0 until CELLS) {
            if (part[start] != 0 || certainty[start] < LIKELY) continue
            parts++
            val count = collect(certainty, start, parts)
            var end = 0L; var face = false
            blocks.fill(0)
            for (place in 0 until count) {
                val i = queue[place]
                if (until[i] > end) end = until[i]
                if (!face && faces.any { inBody(it, i % N, i / N) }) face = true
                blocks[i / N / SIDE * BLOCKS + i % N / SIDE]++
            }
            // The edge of a still thing changes when somebody passes behind it, so only blocks inside the shape tell.
            if (face || end > time && moved != null && blocks.indices.count { blocks[it] == SIDE * SIDE && moved[it] } >= MOVING) end = time + STILL_MILLIS
            if (end > time) for (place in 0 until count) next[queue[place]] = end
            else if (count <= HAND && (0 until count).count { age[queue[it]] > 0 } >= count * .6f && (0 until count).count { age[queue[it]] in 1..FRESH } >= maxOf(FEWEST, count / 10)) arrived += parts
        }
        if (arrived.isNotEmpty() && next.any { it > 0 }) for (i in 0 until CELLS) if (part[i] in arrived) next[i] = time + STILL_MILLIS
        val old = until; until = next; next = old
        nobody = until.all { it == 0L }
        spread(certainty)
    }

    /** Leaves in [queue] the shape around [start], together with pieces that only a narrow gap separates from it. */
    private fun collect(certainty: IntArray, start: Int, name: Int): Int {
        var count = 0; var place = 0
        queue[count++] = start; part[start] = name
        while (place < count) {
            val i = queue[place++]; val u = i % N; val v = i / N
            for (step in 1..GAP) for (side in 0 until 4) {
                val x = if (side == 0) u - step else if (side == 1) u + step else u; val y = if (side == 2) v - step else if (side == 3) v + step else v
                if (x < 0 || y < 0 || x >= N || y >= N) continue
                val near = y * N + x
                if (part[near] == 0 && certainty[near] >= LIKELY) { part[near] = name; queue[count++] = near }
            }
        }
        return count
    }

    /** From above the hair down to the chest: a desk or a microphone may separate the head from the rest. */
    private fun inBody(face: FaceMark, u: Int, v: Int): Boolean {
        val x = (u + .5f) / N; val y = (v + .5f) / N
        return abs(x - face.left - face.width / 2) <= face.width && y >= face.top - face.height / 2 && y <= face.top + face.height * 3
    }

    /** Which blocks changed since a second ago, or null when it is not time to compare. A change of the whole image is only the camera adapting to the light. */
    private fun movement(time: Long, light: (Int) -> Float): BooleanArray? {
        val last = comparedAt
        if (last != null && time - last < COMPARE_MILLIS) return null
        now.fill(0f)
        for (i in 0 until CELLS) now[i / N / SIDE * BLOCKS + i % N / SIDE] += light(i) / (SIDE * SIDE)
        val differences = FloatArray(now.size) { now[it] - before[it] }
        now.copyInto(before); comparedAt = time
        if (last == null) return null
        val shift = differences.sortedArray()[differences.size / 2]
        return BooleanArray(now.size) { abs(differences[it] - shift) >= CHANGE }
    }

    /** Clears the cells far from everyone, and keeps the soft ones along the outline. */
    private fun spread(certainty: IntArray) {
        var count = 0
        for (i in 0 until CELLS) { val kept = until[i] > 0; part[i] = if (kept) 1 else 0; if (kept) queue[count++] = i }
        var place = 0
        while (place < count) {
            val i = queue[place++]
            if (part[i] > GAP) continue
            for (side in 0 until 4) {
                val near = when (side) { 0 -> if (i % N > 0) i - 1 else -1; 1 -> if (i % N < N - 1) i + 1 else -1; 2 -> i - N; else -> i + N }
                // Another shape close by is not an outline.
                if (near in 0 until CELLS && part[near] == 0 && certainty[near] < LIKELY) { part[near] = part[i] + 1; queue[count++] = near }
            }
        }
        for (i in 0 until CELLS) if (part[i] == 0) certainty[i] = 0
    }

    companion object {
        const val STILL_MILLIS = 10_000L
        private const val N = PersonSegmenter.SIZE
        private const val CELLS = N * N
        private const val LIKELY = 128
        private const val GAP = 4
        private const val SIDE = 8
        private const val BLOCKS = N / SIDE
        private const val COMPARE_MILLIS = 1_000L
        private const val CHANGE = 4f
        private const val MOVING = 2
        /** A larger shape is somebody else. */
        private const val HAND = CELLS / 5
        private const val FRESH = 30
        private const val FEWEST = 12
    }
}
