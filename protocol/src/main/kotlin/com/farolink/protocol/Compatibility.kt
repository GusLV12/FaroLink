package com.farolink.protocol

import java.io.DataInputStream
import java.io.DataOutputStream
import javax.net.ssl.SSLEngine

/** The video that one side can receive. */
data class VideoSupport(val codecs: Set<String>, val profiles: Set<VideoProfile>) {
    fun accepts(profile: VideoProfile, codec: String = H264) = codec in codecs && profile in profiles

    internal fun write(output: DataOutputStream) = with(output) {
        writeInt(codecs.size); codecs.forEach(::writeUTF)
        writeInt(profiles.size); profiles.forEach { writeInt(it.width); writeInt(it.height); writeInt(it.fps) }
    }

    companion object {
        const val H264 = "h264"
        private const val MOST = 64

        /** A later version may know more qualities: those that this one does not know are left out. */
        internal fun read(input: DataInputStream): VideoSupport = with(input) {
            fun count() = readInt().also { require(it in 0..MOST) }
            val codecs = List(count()) { readUTF() }.toSet()
            val profiles = List(count()) { Triple(readInt(), readInt(), readInt()) }
            VideoSupport(codecs, profiles.mapNotNull { (width, height, fps) -> runCatching { VideoProfile(width, height, fps) }.getOrNull() }.toSet())
        }
    }
}

/**
 * What each side says about itself before anything else. [oldest] and [newest] are the protocol versions that it
 * understands, and [video] is what it can receive, or null when it does not say. The byte that opens every frame belongs to the framing and does not change with them.
 */
data class PeerInfo(val app: String, val oldest: Int, val newest: Int, val video: VideoSupport? = null) {
    init {
        require(app.matches(Regex("[0-9A-Za-z.+-]{1,32}"))) { "Versión inválida" }
        require(oldest in 1..newest) { "Rango inválido" }
    }
    fun encode(): ByteArray = SessionMessages.encode { writeUTF(app); writeInt(oldest); writeInt(newest); video?.write(this) }

    /** The newest protocol that both understand. The message tells the user which side to update. */
    fun agree(peer: PeerInfo): Int {
        if (peer.newest < oldest) throw ProtocolViolation("El otro equipo usa FaroLink ${peer.app}, demasiado antiguo para esta versión. Actualízalo.")
        if (peer.oldest > newest) throw ProtocolViolation("El otro equipo usa FaroLink ${peer.app}, que ya no admite esta versión. Actualiza FaroLink en este equipo.")
        return minOf(newest, peer.newest)
    }

    companion object {
        /** Raise the second number for a change that older versions cannot ignore, and the first when they stop being supported. */
        val OWN = PeerInfo(BuildInfo.VERSION, 4, 4)

        /** Fields that a later version adds at the end are ignored. */
        fun decode(bytes: ByteArray): PeerInfo = try {
            DataInputStream(bytes.inputStream()).use { input ->
                val peer = PeerInfo(input.readUTF(), input.readInt(), input.readInt())
                // Versions from 0.2.26 to 0.2.37 end here.
                peer.copy(video = runCatching { VideoSupport.read(input) }.getOrNull())
            }
        } catch (_: Exception) { throw ProtocolViolation("El otro equipo no informó bien su versión de FaroLink.") }
    }
}

/**
 * Versions up to 0.2.25 end the session when they receive a message that they do not know, so it is not possible to ask
 * them inside it. Both sides offer this name in the TLS greeting instead, where the old versions ignore it.
 */
object VersionGreeting {
    const val NAME = "farolink/peer-info"
    /** Not for Android before 10, whose engines lack this method: there the TLS library offers its own. */
    fun offer(engine: SSLEngine): SSLEngine = engine.apply { sslParameters = sslParameters.apply { applicationProtocols = arrayOf(NAME) } }
    fun accepted(engine: SSLEngine): Boolean = engine.applicationProtocol == NAME
}
