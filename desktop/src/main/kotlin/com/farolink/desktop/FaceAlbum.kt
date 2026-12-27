package com.farolink.desktop

import com.sun.jna.platform.win32.Crypt32Util
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.UUID
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.math.roundToInt

/** The photo of a face that nobody had registered, and when it was seen. [jpeg] is the clear image. */
class FaceCapture(val id: String, val taken: Long, val jpeg: ByteArray)

/** Keeps the captures. What it returns from [load] is in no particular order. */
interface FaceAlbum {
    fun load(): List<FaceCapture>
    fun save(capture: FaceCapture)
    fun delete(id: String)
    /** Also removes what [load] could not read. */
    fun clear()
}

internal object UnavailableFaceAlbum : FaceAlbum {
    override fun load() = emptyList<FaceCapture>()
    override fun save(capture: FaceCapture) = throw UnsupportedOperationException("No hay almacenamiento cifrado disponible")
    override fun delete(id: String) = Unit
    override fun clear() = Unit
}

/** One file for each capture, encrypted for this Windows user. The name holds only the moment and a random number. */
internal class DpapiFaceAlbum(
    private val directory: Path = localData("faces"),
    private val protect: (ByteArray) -> ByteArray = Crypt32Util::cryptProtectData,
    private val unprotect: (ByteArray) -> ByteArray = Crypt32Util::cryptUnprotectData,
) : FaceAlbum {
    override fun load(): List<FaceCapture> {
        if (Files.notExists(directory)) return emptyList()
        files("*.tmp").forEach { runCatching { Files.deleteIfExists(it) } }
        return files("*$EXTENSION").mapNotNull { file ->
            val id = file.fileName.toString().removeSuffix(EXTENSION)
            val taken = id.substringBefore('-').toLongOrNull() ?: return@mapNotNull null
            // One that cannot be read is still listed, without its photo, so that it can expire or be deleted.
            FaceCapture(id, taken, runCatching { check(Files.size(file) <= MAX_BYTES); unprotect(Files.readAllBytes(file)) }.getOrDefault(ByteArray(0)))
        }
    }

    override fun save(capture: FaceCapture) {
        Files.createDirectories(directory)
        val temporary = Files.createTempFile(directory, "", ".tmp")
        try {
            Files.write(temporary, protect(capture.jpeg))
            try { Files.move(temporary, file(capture.id), StandardCopyOption.ATOMIC_MOVE) }
            catch (_: AtomicMoveNotSupportedException) { Files.move(temporary, file(capture.id)) }
        } finally { Files.deleteIfExists(temporary) }
    }

    override fun delete(id: String) { Files.deleteIfExists(file(id)) }

    override fun clear() {
        if (Files.notExists(directory)) return
        (files("*$EXTENSION") + files("*.tmp")).forEach(Files::deleteIfExists)
    }

    private fun file(id: String) = directory.resolve(id + EXTENSION)
    private fun files(pattern: String) = Files.newDirectoryStream(directory, pattern).use { it.toList() }

    private companion object { const val EXTENSION = ".dpapi"; const val MAX_BYTES = 4L * 1024 * 1024 }
}

/** Cuts the head out of the image, not the whole room. */
internal fun UprightImage.photo(face: Face): BufferedImage {
    val side = maxOf(face.width, face.height) * 1.7f
    val out = side.roundToInt().coerceIn(64, 320); val step = side / out
    val left = face.left + face.width / 2 - side / 2; val top = face.top + face.height / 2 - side / 2
    val picture = BufferedImage(out, out, BufferedImage.TYPE_INT_RGB); val rgb = FloatArray(3)
    for (y in 0 until out) for (x in 0 until out) {
        read(left + (x + .5f) * step - .5f, top + (y + .5f) * step - .5f, rgb)
        picture.setRGB(x, y, (rgb[0].toInt() shl 16) or (rgb[1].toInt() shl 8) or rgb[2].toInt())
    }
    return picture
}

internal fun BufferedImage.jpeg(): ByteArray = ByteArrayOutputStream().also { if (!ImageIO.write(this, "jpg", it)) throw IOException("JPEG no disponible") }.toByteArray()

/** From the side a face says little about whose it is, and the same person would be captured again. */
internal fun Face.looksAhead(): Boolean {
    val eyes = abs(points[2] - points[0])
    return eyes > width * .25f && abs(points[4] - (points[0] + points[2]) / 2) < eyes * .4f
}

