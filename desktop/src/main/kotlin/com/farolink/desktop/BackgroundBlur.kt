package com.farolink.desktop

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

/** Tells the person from the background in an upright [SIZE] x [SIZE] image. */
interface PersonSegmenter : AutoCloseable {
    /** [image] holds the red, green and blue planes from -1 to 1. Fills [person] with 0 (background) to 255 (person). May be asked twice at the same time. */
    fun segment(image: FloatBuffer, person: IntArray)
    companion object { const val SIZE = 192 }
}

/**
 * Blurs everything except the person, or puts [picture] in its place. Frames keep the format of the decoder: width and height as big-endian integers,
 * then RGBA pixels as the sensor delivers them, before the rotation. Not thread-safe.
 */
internal class BackgroundBlur(private val picture: BackgroundPicture? = null, private val views: (Int, Int) -> List<View> = ::views) : AutoCloseable {
    var strength = BlurStrength.NORMAL
    /** One for each view, since the model is asked about all of them at the same time. */
    private val images = Array(VIEWS) { planes() }
    private val answers = Array(VIEWS) { IntArray(CELLS) }
    private val answer = IntArray(CELLS)
    private val upright = IntArray(CELLS)
    private val agreed = IntArray(CELLS)
    private val far = IntArray(CELLS)
    private val joined = BooleanArray(CELLS)
    private val queue = IntArray(CELLS)
    /** How sure the model is that each cell of the sensor image shows the person, from 0 to 255. */
    private val person = IntArray(CELLS)
    private val mask = IntArray(CELLS)
    private val sums = IntArray(CELLS)
    private val people = ConfirmedPeople()
    private val gaps = RoomGaps()
    private val motion = CameraMotion()
    /** Whether faces were looked for and nobody was confirmed, so that the last image shows no one. */
    val nobody get() = people.nobody
    /** Whether the last image missed a large part of the person. It ends later than it starts, so that part does not blink. */
    private var close = false
    /** Whether the view from further away added something the last time, and how many images ago that was. */
    private var farHelps = false
    private var farAge = 0
    private var count = 0
    /** The colours of the image that the mirrored view was last asked about, to know where that answer still holds. */
    private val mirrored = Array(3) { FloatArray(CELLS) }
    /** The same for the view from further away. */
    private val distant = Array(3) { FloatArray(CELLS) }
    /** The last answer of the model, before anybody was confirmed. */
    private val raw = IntArray(CELLS)
    private var idle = 0
    /** The size and rotation of the frame that [person] belongs to, or null when there is nothing to compare the next one with. */
    private var steadyFor: Triple<Int, Int, Int>? = null
    /** [picture] as the last frame needed it: its size and rotation hardly ever change. */
    private var filled = ByteArray(0)
    private var filledFor = Triple(0, 0, 0)
    /** The same with four bytes for each pixel, as it is handed out while nobody is shown. */
    private var plain = ByteArray(0)
    private val helper = Executors.newFixedThreadPool(HELPERS) { Thread(it, "farolink-background-rows").apply { isDaemon = true } }
    private val refiner = EdgeRefiner(N, helper)

