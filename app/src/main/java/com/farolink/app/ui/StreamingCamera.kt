package com.farolink.app.ui

import android.Manifest
import android.content.pm.PackageManager
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Bundle
import android.util.Size
import android.view.OrientationEventListener
import android.view.Surface
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.SessionConfig
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.VideoCapture
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.farolink.app.CameraFacing
import com.farolink.app.CameraProfileDiscovery
import com.farolink.app.FaroLinkViewModel
import com.farolink.protocol.VideoSample
import com.farolink.protocol.VideoProfile
import java.util.concurrent.Executors
import java.util.concurrent.CompletableFuture
import java.util.concurrent.atomic.AtomicBoolean

@OptIn(androidx.camera.core.ExperimentalSessionConfig::class)
@Composable
fun StreamingCamera(model: FaroLinkViewModel, facing: CameraFacing, sessionId: Long, modifier: Modifier = Modifier, profile: VideoProfile = VideoProfile.DEFAULT) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var permission by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        permission = it
        if (!it) model.withCapturePermission(sessionId) { model.captureFailed("Permiso de cámara denegado.") }
    }
    LaunchedEffect(Unit) { if (!permission) request.launch(Manifest.permission.CAMERA) }
    if (!permission) { Text("Concede el permiso de cámara de Android."); return }
    val previousClose = remember { arrayOf(CompletableFuture.completedFuture(Unit)) }
    if (facing == CameraFacing.BACK && profile.fps == 60) {
        LaunchedEffect(sessionId, profile) { model.setZoomRange(1f, 1f); model.setRecordingSupported(false) }
        SurfaceStreamingCamera(model, sessionId, profile, previousClose, modifier)
        return
    }
    val view = remember { PreviewView(context).apply { scaleType = PreviewView.ScaleType.FIT_CENTER } }
    var camera by remember { mutableStateOf<androidx.camera.core.Camera?>(null) }
    val cameraState by model.uiState.collectAsState()
    LaunchedEffect(camera, cameraState.zoomRatio) { camera?.cameraControl?.setZoomRatio(cameraState.zoomRatio) }
    DisposableEffect(facing, owner, sessionId, profile) {
        model.setZoomRange(1f, 1f)
        val previous = previousClose[0]
        val cameraClosed = CompletableFuture<Unit>()
        val encoderClosed = CompletableFuture<Unit>()
        previousClose[0] = CompletableFuture.allOf(cameraClosed, encoderClosed).thenApply { Unit }
        val closed = AtomicBoolean(false)
        val executor = Executors.newSingleThreadExecutor { Thread(it, "farolink-encoder") }
        val capture = H264Capture(model, profile)
        val future = ProcessCameraProvider.getInstance(context)
        var provider: ProcessCameraProvider? = null
        var boundPreview: Preview? = null
        var boundAnalysis: ImageAnalysis? = null
        var boundSession: SessionConfig? = null
        var boundVideo: VideoCapture<androidx.camera.video.Recorder>? = null
        var orientationListener: OrientationEventListener? = null
        val close = {
            if (closed.compareAndSet(false, true)) {
                orientationListener?.disable()
                ContextCompat.getMainExecutor(context).execute {
                    try {
                        val uses = listOfNotNull(boundPreview, boundAnalysis, boundVideo).toTypedArray()
                        val session = boundSession
                        if (session != null) provider?.unbind(session) else if (uses.isNotEmpty()) provider?.unbind(*uses)
                    } finally { cameraClosed.complete(Unit) }
                }
                executor.execute { try { capture.close() } finally { encoderClosed.complete(Unit) } }
                executor.shutdown()
            }
            Unit
        }
        if (!model.registerCapture(sessionId, close)) close()
        previous.whenComplete { _, _ -> future.addListener({
            if (!closed.get()) try {
                provider = future.get()
                val previewBuilder = Preview.Builder()
                if (profile.fps <= 30) runCatching { CameraProfileDiscovery.targetRange(context, facing, profile.fps) }.getOrNull()?.let { previewBuilder.setTargetFrameRate(it) }
                val preview = previewBuilder.build().also { it.surfaceProvider = view.surfaceProvider }
                val analysis = ImageAnalysis.Builder().setResolutionSelector(androidx.camera.core.resolutionselector.ResolutionSelector.Builder()
                    .setResolutionStrategy(androidx.camera.core.resolutionselector.ResolutionStrategy(Size(profile.width, profile.height), androidx.camera.core.resolutionselector.ResolutionStrategy.FALLBACK_RULE_NONE)).build())
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
                boundPreview = preview; boundAnalysis = analysis
                orientationListener = object : OrientationEventListener(context) {
                    override fun onOrientationChanged(orientation: Int) {
                        if (!closed.get()) followSensorOrientation(orientation, analysis)
                    }
                }.also { if (it.canDetectOrientation()) it.enable() }
                analysis.setAnalyzer(executor) { image ->
                    try { model.withCapturePermission(sessionId) { if (!closed.get()) { model.noteCapturedFrame(); capture.accept(image) } } }
                    catch (e: Exception) { if (!closed.get()) { close(); model.withCapturePermission(sessionId) { model.captureProfileFailed(profile, e.message ?: "No se pudo codificar la cámara.") } } }
                    finally { image.close() }
                }
                model.withCapturePermission(sessionId) {
                    provider!!.unbindAll()
                    val selector = if (facing == CameraFacing.FRONT) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
                    if (profile.fps > 30) {
                        model.setZoomRange(1f, 1f); model.setRecordingSupported(false)
                        val builder = SessionConfig.Builder(preview, analysis)
                        val ranges = provider!!.getCameraInfo(selector).getSupportedFrameRateRanges(builder.build())
                        val range = ranges.filter { it.upper == profile.fps }.maxByOrNull { it.lower }
                            ?: error("La combinación de cámara y vista previa no admite ${profile.fps} fps. Se restaurará la calidad anterior.")
                        val session = builder.setFrameRateRange(range).build()
                        provider!!.bindToLifecycle(owner, selector, session)
                        boundSession = session
                    } else {
                        fun bindWithRecording() = try {
                            val video = model.newVideoCapture()
                            provider!!.bindToLifecycle(owner, selector, preview, analysis, video).also { boundVideo = video; model.setRecordingSupported(true) }
                        } catch (e: IllegalArgumentException) { android.util.Log.w("FaroLink", "La cámara no admite grabar junto a la transmisión", e); provider!!.unbindAll(); null }
                        camera = bindWithRecording() ?: (if (model.lowerRecordingQuality()) bindWithRecording() else null) ?: run {
                            // This camera cannot combine preview, analysis and recording; keep streaming without recording.
                            model.setRecordingSupported(false)
                            provider!!.bindToLifecycle(owner, selector, preview, analysis)
                        }
                        camera?.cameraInfo?.zoomState?.value?.let { model.setZoomRange(it.minZoomRatio, it.maxZoomRatio) }
                    }
                }
            } catch (e: Exception) { if (!closed.get()) { close(); model.withCapturePermission(sessionId) { model.captureProfileFailed(profile, e.message ?: "No se pudo abrir la cámara.") } } }
        }, ContextCompat.getMainExecutor(context)) }
        onDispose { camera = null; close(); if (model.closeCapture === close) model.closeCapture = null }
    }
    AndroidView(factory = { view }, modifier = modifier)
}

