package com.farolink.app

import com.farolink.protocol.AUDIO_FRAME_BYTES
import com.farolink.protocol.AudioChunk
import com.farolink.protocol.AudioTimeline
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PcAudioLeadTest {
    private val sound = ByteArray(AUDIO_FRAME_BYTES) { 1 }
    private fun block(index: Int) = AudioChunk(1, index * 20_000L, sound)

    /** The video begins at 100 ms, but its start is only known at 300 ms. */
    @Test fun soundHeardBeforeTheStartIsReportedIsKept() {
        val lead = PcAudioLead()
        repeat(15) { lead.add(block(it)) }
        val written = java.io.ByteArrayOutputStream()
        val timeline = AudioTimeline(startUs = 100_000)
        lead.drain().forEach { timeline.add(it.ptsUs, it.pcm, written::write) }
        timeline.add(block(15).ptsUs, sound, written::write)

        assertEquals(11 * AUDIO_FRAME_BYTES, written.size())
        assertTrue("The recording begins with silence", written.toByteArray().all { it == 1.toByte() })
    }

    @Test fun onlyTheLatestBlocksAreKeptAndTheyAreGivenOnce() {
        val lead = PcAudioLead(limit = 3)
        repeat(5) { lead.add(block(it)) }
        assertEquals(listOf(40_000L, 60_000L, 80_000L), lead.drain().map { it.ptsUs })
        assertTrue(lead.drain().isEmpty())
    }
}
