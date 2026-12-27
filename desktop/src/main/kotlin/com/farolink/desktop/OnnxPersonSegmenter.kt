package com.farolink.desktop

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import java.nio.FloatBuffer
import java.nio.file.Path

/** Runs PP-HumanSeg on the processor of this PC. No image leaves it. */
internal class OnnxPersonSegmenter(model: Path, libraries: Path) : PersonSegmenter {
    // The engine must learn where its libraries are before anything else touches it, so the session comes first.
    // Two threads: at 30 images per second the answer comes 9 ms earlier than with one for the same work. A third one saves little and costs more.
    private val session = OnnxModels.open(model, libraries, threads = 2)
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