/**
 * The stream follows the phone even while the screen stays still. The preview must not: it is drawn on a screen that has
 * not turned, so changing its rotation squashes the image. When the screen does turn, the camera is bound again.
 */
internal fun followSensorOrientation(orientation: Int, analysis: ImageAnalysis) {
    if (orientation == OrientationEventListener.ORIENTATION_UNKNOWN) return
    analysis.targetRotation = when (orientation) {
        in 45 until 135 -> Surface.ROTATION_270
        in 135 until 225 -> Surface.ROTATION_180
        in 225 until 315 -> Surface.ROTATION_90
        else -> Surface.ROTATION_0
    }
}

private class H264Capture(private val model: FaroLinkViewModel, private val profile: VideoProfile) : AutoCloseable {
    private var codec: MediaCodec? = null
    private var frameId = 0L
    private var needsKeyFrame = false
    private var configuration = byteArrayOf()
    private var lastRotation = -1
    private fun start(rotation: Int) {
        val info = CameraProfileDiscovery.encoderFor(profile) ?: error("No hay codificador H.264 por hardware compatible con esta calidad.")
        val encoder = MediaCodec.createByCodecName(info.name)
        codec = encoder
        val format = MediaFormat.createVideoFormat("video/avc", profile.width, profile.height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            setInteger(MediaFormat.KEY_BIT_RATE, (3_000_000L * profile.width * profile.height * profile.fps / (1280L * 720 * 30)).coerceIn(500_000, 12_000_000).toInt())
            setInteger(MediaFormat.KEY_FRAME_RATE, profile.fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        encoder.start()
        model.beginVideo(profile, rotation)
        lastRotation = rotation
    }
    fun accept(image: ImageProxy) {
        require(image.width == profile.width && image.height == profile.height) { "La cámara no ofrece la resolución seleccionada en este modo." }
        if (codec == null) start(image.imageInfo.rotationDegrees)
        else if (lastRotation != image.imageInfo.rotationDegrees) {
            model.beginVideo(profile, image.imageInfo.rotationDegrees)
            lastRotation = image.imageInfo.rotationDegrees
        }
        val encoder = codec!!
        val index = encoder.dequeueInputBuffer(0)
        if (index >= 0) {
            val input = encoder.getInputImage(index) ?: error("El codificador no admite entrada YUV.")
            try {
                for (planeIndex in 0..2) {
                    val source = image.planes[planeIndex]
                    val target = input.planes[planeIndex]
                    val width = if (planeIndex == 0) profile.width else profile.width / 2
                    val height = if (planeIndex == 0) profile.height else profile.height / 2
                    YuvPlaneCopier.copy(source.buffer, source.rowStride, source.pixelStride, target.buffer, target.rowStride, target.pixelStride, width, height)
                }
            } finally { input.close() }
            encoder.queueInputBuffer(index, 0, profile.width * profile.height * 3 / 2, image.imageInfo.timestamp / 1000, 0)
        }
        val info = MediaCodec.BufferInfo()
        while (true) {
            val outputIndex = encoder.dequeueOutputBuffer(info, 0)
            if (outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) continue
            if (outputIndex < 0) break
            try {
                if (info.size == 0) continue
                val buffer = encoder.getOutputBuffer(outputIndex)!!
                buffer.position(info.offset); buffer.limit(info.offset + info.size)
                val bytes = ByteArray(info.size).also { buffer.get(it) }
                if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) configuration = bytes
                val keyFrame = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
                if (needsKeyFrame && !keyFrame && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) continue
                val sampleBytes = if (keyFrame && configuration.isNotEmpty()) configuration + bytes else bytes
                val sent = model.sendVideo(VideoSample(frameId++, info.presentationTimeUs.coerceAtLeast(0), info.flags, sampleBytes))
                needsKeyFrame = !sent
                if (!sent) encoder.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) })
            } finally { encoder.releaseOutputBuffer(outputIndex, false) }
        }
    }
    override fun close() { codec?.let { runCatching { it.stop() }; it.release() }; codec = null }
}