    /** [faces] are those of the newest look at the image, or null when nobody looks for them; then only the model decides. */
    fun apply(frame: ByteArray, rotation: Int, segmenter: PersonSegmenter, faces: List<FaceMark>? = null): ByteArray {
        val size = FrameSize.of(frame)
        val turned = rotation == 90 || rotation == 270
        val width = if (turned) size.height else size.width; val height = if (turned) size.width else size.height
        val views = views(width, height)
        val kind = Triple(size.width, size.height, rotation)
        guide(frame, size)
        for (v in 0 until N) for (u in 0 until N) { val cell = sensorCell(u, v, rotation); for (c in 0 until 3) gaps.colour[c][v * N + u] = refiner.guide[c][cell] }
        // Until a face is seen nobody is shown, whatever the model says: it is only asked now and then, to learn the room.
        val alone = steadyFor == kind && faces != null && faces.isEmpty() && people.nobody
        idle = if (alone) idle + 1 else 0
        if (alone && idle % IDLE_EVERY != 0) {
            if (motion.moved(gaps.colour, raw)) people.elsewhere()
            clear(); return if (picture == null) compose(frame, size, rotation) else only(picture, frame, size, rotation)
        }
        val fresh = steadyFor != kind || idle > 0 || count == 0
        count = if (idle > 0) 0 else count + 1
        upright.fill(0); agreed.fill(255)
        // One view is asked about every image. The mirrored one and the one from further away take turns, and in between their last answer
        // counts. While something moves the last answer from further away would show the room.
        // At a normal distance that view adds nothing, so then it is only tried now and then.
        farAge++
        val even = count % 2 == 0
        val moving = farHelps && (0 until CELLS).count { changed(it, distant) } > MOVING
        val asked = views.indices.filter { place -> val view = views[place]
            if (view.fills) idle == 0 && (fresh || moving || !even && (farHelps || farAge >= FAR_EVERY)) else !view.mirror || fresh || even }
        if (asked.any { views[it].mirror }) for (c in 0 until 3) gaps.colour[c].copyInto(mirrored[c])
        if (asked.any { views[it].fills }) for (c in 0 until 3) gaps.colour[c].copyInto(distant[c])
        fun ask(place: Int) { val index = asked[place]; look(frame, size, rotation, width, height, views[index], images[index]); segmenter.segment(images[index], answers[index]) }
        // The model can answer several questions at the same time, so the others hardly delay the image.
        val others = (1 until asked.size).map { helper.submit(Callable { ask(it) }) }
        var problem: Throwable? = null
        try { ask(0) } catch (e: Throwable) { problem = e }
        // The other questions use the frame and the model: they must end before either is released.
        for (other in others) try { other.get() } catch (e: ExecutionException) { if (problem == null) problem = e.cause ?: e }
        problem?.let { throw it }
        // Mistakes about the room rarely repeat in two views of the same thing, so their average leaves most of them out.
        // Where something moved since the mirrored view was asked, only the other one knows.
        for ((place, view) in views.withIndex()) if (!view.fills) { val old = view.mirror && place !in asked
            for (v in 0 until N) for (u in 0 until N) { val i = v * N + u
                if (old && changed(i, mirrored)) continue
                val seen = view.read(answers[place], (u + .5f) * width / N, (v + .5f) * height / N)
                if (view.mirror) upright[i] = (upright[i] + seen) / 2
                else if (seen > upright[i]) upright[i] = seen
                if (seen < agreed[i]) agreed[i] = seen
            } }
        if (views.count { !it.fills } > 1) dropLoose()
        for ((place, view) in views.withIndex()) if (view.fills && idle == 0 && (farHelps || place in asked)) { val helps = fillMissing(view, answers[place], width, height); if (place in asked) { farHelps = helps; farAge = 0 } }
        upright.copyInto(raw)
        if (steadyFor != kind) { gaps.forget(); motion.forget() }
        // The place where somebody was says nothing once the camera points somewhere else.
        if (motion.moved(gaps.colour, upright)) people.elsewhere()
        val current = faces?.let { motion.trusted(it, gaps.colour) }
        gaps.learn(upright)
        if (current == null) people.forget() else people.keep(upright, current, { val cell = sensorCell(it % N, it / N, rotation); (refiner.guide[0][cell] + refiner.guide[1][cell] + refiner.guide[2][cell]) / 3 }, gaps.changed)
        gaps.clear(upright, current.orEmpty())
        for (v in 0 until N) for (u in 0 until N) answer[sensorCell(u, v, rotation)] = upright[v * N + u]
        steady(kind)
        round()
        refiner.refine(person, mask)
        return compose(frame, size, rotation)
    }

    /**
     * The answer of the model trembles a little from one image to the next, and the outline with it. Small changes enter
     * slowly; a large one means that something moved and counts at once, so no part of the room stays uncovered.
     */
    private fun steady(kind: Triple<Int, Int, Int>) {
        if (steadyFor != kind) { answer.copyInto(person); steadyFor = kind; return }
        for (i in 0 until CELLS) {
            val change = answer[i] - person[i]
            val large = minOf(1f, change * change / (MOVED * MOVED))
            person[i] = (person[i] + change * (STEADY + (1 - STEADY) * large)).roundToInt()
        }
    }

