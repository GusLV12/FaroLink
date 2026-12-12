package com.farolink.protocol

import java.io.DataInputStream

const val AUDIO_SAMPLE_RATE = 48_000
/** 20 ms of mono 16-bit PCM. */
const val AUDIO_FRAME_BYTES = 1_920

data class AudioDevice(val id: String, val name: String)
data class AudioChunk(val generation: Long, val ptsUs: Long, val pcm: ByteArray)

/** Wire format for the PC audio source. All frames travel inside the authenticated TLS channel. */
object AudioMessages {
    const val MAX_DEVICES = 16
    private const val MAX_TEXT = 96
    private const val MAX_PCM = 8_192

    fun encodeDevices(devices: List<AudioDevice>): ByteArray = SessionMessages.encode {
        val bounded = devices.take(MAX_DEVICES)
        writeByte(bounded.size)
        bounded.forEach { writeUTF(it.id.take(MAX_TEXT)); writeUTF(it.name.take(MAX_TEXT)) }
    }
    fun decodeDevices(bytes: ByteArray): List<AudioDevice> = parse(bytes) {
        val count = readUnsignedByte()
        if (count > MAX_DEVICES) throw ProtocolViolation("Demasiados dispositivos de audio")
        List(count) { AudioDevice(readUTF().also { id -> require(id.isNotBlank() && id.length <= MAX_TEXT) }, readUTF().also { name -> require(name.length <= MAX_TEXT) }) }
    }

    /** An empty id stops the PC capture. */
    fun encodeSelect(id: String, generation: Long): ByteArray = SessionMessages.encode { writeUTF(id.take(MAX_TEXT)); writeLong(generation) }
    fun decodeSelect(bytes: ByteArray): Pair<String, Long> = parse(bytes) { readUTF().also { require(it.length <= MAX_TEXT) } to readLong() }

    fun encodeData(chunk: AudioChunk): ByteArray {
        require(chunk.pcm.size in 2..MAX_PCM && chunk.pcm.size % 2 == 0)
        return SessionMessages.encode { writeLong(chunk.generation); writeLong(chunk.ptsUs); write(chunk.pcm) }
    }
    fun decodeData(bytes: ByteArray): AudioChunk = parse(bytes) {
        val generation = readLong(); val pts = readLong()
        val size = available()
        if (size !in 2..MAX_PCM || size % 2 != 0) throw ProtocolViolation("Bloque de audio inválido")
        AudioChunk(generation, pts, ByteArray(size).also { readFully(it) })
    }

    fun encodeGeneration(generation: Long): ByteArray = SessionMessages.encode { writeLong(generation) }
    fun decodeGeneration(bytes: ByteArray): Long = parse(bytes) { readLong() }

    fun encodePing(sentUs: Long): ByteArray = SessionMessages.encode { writeLong(sentUs) }
    fun decodePing(bytes: ByteArray): Long = parse(bytes) { readLong() }
    fun encodePong(sentUs: Long, pcUs: Long): ByteArray = SessionMessages.encode { writeLong(sentUs); writeLong(pcUs) }
    fun decodePong(bytes: ByteArray): Pair<Long, Long> = parse(bytes) { readLong() to readLong() }

    private fun <T> parse(bytes: ByteArray, read: DataInputStream.() -> T): T = try {
        SessionMessages.decode(bytes, read)
    } catch (e: ProtocolViolation) { throw e } catch (_: Exception) { throw ProtocolViolation("Mensaje de audio inválido") }
}

/** Keeps the lowest-latency round trip: the PC clock minus the phone clock, in microseconds. */
class ClockSync {
    @Volatile var offsetUs: Long? = null; private set
    private var bestRoundTrip = Long.MAX_VALUE
    @Synchronized fun onPong(sentUs: Long, pcUs: Long, receivedUs: Long) {
        val roundTrip = receivedUs - sentUs
        if (roundTrip < 0 || roundTrip >= bestRoundTrip) return
        bestRoundTrip = roundTrip
        offsetUs = pcUs - (sentUs + roundTrip / 2)
    }
    @Synchronized fun reset() { offsetUs = null; bestRoundTrip = Long.MAX_VALUE }
    /** Phone-clock time of a PC timestamp, or null while there is no measurement. */
    fun toPhoneUs(pcUs: Long): Long? = offsetUs?.let { pcUs - it }
}

/**
 * Places audio blocks on a sample-accurate timeline starting at [startUs]. Gaps become silence,
 * overlaps are trimmed, so the output length always matches the elapsed recording time.
 */
class AudioTimeline(private val startUs: Long, private val sampleRate: Int = AUDIO_SAMPLE_RATE, toleranceSamples: Int = sampleRate / 100) {
    private val tolerance = toleranceSamples.toLong()
    var writtenSamples = 0L; private set
    fun add(ptsUs: Long, pcm: ByteArray, sink: (ByteArray, Int, Int) -> Unit) {
        require(pcm.size % 2 == 0)
        val samples = pcm.size / 2
        val target = Math.round((ptsUs - startUs) * sampleRate / 1_000_000.0)
        var skip = 0
        when {
            target > writtenSamples + tolerance -> silence(target - writtenSamples, sink)
            target < writtenSamples - tolerance -> skip = (writtenSamples - target).coerceAtMost(samples.toLong()).toInt()
        }
        if (skip < samples) {
            sink(pcm, skip * 2, (samples - skip) * 2)
            writtenSamples += samples - skip
        }
    }
    /** Fills with silence until [endUs] so the audio is never shorter than the video. */
    fun padTo(endUs: Long, sink: (ByteArray, Int, Int) -> Unit) {
        val target = Math.round((endUs - startUs) * sampleRate / 1_000_000.0)
        if (target > writtenSamples) silence(target - writtenSamples, sink)
    }
    private fun silence(samples: Long, sink: (ByteArray, Int, Int) -> Unit) {
        val block = ByteArray(minOf(samples, 4_800L).toInt() * 2)
        var left = samples
        while (left > 0) {
            val n = minOf(left, (block.size / 2).toLong()).toInt()
            sink(block, 0, n * 2); left -= n; writtenSamples += n
        }
    }
}
