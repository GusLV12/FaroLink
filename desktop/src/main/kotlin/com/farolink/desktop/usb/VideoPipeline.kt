package com.farolink.desktop.usb

import com.farolink.protocol.*
import java.util.ArrayDeque

interface VideoCodec {
    fun create(profile: VideoProfile): Long
    fun decode(handle: Long, sample: VideoSample): ByteArray?
    fun destroy(handle: Long)
}

object NativeVideoCodec : VideoCodec {
    override fun create(profile: VideoProfile) = NativeVideo.create(profile.width, profile.height, profile.fps)
    override fun decode(handle: Long, sample: VideoSample) = NativeVideo.decode(handle, sample.bytes, sample.timestampUs)
    override fun destroy(handle: Long) = NativeVideo.destroy(handle)
}

/** Opens a decoder for each size, to tell the phone what this PC can receive. Null when none opens: the session will then say why. */
internal fun videoSupport(codec: VideoCodec): VideoSupport? {
    val sizes = VideoProfile.SUPPORTED_SIZES.filter { (width, height) -> runCatching { codec.destroy(codec.create(VideoProfile(width, height, 30))) }.isSuccess }
    if (sizes.isEmpty()) return null
    return VideoSupport(setOf(VideoSupport.H264), sizes.flatMap { (width, height) -> VideoProfile.SUPPORTED_RATES.map { VideoProfile(width, height, it) } }.toSet())
}

/**
 * Decodes and shows video on its own thread. The USB thread also answers the phone, which ends the session after 4.8 s
 * of silence, so it must never wait for a decoder that a busy PC has slowed down.
 */
class VideoPipeline(
    private val codec: VideoCodec,
    private val reply: (ProtocolFrame) -> Unit,
    private val onFrame: (ByteArray, Int) -> Unit,
    private val onFailure: (Exception) -> Unit,
) : AutoCloseable {
    private sealed interface Work
    private class Configure(val configuration: VideoConfiguration) : Work
    private class Decode(val sample: VideoSample) : Work

    private val lock = Object()
    private val queue = ArrayDeque<Work>()
    private var waitingForKey = false
    private var closed = false
    private val worker = Thread(::work, "farolink-video").apply { isDaemon = true; start() }

    fun configure(configuration: VideoConfiguration) = synchronized(lock) {
        queue.clear()
        waitingForKey = false
        queue.add(Configure(configuration)); lock.notifyAll()
    }

    /** Never blocks. When the decoder falls behind, skips to the next key frame instead of adding delay. */
    fun accept(sample: VideoSample) = synchronized(lock) {
        if (closed) return@synchronized
        val codecSetup = sample.flags and CODEC_CONFIG != 0
        if (!codecSetup && queue.size >= MAX_PENDING) {
            queue.removeIf { it is Decode && it.sample.flags and CODEC_CONFIG == 0 }
            waitingForKey = true
        }
        if (waitingForKey && !codecSetup) {
            if (sample.flags and KEY_FRAME == 0) return@synchronized
            waitingForKey = false
        }
        queue.add(Decode(sample)); lock.notifyAll()
    }

    override fun close() = synchronized(lock) { closed = true; queue.clear(); lock.notifyAll() }

    /** The native decoder belongs to the thread that creates it, so this thread also releases it. */
    private fun work() {
        var decoder = 0L
        var profile: VideoProfile? = null
        var active: VideoConfiguration? = null
        var announced = false
        try {
            while (true) {
                val work = synchronized(lock) {
                    while (!closed && queue.isEmpty()) lock.wait()
                    if (closed) null else queue.poll()
                } ?: break
                when (work) {
                    is Configure -> {
                        active = null
                        val accepted = try {
                            if (decoder == 0L || profile != work.configuration.profile) {
                                val replacement = codec.create(work.configuration.profile)
                                if (decoder != 0L) codec.destroy(decoder)
                                decoder = replacement; profile = work.configuration.profile
                            }
                            active = work.configuration; announced = false
                            true
                        } catch (_: Exception) { false }
                        send(ProtocolFrame(FrameType.VIDEO_CONFIG_RESULT, VideoConfigurationResult(work.configuration, accepted).encode()))
                    }
                    is Decode -> {
                        val configuration = active ?: continue
                        val pixels = codec.decode(decoder, work.sample) ?: continue
                        if (synchronized(lock) { closed }) break
                        onFrame(pixels, configuration.rotation)
                        if (!announced) { announced = true; send(ProtocolFrame(FrameType.VIDEO_CONFIG_READY, configuration.encode())) }
                    }
                }
            }
        } catch (e: Exception) {
            if (!synchronized(lock) { closed }) onFailure(e)
        } finally { if (decoder != 0L) codec.destroy(decoder) }
    }
    /** A session that is already closing reports its own reason; a late reply must not replace it. */
    private fun send(frame: ProtocolFrame) { runCatching { reply(frame) } }

    companion object {
        const val MAX_PENDING = 30
        private const val KEY_FRAME = 1
        private const val CODEC_CONFIG = 2
    }
}