    /** Leaves the average colour of each cell of the sensor image, from nine points, for [refiner]. */
    private fun guide(frame: ByteArray, size: FrameSize) {
        val columns = IntArray(3 * N) { (2 * it + 1) * size.width / (6 * N) }; val rows = IntArray(3 * N) { (2 * it + 1) * size.height / (6 * N) }
        for (v in 0 until N) for (u in 0 until N) {
            var red = 0; var green = 0; var blue = 0
            for (j in 0 until 3) { val line = rows[3 * v + j] * size.width; for (i in 0 until 3) {
                val pixel = HEADER + (line + columns[3 * u + i]) * 4
                red += frame[pixel].toInt() and 255; green += frame[pixel + 1].toInt() and 255; blue += frame[pixel + 2].toInt() and 255
            } }
            val cell = v * N + u
            refiner.guide[0][cell] = red / 9f; refiner.guide[1][cell] = green / 9f; refiner.guide[2][cell] = blue / 9f
        }
    }

    /**
     * The model answers in blocks, which would show as stairs along the person. Leaves in [mask] the average of each cell
     * and its neighbours. A cell of the room next to a straight edge stays below [EDGE], so the outline does not grow.
     */
    private fun round() {
        person.copyInto(mask)
        repeat(2) { pass ->
            val step = if (pass == 0) 1 else N
            val source = if (pass == 0) mask else sums; val target = if (pass == 0) sums else mask
            for (line in 0 until N) {
                val start = if (pass == 0) line * N else line
                for (i in 0 until N) {
                    fun at(place: Int) = source[start + place.coerceIn(0, N - 1) * step]
                    target[start + i * step] = (at(i - 2) + 4 * at(i - 1) + 6 * at(i) + 4 * at(i + 1) + at(i + 2) + 8) shr 4
                }
            }
        }
    }

    /**
     * Two views also add up their mistakes, such as a pattern on the wall taken for clothes. Keeps only what is joined to
     * a part that both recognize.
     */
    private fun dropLoose() {
        var count = 0
        for (i in 0 until CELLS) if (agreed[i] >= 128) { joined[i] = true; queue[count++] = i } else joined[i] = false
        var next = 0
        while (next < count) {
            val i = queue[next++]; val u = i % N
            for (step in 0 until 4) {
                val near = when (step) { 0 -> if (u > 0) i - 1 else -1; 1 -> if (u < N - 1) i + 1 else -1; 2 -> i - N; else -> i + N }
                if (near in 0 until CELLS && !joined[near] && solid(upright[near]) > 0) { joined[near] = true; queue[count++] = near }
            }
        }
        for (i in 0 until CELLS) if (!joined[i]) upright[i] = 0
    }

    /**
     * Someone close to the camera fills the image and the model stops seeing the shoulders or the whole body. Seen from
     * further away it finds them, with a coarser outline: [far] only counts around the parts that are clearly missing.
     * A small part may be a wall with the colour of the clothes, so there the first answer must have doubted. Returns whether it added something.
     */
    private fun fillMissing(view: View, farAnswer: IntArray, width: Int, height: Int): Boolean {
        for (v in 0 until N) for (u in 0 until N) far[v * N + u] = view.read(farAnswer, (u + .5f) * width / N, (v + .5f) * height / N)
        joined.fill(false)
        var count = 0
        for (v in 0 until N) for (u in 0 until N) {
            val i = v * N + u
            if (far[i] < LIKELY || upright[i] >= FOUND) continue
            // The outline of the coarser answer reaches a little further, so its last cells do not start anything.
            var sure = true
            for (d in 1..MARGIN) if (far[v * N + maxOf(0, u - d)] < LIKELY || far[v * N + minOf(N - 1, u + d)] < LIKELY || far[maxOf(0, v - d) * N + u] < LIKELY || far[minOf(N - 1, v + d) * N + u] < LIKELY) { sure = false; break }
            if (!sure) continue
            queue[count++] = i
        }
        close = count >= if (close) CLOSE / 2 else CLOSE
        for (place in 0 until count) {
            val i = queue[place]; val u = i % N; val v = i / N
            if (!close) { if (upright[i] >= DOUBT) joined[i] = true; continue }
            for (y in maxOf(0, v - AROUND)..minOf(N - 1, v + AROUND)) joined.fill(true, y * N + maxOf(0, u - AROUND), y * N + minOf(N - 1, u + AROUND) + 1)
        }
        var added = close
        for (i in 0 until CELLS) if (joined[i] && far[i] > upright[i]) { upright[i] = far[i]; added = true }
        return added
    }

