package com.farolink.desktop

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import java.nio.FloatBuffer
import java.nio.file.Path

/** Runs PP-HumanSeg on the processor of this PC. No image leaves it. */
internal class OnnxPersonSegmenter(model: Path, libraries: Path) : PersonSegmenter {
    // The engine must learn where its libraries are before anything else touches it, so the session comes first.
    // One thread: with four the answer came 6 ms earlier for twice the work. The views of an image are asked at the same time instead.
    private val session = OnnxModels.open(model, libraries, threads = 1)
    private val environment = OrtEnvironment.getEnvironment()
    private val input = session.inputNames.first()

    override fun segment(image: FloatBuffer, person: IntArray) {
        val size = PersonSegmenter.SIZE
        OnnxTensor.createTensor(environment, image, longArrayOf(1, 3, size.toLong(), size.toLong())).use { tensor ->
            session.run(mapOf(input to tensor)).use { result ->
                // The background comes first, then the person; both add up to one.
                val scores = (result.get(0) as OnnxTensor).floatBuffer
                check(scores.remaining() == 2 * size * size) { "Respuesta inesperada del modelo de fondo" }
                for (i in person.indices) person[i] = (scores.get(size * size + i) * 255).toInt().coerceIn(0, 255)
            }
        }
    }

    override fun close() = session.close()

    companion object { const val FILE = "person-segmentation.onnx" }
}
