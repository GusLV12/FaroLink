package com.farolink.desktop

import com.farolink.protocol.AUDIO_FRAME_BYTES
import com.farolink.protocol.AUDIO_SAMPLE_RATE
import com.farolink.protocol.AudioDevice
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.TargetDataLine

/** Captures audio from a Windows input device. Nothing is stored; blocks go straight to the sink. */
interface AudioCaptureProvider {
    fun devices(): List<AudioDevice>
    /** [sink] receives the PC monotonic time (µs) of the first sample plus 20 ms of PCM. [onLost] runs once if the source stops by itself. */
    fun open(id: String, sink: (Long, ByteArray) -> Unit, onLost: () -> Unit): AutoCloseable
}

object UnavailableAudioCapture : AudioCaptureProvider {
    override fun devices() = emptyList<AudioDevice>()
    override fun open(id: String, sink: (Long, ByteArray) -> Unit, onLost: () -> Unit): AutoCloseable = throw UnsupportedOperationException("Audio de la PC no disponible")
}

class JavaSoundAudioCapture : AudioCaptureProvider {
    private val format = AudioFormat(AUDIO_SAMPLE_RATE.toFloat(), 16, 1, true, false)
    private val info = DataLine.Info(TargetDataLine::class.java, format)

    override fun devices(): List<AudioDevice> {
        val result = mutableListOf<AudioDevice>()
        if (runCatching { AudioSystem.isLineSupported(info) }.getOrDefault(false)) result += AudioDevice(DEFAULT_ID, "Micrófono predeterminado de Windows")
        for (mixerInfo in AudioSystem.getMixerInfo()) {
            if (mixerInfo.name.startsWith("Port ") || result.any { it.id == mixerInfo.name }) continue
            val supported = runCatching { AudioSystem.getMixer(mixerInfo).isLineSupported(info) }.getOrDefault(false)
            if (supported) result += AudioDevice(mixerInfo.name, mixerInfo.name)
        }
        return result
    }

    override fun open(id: String, sink: (Long, ByteArray) -> Unit, onLost: () -> Unit): AutoCloseable {
        val line: TargetDataLine = if (id == DEFAULT_ID) AudioSystem.getLine(info) as TargetDataLine else {
            val mixerInfo = AudioSystem.getMixerInfo().firstOrNull { it.name == id } ?: throw IllegalArgumentException("Dispositivo de audio no encontrado")
            AudioSystem.getMixer(mixerInfo).getLine(info) as TargetDataLine
        }
        // Enough for a busy PC. Windows delivers about a quarter of it at a time, so a longer line adds delay.
        line.open(format, AUDIO_FRAME_BYTES * 20)
        line.start()
        val running = java.util.concurrent.atomic.AtomicBoolean(true)
        val thread = Thread({
            val buffer = ByteArray(AUDIO_FRAME_BYTES)
            val clock = AudioBlockClock(BLOCK_US)
            var lost = false
            try {
                while (running.get()) {
                    var filled = 0
                    while (filled < buffer.size && running.get()) {
                        val n = line.read(buffer, filled, buffer.size - filled)
                        if (n <= 0) { lost = true; break }
                        filled += n
                    }
                    if (lost || !running.get()) break
                    // What is still queued was heard after this block.
                    val queuedUs = line.available() / 2 * 1_000_000L / AUDIO_SAMPLE_RATE
                    sink(clock.stamp(System.nanoTime() / 1_000 - queuedUs - BLOCK_US), buffer.copyOf())
                }
            } catch (_: Exception) { lost = true }
            finally { runCatching { line.stop(); line.close() } }
            if (lost && running.compareAndSet(true, false)) onLost()
        }, "farolink-pc-audio").apply { isDaemon = true; priority = Thread.MAX_PRIORITY; start() }
        return AutoCloseable { running.set(false); runCatching { line.stop(); line.close() }; thread.interrupt() }
    }

    private companion object {
        const val DEFAULT_ID = "default"
        const val BLOCK_US = AUDIO_FRAME_BYTES / 2 * 1_000_000L / AUDIO_SAMPLE_RATE
    }
}