    /**
     * Copies one view of the upright image for the model, repeating the edges where the view is larger than the image.
     * Averages four points per cell: a single one turns fine patterns into shapes that are not there.
     */
    private fun look(frame: ByteArray, size: FrameSize, rotation: Int, width: Int, height: Int, view: View, image: FloatBuffer) {
        val columns = IntArray(2 * N) { floor(view.left + (it + .5f) * view.width / (2 * N)).toInt().coerceIn(0, width - 1) }
        val rows = IntArray(2 * N) { floor(view.top + (it + .5f) * view.height / (2 * N)).toInt().coerceIn(0, height - 1) }
        for (v in 0 until N) for (u in 0 until N) {
            var red = 0; var green = 0; var blue = 0
            for (point in 0 until 4) {
                val x = columns[2 * u + (point and 1)]; val y = rows[2 * v + (point shr 1)]
                val sensorX: Int; val sensorY: Int
                when (rotation) {
                    90 -> { sensorX = y; sensorY = size.height - 1 - x }
                    180 -> { sensorX = size.width - 1 - x; sensorY = size.height - 1 - y }
                    270 -> { sensorX = size.width - 1 - y; sensorY = x }
                    else -> { sensorX = x; sensorY = y }
                }
                val pixel = HEADER + (sensorY * size.width + sensorX) * 4
                red += frame[pixel].toInt() and 255; green += frame[pixel + 1].toInt() and 255; blue += frame[pixel + 2].toInt() and 255
            }
            val cell = v * N + if (view.mirror) N - 1 - u else u
            image.put(cell, red / 510f - 1f); image.put(CELLS + cell, green / 510f - 1f); image.put(2 * CELLS + cell, blue / 510f - 1f)
        }
        image.rewind()
    }

    /** Hides the whole image, for when nobody can tell where the person is. */
    fun hide(frame: ByteArray, rotation: Int = 0): ByteArray { clear(); steadyFor = null; close = false; return compose(frame, FrameSize.of(frame), rotation) }

    private fun changed(cell: Int, since: Array<FloatArray>) =
        abs(gaps.colour[0][cell] - since[0][cell]) + abs(gaps.colour[1][cell] - since[1][cell]) + abs(gaps.colour[2][cell] - since[2][cell]) > SAME

    private fun clear() { mask.fill(0); person.fill(0); for (factor in refiner.factors) factor.fill(0f) }

    override fun close() { helper.shutdown() }

    private fun compose(frame: ByteArray, size: FrameSize, rotation: Int): ByteArray {
        val shown = picture?.let { fill(it, size, rotation) }
        // When nothing is clearly the room, every cell counts: a blurred image is better than a black one.
        val limit = if (person.any { it <= ROOM }) ROOM else 255
        // Behind a picture the outline takes the colour of the person nearby, or the light of the room would surround them.
        val soft = if (shown == null) average(frame, size, strength.radius) { it <= limit } else average(frame, size, NEAR) { it >= SURE }
        val output = ByteArray(frame.size)
        frame.copyInto(output, 0, 0, HEADER)
        val parts = HELPERS + 1
        val others = (1 until parts).map { part -> helper.submit(Callable { rows(frame, output, size, soft, shown, size.height * part / parts, size.height * (part + 1) / parts) }) }
        rows(frame, output, size, soft, shown, 0, size.height / parts)
        try { others.forEach { it.get() } } catch (e: ExecutionException) { throw e.cause ?: e }
        return output
    }

    private fun fill(picture: BackgroundPicture, size: FrameSize, rotation: Int): ByteArray {
        val wanted = Triple(size.width, size.height, rotation)
        if (filledFor != wanted) { filled = picture.fill(size.width, size.height, rotation); filledFor = wanted; plain = ByteArray(0) }
        return filled
    }

    private fun only(picture: BackgroundPicture, frame: ByteArray, size: FrameSize, rotation: Int): ByteArray {
        val shown = fill(picture, size, rotation)
        if (plain.size != frame.size) plain = ByteArray(frame.size) { if (it < HEADER) frame[it] else if ((it - HEADER) % 4 == 3) -1 else shown[(it - HEADER) / 4 * 3 + (it - HEADER) % 4] }
        return plain.copyOf()
    }

