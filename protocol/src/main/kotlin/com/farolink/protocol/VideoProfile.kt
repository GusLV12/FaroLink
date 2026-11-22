package com.farolink.protocol

/** A bounded profile is safe to allocate and transmit before the camera is opened. */
data class VideoProfile(val width: Int, val height: Int, val fps: Int) {
    init {
        require(width to height in SUPPORTED_SIZES) { "Resolución no admitida" }
        require(fps in SUPPORTED_RATES) { "FPS no admitidos" }
    }

    companion object {
        val SUPPORTED_SIZES = setOf(640 to 480, 1280 to 720, 1920 to 1080)
        val SUPPORTED_RATES = setOf(15, 30, 60)
        val DEFAULT = VideoProfile(1280, 720, 30)
    }
}

data class VideoConfiguration(val profile: VideoProfile, val rotation: Int, val generation: Long = 0) {
    init { require(rotation in setOf(0, 90, 180, 270)) { "Orientación inválida" } }
    fun encode(): ByteArray = SessionMessages.encode {
        writeInt(VERSION); writeInt(profile.width); writeInt(profile.height); writeInt(profile.fps); writeInt(rotation); writeLong(generation)
    }

    companion object {
        private const val VERSION = 3
        fun decode(bytes: ByteArray): VideoConfiguration = try {
            SessionMessages.decode(bytes) {
                if (readInt() != VERSION) throw ProtocolViolation("Versión de vídeo incompatible. Actualiza Android y Desktop.")
                VideoConfiguration(VideoProfile(readInt(), readInt(), readInt()), readInt(), readLong())
            }
        } catch (e: ProtocolViolation) { throw e }
          catch (_: Exception) { throw ProtocolViolation("Configuración de vídeo inválida o incompatible. Actualiza Android y Desktop.") }
    }
}

data class VideoConfigurationResult(val configuration: VideoConfiguration, val accepted: Boolean) {
    fun encode(): ByteArray = SessionMessages.encode { writeBoolean(accepted); write(configuration.encode()) }
    companion object {
        fun decode(bytes: ByteArray): VideoConfigurationResult {
            if (bytes.size != 29 || bytes[0].toInt() !in 0..1) throw ProtocolViolation("Respuesta de configuración inválida")
            return VideoConfigurationResult(VideoConfiguration.decode(bytes.copyOfRange(1, bytes.size)), bytes[0].toInt() == 1)
        }
    }
}

/** Sliding-window rate, based on a monotonic clock; never includes an idle gap as a burst. */
class FrameRateMeter(private val windowNanos: Long = 3_000_000_000L) {
    init { require(windowNanos > 0) }
    private val samples = ArrayDeque<Long>()
    @Synchronized fun mark(nowNanos: Long) {
        if (samples.isNotEmpty() && nowNanos < samples.last()) samples.clear()
        samples.addLast(nowNanos)
        while (samples.size > 512) samples.removeFirst()
        trim(nowNanos)
    }
    @Synchronized fun rate(nowNanos: Long): Double {
        if (samples.isNotEmpty() && nowNanos < samples.last()) { samples.clear(); return 0.0 }
        trim(nowNanos)
        if (samples.size < 2) return 0.0
        val elapsed = samples.last() - samples.first()
        return if (elapsed <= 0) 0.0 else (samples.size - 1) * 1_000_000_000.0 / elapsed
    }
    @Synchronized fun reset() = samples.clear()
    private fun trim(nowNanos: Long) { while (samples.isNotEmpty() && nowNanos - samples.first() > windowNanos) samples.removeFirst() }
}

data class VideoStatistics(val frames: Long, val averageFps: Double, val freezes: Long, val longestGapMillis: Long)

/** Aggregate received-frame timing, including a currently ongoing freeze. */
class VideoStatisticsMeter(private val freezeThresholdNanos: Long = 2_000_000_000L) {
    init { require(freezeThresholdNanos > 0) }
    private var first: Long? = null
    private var last: Long? = null
    private var frames = 0L
    private var freezes = 0L
    private var longestGap = 0L
    @Synchronized fun mark(now: Long) {
        val previous = last
        if (previous != null && now < previous) reset()
        val lastFrame = last
        if (lastFrame == null) first = now else {
            val gap = now - lastFrame
            if (gap > freezeThresholdNanos) freezes++
            longestGap = maxOf(longestGap, gap)
        }
        last = now; frames++
    }
    @Synchronized fun snapshot(now: Long): VideoStatistics {
        val start = first ?: return VideoStatistics(0, 0.0, 0, 0)
        val end = last ?: return VideoStatistics(0, 0.0, 0, 0)
        if (now < end) return VideoStatistics(frames, 0.0, freezes, longestGap / 1_000_000)
        val elapsed = now - start
        val gap = now - end
        return VideoStatistics(frames, if (elapsed > 0 && frames > 1) (frames - 1) * 1_000_000_000.0 / elapsed else 0.0,
            freezes + if (gap > freezeThresholdNanos) 1 else 0, maxOf(longestGap, gap) / 1_000_000)
    }
    @Synchronized fun reset() { first = null; last = null; frames = 0; freezes = 0; longestGap = 0 }
}
