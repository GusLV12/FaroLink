package com.farolink.desktop

import java.util.concurrent.Callable
import java.util.concurrent.ExecutorService

/**
 * Moves the outline of a coarse mask to where the colours of the image change. For each cell of a [side] x [side] grid it
 * finds which mix of red, green and blue tells the person from the room nearby (a guided filter), so that every pixel can
 * be decided by its own colour. Where the colours do not tell them apart, the mask stays as it was. Not thread-safe;
 * [helper] only makes it end sooner.
 */
internal class EdgeRefiner(private val side: Int, private val helper: ExecutorService? = null) {
    private val cells = side * side
    /** Average colour of each cell, from 0 to 255: the caller fills it. */
    val guide = Array(3) { FloatArray(cells) }
    /** Certainty of a pixel, from 0 to 255: its colours times the first three, plus the fourth. */
    val factors = Array(4) { FloatArray(cells) }

    private val answer = FloatArray(cells)
    private val colour = Array(3) { FloatArray(cells) }
    private val mean = FloatArray(cells)
    private val square = FloatArray(cells)
    private val shared = Array(3) { FloatArray(cells) }
    private val spread = Array(6) { FloatArray(cells) }
    /** Room for each of the averages that are taken at the same time. */
    private class Work(cells: Int) { val product = FloatArray(cells); val passed = FloatArray(cells) }
    private val works = Array(PARTS) { Work(cells) }

    /** [person] is the answer of the model; [smooth] is what stays where the colours do not help. */
    fun refine(person: IntArray, smooth: IntArray) {
        for (i in 0 until cells) answer[i] = person[i].toFloat()
        share(14) { place, work -> when {
            place == 0 -> average(answer, mean, work)
            place == 1 -> multiply(answer, answer, square, work)
            place < 5 -> average(guide[place - 2], colour[place - 2], work)
            place < 8 -> multiply(guide[place - 5], answer, shared[place - 5], work)
            else -> PAIRS[place - 8].let { multiply(guide[it.first], guide[it.second], spread[place - 8], work) }
        } }
        for (i in 0 until cells) solve(i, smooth[i].toFloat())
        share(4) { place, work -> factors[place].copyInto(work.product); average(work.product, factors[place], work) }
    }

    private fun share(count: Int, action: (Int, Work) -> Unit) {
        fun part(first: Int) { for (place in first until count step PARTS) action(place, works[first]) }
        if (helper == null) { for (first in 0 until PARTS) part(first); return }
        val others = (1 until PARTS).map { helper.submit(Callable { part(it) }) }
        part(0)
        others.forEach { it.get() }
    }

    private fun solve(i: Int, smooth: Float) {
        val p = mean[i]; val change = square[i] - p * p
        // The same answer all around: nothing to decide here.
        if (change < 1f) { for (c in 0 until 3) factors[c][i] = 0f; factors[3][i] = smooth; return }
        val r = colour[0][i]; val g = colour[1][i]; val b = colour[2][i]
        val rr = spread[0][i] - r * r + NOISE; val rg = spread[1][i] - r * g; val rb = spread[2][i] - r * b
        val gg = spread[3][i] - g * g + NOISE; val gb = spread[4][i] - g * b; val bb = spread[5][i] - b * b + NOISE
        val x = shared[0][i] - r * p; val y = shared[1][i] - g * p; val z = shared[2][i] - b * p
        val a = gg * bb - gb * gb; val d = rb * gb - rg * bb; val e = rg * gb - rb * gg
        val size = rr * a + rg * d + rb * e
        if (size <= 0f) { for (c in 0 until 3) factors[c][i] = 0f; factors[3][i] = smooth; return }
        val u = (a * x + d * y + e * z) / size
        val v = (d * x + (rr * bb - rb * rb) * y + (rb * rg - rr * gb) * z) / size
        val w = (e * x + (rb * rg - rr * gb) * y + (rr * gg - rg * rg) * z) / size
        // How much of the answer the colours explain, from 0 to 1.
        val trust = ((u * x + v * y + w * z) / change).coerceIn(0f, 1f)
        factors[0][i] = u * trust; factors[1][i] = v * trust; factors[2][i] = w * trust
        factors[3][i] = (p - u * r - v * g - w * b) * trust + smooth * (1 - trust)
    }

    private fun multiply(a: FloatArray, b: FloatArray, target: FloatArray, work: Work) { for (i in 0 until cells) work.product[i] = a[i] * b[i]; average(work.product, target, work) }

    /** Averages 2 * [REACH] + 1 cells in both directions, repeating the edges. Whole rows are added at once, which the processor does faster. */
    private fun average(source: FloatArray, target: FloatArray, work: Work) {
        val passed = work.passed
        val last = side - 1; val part = 1f / (2 * REACH + 1)
        for (row in 0 until side) {
            val start = row * side
            var sum = 0f
            for (d in -REACH..REACH) sum += source[start + d.coerceIn(0, last)]
            for (i in 0 until side) {
                passed[start + i] = sum * part
                sum += source[start + minOf(last, i + REACH + 1)] - source[start + maxOf(0, i - REACH)]
            }
        }
        for (row in 0 until side) {
            val start = row * side
            for (i in 0 until side) target[start + i] = 0f
            for (d in -REACH..REACH) { val from = (row + d).coerceIn(0, last) * side; for (i in 0 until side) target[start + i] += passed[from + i] * part }
        }
    }

    private companion object {
        const val REACH = 3
        const val PARTS = 3
        /** Differences of colour as small as the noise of the camera are not an outline. */
        const val NOISE = 60f
        val PAIRS = listOf(0 to 0, 0 to 1, 0 to 2, 1 to 1, 1 to 2, 2 to 2)
    }
}