    /** [any] is false when no cell counted, and then [rgb] is black. */
    private class Small(val width: Int, val height: Int, val rgb: IntArray, val any: Boolean)

    /**
     * Three box passes over a reduced image look like a wide Gaussian blur and cost far less than blurring every pixel.
     * Only the cells whose certainty passes [counts] are used: otherwise the colours of the clothes would spread over the room.
     */
    private inline fun average(frame: ByteArray, size: FrameSize, radius: Int, counts: (Int) -> Boolean): Small {
        val factor = maxOf(4, size.width / BLUR_WIDTH); val step = factor / 4
        val width = maxOf(1, size.width / factor); val height = maxOf(1, size.height / factor)
        var from = IntArray(width * height * 4); var to = IntArray(from.size)
        val average = LongArray(4)
        for (y in 0 until height) for (x in 0 until width) {
            var red = 0; var green = 0; var blue = 0
            for (j in 0 until 4) for (i in 0 until 4) {
                val pixel = HEADER + ((y * factor + j * step) * size.width + x * factor + i * step) * 4
                red += frame[pixel].toInt() and 255; green += frame[pixel + 1].toInt() and 255; blue += frame[pixel + 2].toInt() and 255
            }
            val place = (y * 2 + 1) * N / (2 * height) * N + (x * 2 + 1) * N / (2 * width)
            if (counts(person[place])) {
                val cell = (y * width + x) * 4
                // Kept as large sums: the extra precision hides steps in smooth areas.
                from[cell] = red * WEIGHT; from[cell + 1] = green * WEIGHT; from[cell + 2] = blue * WEIGHT; from[cell + 3] = WEIGHT
                average[0] += red.toLong(); average[1] += green.toLong(); average[2] += blue.toLong(); average[3]++
            }
        }
        repeat(3) {
            for (y in 0 until height) line(from, to, y * width * 4, 4, width, radius)
            for (x in 0 until width) line(to, from, x * 4, width * 4, height, radius)
        }
        val rgb = IntArray(width * height * 3)
        for (i in 0 until width * height) for (channel in 0 until 3) {
            val weight = from[i * 4 + 3]
            // Far from every cell that counts there is nothing to copy, so the average of all of them is used.
            rgb[i * 3 + channel] = if (weight >= WEIGHT / 64) (from[i * 4 + channel] + weight / 2) / weight else if (average[3] > 0) (average[channel] / average[3]).toInt() else 0
        }
        return Small(width, height, rgb, average[3] > 0)
    }

    /** Averages 2 * [radius] + 1 neighbours along one row or column, repeating the edges. */
    private fun line(from: IntArray, to: IntArray, start: Int, step: Int, count: Int, radius: Int) {
        for (channel in 0 until 4) {
            val first = start + channel; val last = count - 1
            var sum = 0
            for (d in -radius..radius) sum += from[first + d.coerceIn(0, last) * step]
            for (i in 0 until count) {
                to[first + i * step] = sum / (2 * radius + 1)
                sum += from[first + minOf(last, i + radius + 1) * step] - from[first + maxOf(0, i - radius) * step]
            }
        }
    }

    /** Position on a smaller grid of the centre of a pixel: the cell, and how far it is from the next one, up to 256. */
    private class Scale(pixels: Int, cells: Int) {
        val cell = IntArray(pixels); val next = IntArray(pixels); val part = IntArray(pixels)
        init {
            for (i in 0 until pixels) {
                val position = (((2L * i + 1) * cells * 128) / pixels - 128).toInt().coerceIn(0, (cells - 1) * 256)
                cell[i] = position shr 8; next[i] = minOf(cells - 1, cell[i] + 1); part[i] = position and 255
            }
        }
    }

