package com.farolink.app.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.*
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import android.view.TextureView
import android.view.OrientationEventListener
import android.view.WindowManager
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.farolink.app.CameraProfileDiscovery
import com.farolink.app.FaroLinkViewModel
import com.farolink.app.zoomCrop
import com.farolink.protocol.VideoProfile
import com.farolink.protocol.VideoSample
import java.util.concurrent.CompletableFuture
import java.util.concurrent.atomic.AtomicBoolean

/** A surface-only path: no images or video are saved by this capture. */
@Composable
internal fun SurfaceStreamingCamera(model: FaroLinkViewModel, sessionId: Long, profile: VideoProfile,
    barrier: Array<CompletableFuture<Unit>>, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val texture = remember { TextureView(context) }
    var active by remember { mutableStateOf<SurfaceCapture?>(null) }
    val state by model.uiState.collectAsState()
    LaunchedEffect(active, state.zoomRatio) { active?.setZoom(state.zoomRatio) }
    DisposableEffect(sessionId, profile) {
        val previous = barrier[0]
        val finished = CompletableFuture<Unit>()
        barrier[0] = finished
        val capture = SurfaceCapture(context, texture, model, sessionId, profile, finished)
        if (model.registerCapture(sessionId, capture::close)) {
            active = capture
            previous.whenComplete { _, _ -> capture.start() }
        } else capture.close()
        onDispose { if (active === capture) active = null; capture.close() }
    }
    AndroidView(factory = { texture }, modifier = modifier)
}

