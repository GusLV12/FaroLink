package com.farolink.desktop

import java.util.UUID

data class FacePersonRow(val id: String, val name: String, val since: Long)
data class FaceVisitRow(val name: String, val entered: Long, val seen: Long, val present: Boolean)
/** Where a face is in the upright image, as parts of its width and height. [name] is empty for someone who is not registered, and null while nobody has been compared. */
data class FaceMark(val left: Float, val top: Float, val width: Float, val height: Float, val name: String?)
/** [jpeg] is empty when the photo cannot be read. [nameable] while its face is still remembered. */
data class FaceCaptureRow(val id: String, val taken: Long, val jpeg: ByteArray, val nameable: Boolean)
data class FaceUiState(
    val enabled: Boolean = false, val status: String = "",
    /** How the last action of the user ended. It stays, while [status] changes with every image. */
    val notice: String = "",
    /** Null until an image has been looked at. */
    val faces: Int? = null, val present: List<String> = emptyList(),
    /** Those of [present] recognized in the newest image; a visit stays open for a while after someone leaves. */
    val visible: List<String> = emptyList(),
    val people: List<FacePersonRow> = emptyList(), val visits: List<FaceVisitRow> = emptyList(),
    /** Name of the person being registered, or empty. */
    val enrolling: String = "", val unreadable: Boolean = false,
    /** The faces of the newest image, from left to right. They are followed more often than they are counted or recognized. */
    val marks: List<FaceMark> = emptyList(),
    /** Whether a photo is taken of each face that is not registered. */
    val capturing: Boolean = false, val captures: List<FaceCaptureRow> = emptyList(),
)

/** Decides who is there from several looks, so that one wrong answer neither opens nor closes a visit. */
internal class FacePresence {
    private class Seen(val since: Long) { var looks = 1; var last = since }
    private val seen = mutableMapOf<String, Seen>()

    /** Returns the visits that began, went on or ended with this look. */
    fun look(now: Long, people: Set<String>): List<FaceVisit> {
        val changed = mutableListOf<FaceVisit>()
        val entries = seen.entries.iterator()
        while (entries.hasNext()) {
            val (person, state) = entries.next()
            val gone = if (state.looks < LOOKS) person !in people else now - state.last > ABSENT_MILLIS
            if (gone) { if (state.looks >= LOOKS) changed += FaceVisit(person, state.since, state.last); entries.remove() }
        }
        for (person in people) {
            val state = seen[person]
            if (state == null) { seen[person] = Seen(now); continue }
            state.looks++; state.last = now
            if (state.looks >= LOOKS) changed += FaceVisit(person, state.since, now)
        }
        return changed
    }

    fun present(): Map<String, Long> = seen.filterValues { it.looks >= LOOKS }.mapValues { it.value.since }
    fun forget(person: String) { seen.remove(person) }
    fun end(): List<FaceVisit> = seen.filterValues { it.looks >= LOOKS }.map { (person, state) -> FaceVisit(person, state.since, state.last) }.also { seen.clear() }

    companion object { const val LOOKS = 3; const val ABSENT_MILLIS = 10_000L }
}

/**
 * Looks for faces on its own thread, a few times per second and only while it is turned on. Without registered people it
 * just counts faces. It keeps nothing about a face that it does not recognize, unless the user turns on the captures.
 *
 * [changed] is never called while [lock] is held, because the owner takes its own lock there.
 */