    private fun rows(frame: ByteArray, output: ByteArray, size: FrameSize, soft: Small, shown: ByteArray?, first: Int, end: Int) {
        val maskX = Scale(size.width, N); val maskY = Scale(size.height, N)
        val softX = Scale(size.width, soft.width); val softY = Scale(size.height, soft.height)
        val likely = FloatArray(N); val factors = Array(4) { FloatArray(N) }; val kind = IntArray(N); val colours = IntArray(soft.width * 3)
        for (y in first until end) {
            // Mix the two nearest rows once; every pixel then only mixes columns.
            val maskPart = maskY.part[y] / 256f; val maskTop = maskY.cell[y] * N; val maskBottom = maskY.next[y] * N
            for (i in 0 until N) likely[i] = mask[maskTop + i] * (1 - maskPart) + mask[maskBottom + i] * maskPart
            for (c in 0 until 4) { val from = refiner.factors[c]; val to = factors[c]; for (i in 0 until N) to[i] = from[maskTop + i] * (1 - maskPart) + from[maskBottom + i] * maskPart }
            for (i in 0 until N) kind[i] = when {
                likely[i] + REVEAL <= EDGE -> ROOM_ONLY
                likely[i] - CUT >= EDGE && factors[3][i] >= EDGE + SOFT && abs(factors[0][i]) + abs(factors[1][i]) + abs(factors[2][i]) < .001f -> PERSON_ONLY
                else -> BOTH
            }
            val softPart = softY.part[y]; val softTop = softY.cell[y] * colours.size; val softBottom = softY.next[y] * colours.size
            for (i in colours.indices) colours[i] = soft.rgb[softTop + i] * (256 - softPart) + soft.rgb[softBottom + i] * softPart
            var pixel = HEADER + y * size.width * 4
            for (x in 0 until size.width) {
                val a = maskX.cell[x]; val b = maskX.next[x]
                val red = frame[pixel].toInt() and 255; val green = frame[pixel + 1].toInt() and 255; val blue = frame[pixel + 2].toInt() and 255
                val alpha = if (kind[a] != BOTH && kind[a] == kind[b]) (if (kind[a] == PERSON_ONLY) 255 else 0) else {
                    val part = maskX.part[x] / 256f; val rest = 1 - part
                    val certain = likely[a] * rest + likely[b] * part
                    val seen = red * (factors[0][a] * rest + factors[0][b] * part) + green * (factors[1][a] * rest + factors[1][b] * part) +
                        blue * (factors[2][a] * rest + factors[2][b] * part) + factors[3][a] * rest + factors[3][b] * part
                    solid(seen.coerceIn(certain - CUT, certain + REVEAL).toInt())
                }
                if (alpha == 255) { output[pixel] = red.toByte(); output[pixel + 1] = green.toByte(); output[pixel + 2] = blue.toByte() }
                else if (alpha == 0 && shown != null) System.arraycopy(shown, (y * size.width + x) * 3, output, pixel, 3)
                else {
                    val left = softX.cell[x] * 3; val right = softX.next[x] * 3; val mix = softX.part[x]
                    for (channel in 0 until 3) {
                        val near = (colours[left + channel] * (256 - mix) + colours[right + channel] * mix + HALF) shr 20
                        var own = if (channel == 0) red else if (channel == 1) green else blue
                        val behind = if (shown == null) near else {
                            if (soft.any) own = (own * alpha + near * (255 - alpha) + 127) / 255
                            shown[(y * size.width + x) * 3 + channel].toInt() and 255
                        }
                        output[pixel + channel] = ((own * alpha + behind * (255 - alpha) + 127) / 255).toByte()
                    }
                }
                output[pixel + 3] = -1
                pixel += 4
            }
        }
    }

    /** A part of the upright image, or a larger area around it, that the model looks at on its own. */
    internal class View(val left: Float, val top: Float, val width: Float, val height: Float, /** Only adds what the other views miss. */ val fills: Boolean = false,
        /** Seen in a mirror and averaged with the view before it; both must hold the whole image. */ val mirror: Boolean = false) {
        /** The answer at one point of the upright image, mixing the four nearest cells; 0 outside the view. */
        fun read(answer: IntArray, x: Float, y: Float): Int {
            val u = (x - left) * N / width; val v = (y - top) * N / height
            if (u < 0 || v < 0 || u >= N || v >= N) return 0
            val column = ((if (mirror) N - u else u) - .5f).coerceIn(0f, N - 1f); val row = (v - .5f).coerceIn(0f, N - 1f)
            val c = column.toInt(); val r = row.toInt(); val right = minOf(c + 1, N - 1); val below = minOf(r + 1, N - 1)
            val a = column - c; val b = row - r
            val top = answer[r * N + c] * (1 - a) + answer[r * N + right] * a
            val bottom = answer[below * N + c] * (1 - a) + answer[below * N + right] * a
            return (top * (1 - b) + bottom * b + .5f).toInt()
        }
    }

