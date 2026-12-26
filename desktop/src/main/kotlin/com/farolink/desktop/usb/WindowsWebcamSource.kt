package com.farolink.desktop.usb

import com.farolink.desktop.CameraListener
import com.farolink.desktop.UvcCamera
import com.farolink.desktop.WebcamSource

/** One thread opens, reads and closes a camera; only [cancel] may come from another. */
internal interface WebcamReader {
    fun open(link: String): Long
    /** Waits for the next image; null when the camera skipped one. */
    fun read(handle: Long): ByteArray?
    /** Ends a [read] in progress without waiting. Does nothing after [close], which turns the camera off. */
    fun cancel(handle: Long)
    fun close(handle: Long)
}

private object NativeWebcamReader : WebcamReader {
    override fun open(link: String): Long { NativeLibraries.load(); return NativeWebcam.open(link) }
    override fun read(handle: Long) = NativeWebcam.read(handle)
    override fun cancel(handle: Long) = NativeWebcam.cancel(handle)
    override fun close(handle: Long) = NativeWebcam.close(handle)
}

/** Reads one webcam through the driver that Windows already gave it. */
class WindowsWebcamSource internal constructor(private val reader: WebcamReader) : WebcamSource {
    constructor() : this(NativeWebcamReader)

    private var current: Session? = null

    @Synchronized override fun open(id: Long, camera: UvcCamera, listener: CameraListener) {
        val previous = current
        previous?.end()
        current = Session(id, camera, listener, previous?.thread).also { it.thread.start() }
    }

    /** Returns at once: turning a camera off may take a moment, and nothing of it is delivered meanwhile. */
    @Synchronized override fun close() { current?.end() }

    private inner class Session(private val id: Long, private val camera: UvcCamera, private val listener: CameraListener, private val previous: Thread?) {
        val thread = Thread(::run, "farolink-webcam").apply { isDaemon = true }
        private val lock = Any()
        private var handle = 0L
        private var ended = false

        fun end() {
            val open = synchronized(lock) { if (ended) return; ended = true; handle }
            if (open != 0L) reader.cancel(open)
        }

        private fun live() = synchronized(lock) { !ended }

        private fun run() {
            // The same camera cannot be opened again until the previous session has let it go.
            previous?.join(3_000)
            if (!live()) return
            val reason = try { read() } catch (e: Throwable) { e.message ?: "No se pudo usar la webcam." }
            // Told after the camera is off, so that whoever hears it can open it again.
            if (live()) listener.onClosed(id, reason)
        }

        private fun read(): String {
            val opened = reader.open(camera.id)
            try {
                synchronized(lock) { handle = opened }
                while (live()) reader.read(opened)?.let { if (live()) listener.onVideo(id, it) }
            } finally { reader.close(opened) }
            return ""
        }
    }
}