/**
 * Tells apart the faces that nobody registered, to capture each of them once. The numbers that identify them stay in
 * memory and are lost when the detection is turned off.
 */
internal class Strangers {
    internal class Stranger(var last: Long) {
        val templates = mutableListOf<FloatArray>()
        /** Other poses and lights of the same face, learned while it was followed. They never name anyone. */
        val samples = mutableListOf<FloatArray>()
        var place: Face? = null
        fun likeness(template: FloatArray) = maxOf(if (templates.isEmpty()) -1f else FaceMath.likeness(average, template), samples.maxOfOrNull { FaceMath.likeness(it, template) } ?: -1f)
        val average get() = FaceMath.unit(FloatArray(FaceMath.TEMPLATE) { i -> templates.sumOf { it[i].toDouble() }.toFloat() })
        var photo: BufferedImage? = null
        var surest = 0f
        /** Of its capture, once there is one. */
        var capture: String? = null
    }
    private val all = mutableListOf<Stranger>()
    /** Where someone registered was, and when: from the side or in bad light they may look like nobody for a while. */
    private val registered = mutableListOf<Pair<Face, Long>>()

    fun recognized(now: Long, face: Face) { registered.removeAll { now - it.second > FOLLOWED_MILLIS || follows(it.first, face) }; registered += face to now }
    private fun follows(before: Face?, face: Face) = before != null && FaceMath.overlap(before, face) >= SAME_PLACE

    /** Returns a face that has just been seen often enough and resembles none of [people]. */
    fun look(now: Long, image: UprightImage, face: Face, template: FloatArray, people: List<RegisteredFace>): Stranger? {
        all.removeAll { it.capture == null && now - it.last > FacePresence.ABSENT_MILLIS }
        if (registered.any { now - it.second <= FOLLOWED_MILLIS && follows(it.first, face) }) { recognized(now, face); return null }
        // The same person may look like someone else after moving, so whoever is where a face just was is still that face.
        val followed = all.filter { now - it.last <= FOLLOWED_MILLIS && follows(it.place, face) }.maxByOrNull { FaceMath.overlap(it.place!!, face) }
        val clear = face.width >= SMALLEST && face.score >= SUREST && face.looksAhead()
        if (!clear) { followed?.let { it.last = now; it.place = face }; return null }
        val known = all.maxByOrNull { it.likeness(template) }?.takeIf { it.likeness(template) >= FaceWatch.ALIKE }
        if (known != null && followed != null && followed !== known && followed.capture == null) all.remove(followed)
        val stranger = known ?: followed ?: Stranger(now).also { all += it; if (all.size > MOST) all.removeAt(0) }
        stranger.last = now; stranger.place = face
        if (stranger.capture != null) {
            if (stranger === followed && stranger.likeness(template) < NEW_POSE) { stranger.samples += template; if (stranger.samples.size > POSES) stranger.samples.removeAt(0) }
            return null
        }
        stranger.templates += template
        if (face.score > stranger.surest) { stranger.surest = face.score; stranger.photo = image.photo(face) }
        if (stranger.templates.size < FacePresence.LOOKS) return null
        // Someone registered, in bad light, may look unknown for a moment.
        if (people.any { FaceMath.likeness(it.template, stranger.average) >= SIMILAR }) { all.remove(stranger); return null }
        return stranger
    }

    fun captured(stranger: Stranger, id: String) { stranger.capture = id; stranger.photo = null }
    /** After a failed save, it is tried again with new looks. */
    fun drop(stranger: Stranger) { all.remove(stranger) }
    fun templateOf(capture: String): FloatArray? = all.firstOrNull { it.capture == capture }?.average
    fun registered(template: FloatArray) { all.removeAll { FaceMath.likeness(it.average, template) >= FaceWatch.ALIKE } }
    /** Its photo was not good enough: it goes on with new looks. */
    fun retry(stranger: Stranger) { stranger.templates.clear(); stranger.photo = null; stranger.surest = 0f }
    fun clear() { all.clear(); registered.clear() }

    private companion object { const val SMALLEST = 60f; const val SUREST = .8f; const val SIMILAR = .3f; const val MOST = 200
        const val FOLLOWED_MILLIS = 1_500L; const val SAME_PLACE = .4f; const val NEW_POSE = .6f; const val POSES = 12 }
}
