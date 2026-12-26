package com.farolink.protocol

import java.io.DataInputStream
import javax.net.ssl.SSLEngine

/**
 * What each side says about itself before anything else. [oldest] and [newest] are the protocol versions that it
 * understands. The byte that opens every frame belongs to the framing and does not change with them.
 */
data class PeerInfo(val app: String, val oldest: Int, val newest: Int) {
    init {
        require(app.matches(Regex("[0-9A-Za-z.+-]{1,32}"))) { "Versión inválida" }
        require(oldest in 1..newest) { "Rango inválido" }
    }
    fun encode(): ByteArray = SessionMessages.encode { writeUTF(app); writeInt(oldest); writeInt(newest) }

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
            DataInputStream(bytes.inputStream()).use { PeerInfo(it.readUTF(), it.readInt(), it.readInt()) }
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
