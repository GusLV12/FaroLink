package com.farolink.desktop

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import java.nio.FloatBuffer
import java.nio.file.Path

/** YuNet finds the faces on the processor of this PC. [threshold], from 0 to 1, is how sure it must be. */
internal class OnnxFaceFinder(libraries: Path, private val threshold: Float) : FaceFinder {
    // One thread: the background needs the other cores, and faces are looked for only a few times per second.
    private val detector = OnnxModels.open(libraries.resolve(DETECTOR), libraries, threads = 1)
    private val environment = OrtEnvironment.getEnvironment()
    private val rgb = FloatArray(3)
    private val whole = FloatBuffer.allocate(3 * SIDE * SIDE)

    override fun find(image: UprightImage): List<Face> {
        // The image keeps its proportions at the top left; the rest of the square stays black.
        val scale = maxOf(image.width, image.height) / SIDE.toFloat()
        for (y in 0 until SIDE) for (x in 0 until SIDE) {
            image.read((x + .5f) * scale - .5f, (y + .5f) * scale - .5f, rgb)
            // This model learned with blue first.
            for (channel in 0 until 3) whole.put(channel * SIDE * SIDE + y * SIDE + x, rgb[2 - channel])
        }
        whole.rewind()
        return OnnxTensor.createTensor(environment, whole, longArrayOf(1, 3, SIDE.toLong(), SIDE.toLong())).use { tensor ->
            detector.run(mapOf(detector.inputNames.first() to tensor)).use { result ->
                fun part(name: String): (Int) -> Float { val values = (result.get(name).get() as OnnxTensor).floatBuffer; return { values.get(it) } }
                FaceMath.distinct(listOf(8, 16, 32).flatMap { FaceMath.decode(it, SIDE, scale, threshold, part("cls_$it"), part("obj_$it"), part("bbox_$it"), part("kps_$it")) })
            }
        }
    }

    override fun close() = detector.close()

    companion object {
        /** A face of the background only confirms a person that the other model already sees, so it may be less sure. */
        const val BACKGROUND_THRESHOLD = .5f
        private const val DETECTOR = "face-detection.onnx"
        private const val SIDE = 640
    }
}

/** Adds SFace, which describes the faces so that they can be compared. */
internal class OnnxFaceReader(libraries: Path) : FaceReader {
    private val finder = OnnxFaceFinder(libraries, THRESHOLD)
    private val describer = try { OnnxModels.open(libraries.resolve(DESCRIBER), libraries, threads = 1) } catch (e: Throwable) { finder.close(); throw e }
    private val environment = OrtEnvironment.getEnvironment()
    private val rgb = FloatArray(3)
    private val single = FloatBuffer.allocate(3 * FACE * FACE)

    override fun find(image: UprightImage): List<Face> = finder.find(image)

    override fun template(image: UprightImage, face: Face): FloatArray {
        val back = FaceMath.align(face.points)
        for (y in 0 until FACE) for (x in 0 until FACE) {
            image.read(back[0] * x + back[1] * y + back[2], back[3] * x + back[4] * y + back[5], rgb)
            for (channel in 0 until 3) single.put(channel * FACE * FACE + y * FACE + x, rgb[channel])
        }
        single.rewind()
        return OnnxTensor.createTensor(environment, single, longArrayOf(1, 3, FACE.toLong(), FACE.toLong())).use { tensor ->
            describer.run(mapOf(describer.inputNames.first() to tensor)).use { result ->
                val values = (result.get(0) as OnnxTensor).floatBuffer
                check(values.remaining() == FaceMath.TEMPLATE) { "Respuesta inesperada del modelo de rostros" }
                FaceMath.unit(FloatArray(FaceMath.TEMPLATE) { values.get(it) })
            }
        }
    }

    override fun close() { finder.close(); describer.close() }

    private companion object {
        const val DESCRIBER = "face-recognition.onnx"
        const val FACE = 112
        const val THRESHOLD = .7f
    }
}
