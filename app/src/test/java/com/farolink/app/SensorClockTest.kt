package com.farolink.app

import com.farolink.protocol.FrameRateMeter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SensorClockTest {
    private val frame = 16_666_667L

    @Test fun theRateSettlesAfterALateFirstResult() {
        val clock = SensorClock(); val meter = FrameRateMeter()
        var now = 0L
        for (i in 0 until 400) {
            // Another clock, with 200 ms of delay for the first frame and 30 ms for the others.
            now = 5_000_000_000L + i * frame + 30_000_000L
            clock.toNanoTime(900_000_000_000L + i * frame, if (i == 0) now + 170_000_000L else maxOf(now, 5_200_000_000L))?.let(meter::mark)
        }
        assertEquals(60.0, meter.rate(now), 0.5)
    }

    @Test fun ignoresOlderOrAbsurdTimestamps() {
        val clock = SensorClock()
        assertEquals(50L, clock.toNanoTime(1_000, 50))
        assertNull(clock.toNanoTime(999, 60))
        assertNull(clock.toNanoTime(1_000 + 86_400_000_000_000L, 70))
        clock.reset()
        assertEquals(80L, clock.toNanoTime(5, 80))
    }
}
