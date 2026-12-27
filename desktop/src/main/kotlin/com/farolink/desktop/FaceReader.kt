package com.farolink.desktop

import java.nio.ByteBuffer
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** One face in the upright image, in its pixels. [points]: eye, eye, tip of the nose and both corners of the mouth, as x and y. */
class Face(val left: Float, val top: Float, val width: Float, val height: Float, val score: Float, val points: FloatArray)

internal fun Face.mark(image: UprightImage, name: String? = null) = FaceMark(left / image.width, top / image.height, width / image.width, height / image.height, name)

/** Only says where there are faces, not whose. */
interface FaceFinder : AutoCloseable { fun find(image: UprightImage): List<Face> }

/** Finds faces and turns one into numbers that can be compared. Those numbers identify a person: treat them as biometric data. */
interface FaceReader : FaceFinder {
    fun template(image: UprightImage, face: Face): FloatArray
}

/** Reads a frame of the phone as it is seen, without copying it. */
class UprightImage(private val frame: ByteArray, private val rotation: Int) {
    private val sensorWidth: Int
    private val sensorHeight: Int
    val width: Int
    val height: Int

    init {
        require(frame.size >= HEADER) { "Fotograma incompleto" }
        val header = ByteBuffer.wrap(frame)
        sensorWidth = header.int; sensorHeight = header.int
        require(sensorWidth in 1..8192 && sensorHeight in 1..8192 && frame.size == HEADER + sensorWidth * sensorHeight * 4) { "Fotograma dañado" }
        val turned = rotation == 90 || rotation == 270
        width = if (turned) sensorHeight else sensorWidth
        height = if (turned) sensorWidth else sensorHeight
    }

    private fun place(x: Int, y: Int): Int {
        val sensorX: Int; val sensorY: Int
        when (rotation) {
            90 -> { sensorX = y; sensorY = sensorHeight - 1 - x }
            180 -> { sensorX = sensorWidth - 1 - x; sensorY = sensorHeight - 1 - y }
            270 -> { sensorX = sensorWidth - 1 - y; sensorY = x }
            else -> { sensorX = x; sensorY = y }
        }
        return HEADER + (sensorY * sensorWidth + sensorX) * 4
    }

    /** Mixes the four nearest pixels into [rgb], from 0 to 255; black outside the image. */
    fun read(x: Float, y: Float, rgb: FloatArray) {
        rgb.fill(0f)
        val left = floor(x).toInt(); val top = floor(y).toInt()
        val a = x - left; val b = y - top
        for (corner in 0 until 4) {
            val column = left + (corner and 1); val row = top + (corner shr 1)
            if (column < 0 || row < 0 || column >= width || row >= height) continue
            val weight = (if (corner and 1 == 0) 1 - a else a) * (if (corner < 2) 1 - b else b)
            val pixel = place(column, row)
            for (channel in 0 until 3) rgb[channel] += weight * (frame[pixel + channel].toInt() and 255)
        }
    }

    private companion object { const val HEADER = 8 }
}

internal fun java.awt.image.BufferedImage.upright(): UprightImage {
    val frame = ByteBuffer.allocate(8 + width * height * 4).putInt(width).putInt(height)
    for (y in 0 until height) for (x in 0 until width) frame.putInt(getRGB(x, y) shl 8 or 255)
    return UprightImage(frame.array(), 0)
}

/** The arithmetic around both models, apart from the engine so that it can be checked on its own. */
internal object FaceMath {
    const val TEMPLATE = 128
    /** From 0 to 1: how much two boxes overlap. */
    fun overlap(a: Face, b: Face): Float {
        val width = min(a.left + a.width, b.left + b.width) - max(a.left, b.left)
        val height = min(a.top + a.height, b.top + b.height) - max(a.top, b.top)
        if (width <= 0 || height <= 0) return 0f
        val common = width * height
        return common / (a.width * a.height + b.width * b.height - common)
    }

    /** The model answers several times for each face; keeps the surest answer of each. */
    fun distinct(faces: List<Face>): List<Face> {
        val kept = mutableListOf<Face>()
        for (face in faces.sortedByDescending { it.score }) if (kept.none { overlap(it, face) > .3f }) kept += face
        return kept
    }

    /** Reads the answer of YuNet for one [stride]: a grid where each cell may hold one face. [scale] returns to the pixels of the image. */
    fun decode(stride: Int, side: Int, scale: Float, threshold: Float, kind: (Int) -> Float, certainty: (Int) -> Float, box: (Int) -> Float, points: (Int) -> Float): List<Face> {
        val columns = side / stride
        val faces = mutableListOf<Face>()
        for (cell in 0 until columns * columns) {
            val score = sqrt(kind(cell).coerceIn(0f, 1f) * certainty(cell).coerceIn(0f, 1f))
            if (score < threshold) continue
            val column = cell % columns; val row = cell / columns
            val width = exp(box(cell * 4 + 2)) * stride; val height = exp(box(cell * 4 + 3)) * stride
            val x = (column + box(cell * 4)) * stride; val y = (row + box(cell * 4 + 1)) * stride
            faces += Face((x - width / 2) * scale, (y - height / 2) * scale, width * scale, height * scale, score,
                FloatArray(10) { (points(cell * 10 + it) + if (it % 2 == 0) column else row) * stride * scale })
        }
        return faces
    }

    /** Where the recognition model expects the eyes, the nose and the mouth in its image of 112 x 112. */
    val EXPECTED = floatArrayOf(38.2946f, 51.6963f, 73.5318f, 51.5014f, 56.0252f, 71.7366f, 41.5493f, 92.3655f, 70.7299f, 92.2041f)

    /** Turn, size and shift that bring [points] closest to [EXPECTED], given backwards: from the model's image to the photo. */
    fun align(points: FloatArray): FloatArray {
        var fromX = 0f; var fromY = 0f; var toX = 0f; var toY = 0f
        for (i in 0 until 5) { fromX += points[2 * i] / 5; fromY += points[2 * i + 1] / 5; toX += EXPECTED[2 * i] / 5; toY += EXPECTED[2 * i + 1] / 5 }
        var a = 0f; var b = 0f; var spread = 0f
        for (i in 0 until 5) {
            val x = points[2 * i] - fromX; val y = points[2 * i + 1] - fromY
            val u = EXPECTED[2 * i] - toX; val v = EXPECTED[2 * i + 1] - toY
            a += x * u + y * v; b += x * v - y * u; spread += x * x + y * y
        }
        require(spread > 0f) { "Rostro sin tamaño" }
        a /= spread; b /= spread
        val size = a * a + b * b
        require(size > 0f) { "Rostro sin orientación" }
        val c = a / size; val s = b / size
        return floatArrayOf(c, s, fromX - c * toX - s * toY, -s, c, fromY + s * toX - c * toY)
    }

    fun unit(values: FloatArray): FloatArray {
        var sum = 0f
        for (value in values) sum += value * value
        require(sum.isFinite() && sum > 0f) { "Plantilla no válida" }
        val length = sqrt(sum)
        return FloatArray(values.size) { values[it] / length }
    }

    /** From -1 to 1 for two templates of length one; higher is more alike. */
    fun likeness(a: FloatArray, b: FloatArray): Float { var sum = 0f; for (i in a.indices) sum += a[i] * b[i]; return sum }
}