    private class FrameSize(val width: Int, val height: Int) {
        companion object {
            fun of(frame: ByteArray): FrameSize {
                require(frame.size > HEADER) { "Fotograma incompleto" }
                val header = ByteBuffer.wrap(frame); val width = header.int; val height = header.int
                require(width in 4..1920 && height in 4..1080 && frame.size == HEADER + width * height * 4) { "Dimensiones de fotograma inválidas" }
                return FrameSize(width, height)
            }
        }
    }

    internal companion object {
        private const val N = PersonSegmenter.SIZE
        private const val CELLS = N * N
        private const val HEADER = 8
        private const val HELPERS = 3
        private const val VIEWS = 3
        /** How often, in images, it is checked whether the person came closer. */
        private const val FAR_EVERY = 4
        /** How often, in images, the model is asked while nobody has shown a face. */
        private const val IDLE_EVERY = 4
        /** Difference of colour, adding the three channels, up to which a cell still shows the same. */
        private const val SAME = 36f
        /** With more cells than this that changed, something moves. */
        private const val MOVING = CELLS / 50
        private const val BLUR_WIDTH = 160
        private const val NEAR = 2
        /** Almost certain to be the person, so its colour is not mixed with the room. */
        private const val SURE = 230
        /** Part of a small change that enters with each image; one of [MOVED] or more enters whole. */
        private const val STEADY = .3f
        private const val MOVED = 110f
        /** How far the colours may move the certainty of the model. Where it sees only the room, nothing is ever uncovered. */
        private const val REVEAL = 90
        private const val CUT = 67
        /** From here on the person was found, and the view from further away is not needed. */
        private const val FOUND = 188
        /** What the view from further away must reach to add something. */
        private const val LIKELY = 190
        private const val CLOSE = CELLS / 33
        private const val DOUBT = 60
        private const val MARGIN = 2
        private const val AROUND = 8
        /** Half certain is still the room; the edge of the person ends [SOFT] later. A cell that is certain stays solid: 255 - [CUT] reaches that end. */
        private const val EDGE = 128
        private const val SOFT = 60
        private const val HALF = 1 shl 19
        private const val ROOM_ONLY = 0
        private const val PERSON_ONLY = 1
        private const val BOTH = 2
        private const val WEIGHT = 4096
        /** Up to one tenth of certainty the cell is taken for the room when its colours are blurred. */
        private const val ROOM = 25

        /**
         * The model learned from landscape images and loses most of a person in a tall one. There it looks twice: at the
         * lower part, where the body is, and at the whole image with its proportions. In a wide one it also looks from
         * further away, for someone close to the camera.
         */
        fun views(width: Int, height: Int): List<View> {
            if (width >= height) return listOf(around(width, height, 1.18f, false), around(width, height, 1.25f, true), View(-.3f * width, -.1f * height, 1.6f * width, 1.6f * height, fills = true))
            val lower = minOf(height.toFloat(), width * 4f / 3f)
            return listOf(View(0f, height - lower, width.toFloat(), lower), View((width - height) / 2f, 0f, height.toFloat(), height.toFloat()))
        }

        /** The image with a margin around it, where the model takes less of the room for the person. */
        private fun around(width: Int, height: Int, size: Float, mirror: Boolean) = View(width * (1 - size) / 2, height * (1 - size) / 2, width * size, height * size, mirror = mirror)

        private fun planes(): FloatBuffer = ByteBuffer.allocateDirect(3 * CELLS * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()

        /** The cell of the sensor image that is seen at column [u] and row [v] once the image is upright. */
        fun sensorCell(u: Int, v: Int, rotation: Int): Int = when (rotation) {
            90 -> (N - 1 - u) * N + v
            180 -> (N - 1 - v) * N + N - 1 - u
            270 -> u * N + N - 1 - v
            else -> v * N + u
        }

        /** A doubtful pixel would let the room show through, so only a likely person is kept, with a short soft edge. */
        private fun solid(person: Int): Int = ((person - EDGE) * 255 / SOFT).coerceIn(0, 255)
    }
}
