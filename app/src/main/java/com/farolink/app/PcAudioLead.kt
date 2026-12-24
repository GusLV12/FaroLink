package com.farolink.app

import com.farolink.protocol.AudioChunk

/** Longest wait for the PC microphone before recording anyway. Windows takes about a second to wake it. */
internal const val PC_AUDIO_WAIT_MS = 2_500L

/**
 * Keeps the last blocks that arrive before the video has a start time, about one second, so that the sound heard
 * between the first frame and its report is not lost. The timeline drops whatever is older than the video.
 */
internal class PcAudioLead(private val limit: Int = 50) {
    private val blocks = ArrayDeque<AudioChunk>()
    fun add(chunk: AudioChunk) {
        blocks.addLast(chunk)
        if (blocks.size > limit) blocks.removeFirst()
    }
    fun drain(): List<AudioChunk> = blocks.toList().also { blocks.clear() }
}
