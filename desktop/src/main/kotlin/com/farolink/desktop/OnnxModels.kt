package com.farolink.desktop

import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtLoggingLevel
import ai.onnxruntime.OrtSession
import java.nio.file.Files
import java.nio.file.Path

/** Opens the models that run on the processor of this PC. No image leaves it. */
internal object OnnxModels {
    fun open(model: Path, libraries: Path, threads: Int): OrtSession {
        check(Files.isRegularFile(model)) { "Falta el modelo ${model.fileName}. Reinstala FaroLink." }
        check(Files.isRegularFile(libraries.resolve("onnxruntime.dll"))) { "Falta el motor de los modelos. Reinstala FaroLink." }
        // Otherwise the engine unpacks 20 MB into the temporary folder on every start and Windows cannot delete them.
        System.setProperty("onnxruntime.native.path", libraries.toAbsolutePath().toString())
        val environment = OrtEnvironment.getEnvironment()
        // The official Windows build reports usage events to the system unless it is told not to.
        environment.setTelemetry(false)
        return OrtSession.SessionOptions().use { options ->
            options.setIntraOpNumThreads(threads)
            options.setInterOpNumThreads(1)
            options.setSessionLogLevel(OrtLoggingLevel.ORT_LOGGING_LEVEL_ERROR)
            // Waiting threads would otherwise keep the cores busy between frames.
            options.addConfigEntry("session.intra_op.allow_spinning", "0")
            environment.createSession(Files.readAllBytes(model), options)
        }
    }
}
