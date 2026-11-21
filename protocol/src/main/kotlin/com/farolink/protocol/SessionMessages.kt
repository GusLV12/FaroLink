package com.farolink.protocol

import java.io.*

object SessionMessages {
    fun hello(name: String, ticket: PairingTicket?): ByteArray = encode {
        writeUTF(name.take(48)); writeUTF(ticket?.let(PairingQr::encode).orEmpty())
    }
    fun readHello(bytes: ByteArray): Pair<String, PairingTicket?> = decode(bytes) {
        val name = readUTF()
        require(name.isNotBlank() && name.length <= 48)
        val qr = readUTF()
        name to if (qr.isEmpty()) null else ((PairingQr.decode(qr) as? QrValidation.Valid)?.ticket ?: throw ProtocolViolation("QR inválido o vencido"))
    }
    fun encode(write: DataOutputStream.() -> Unit): ByteArray = ByteArrayOutputStream().use { bytes ->
        DataOutputStream(bytes).use { it.write() }; bytes.toByteArray()
    }
    fun <T> decode(bytes: ByteArray, read: DataInputStream.() -> T): T = DataInputStream(ByteArrayInputStream(bytes)).use {
        val result = read.invoke(it); require(it.available() == 0) { "Datos adicionales" }; result
    }
}

data class VideoSample(val id: Long, val timestampUs: Long, val flags: Int, val bytes: ByteArray)
object VideoFragments {
    const val MAX_SAMPLE = 2 * 1024 * 1024
    const val CHUNK = 60 * 1024
    fun split(sample: VideoSample): List<ProtocolFrame> {
        require(sample.bytes.size in 1..MAX_SAMPLE)
        return (sample.bytes.indices step CHUNK).map { offset ->
            ProtocolFrame(FrameType.VIDEO_DATA, SessionMessages.encode {
                writeLong(sample.id); writeLong(sample.timestampUs); writeInt(sample.flags)
                writeInt(sample.bytes.size); writeInt(offset)
                write(sample.bytes, offset, minOf(CHUNK, sample.bytes.size - offset))
            })
        }
    }
}
class VideoAssembler {
    private var current: ByteArray? = null
    private var offset = 0
    private var id = -1L
    private var timestamp = 0L
    private var flags = 0
    fun accept(payload: ByteArray): VideoSample? = DataInputStream(ByteArrayInputStream(payload)).use {
        val nextId = it.readLong(); val nextTs = it.readLong(); val nextFlags = it.readInt()
        val total = it.readInt(); val start = it.readInt(); val size = it.available()
        if (total !in 1..VideoFragments.MAX_SAMPLE || start < 0 || size !in 1..VideoFragments.CHUNK || start > total - size) throw ProtocolViolation("Fragmento de vídeo inválido")
        if (start == 0) { current = ByteArray(total); offset = 0; id = nextId; timestamp = nextTs; flags = nextFlags }
        val target = current ?: throw ProtocolViolation("Fragmento sin inicio")
        if (nextId != id || nextTs != timestamp || nextFlags != flags || total != target.size || start != offset) throw ProtocolViolation("Fragmentos fuera de orden")
        it.readFully(target, offset, size); offset += size
        if (offset == target.size) { current = null; VideoSample(id, timestamp, flags, target) } else null
    }
}
