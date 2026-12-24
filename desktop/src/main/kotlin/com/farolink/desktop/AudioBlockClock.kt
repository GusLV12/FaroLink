package com.farolink.desktop

import kotlin.math.abs

/**
 * Dates consecutive audio blocks. Windows hands audio over in bursts, so the time a block is read says little about
 * when it was heard: blocks follow each other exactly, and the measured time only corrects slow clock drift or a real loss.
 */
internal class AudioBlockClock(private val blockUs: Long) {
    private var nextUs: Long? = null
    private var leastError = Long.MAX_VALUE
    private var measured = 0
    private var correctionUs = 0L

    /** [measuredUs] is the estimated time of the block's first sample. */
    fun stamp(measuredUs: Long): Long {
        val expected = nextUs ?: measuredUs
        if (correctionUs == 0L) {
            // Delays only make a block look late, so the smallest error of a period is the most accurate one.
            leastError = minOf(leastError, measuredUs - expected)
            if (++measured == PERIOD_BLOCKS) {
                if (abs(leastError) > DEAD_ZONE_US) correctionUs = leastError
                leastError = Long.MAX_VALUE; measured = 0
            }
        }
        // Lost audio leaves every later block late: jump at once. Drift is followed too slowly to be heard.
        val step = if (correctionUs > LOSS_US) correctionUs else correctionUs.coerceIn(-MAX_STEP_US, MAX_STEP_US)
        correctionUs -= step
        nextUs = expected + step + blockUs
        return expected + step
    }

    private companion object {
        const val PERIOD_BLOCKS = 50
        const val DEAD_ZONE_US = 10_000L
        const val MAX_STEP_US = 100L
        const val LOSS_US = 40_000L
    }
}