private class SurfaceCapture(
    private val context: Context, private val view: TextureView, private val model: FaroLinkViewModel,
    private val sessionId: Long, private val profile: VideoProfile, private val finished: CompletableFuture<Unit>
) : AutoCloseable {
    private val stopped = AtomicBoolean(false)
    private val failed = AtomicBoolean(false)
    private val cleanupStarted = AtomicBoolean(false)
    private val thread = HandlerThread("farolink-camera2").apply { start() }
    private val handler = Handler(thread.looper)
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var encoder: MediaCodec? = null
    private var encoderSurface: Surface? = null
    private var previewSurface: Surface? = null
    private var opening = false
    private var frameId = 0L
    private var config = byteArrayOf()
    private var needsKey = false
    private var lastRotation = -1
    private var sensorOrientation = 0
    private var worker: Thread? = null
    private var orientationListener: OrientationEventListener? = null
    private var characteristics: CameraCharacteristics? = null
    private var request: CaptureRequest.Builder? = null
    private var captureCallback: CameraCaptureSession.CaptureCallback? = null
    @Volatile private var zoom = 1f
    private val applyZoom = Runnable {
        val active = session; val builder = request
        // A rejected zoom keeps the previous framing; a camera that is really lost reports it through its own callbacks.
        if (!stopped.get() && active != null && builder != null) runCatching {
            writeZoom(builder)
            active.setRepeatingRequest(builder.build(), captureCallback, handler)
        }
    }

    /** Only the latest value matters while the slider moves. */
    fun setZoom(ratio: Float) {
        if (zoom == ratio) return
        zoom = ratio
        handler.removeCallbacks(applyZoom); handler.post(applyZoom)
    }

    private fun ratioRange() = if (Build.VERSION.SDK_INT >= 30) characteristics?.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE) else null

    private fun publishZoomRange() {
        val range = ratioRange()
        if (range != null) model.setZoomRange(range.lower, range.upper)
        else model.setZoomRange(1f, characteristics?.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 1f)
    }

    private fun writeZoom(builder: CaptureRequest.Builder) {
        if (Build.VERSION.SDK_INT >= 30 && ratioRange() != null) { builder.set(CaptureRequest.CONTROL_ZOOM_RATIO, zoom); return }
        val sensor = characteristics?.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: return
        val crop = zoomCrop(sensor.width(), sensor.height(), zoom.coerceAtLeast(1f))
        builder.set(CaptureRequest.SCALER_CROP_REGION, Rect(crop.left, crop.top, crop.right, crop.bottom))
    }

    fun start() {
        if (stopped.get()) return
        view.post {
            if (stopped.get()) return@post
            orientationListener = object : OrientationEventListener(context) {
                override fun onOrientationChanged(orientation: Int) {
                    if (orientation != ORIENTATION_UNKNOWN && !stopped.get()) transform(view.width, view.height)
                }
            }.also { if (it.canDetectOrientation()) it.enable() }
            if (view.isAvailable) open(view.surfaceTexture!!)
            else view.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) = open(surface)
                override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) = transform(width, height)
                override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean { fail("La vista previa dejó de estar disponible."); return true }
                override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun displayRotation(): Int =
        when ((context.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.rotation) {
            Surface.ROTATION_90 -> 90; Surface.ROTATION_180 -> 180; Surface.ROTATION_270 -> 270; else -> 0
        }

    private fun rotation(): Int = (sensorOrientation - displayRotation() + 360) % 360

    private fun transform(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        val display = displayRotation()
        val (scaleX, scaleY) = previewFit(width, height, profile.width, profile.height, sensorOrientation, display)
        val matrix = Matrix().apply {
            postScale(scaleX, scaleY, width / 2f, height / 2f)
            postRotate(-display.toFloat(), width / 2f, height / 2f)
        }
        view.setTransform(matrix)
    }

    @SuppressLint("MissingPermission")
    private fun open(texture: SurfaceTexture) {
        handler.post {
            if (stopped.get()) return@post
            try {
                model.withCapturePermission(sessionId) {
                    check(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) { "Permiso de cámara denegado." }
                    val manager = context.getSystemService(CameraManager::class.java)
                    val id = manager.cameraIdList.firstOrNull { manager.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK }
                        ?: error("No hay cámara trasera disponible.")
                    val characteristics = manager.getCameraCharacteristics(id).also { this.characteristics = it }
                    sensorOrientation = characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0
                    val map = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: error("La cámara no publica sus formatos.")
                    check(map.getOutputSizes(MediaCodec::class.java).any { it.width == profile.width && it.height == profile.height }) { "La cámara no admite esta resolución para el codificador." }
                    val fpsRange = characteristics.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES).orEmpty().firstOrNull { it.lower == profile.fps && it.upper == profile.fps }
                        ?: error("La cámara no anuncia ${profile.fps} fps fijos.")
                    val codecInfo = CameraProfileDiscovery.encoderFor(profile, surface = true) ?: error("No hay codificador compatible con entrada por superficie.")
                    val codec = MediaCodec.createByCodecName(codecInfo.name)
                    encoder = codec
                    val format = MediaFormat.createVideoFormat("video/avc", profile.width, profile.height).apply {
                        setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                        setInteger(MediaFormat.KEY_BIT_RATE, (3_000_000L * profile.width * profile.height * profile.fps / (1280L * 720 * 30)).coerceIn(500_000, 12_000_000).toInt())
                        setInteger(MediaFormat.KEY_FRAME_RATE, profile.fps); setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                    }
                    codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                    encoderSurface = codec.createInputSurface()
                    codec.start()
                    model.requestKeyFrame = { runCatching { codec.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) }) } }
                    texture.setDefaultBufferSize(profile.width, profile.height)
                    previewSurface = Surface(texture)
                    view.post { if (!stopped.get()) transform(view.width, view.height) }
                    opening = true
                    manager.openCamera(id, object : CameraDevice.StateCallback() {
                        override fun onOpened(camera: CameraDevice) {
                            opening = false; device = camera
                            if (stopped.get()) { camera.close(); return }
                            try {
                                @Suppress("DEPRECATION")
                                camera.createCaptureSession(listOf(previewSurface!!, encoderSurface!!), object : CameraCaptureSession.StateCallback() {
                                    override fun onConfigured(active: CameraCaptureSession) {
                                        if (stopped.get()) { active.close(); return }
                                        try {
                                            session = active
                                            val builder = camera.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                                                addTarget(previewSurface!!); addTarget(encoderSurface!!)
                                                set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fpsRange)
                                            }
                                            request = builder
                                            model.withCapturePermission(sessionId) {
                                                lastRotation = rotation(); model.beginVideo(profile, lastRotation)
                                                publishZoomRange()
                                                writeZoom(builder)
                                                val callback = object : CameraCaptureSession.CaptureCallback() {
                                                    override fun onCaptureCompleted(s: CameraCaptureSession, r: CaptureRequest, result: TotalCaptureResult) {
                                                        if (!stopped.get()) result.get(CaptureResult.SENSOR_TIMESTAMP)?.let { model.noteCapturedFrame(it) }
                                                    }
                                                    override fun onCaptureFailed(s: CameraCaptureSession, r: CaptureRequest, failure: CaptureFailure) {
                                                        fail("La cámara no pudo producir imágenes a ${profile.fps} fps.")
                                                    }
                                                }
                                                captureCallback = callback
                                                active.setRepeatingRequest(builder.build(), callback, handler)
                                                worker = Thread({ drain(codec) }, "farolink-surface-encoder").apply { start() }
                                                model.setRecordingSupported(true, encoder = true)
                                            }
                                        } catch (e: Exception) { fail(e.message ?: "No se pudo iniciar la captura.") }
                                    }
                                    override fun onConfigureFailed(active: CameraCaptureSession) { active.close(); fail("La cámara no admite vista previa y vídeo a ${profile.fps} fps.") }
                                }, handler)
                            } catch (e: Exception) { fail(e.message ?: "No se pudo configurar la cámara.") }
                        }
                        override fun onDisconnected(camera: CameraDevice) { opening = false; device = camera; fail("La cámara se desconectó."); camera.close() }
                        override fun onError(camera: CameraDevice, error: Int) { opening = false; device = camera; fail("Error de cámara ($error) al aplicar ${profile.fps} fps."); camera.close() }
                        override fun onClosed(camera: CameraDevice) { if (device === camera) device = null; completeClose() }
                    }, handler)
                } ?: close()
            } catch (e: Exception) { opening = false; fail(e.message ?: "No se pudo abrir la cámara.") }
        }
    }

    private fun drain(codec: MediaCodec) {
        val info = MediaCodec.BufferInfo()
        try {
            while (!stopped.get()) {
                val index = codec.dequeueOutputBuffer(info, 10_000)
                if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val format = codec.outputFormat
                    val parts = listOfNotNull(format.getByteBuffer("csd-0"), format.getByteBuffer("csd-1"))
                    config = parts.fold(byteArrayOf()) { data, source -> data + ByteArray(source.remaining()).also { source.duplicate().get(it) } }
                    model.recordFormat(format)
                    continue
                }
                if (index < 0) continue
                try {
                    if (info.size <= 0) continue
                    val buffer = codec.getOutputBuffer(index) ?: continue
                    buffer.position(info.offset); buffer.limit(info.offset + info.size)
                    model.recordFrame(buffer, info)
                    val bytes = ByteArray(info.size).also { buffer.get(it) }
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) config = bytes
                    val key = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
                    if (needsKey && !key && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) continue
                    model.withCapturePermission(sessionId) {
                        val current = rotation()
                        if (current != lastRotation) { lastRotation = current; model.beginVideo(profile, current) }
                        val payload = if (key && config.isNotEmpty()) config + bytes else bytes
                        val sent = model.sendVideo(VideoSample(frameId++, info.presentationTimeUs.coerceAtLeast(0), info.flags, payload))
                        needsKey = !sent
                        if (!sent) codec.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) })
                    }
                } finally { codec.releaseOutputBuffer(index, false) }
            }
        } catch (e: Exception) { if (!stopped.get()) fail(e.message ?: "Falló el codificador de vídeo.") }
    }

    private fun fail(message: String) {
        if (!failed.compareAndSet(false, true) || stopped.get()) return
        close()
        model.withCapturePermission(sessionId) { model.captureProfileFailed(profile, message) }
    }

    override fun close() {
        if (!stopped.compareAndSet(false, true)) return
        view.post { orientationListener?.disable(); orientationListener = null; view.surfaceTextureListener = null }
        handler.post {
            runCatching { session?.close() }; session = null; request = null
            val camera = device
            if (camera != null) camera.close() else if (!opening) completeClose()
        }
    }

    private fun completeClose() {
        if (!stopped.get() || !cleanupStarted.compareAndSet(false, true)) return
        Thread({
            worker?.join(1500)
            model.requestKeyFrame = null
            runCatching { encoder?.stop() }; runCatching { encoder?.release() }
            encoderSurface?.release(); previewSurface?.release()
            thread.quitSafely(); finished.complete(Unit)
        }, "farolink-camera2-close").start()
    }
}