internal class FaceWatch(
    private val open: () -> FaceReader,
    vault: FaceVault,
    private val clock: () -> Long = System::currentTimeMillis,
    private val interval: Long = 400,
    private val log: (String) -> Unit = {},
    private val album: FaceAlbum = UnavailableFaceAlbum,
    private val changed: () -> Unit,
) : AutoCloseable {
    private val lock = Object()
    private val register = FaceRegister(vault)
    private val presence = FacePresence()
    private var worker: Worker? = null
    private var enrollment: Enrollment? = null
    private var savedAt = 0L
    private var lookedAt = 0L
    private var inImage = emptySet<String>()
    private var marks = emptyList<FaceMark>()
    /** Visits that could not be written yet, by who and when they began. They are lost only if the program closes first. */
    private val unsaved = LinkedHashMap<Pair<String, Long>, FaceVisit>()
    private var notice = ""
    private var capturing = false
    private val strangers = Strangers()
    /** From the oldest to the newest. */
    private var captures = emptyList<FaceCapture>()
    @Volatile var state = FaceUiState(); private set

    private class Enrollment(val name: String, val until: Long) { val templates = mutableListOf<FloatArray>() }
    private inner class Worker {
        var pending: UprightImage? = null
        /** Changes when the session ends, so that an answer about an older image is dropped. */
        var session = 0L
        var closed = false
        fun start() = Thread({ work(this) }, "farolink-faces").apply { isDaemon = true; priority = Thread.MIN_PRIORITY + 1; start() }
    }

    fun load() = change { register.load(); captures = runCatching { album.load().sortedBy { it.taken } }.getOrDefault(emptyList()); expire(); if (register.unreadable) notice = UNREADABLE; refresh() }

    fun setEnabled(enabled: Boolean) = change {
        if (enabled == (worker != null)) return@change
        notice = if (register.unreadable) UNREADABLE else ""
        if (enabled) { worker = Worker().also { it.start() }; refresh(WAITING) } else stop("")
    }

    /** Never blocks for long: it only leaves the newest image for the other thread. */
    fun submit(rgba: ByteArray, rotation: Int) {
        if (worker == null) return
        val image = try { UprightImage(rgba, rotation) } catch (_: IllegalArgumentException) { return }
        synchronized(lock) { worker?.let { it.pending = image; lock.notifyAll() } }
    }

    /** The phone stopped: nobody is in front of the camera any more. */
    fun sessionEnded() = change {
        val active = worker ?: return@change
        endSession(active)
    }

    /** Called every second: without new images nobody can be said to be there, even if the connection stays open. */
    fun checkStale() {
        if (synchronized(lock) { retryUnsaved() }) changed()
        synchronized(lock) {
            val active = worker ?: return
            if (state.faces == null || clock() - lookedAt <= FacePresence.ABSENT_MILLIS) return
            if (enrollment != null) notice = CUT_OFF
            endSession(active)
        }
        changed()
    }

    private fun endSession(active: Worker) {
        active.pending = null; active.session++; enrollment = null
        endVisits(); refresh(WAITING, faces = null)
    }

    /** The window asks for the consent of the person before calling this. */
    fun enroll(name: String) = change {
        val clean = name.trim().take(MAX_NAME)
        val refusal = if (worker == null) "Activa antes la detección de rostros." else refusal(clean)
        if (refusal == null) { enrollment = Enrollment(clean, clock() + ENROLL_MILLIS); notice = ""; refresh("Mira a la cámara: registrando a $clean.") } else say(refusal)
    }

    private fun refusal(clean: String) = when {
            register.unreadable -> UNREADABLE
            clean.isEmpty() -> "Escribe un nombre."
            register.people.any { it.name.equals(clean, ignoreCase = true) } -> "Ya hay una persona registrada como $clean."
            register.people.size >= FaceRegister.MAX_PEOPLE -> "No caben más personas. Borra alguna antes."
            else -> null
    }

    /** Off again each time the detection is turned off: nobody should be photographed because of a forgotten switch. */
    fun setCapturing(enabled: Boolean) = change {
        if (enabled == capturing || enabled && worker == null) return@change
        capturing = enabled; if (!enabled) strangers.clear()
        notice = ""; refresh()
    }

    /** Registers the person of a capture. The window asks for their consent before calling this. */
    fun nameCapture(id: String, name: String) = change {
        val clean = name.trim().take(MAX_NAME); val template = strangers.templateOf(id)
        val problem = refusal(clean) ?: when {
            template == null -> "Esa cara ya no está en memoria. Usa Registrar persona con ella delante de la cámara."
            else -> register.people.firstOrNull { FaceMath.likeness(it.template, template) >= ALIKE }?.let { "Esta cara ya parece registrada como ${it.name}. No se guardó nada." }
        }
        if (problem != null) { say(problem); return@change }
        if (!saved("No se pudo guardar a $clean.") { register.add(RegisteredFace(UUID.randomUUID().toString(), clean, clock(), template!!)) }) return@change
        strangers.registered(template!!)
        if (saved("$clean quedó en el registro, pero no se pudo borrar su captura.") { album.delete(id) }) { captures = captures.filterNot { it.id == id }; say("$clean quedó en el registro. Su captura se borró.") }
    }

    fun deleteCapture(id: String) = change {
        if (saved("No se pudo borrar la captura. Sigue guardada.") { album.delete(id) }) { captures = captures.filterNot { it.id == id }; say("Captura borrada.") }
    }

    fun deleteCaptures() = change {
        if (saved("No se pudieron borrar todas las capturas.") { album.clear() }) { captures = emptyList(); say("Capturas borradas.") }
        else { captures = runCatching { album.load().sortedBy { it.taken } }.getOrDefault(captures); refresh() }
    }

    private fun capture(stranger: Strangers.Stranger, now: Long) {
        try {
            val capture = FaceCapture("$now-${UUID.randomUUID()}", now, stranger.photo!!.jpeg())
            album.save(capture); strangers.captured(stranger, capture.id); captures = captures + capture
            while (captures.size > MAX_CAPTURES) { album.delete(captures.first().id); captures = captures.drop(1) }
            if (notice == UNCAPTURED) notice = ""
        } catch (e: Exception) { strangers.drop(stranger); log("Rostros: no se pudo guardar una captura (${e.javaClass.simpleName})"); notice = UNCAPTURED }
    }

    fun cancelEnroll() = change { if (enrollment != null) { enrollment = null; say("Registro cancelado. No se guardó nada.") } }

    fun remove(id: String) = change {
        val name = register.people.firstOrNull { it.id == id }?.name ?: return@change
        if (saved("No se pudo borrar a $name. Sus datos siguen guardados.") { register.remove(id) }) { presence.forget(id); unsaved.keys.removeAll { it.first == id }; say("Se borraron los datos y el historial de $name.") }
    }

    /** Whoever is in the image now starts a new visit. */
    fun forgetVisits() = change {
        if (saved("No se pudo borrar el historial. Sigue guardado.") { register.forgetVisits() }) { presence.end(); unsaved.clear(); say("Historial borrado.") }
    }

    fun eraseAll() = change {
        if (saved("No se pudieron borrar los datos de rostros. Siguen guardados.") { register.eraseAll(); album.clear() }) { captures = emptyList(); strangers.clear(); enrollment = null; presence.end(); unsaved.clear(); say("Se borraron todos los datos de rostros.") }
    }

    /** Removes what is older than the limit, also while the detection is off. */
    fun purge() = change { if (expire()) refresh() }

    override fun close() = synchronized(lock) { if (worker != null) stop("") }

    private fun change(action: () -> Unit) { synchronized(lock) { action() }; changed() }

    private fun stop(status: String) {
        worker?.let { it.closed = true; it.pending = null; lock.notifyAll() }
        worker = null; enrollment = null; capturing = false; strangers.clear()
        endVisits(); refresh(status, faces = null)
    }

    private fun endVisits() { inImage = emptySet(); marks = emptyList(); val ended = presence.end(); if (ended.isNotEmpty()) record(ended) }

    /** Writes the visits together with those that failed before. */
    private fun record(visits: List<FaceVisit>) {
        keep(visits); savedAt = clock()
        if (saved(UNSAVED) { register.record(unsaved.values.toList()) }) { unsaved.clear(); if (notice == UNSAVED) notice = "" }
    }

    private fun keep(visits: List<FaceVisit>) = visits.forEach { unsaved[it.person to it.entered] = it }

    /** Also while nobody is in front of the camera or the detection is off. Returns whether it tried. */
    private fun retryUnsaved(): Boolean {
        if (unsaved.isEmpty() || clock() - savedAt < SAVE_MILLIS) return false
        record(emptyList()); refresh(); return true
    }

    private fun expire(): Boolean {
        val limit = clock() - KEEP_MILLIS
        val kept = captures.filterNot { it.taken < limit && runCatching { album.delete(it.id) }.isSuccess }
        val dropped = kept.size < captures.size; captures = kept
        return !register.unreadable && runCatching { register.forgetOlderThan(limit) }.getOrDefault(false) || dropped
    }

    private fun saved(problem: String, action: () -> Unit): Boolean = try { action(); true } catch (e: Exception) {
        // The class is enough: the message of a storage error may hold a path with the name of the user.
        log("Rostros: no se pudo guardar (${e.javaClass.simpleName})"); say(problem); false
    }

    private fun say(message: String) { notice = message; refresh() }

    private fun refresh(status: String = state.status, faces: Int? = state.faces) {
        val names = register.people.associate { it.id to it.name }
        val present = presence.present()
        state = FaceUiState(worker != null, status, notice, if (worker == null) null else faces, present.keys.mapNotNull { names[it] }.sorted(),
            present.keys.filter { it in inImage }.mapNotNull { names[it] }.sorted(),
            register.people.map { FacePersonRow(it.id, it.name, it.since) },
            register.visits.asReversed().take(SHOWN).map { FaceVisitRow(names[it.person] ?: "", it.entered, it.seen, present[it.person] == it.entered) },
            enrollment?.name ?: "", register.unreadable, marks, capturing, captures.asReversed().map { FaceCaptureRow(it.id, it.taken, it.jpeg, strangers.templateOf(it.id) != null) })
    }

    private fun work(self: Worker) {
        var reader: FaceReader? = null; var understood: Long? = null
        try {
            reader = open()
            while (true) {
                val image: UprightImage; val session: Long; val describe: Boolean; val people: List<RegisteredFace>
                synchronized(lock) {
                    while (!self.closed && self.pending == null) lock.wait()
                    if (self.closed) return
                    image = self.pending!!; self.pending = null; session = self.session
                    people = register.people; describe = people.isNotEmpty() || enrollment != null || capturing
                }
                val started = System.nanoTime()
                val faces = reader.find(image)
                // Between two full looks the faces are only followed, so that their marks keep up with them.
                val full = understood.let { it == null || started - it >= interval * 1_000_000 }
                if (full) understood = started
                // Without anyone to compare with, a face is only counted.
                val templates = if (full && describe) faces.sortedByDescending { it.width * it.height }.take(MAX_FACES).associateWith { reader.template(image, it) } else emptyMap()
                val current = synchronized(lock) {
                    if (self.closed || self !== worker) return
                    if (session != self.session) false else { if (full) understand(faces, templates, people, image, reader) else follow(faces, image); true }
                }
                if (current) changed()
                val rest = minOf(interval, FOLLOW_MILLIS) - (System.nanoTime() - started) / 1_000_000
                if (rest > 0) Thread.sleep(rest)
            }
        } catch (e: Throwable) {
            // A missing model or no memory: say it and turn off, instead of claiming that someone is still watched for.
            synchronized(lock) { if (self !== worker) return; log("Rostros: ${e.javaClass.simpleName}: ${e.message}"); stop(FAILED) }
            changed()
        } finally { runCatching { reader?.close() } }
    }

    /** Each face keeps the name of the mark that was where it is now; one that has just appeared has none yet. */
    private fun follow(faces: List<Face>, image: UprightImage) {
        val before = marks.toMutableList()
        marks = faces.sortedBy { it.left }.map { face ->
            val now = face.mark(image)
            val last = before.maxByOrNull { overlap(it, now) }?.takeIf { overlap(it, now) > .3f }
            if (last != null) before.remove(last)
            now.copy(name = last?.name)
        }
        refresh()
    }

    private fun understand(faces: List<Face>, templates: Map<Face, FloatArray>, people: List<RegisteredFace>, image: UprightImage, finder: FaceFinder) {
        val now = clock()
        // Someone removed while this image was being read must not come back to the history.
        val known = register.people.map { it.id }.toSet()
        val compared = templates.keys.toList()
        val who = match(templates.values.toList(), people).filterValues { it in known }.mapKeys { compared[it.key] }
        inImage = who.values.toSet(); lookedAt = now
        val visits = presence.look(now, inImage)
        val open = presence.present()
        val names = register.people.associate { it.id to it.name }
        // A name appears once several looks agree, as in the summary; until then nothing is said about that face.
        marks = faces.sortedBy { it.left }.map { face -> val id = who[face]; face.mark(image, if (id != null) names[id].takeIf { id in open } else if (people.isEmpty() || face !in templates) null else "") }
        val news = visits.any { visit -> register.visits.none { it.person == visit.person && it.entered == visit.entered } || open[visit.person] != visit.entered }
        // After a failure it waits a minute, or it would try and log it with every image.
        if (unsaved.isNotEmpty()) keep(visits)
        if (visits.isNotEmpty() && (news && unsaved.isEmpty() || now - savedAt >= SAVE_MILLIS)) record(visits)
        // While someone is being registered, the face in the image is about to have a name.
        if (capturing && enrollment == null) {
            who.keys.forEach { strangers.recognized(now, it) }
            for ((face, template) in templates) if (face !in who) strangers.look(now, image, face, template, register.people)?.let {
                // A photo where the face can no longer be found is of no use to anyone.
                if (finder.find(it.photo!!.upright()).isEmpty()) strangers.retry(it) else capture(it, now)
            }
        }
        val progress = enrollment?.let { enrollFrom(it, faces, templates, now) }
        refresh(if (enrollment == null) { progress?.let { notice = it }; ACTIVE } else progress!!, faces.size)
    }

    /** Takes several looks at a single face, then saves their average. Returns how it goes, or how it ended. */
    private fun enrollFrom(current: Enrollment, faces: List<Face>, templates: Map<Face, FloatArray>, now: Long): String {
        if (now >= current.until) { enrollment = null; return "No se pudo registrar a ${current.name}. Mejora la luz, acércate y vuelve a intentarlo. No se guardó nada." }
        val face = faces.singleOrNull()
        if (face == null) { current.templates.clear(); return if (faces.isEmpty()) "Registrando a ${current.name}: no se ve ninguna cara." else "Registrando a ${current.name}: debe aparecer solo esa persona." }
        val template = templates[face] ?: return "Mira a la cámara: registrando a ${current.name}."
        if (face.width < ENROLL_WIDTH || face.score < ENROLL_SCORE) return "Registrando a ${current.name}: acércate y mira de frente."
        // If the face changes halfway, start again: two people must never end up in one template.
        if (current.templates.isNotEmpty() && FaceMath.likeness(current.templates.first(), template) < ALIKE) current.templates.clear()
        current.templates += template
        if (current.templates.size < ENROLL_LOOKS) return "Mira a la cámara: registrando a ${current.name}, ${current.templates.size} de $ENROLL_LOOKS."
        enrollment = null
        val average = FaceMath.unit(FloatArray(FaceMath.TEMPLATE) { i -> current.templates.sumOf { it[i].toDouble() }.toFloat() })
        register.people.firstOrNull { FaceMath.likeness(it.template, average) >= ALIKE }?.let { return "Esta cara ya parece registrada como ${it.name}. No se guardó nada." }
        strangers.registered(average)
        return if (saved("No se pudo guardar a ${current.name}.") { register.add(RegisteredFace(UUID.randomUUID().toString(), current.name, now, average)) }) "${current.name} quedó en el registro." else notice
    }

    companion object {
        const val KEEP_MILLIS = 30L * 24 * 60 * 60 * 1000
        /** The limit that the authors of SFace give for two images of one person. */
        const val ALIKE = .363f
        /** The best answer must also beat the second one, or it stays unknown. */
        private const val MARGIN = .05f
        const val MAX_NAME = 40
        const val ENROLL_LOOKS = 5
        const val ENROLL_MILLIS = 30_000L
        const val ENROLL_WIDTH = 80f
        const val ENROLL_SCORE = .8f
        private const val MAX_FACES = 5
        private const val FOLLOW_MILLIS = 120L
        private const val SAVE_MILLIS = 60_000L
        private const val SHOWN = 100
        const val MAX_CAPTURES = 100
        const val UNCAPTURED = "No se pudo guardar la captura de un rostro nuevo."
        const val WAITING = "Se buscarán rostros en cuanto llegue la imagen."
        const val ACTIVE = "Buscando rostros en la imagen."
        const val FAILED = "No se pudieron analizar los rostros. La detección se desactivó; el vídeo continúa."
        const val CUT_OFF = "Registro cancelado: dejó de llegar la imagen. No se guardó nada."
        const val UNSAVED = "No se pudo guardar el historial de rostros."
        const val UNREADABLE = "No se pudo leer el registro de rostros. Se conserva sin cambios; para empezar de nuevo, borra todos los datos de rostros."

        private fun overlap(a: FaceMark, b: FaceMark): Float {
            val width = minOf(a.left + a.width, b.left + b.width) - maxOf(a.left, b.left); val height = minOf(a.top + a.height, b.top + b.height) - maxOf(a.top, b.top)
            if (width <= 0 || height <= 0) return 0f
            return width * height / (a.width * a.height + b.width * b.height - width * height)
        }

        fun recognize(templates: List<FloatArray>, people: List<RegisteredFace>): Set<String> = match(templates, people).values.toSet()

        /** Gives each registered person to at most one face, the surest pairs first. Returns the person of each place in [templates]. */
        private fun match(templates: List<FloatArray>, people: List<RegisteredFace>): Map<Int, String> {
            val pairs = templates.flatMapIndexed { face, template ->
                val ranked = people.map { it.id to FaceMath.likeness(template, it.template) }.sortedByDescending { it.second }
                val best = ranked.firstOrNull()
                if (best == null || best.second < ALIKE || ranked.size > 1 && best.second - ranked[1].second < MARGIN) emptyList()
                else listOf(Triple(face, best.first, best.second))
            }
            return pairs.sortedByDescending { it.third }.distinctBy { it.second }.associate { it.first to it.second }
        }
    }
}
