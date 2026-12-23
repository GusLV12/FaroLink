package com.farolink.app

import android.Manifest
import android.app.Application
import android.content.ContentResolver
import android.content.ContentUris
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.MediaStore
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Records through the 60 fps route with a real H.264 encoder fed with synthetic frames. The physical camera
 * and its frame rate are not covered. Only the files created by each test are deleted.
 */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 29)
class EncoderRecordingTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as Application
    private val store = ViewModelStore()
    private lateinit var model: FaroLinkViewModel
    private lateinit var existing: Set<Uri>
    private var encoder: SyntheticEncoder? = null

    @Before fun setUp() {
        existing = recordings()
        onMain {
            model = ViewModelProvider(store, ViewModelProvider.AndroidViewModelFactory(app))[FaroLinkViewModel::class.java]
            model.setRecordingSupported(true, encoder = true)
        }
    }

    @After fun tearDown() {
        if (::model.isInitialized) {
            onMain { model.stopRecording() }
            runCatching { awaitPhase(RecordingPhase.IDLE) }
        }
        encoder?.close()
        onMain { store.clear() }
        if (::existing.isInitialized) (recordings() - existing).forEach { app.contentResolver.delete(it, null, null) }
    }

    /** The encoder reports its format only once, so it must still reach a recording that begins later. */
    @Test fun savesVideoWhenTheEncoderWasAlreadyRunning() {
        startEncoder()
        record()

        val tracks = readTracks(savedRecording())
        assertEquals(1, tracks.size)
        assertVideo(tracks.single())
    }

    @Test fun addsAnAudioTrackFromThePhoneMicrophone() {
        instrumentation.uiAutomation.grantRuntimePermission(app.packageName, Manifest.permission.RECORD_AUDIO)
        onMain { model.setMicrophone(true) }
        startEncoder()
        record()

        val tracks = readTracks(savedRecording())
        assertEquals(2, tracks.size)
        assertVideo(tracks.single { it.mime == MediaFormat.MIMETYPE_VIDEO_AVC })
        val audio = tracks.single { it.mime == MediaFormat.MIMETYPE_AUDIO_AAC }
        assertTrue("Audio samples: ${audio.times.size}", audio.times.size > 10)
    }

    @Test fun stoppingBeforeTheFirstFrameKeepsNoFile() {
        onMain { model.startRecording() }
        assertEquals(message(), RecordingPhase.STARTING, model.uiState.value.recordingPhase)
        assertEquals("The pending file was not created", 1, (recordings() - existing).size)
        onMain { model.stopRecording() }
        awaitPhase(RecordingPhase.IDLE)

        assertEquals("No se grabó ningún fotograma.", message())
        assertEquals(existing, recordings())
    }

    @Test fun cancelsByItselfWhenNoFrameArrives() {
        val begin = SystemClock.elapsedRealtime()
        onMain { model.startRecording() }
        assertEquals(message(), RecordingPhase.STARTING, model.uiState.value.recordingPhase)
        awaitPhase(RecordingPhase.IDLE, timeoutMs = 12_000)

        assertTrue("Cancelled too early", SystemClock.elapsedRealtime() - begin >= 5_500)
        assertTrue(message(), message().startsWith("La cámara no entregó imagen a tiempo."))
        assertEquals(existing, recordings())
    }

    /** This route cannot continue one file on another camera, so the switch waits instead of cutting the video. */
    @Test fun refusesToSwitchCameraWhileRecording() {
        startEncoder()
        onMain { model.startRecording() }
        awaitPhase(RecordingPhase.RECORDING)
        onMain { model.setFacing(CameraFacing.FRONT) }
        val deadline = SystemClock.elapsedRealtime() + 5_000
        while (!message().startsWith("Detén la grabación") && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(20)

        assertTrue(message(), message().startsWith("Detén la grabación para cambiar de cámara"))
        assertEquals(CameraFacing.BACK, model.uiState.value.cameraFacing)
        assertEquals(RecordingPhase.RECORDING, model.uiState.value.recordingPhase)
        SystemClock.sleep(1_000)
        onMain { model.stopRecording() }
        awaitPhase(RecordingPhase.IDLE)
        assertVideo(readTracks(savedRecording()).single())
    }

    private fun startEncoder() {
        encoder = SyntheticEncoder(model).also {
            it.start()
            it.awaitFrames()
            model.requestKeyFrame = it::requestKeyFrame
        }
    }

    private fun record() {
        onMain { model.startRecording() }
        awaitPhase(RecordingPhase.RECORDING)
        SystemClock.sleep(1_500)
        onMain { model.stopRecording() }
        awaitPhase(RecordingPhase.IDLE)
        encoder?.failure?.let { throw AssertionError("The test encoder failed", it) }
    }

    private fun savedRecording(): Uri {
        assertEquals("Grabación guardada en Películas/FaroLink.", message())
        val saved = (recordings() - existing).single()
        assertTrue("The saved file is still pending", saved in recordings(includePending = false))
        return saved
    }

    private fun assertVideo(track: Track) {
        assertEquals(MediaFormat.MIMETYPE_VIDEO_AVC, track.mime)
        assertTrue("Video samples: ${track.times.size}", track.times.size > 10)
        assertTrue("The video does not begin with a key frame", track.beginsWithKeyFrame)
        assertEquals(0L, track.times.first())
        assertTrue("Timestamps do not increase", track.times.zipWithNext().all { (a, b) -> b > a })
    }

    private fun onMain(block: () -> Unit) = instrumentation.runOnMainSync(block)

    private fun message() = model.uiState.value.recordingMessage

    private fun awaitPhase(phase: RecordingPhase, timeoutMs: Long = 8_000) {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (model.uiState.value.recordingPhase != phase) {
            if (SystemClock.elapsedRealtime() > deadline) throw AssertionError("Expected $phase but was ${model.uiState.value.recordingPhase}: ${message()}")
            SystemClock.sleep(20)
        }
    }

    /** Pending rows are hidden by default; including them also exposes a cancelled recording left behind. */
    @Suppress("DEPRECATION")
    private fun recordings(includePending: Boolean = true): Set<Uri> {
        val collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val source = if (includePending && Build.VERSION.SDK_INT == 29) MediaStore.setIncludePending(collection) else collection
        val query = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION, "${MediaStore.Video.Media.RELATIVE_PATH} = ?")
            putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, arrayOf("Movies/FaroLink/"))
            if (includePending && Build.VERSION.SDK_INT >= 30) putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
        }
        return app.contentResolver.query(source, arrayOf(MediaStore.Video.Media._ID), query, null)!!.use { rows ->
            buildSet { while (rows.moveToNext()) add(ContentUris.withAppendedId(collection, rows.getLong(0))) }
        }
    }

    private class Track(val mime: String, val times: List<Long>, val beginsWithKeyFrame: Boolean)

    private fun readTracks(uri: Uri): List<Track> = app.contentResolver.openFileDescriptor(uri, "r")!!.use { file ->
        val count = MediaExtractor().run { try { setDataSource(file.fileDescriptor); trackCount } finally { release() } }
        (0 until count).map { index ->
            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(file.fileDescriptor)
                extractor.selectTrack(index)
                val key = extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0
                val times = buildList { while (extractor.sampleTime >= 0) { add(extractor.sampleTime); extractor.advance() } }
                Track(extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME).orEmpty(), times, key)
            } finally { extractor.release() }
        }
    }

    /** Delivers the format and the frames to the model in the same way as the camera route. */
    private class SyntheticEncoder(private val model: FaroLinkViewModel) : AutoCloseable {
        private val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        private val delivered = CountDownLatch(5)
        private val worker = Thread(::run, "farolink-test-encoder")
        @Volatile private var stopped = false
        @Volatile var failure: Throwable? = null
            private set

        fun start() {
            codec.configure(MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, WIDTH, HEIGHT).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
                setInteger(MediaFormat.KEY_BIT_RATE, 1_000_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, 60)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            worker.start()
        }

        fun awaitFrames() {
            if (!delivered.await(5, TimeUnit.SECONDS)) throw AssertionError("The test encoder produced no video", failure)
        }

        fun requestKeyFrame() = codec.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) })

        private fun run() {
            val info = MediaCodec.BufferInfo()
            var shade = 0
            try {
                while (!stopped) {
                    val input = codec.dequeueInputBuffer(0)
                    if (input >= 0) {
                        val buffer = codec.getInputBuffer(input)!!
                        val size = minOf(buffer.capacity(), WIDTH * HEIGHT * 3 / 2)
                        buffer.clear()
                        buffer.put(ByteArray(size) { shade.toByte() })
                        shade = (shade + 1) % 200
                        codec.queueInputBuffer(input, 0, size, System.nanoTime() / 1_000, 0)
                    }
                    drain(info)
                    Thread.sleep(16)
                }
            } catch (e: Exception) { if (!stopped) failure = e }
        }

        private fun drain(info: MediaCodec.BufferInfo) {
            while (true) {
                val index = codec.dequeueOutputBuffer(info, 0)
                if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { model.recordFormat(codec.outputFormat); continue }
                if (index < 0) return
                try {
                    if (info.size <= 0) continue
                    val buffer: ByteBuffer = codec.getOutputBuffer(index)!!
                    buffer.position(info.offset); buffer.limit(info.offset + info.size)
                    model.recordFrame(buffer, info)
                    delivered.countDown()
                } finally { codec.releaseOutputBuffer(index, false) }
            }
        }

        override fun close() {
            stopped = true
            worker.join(2_000)
            runCatching { codec.stop() }
            codec.release()
        }

        private companion object { const val WIDTH = 640; const val HEIGHT = 480 }
    }
}
