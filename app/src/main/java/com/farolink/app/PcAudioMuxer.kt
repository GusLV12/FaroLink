package com.farolink.app

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.provider.MediaStore
import java.io.DataInputStream
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer

/**
 * Adds the PC audio (raw 16-bit mono PCM) to a recorded MP4. CameraX can only record its own microphone,
 * so the PC audio is encoded to AAC here and merged after the recording ends.
 * The original file is deleted only after the merged one has been written completely.
 */
internal object PcAudioMuxer {
    internal class AacSample(val bytes: ByteArray, val ptsUs: Long)
    internal class AacTrack(val format: MediaFormat, val samples: List<AacSample>)

    fun merge(context: Context, videoUri: Uri, pcm: File, sampleRate: Int): Uri {
        val temp = File(context.cacheDir, "farolink-merge-${System.nanoTime()}.mp4")
        try {
            muxToFile(context, videoUri, pcm, sampleRate, temp)
            val resolver = context.contentResolver
            val originalName = displayName(resolver, videoUri)
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, (originalName ?: "FaroLink").removeSuffix(".mp4") + "_audio.mp4")
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/FaroLink")
                // Hidden until complete, so an unexpected close does not leave a broken copy in the gallery.
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val target = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: error("No se pudo crear el archivo final.")
            try {
                (resolver.openOutputStream(target) ?: error("No se pudo escribir el archivo final.")).use { out -> temp.inputStream().use { it.copyTo(out) } }
                check(resolver.update(target, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null) == 1) { "No se pudo publicar el archivo final." }
            } catch (e: Exception) { resolver.delete(target, null, null); throw e }
            resolver.delete(videoUri, null, null)
            if (originalName != null) runCatching { resolver.update(target, ContentValues().apply { put(MediaStore.Video.Media.DISPLAY_NAME, originalName) }, null, null) }
            return target
        } finally { temp.delete() }
    }

    private fun displayName(resolver: ContentResolver, uri: Uri): String? =
        resolver.query(uri, arrayOf(MediaStore.Video.Media.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }

    private fun muxToFile(context: Context, videoUri: Uri, pcm: File, sampleRate: Int, output: File) {
        val aac = encodeAac(pcm, sampleRate)
        val extractor = MediaExtractor()
        try {
            (context.contentResolver.openFileDescriptor(videoUri, "r") ?: error("No se pudo leer la grabación.")).use { extractor.setDataSource(it.fileDescriptor) }
            val track = (0 until extractor.trackCount).first { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("video/") }
            extractor.selectTrack(track)
            val videoFormat = extractor.getTrackFormat(track)
            val muxer = MediaMuxer(output.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            try {
                if (videoFormat.containsKey(MediaFormat.KEY_ROTATION)) muxer.setOrientationHint(videoFormat.getInteger(MediaFormat.KEY_ROTATION))
                val videoOut = muxer.addTrack(videoFormat)
                val audioOut = muxer.addTrack(aac.format)
                muxer.start()
                val maxInput = if (videoFormat.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) videoFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) else 0
                val buffer = ByteBuffer.allocate(maxOf(maxInput, 2 * 1024 * 1024))
                val info = MediaCodec.BufferInfo()
                var next = 0
                while (true) {
                    val videoTime = extractor.sampleTime
                    val audio = aac.samples.getOrNull(next)
                    if (videoTime < 0 && audio == null) break
                    if (audio != null && (videoTime < 0 || audio.ptsUs <= videoTime)) {
                        info.set(0, audio.bytes.size, audio.ptsUs, 0)
                        muxer.writeSampleData(audioOut, ByteBuffer.wrap(audio.bytes), info); next++
                    } else {
                        buffer.clear()
                        val size = extractor.readSampleData(buffer, 0)
                        if (size < 0) break
                        val flags = if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                        info.set(0, size, videoTime, flags)
                        muxer.writeSampleData(videoOut, buffer, info)
                        extractor.advance()
                    }
                }
                muxer.stop()
            } finally { muxer.release() }
        } finally { extractor.release() }
    }

    /** Samples are dated by when their sound happens; the encoder's leading silence is left out. */
    internal fun encodeAac(pcm: File, sampleRate: Int): AacTrack {
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, 1).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 96_000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16_384)
        }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        val samples = mutableListOf<AacSample>()
        var outputFormat: MediaFormat? = null
        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            val delayUs = aacDelayUs(codec.name, sampleRate)
            val total = pcm.length() / 2 * 2
            var fed = 0L
            var inputDone = false
            val info = MediaCodec.BufferInfo()
            val chunk = ByteArray(4_096)
            val deadline = System.nanoTime() + 10 * 60 * 1_000_000_000L
            DataInputStream(FileInputStream(pcm)).use { stream ->
                loop@ while (System.nanoTime() < deadline) {
                    if (!inputDone) {
                        val index = codec.dequeueInputBuffer(10_000)
                        if (index >= 0) {
                            val buffer = codec.getInputBuffer(index)!!
                            buffer.clear()
                            val n = minOf(total - fed, minOf(chunk.size, buffer.remaining()).toLong()).toInt() / 2 * 2
                            val ptsUs = fed / 2 * 1_000_000L / sampleRate
                            if (n <= 0) { codec.queueInputBuffer(index, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true }
                            else { stream.readFully(chunk, 0, n); buffer.put(chunk, 0, n); codec.queueInputBuffer(index, 0, n, ptsUs, 0); fed += n }
                        }
                    }
                    when (val out = codec.dequeueOutputBuffer(info, 10_000)) {
                        MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> outputFormat = codec.outputFormat
                        else -> if (out >= 0) {
                            if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.presentationTimeUs >= delayUs) {
                                val encoded = codec.getOutputBuffer(out)!!
                                encoded.position(info.offset); encoded.limit(info.offset + info.size)
                                samples += AacSample(ByteArray(info.size).also { encoded.get(it) }, info.presentationTimeUs - delayUs)
                            }
                            codec.releaseOutputBuffer(out, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break@loop
                        }
                    }
                }
            }
        } finally { runCatching { codec.stop() }; codec.release() }
        return AacTrack(outputFormat ?: error("El codificador de audio no produjo formato."), samples)
    }
}
