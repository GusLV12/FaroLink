package com.farolink.desktop

import com.farolink.protocol.AUDIO_FRAME_BYTES
import com.farolink.protocol.AudioTimeline
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioBlockClockTest {
    private val block = ByteArray(AUDIO_FRAME_BYTES) { 1 }

    /** Bytes that the phone would write as sound and as inserted silence. */
    private fun record(times: List<Long>): Pair<Long, Long> {
        val timeline = AudioTimeline(times.first())
        var sound = 0L; var silence = 0L
        times.forEach { at -> timeline.add(at, block) { bytes, _, size -> if (bytes === block) sound += size else silence += size } }
        return sound to silence
    }

    @Test fun `audio delivered in bursts keeps the sound without silences`() {
        val clock = AudioBlockClock(20_000)
        // Two blocks arrive together every 40 ms, as Windows delivers them on the lab PC.
        val arrivals = List(500) { 1_000_000L + it / 2 * 40_000L }
        val (sound, silence) = record(arrivals.map(clock::stamp))
        assertEquals(0L, silence)
        // Settling on the right time may trim one block at most.
        assertTrue("lost ${500L * AUDIO_FRAME_BYTES - sound} bytes", sound >= 499L * AUDIO_FRAME_BYTES)
    }

    @Test fun `a late read does not move the audio`() {
        val clock = AudioBlockClock(20_000)
        val stamps = List(300) { clock.stamp(it * 20_000L + if (it % 7 == 3) 60_000 else 0) }
        assertEquals(List(300) { it * 20_000L }, stamps)
    }

    @Test fun `a real loss moves the audio that follows`() {
        val clock = AudioBlockClock(20_000)
        val stamps = List(200) { clock.stamp(it * 20_000L + if (it >= 60) 300_000 else 0) }
        assertEquals(199 * 20_000L + 300_000, stamps.last())
        assertEquals("one single jump", 1, stamps.zipWithNext().count { (a, b) -> b - a != 20_000L })
    }

    @Test fun `one long stall adds no silence and loses no sound`() {
        val clock = AudioBlockClock(20_000)
        // The PC stops reading for 320 ms and then catches up with everything that was waiting.
        val times = List(400) { maxOf(it * 20_000L, if (it in 100..115) 116 * 20_000L else 0) }
        val (sound, silence) = record(times.map(clock::stamp))
        assertEquals(400L * AUDIO_FRAME_BYTES, sound)
        assertEquals(0L, silence)
    }

    @Test fun `slow clock drift is followed`() {
        val clock = AudioBlockClock(20_000)
        // The sound card runs 0.02 % slow: 120 ms after ten minutes.
        val last = (0 until 30_000).map { it * 20_004L to clock.stamp(it * 20_004L) }.last()
        assertTrue("error ${last.first - last.second} µs", kotlin.math.abs(last.first - last.second) < 15_000)
    }
}
