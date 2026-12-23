package com.farolink.app

import android.Manifest
import android.app.Application
import android.content.ContentUris
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Size
import android.view.OrientationEventListener
import android.view.Surface
import androidx.activity.ComponentActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.farolink.app.ui.followSensorOrientation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Uses the real cameras with the same three streams as the app. The file is deleted at the end. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 29)
class CameraSwitchRecordingTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as Application

    /** Rebinding the same VideoCapture left the image frozen after the first switch while the audio went on. */
    @Test fun oneVideoContinuesOnBothCameras() {
        instrumentation.uiAutomation.grantRuntimePermission(app.packageName, Manifest.permission.CAMERA)
        val provider = ProcessCameraProvider.getInstance(app).get(10, TimeUnit.SECONDS)
        assumeTrue(provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA) && provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA))
        val existing = recordings()
        val store = ViewModelStore()
        val worker = Executors.newSingleThreadExecutor()
        lateinit var model: FaroLinkViewModel
        onMain { model = ViewModelProvider(store, ViewModelProvider.AndroidViewModelFactory(app))[FaroLinkViewModel::class.java] }
        try {
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                lateinit var owner: ComponentActivity
                lateinit var view: PreviewView
                scenario.onActivity { owner = it; view = PreviewView(it); it.setContentView(view) }
                fun bind(selector: CameraSelector) = onMain {
                    provider.unbindAll()
                    val preview = Preview.Builder().build().also { it.surfaceProvider = view.surfaceProvider }
                    val analysis = ImageAnalysis.Builder().setResolutionSelector(ResolutionSelector.Builder()
                        .setResolutionStrategy(ResolutionStrategy(Size(1280, 720), ResolutionStrategy.FALLBACK_RULE_NONE)).build()).build()
                    analysis.setAnalyzer(worker) { it.close() }
                    provider.bindToLifecycle(owner, selector, preview, analysis, model.newVideoCapture())
                    model.setRecordingSupported(true)
                }
                bind(CameraSelector.DEFAULT_BACK_CAMERA)
                SystemClock.sleep(1_500)
                onMain { model.startRecording() }
                awaitPhase(model, RecordingPhase.RECORDING)
                SystemClock.sleep(2_000)
                bind(CameraSelector.DEFAULT_FRONT_CAMERA)
                SystemClock.sleep(3_000)
                bind(CameraSelector.DEFAULT_BACK_CAMERA)
                SystemClock.sleep(3_000)
                assertEquals(RecordingPhase.RECORDING, model.uiState.value.recordingPhase)
                onMain { model.stopRecording() }
                awaitPhase(model, RecordingPhase.IDLE)
                onMain { provider.unbindAll() }
            }
            val (size, times) = video((recordings() - existing).single())
            assertTrue("Recorded at $size", size == "1280x720" || size == "720x1280")
            assertTrue("The video ends at ${times.last()} us", times.last() > 7_000_000)
            assertTrue("The image stops for too long", times.zipWithNext { a, b -> b - a }.max() < 1_500_000)
        } finally {
            onMain { model.stopRecording(); provider.unbindAll(); store.clear() }
            worker.shutdown()
            (recordings() - existing).forEach { app.contentResolver.delete(it, null, null) }
        }
    }

    /** Turning the phone without turning the screen squashed the preview to 720x405. */
    @Test fun previewKeepsItsShapeWhenOnlyThePhoneTurns() {
        instrumentation.uiAutomation.grantRuntimePermission(app.packageName, Manifest.permission.CAMERA)
        val provider = ProcessCameraProvider.getInstance(app).get(10, TimeUnit.SECONDS)
        assumeTrue(provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA))
        val worker = Executors.newSingleThreadExecutor()
        try {
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                lateinit var view: PreviewView
                lateinit var analysis: ImageAnalysis
                scenario.onActivity { owner ->
                    view = PreviewView(owner).apply { scaleType = PreviewView.ScaleType.FIT_CENTER }
                    owner.setContentView(view)
                    val preview = Preview.Builder().build().also { it.surfaceProvider = view.surfaceProvider }
                    analysis = ImageAnalysis.Builder().build().also { it.setAnalyzer(worker) { image -> image.close() } }
                    provider.unbindAll()
                    provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                }
                fun shape(): Pair<Int, Int> {
                    lateinit var shape: Pair<Int, Int>
                    onMain { view.getChildAt(0).let { shape = (it.width * it.scaleX).toInt() to (it.height * it.scaleY).toInt() } }
                    return shape
                }
                SystemClock.sleep(2_500)
                val before = shape()
                onMain { followSensorOrientation(90, analysis) }
                SystemClock.sleep(1_500)
                assertEquals(Surface.ROTATION_270, analysis.targetRotation)
                assertEquals(before, shape())
                onMain { followSensorOrientation(OrientationEventListener.ORIENTATION_UNKNOWN, analysis) }
                assertEquals(Surface.ROTATION_270, analysis.targetRotation)
            }
        } finally {
            onMain { provider.unbindAll() }
            worker.shutdown()
        }
    }

    private fun onMain(block: () -> Unit) = instrumentation.runOnMainSync(block)

    private fun awaitPhase(model: FaroLinkViewModel, phase: RecordingPhase) {
        val deadline = SystemClock.elapsedRealtime() + 8_000
        while (model.uiState.value.recordingPhase != phase) {
            if (SystemClock.elapsedRealtime() > deadline) throw AssertionError("Expected $phase: ${model.uiState.value.recordingMessage}")
            SystemClock.sleep(20)
        }
    }

    private fun recordings(): Set<Uri> {
        val collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        return app.contentResolver.query(collection, arrayOf(MediaStore.Video.Media._ID), "${MediaStore.Video.Media.RELATIVE_PATH} = ?", arrayOf("Movies/FaroLink/"), null)!!.use { rows ->
            buildSet { while (rows.moveToNext()) add(ContentUris.withAppendedId(collection, rows.getLong(0))) }
        }
    }

    private fun video(uri: Uri): Pair<String, List<Long>> {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(app, uri, null)
            val track = (0 until extractor.trackCount).first { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("video/") }
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val times = buildList { while (extractor.sampleTime >= 0) { add(extractor.sampleTime); extractor.advance() } }
            return "${format.getInteger(MediaFormat.KEY_WIDTH)}x${format.getInteger(MediaFormat.KEY_HEIGHT)}" to times
        } finally { extractor.release() }
    }
}
