package com.farolink.protocol

import org.junit.Assert.*
import org.junit.Test

class VideoProfileTest {
    @Test fun `valid configurations round trip across profiles`() {
        for ((w, h) in VideoProfile.SUPPORTED_SIZES) for (fps in VideoProfile.SUPPORTED_RATES) {
            val config = VideoConfiguration(VideoProfile(w, h, fps), 270, 42)
            assertEquals(config, VideoConfiguration.decode(config.encode()))
        }
    }
    @Test fun `reject incompatible and invalid configurations`() {
        assertThrows(IllegalArgumentException::class.java) { VideoProfile(1921, 1080, 30) }
        assertThrows(IllegalArgumentException::class.java) { VideoProfile(1280, 720, 120) }
        assertThrows(ProtocolViolation::class.java) { VideoConfiguration.decode(ByteArray(12)) }
        assertThrows(ProtocolViolation::class.java) { VideoConfiguration.decode(VideoConfiguration(VideoProfile.DEFAULT, 0).encode() + 1) }
    }
    @Test fun `configuration result preserves profile and rejects malformed acknowledgement`() {
        val result = VideoConfigurationResult(VideoConfiguration(VideoProfile.DEFAULT, 90), false)
        assertEquals(result, VideoConfigurationResult.decode(result.encode()))
        assertThrows(ProtocolViolation::class.java) { VideoConfigurationResult.decode(byteArrayOf(2)) }
        assertThrows(ProtocolViolation::class.java) { VideoConfigurationResult.decode(result.encode() + 1) }
    }
    @Test fun `rate meter handles idle expiry and reversed clocks`() {
        val meter = FrameRateMeter(1_000_000_000L)
        repeat(31) { meter.mark(it * 33_333_333L) }
        assertEquals(30.0, meter.rate(1_000_000_000L), 0.01)
        assertEquals(0.0, meter.rate(3_000_000_000L), 0.0)
        meter.mark(5_000_000_000L); meter.mark(4_000_000_000L)
        assertEquals(0.0, meter.rate(4_000_000_000L), 0.0)
    }
    @Test fun `statistics count freezes once and include ongoing stalls`() {
        val meter = VideoStatisticsMeter()
        meter.mark(1_000_000_000); meter.mark(2_000_000_000); meter.mark(5_000_000_001)
        assertEquals(1L, meter.snapshot(5_000_000_001).freezes)
        val stalled = meter.snapshot(8_000_000_002)
        assertEquals(2L, stalled.freezes)
        assertEquals(3000L, stalled.longestGapMillis)
        assertTrue(stalled.averageFps < 1.0)
        meter.mark(8_000_000_002)
        assertEquals(2L, meter.snapshot(8_000_000_002).freezes)
        meter.reset(); assertEquals(0L, meter.snapshot(9_000_000_000).frames)
    }
}
