package com.farolink.desktop

/**
 * Applies the background on its own thread, because the decoder must not wait for it. Only the newest frame is kept:
 * a slow PC shows fewer images instead of adding delay. The original image is never handed out, not even after a failure.
 */
internal class BackgroundStage(
    private val open: () -> PersonSegmenter,
    private val retryMillis: Long = 5_000,
    private val picture: BackgroundPicture? = null,
    /** Where the faces are in this image and rotation, or null when they cannot be looked for. */
    private val faces: (ByteArray, Int) -> List<FaceMark>? = { _, _ -> null },
    private val onFrame: (BackgroundStage, Result) -> Unit,
) : AutoCloseable {
    /** [rgba] is null when the image could not even be hidden. [recognized] is false when the whole image was hidden, and [problem] says why. [nobody]: no face was seen, so nobody is shown. */
    class Result(val session: Long, val rgba: ByteArray?, val rotation: Int, val recognized: Boolean, val problem: String, val nobody: Boolean = false)
    private class Frame(val session: Long, val rgba: ByteArray, val rotation: Int)

    /** Can change at any moment; the next image uses it. */
    @Volatile var strength = BlurStrength.NORMAL
    private val lock = Object()
    private var pending: Frame? = null
    private var closed = false
    private var problem = ""

    init { Thread(::work, "farolink-background").apply { isDaemon = true; start() } }

    /** Never blocks. */
    fun submit(session: Long, rgba: ByteArray, rotation: Int) = synchronized(lock) {
        if (!closed) { pending = Frame(session, rgba, rotation); lock.notifyAll() }
    }

    override fun close() = synchronized(lock) { closed = true; pending = null; lock.notifyAll() }

    private fun work() {
        val blur = BackgroundBlur(picture)
        var segmenter = attempt(open)
        var failedAt = System.nanoTime()
        try {
            while (true) {
                val frame = synchronized(lock) {
                    while (!closed && pending == null) lock.wait()
                    if (closed) null else pending.also { pending = null }
                } ?: break
                blur.strength = strength
                // One failure may be momentary. The model is opened again after a pause; meanwhile the whole image is hidden.
                if (segmenter == null && System.nanoTime() - failedAt >= retryMillis * 1_000_000) { segmenter = attempt(open); failedAt = System.nanoTime() }
                val recognized = segmenter?.let { active -> attempt { blur.apply(frame.rgba, frame.rotation, active, faces(frame.rgba, frame.rotation)) } }
                if (recognized == null && segmenter != null) { attempt(segmenter::close); segmenter = null; failedAt = System.nanoTime() }
                if (recognized != null) problem = ""
                val result = recognized ?: attempt { blur.hide(frame.rgba, frame.rotation) }
                attempt { onFrame(this, Result(frame.session, result, frame.rotation, recognized != null, problem, recognized != null && blur.nobody)) }
            }
        } finally { segmenter?.let { attempt(it::close) }; blur.close() }
    }

    /** Errors count too: a missing library or a PC without free memory must not end this thread and freeze the image. */
    private fun <T> attempt(action: () -> T): T? = try { action() } catch (e: Throwable) { failed(e) }

    /** Keeps the first cause; the later ones only follow from it. */
    private fun failed(error: Throwable): Nothing? { if (problem.isEmpty()) problem = "${error.javaClass.simpleName}: ${error.message}"; return null }
}
