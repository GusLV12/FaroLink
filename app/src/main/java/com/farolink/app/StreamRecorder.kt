package com.farolink.app

import android.annotation.SuppressLint
import android.app.Application
import android.content.ContentValues
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import java.nio.ByteBuffer

/**
 * Saves the encoder's own H.264 output as an MP4 for the 60 fps camera route, which has no CameraX
 * VideoCapture. Nothing is written until [open] is called by an explicit user action.
 * Video and the phone microphone share the wall clock; both start at zero on the first key frame.
 */
@RequiresApi(29)
internal class StreamRecorder(
    private val app: Application, private val rotation: Int, withAudio: Boolean, private val listener: Listener,
) {
    interface Listener {
        fun onStarted()
        /** [uri] is the saved file, or null when nothing was kept. [message] explains any problem, also when a partial file was saved. */
        fun onFinished(uri: Uri?, message: String?)
        fun onAudioFailed(message: String)
    }

    private val lock = Any()
    private var uri: Uri? = null
    private var descriptor: ParcelFileDescriptor? = null
    private var muxer: MediaMuxer? = null
    private var videoFormat: MediaFormat? = null
    private var audioFormat: MediaFormat? = null
    private var videoTrack = -1
    private var audioTrack = -1
    private var started = false
    private var stopped = false
    private var failure: String? = null
    private var videoBasePts = -1L
    /** When the first saved frame was captured; audio from any source is aligned to it. */
    @Volatile var anchorWallUs = 0L
        private set
    private var audioThread: Thread? = null
    private var audioDelayUs = 0L
    private val audioGuard = EmptyAudioGuard()
    @Volatile private var audioStop = false
    @Volatile var muted = false
    var withAudio = withAudio
        private set
    @Volatile var audioNote: String = ""
        private set

    fun open() {
        val resolver = app.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "FaroLink_" + java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.ROOT).format(java.util.Date()))
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/FaroLink")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val row = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: error("No se pudo crear el archivo en la galería.")
        uri = row
        try {
            val file = resolver.openFileDescriptor(row, "rw") ?: error("No se pudo abrir el archivo de la galería.")
            descriptor = file
            muxer = MediaMuxer(file.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4).also { it.setOrientationHint(rotation) }
            if (withAudio) try { startAudio() } catch (e: Exception) {
                withAudio = false; audioNote = "No se pudo abrir el micrófono; se graba sin audio."
            }
        } catch (e: Exception) { discard(); throw e }
    }

    fun onVideoFormat(format: MediaFormat) = synchronized(lock) { if (videoFormat == null && !stopped) videoFormat = format }

    fun onVideoFrame(buffer: ByteBuffer, info: MediaCodec.BufferInfo) {
        var begin = false
        synchronized(lock) {
            if (stopped || failure != null || info.size <= 0 || info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) return
            if (!started && !startMuxerLocked()) return
            val key = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
            if (videoBasePts < 0) {
                if (!key) return
                videoBasePts = info.presentationTimeUs
                anchorWallUs = firstFrameTimeUs(info.presentationTimeUs, System.nanoTime() / 1_000)
                begin = true
            }
            val data = buffer.duplicate().apply { position(info.offset); limit(info.offset + info.size) }
            val sample = MediaCodec.BufferInfo().apply { set(info.offset, info.size, (info.presentationTimeUs - videoBasePts).coerceAtLeast(0), info.flags) }
            try { muxer!!.writeSampleData(videoTrack, data, sample) } catch (e: Exception) { failLocked("No se pudo escribir el vídeo (${e.message ?: "error"}).") }
        }
        if (begin) listener.onStarted()
    }

    private fun startMuxerLocked(): Boolean {
        val video = videoFormat ?: return false
        if (withAudio && audioFormat == null) return false
        val target = muxer ?: return false
        videoTrack = target.addTrack(video)
        if (withAudio) audioTrack = target.addTrack(audioFormat!!)
        target.start()
        started = true
        return true
    }

    private fun failLocked(message: String) {
        if (failure == null) failure = message
        Thread({ finish() }, "farolink-record-fail").start()
    }

    fun stop() { Thread({ finish() }, "farolink-record-stop").start() }

    private fun finish() {
        synchronized(lock) { if (stopped) return; stopped = true }
        audioStop = true
        audioThread?.join(3000)
        val outcome: RecordingOutcome
        synchronized(lock) {
            val hasVideo = started && videoBasePts >= 0
            if (hasVideo && audioTrack >= 0) audioGuard.missingSample()?.let { bytes ->
                runCatching { muxer?.writeSampleData(audioTrack, ByteBuffer.wrap(bytes), MediaCodec.BufferInfo().apply { set(0, bytes.size, 0, 0) }) }
            }
            val closeError = if (hasVideo) runCatching { muxer?.stop() }.exceptionOrNull()?.let { it.message ?: "error" } else null
            outcome = recordingOutcome(failure, hasVideo, closeError)
            runCatching { muxer?.release() }
            runCatching { descriptor?.close() }
            muxer = null; descriptor = null
        }
        val saved = uri
        if (outcome.keep && saved != null) {
            runCatching { app.contentResolver.update(saved, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null) }
            listener.onFinished(saved, outcome.message)
        } else {
            saved?.let { runCatching { app.contentResolver.delete(it, null, null) } }
            listener.onFinished(null, outcome.message)
        }
    }

    private fun discard() {
        runCatching { muxer?.release() }; runCatching { descriptor?.close() }
        uri?.let { runCatching { app.contentResolver.delete(it, null, null) } }
        audioStop = true
    }

    @SuppressLint("MissingPermission")
    private fun startAudio() {
        val minimum = AudioRecord.getMinBufferSize(AUDIO_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        check(minimum > 0) { "Micrófono no disponible" }
        val record = AudioRecord(MediaRecorder.AudioSource.MIC, AUDIO_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, minimum * 2)
        if (record.state != AudioRecord.STATE_INITIALIZED) { record.release(); error("Micrófono no disponible") }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        try {
            codec.configure(MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, AUDIO_RATE, 1).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, 96_000)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16_384)
            }, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            audioDelayUs = aacDelayUs(codec.name, AUDIO_RATE)
        } catch (e: Exception) { codec.release(); record.release(); throw e }
        audioThread = Thread({ audioLoop(record, codec) }, "farolink-mic-recorder").apply { start() }
    }

    private fun audioLoop(record: AudioRecord, codec: MediaCodec) {
        val pcm = ByteArray(AUDIO_RATE / 50 * 2)
        val info = MediaCodec.BufferInfo()
        var samples = 0L
        var wallStart = -1L
        try {
            record.startRecording()
            while (!audioStop) {
                val read = record.read(pcm, 0, pcm.size)
                if (read < 0) throw java.io.IOException("Error de micrófono ($read)")
                if (read == 0) continue
                if (wallStart < 0) wallStart = System.nanoTime() / 1_000 - read / 2 * 1_000_000L / AUDIO_RATE
                if (muted) java.util.Arrays.fill(pcm, 0, read, 0)
                val index = codec.dequeueInputBuffer(10_000)
                if (index >= 0) {
                    codec.getInputBuffer(index)!!.apply { clear(); put(pcm, 0, read) }
                    codec.queueInputBuffer(index, 0, read, wallStart + samples * 1_000_000L / AUDIO_RATE, 0)
                    samples += read / 2
                }
                drainAudio(codec, info)
            }
            val last = codec.dequeueInputBuffer(100_000)
            if (last >= 0) codec.queueInputBuffer(last, 0, 0, wallStart.coerceAtLeast(0) + samples * 1_000_000L / AUDIO_RATE, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            var guard = 0
            while (guard++ < 50 && !drainAudio(codec, info)) Thread.sleep(10)
        } catch (e: Exception) {
            val early = synchronized(lock) { (!started).also { if (it) { withAudio = false; audioNote = "Se perdió el micrófono; se graba sin audio." } } }
            if (!audioStop) listener.onAudioFailed(if (early) audioNote else "Se perdió el micrófono; la grabación continúa en silencio.")
        } finally {
            runCatching { record.stop() }; record.release()
            runCatching { codec.stop() }; codec.release()
        }
    }

    /** Returns true once the end of the stream was reached. */
    private fun drainAudio(codec: MediaCodec, info: MediaCodec.BufferInfo): Boolean {
        while (true) {
            val index = codec.dequeueOutputBuffer(info, 0)
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                synchronized(lock) { if (audioFormat == null) audioFormat = codec.outputFormat }
                continue
            }
            if (index < 0) return false
            try {
                val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                if (!config && info.size > 0) writeAudio(codec.getOutputBuffer(index)!!, info)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return true
            } finally { codec.releaseOutputBuffer(index, false) }
        }
    }

    private fun writeAudio(buffer: ByteBuffer, info: MediaCodec.BufferInfo) {
      synchronized(lock) {
        if (stopped || failure != null) return
        val data = buffer.duplicate().apply { position(info.offset); limit(info.offset + info.size) }
        val relative = info.presentationTimeUs - audioDelayUs - anchorWallUs
        if (!started || videoBasePts < 0 || relative < 0) { audioGuard.skipped(ByteArray(info.size).also { data.get(it) }); return }
        val sample = MediaCodec.BufferInfo().apply { set(info.offset, info.size, relative, info.flags) }
        try { muxer!!.writeSampleData(audioTrack, data, sample); audioGuard.written() } catch (e: Exception) { failLocked("No se pudo escribir el audio (${e.message ?: "error"}).") }
      }
    }

    private companion object { const val AUDIO_RATE = 48_000 }
}
