package com.farolink.app

import android.media.MediaCodec
import android.media.MediaFormat
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/** The encoder delays sound without saying so, which left it behind the picture. Uses this phone's real AAC codecs. */
class AudioDelayTest {
    @Test fun encodedSoundKeepsItsTime() {
        val clicks = listOf(500_000L, 1_500_000L, 2_500_000L)
        val pcm = File.createTempFile("clicks", ".pcm", InstrumentationRegistry.getInstrumentation().targetContext.cacheDir)
        val heard = try {
            pcm.writeBytes(clickTrack(clicks))
            heardClicks(PcAudioMuxer.encodeAac(pcm, RATE))
        } finally { pcm.delete() }

        assertEquals("Heard at $heard", clicks.size, heard.size)
        clicks.zip(heard).forEach { (sent, got) -> assertEquals("Heard at $heard", sent.toDouble(), got.toDouble(), 3_000.0) }
    }

    /** Three seconds of silence with a one millisecond burst at each time. */
    private fun clickTrack(timesUs: List<Long>): ByteArray {
        val samples = ByteBuffer.allocate(RATE * 3 * 2).order(ByteOrder.LITTLE_ENDIAN)
        timesUs.forEach { time ->
            val first = (time * RATE / 1_000_000).toInt()
            for (i in first until first + RATE / 1_000) samples.putShort(i * 2, if (i % 2 == 0) 20_000 else -20_000)
        }
        return samples.array()
    }

    private fun heardClicks(track: PcAudioMuxer.AacTrack): List<Long> {
        val codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        val heard = mutableListOf<Long>()
        try {
            codec.configure(track.format, null, null, 0)
            codec.start()
            val info = MediaCodec.BufferInfo()
            val deadline = System.nanoTime() + 20_000_000_000L
            var next = 0
            while (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM == 0) {
                check(System.nanoTime() < deadline) { "The decoder did not finish" }
                if (next <= track.samples.size) codec.dequeueInputBuffer(10_000).takeIf { it >= 0 }?.let { index ->
                    val sample = track.samples.getOrNull(next++)
                    if (sample == null) codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    else { codec.getInputBuffer(index)!!.apply { clear(); put(sample.bytes) }; codec.queueInputBuffer(index, 0, sample.bytes.size, sample.ptsUs, 0) }
                }
                val index = codec.dequeueOutputBuffer(info, 10_000)
                if (index < 0) continue
                val sound = codec.getOutputBuffer(index)!!.apply { position(info.offset); limit(info.offset + info.size) }.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                for (i in 0 until sound.remaining()) {
                    val time = info.presentationTimeUs + i * 1_000_000L / RATE
                    if (abs(sound[i].toInt()) > 6_000 && (heard.isEmpty() || time - heard.last() > 200_000)) heard += time
                }
                codec.releaseOutputBuffer(index, false)
            }
        } finally { runCatching { codec.stop() }; codec.release() }
        return heard
    }

    private companion object { const val RATE = 48_000 }
}
