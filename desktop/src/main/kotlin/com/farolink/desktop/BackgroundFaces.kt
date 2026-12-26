package com.farolink.desktop

/**
 * Tells the background where there are faces, looking a few times per second on its own thread. It never recognizes
 * anyone and keeps only the place of the faces in the newest image.
 */
internal class BackgroundFaces(
    private val open: () -> FaceFinder,
    private val interval: Long = 400,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
    private val log: (String) -> Unit = {},
) : AutoCloseable {
    private val lock = Object()
    private var pending: UprightImage? = null
    private var marks = emptyList<FaceMark>()
    private var askedAt: Long? = null
    private var nextLook = 0L
    private var started = false
    private var failed = false
    private var closed = false

    /** Never blocks. Empty until the first look, so that nothing of the room is shown meanwhile; null if faces cannot be looked for. */
    fun near(frame: ByteArray, rotation: Int): List<FaceMark>? = synchronized(lock) {
        if (failed || closed) return null
        val now = clock()
        // After a pause the last faces say nothing about this image.
        if (askedAt.let { it == null || now - it > FORGET_MILLIS }) { marks = emptyList(); nextLook = now }
        askedAt = now
        if (now >= nextLook) {
            pending = UprightImage(frame, rotation); nextLook = now + interval
            if (!started) { started = true; Thread(::work, "farolink-background-faces").apply { isDaemon = true; priority = Thread.MIN_PRIORITY + 1; start() } }
            lock.notifyAll()
        }
        marks
    }

    override fun close() = synchronized(lock) { closed = true; pending = null; lock.notifyAll() }

    private fun work() {
        var finder: FaceFinder? = null
        try {
            finder = open()
            while (true) {
                val image = synchronized(lock) {
                    while (!closed && pending == null) lock.wait()
                    if (closed) return
                    pending!!.also { pending = null }
                }
                val found = finder.find(image).map { it.mark(image) }
                synchronized(lock) { marks = found }
            }
        } catch (e: Throwable) {
            // Without this help the model decides alone, as when there was none: the background itself must go on.
            synchronized(lock) { failed = true }
            log("Fondo: no se pudieron buscar rostros (${e.javaClass.simpleName}).")
        } finally { runCatching { finder?.close() } }
    }

    private companion object { const val FORGET_MILLIS = 1_000L }
}
