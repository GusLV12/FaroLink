package com.farolink.app.ui

import android.Manifest
import android.content.pm.PackageManager
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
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
import androidx.camera.lifecycle.ProcessCameraProvider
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
import com.farolink.app.FaroLinkViewModel
import com.farolink.protocol.VideoSample
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

@Composable
fun StreamingCamera(model: FaroLinkViewModel, facing: CameraFacing, sessionId: Long, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var permission by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        permission = it
        if (!it) model.withCapturePermission(sessionId) { model.captureFailed("Permiso de cámara denegado.") }
    }
    LaunchedEffect(Unit) { if (!permission) request.launch(Manifest.permission.CAMERA) }
    if (!permission) { Text("Concede el permiso de cámara de Android."); return }
    val view = remember { PreviewView(context).apply { scaleType = PreviewView.ScaleType.FIT_CENTER } }
    DisposableEffect(facing, owner, sessionId) {
        val closed = AtomicBoolean(false)
        val executor = Executors.newSingleThreadExecutor { Thread(it, "farolink-encoder") }
        val capture = H264Capture(model)
        val future = ProcessCameraProvider.getInstance(context)
        var provider: ProcessCameraProvider? = null
        var orientationListener: OrientationEventListener? = null
        val close = {
            if (closed.compareAndSet(false, true)) {
                orientationListener?.disable()
                ContextCompat.getMainExecutor(context).execute { provider?.unbindAll() }
                executor.execute { capture.close() }
                executor.shutdown()
            }
            Unit
        }
        if (!model.registerCapture(sessionId, close)) close()
        future.addListener({
            if (!closed.get()) try {
                provider = future.get()
                val preview = Preview.Builder().build().also { it.surfaceProvider = view.surfaceProvider }
                val analysis = ImageAnalysis.Builder().setResolutionSelector(androidx.camera.core.resolutionselector.ResolutionSelector.Builder()
                    .setResolutionStrategy(androidx.camera.core.resolutionselector.ResolutionStrategy(Size(1280, 720), androidx.camera.core.resolutionselector.ResolutionStrategy.FALLBACK_RULE_NONE)).build())
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
                orientationListener = object : OrientationEventListener(context) {
                    override fun onOrientationChanged(orientation: Int) {
                        if (orientation == ORIENTATION_UNKNOWN || closed.get()) return
                        val rotation = when (orientation) {
                            in 45 until 135 -> Surface.ROTATION_270
                            in 135 until 225 -> Surface.ROTATION_180
                            in 225 until 315 -> Surface.ROTATION_90
                            else -> Surface.ROTATION_0
                        }
                        analysis.targetRotation = rotation
                        preview.targetRotation = rotation
                    }
                }.also { if (it.canDetectOrientation()) it.enable() }
                analysis.setAnalyzer(executor) { image ->
                    try { model.withCapturePermission(sessionId) { if (!closed.get()) capture.accept(image) } }
                    catch (e: Exception) { close(); model.withCapturePermission(sessionId) { model.captureFailed(e.message ?: "No se pudo codificar la cámara.") } }
                    finally { image.close() }
                }
                model.withCapturePermission(sessionId) {
                    provider!!.unbindAll()
                    provider!!.bindToLifecycle(owner, if (facing == CameraFacing.FRONT) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                }
            } catch (e: Exception) { close(); model.withCapturePermission(sessionId) { model.captureFailed(e.message ?: "No se pudo abrir la cámara.") } }
        }, ContextCompat.getMainExecutor(context))
        onDispose { close(); if (model.closeCapture === close) model.closeCapture = null }
    }
    AndroidView(factory = { view }, modifier = modifier)
}

private class H264Capture(private val model: FaroLinkViewModel) : AutoCloseable {
    private var codec: MediaCodec? = null
    private var frameId = 0L
    private var needsKeyFrame = false
    private var configuration = byteArrayOf()
    private var lastRotation = -1
    private fun start(rotation: Int) {
        val info = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.firstOrNull {
            it.isEncoder && it.supportedTypes.any { type -> type.equals("video/avc", true) } &&
                !it.name.startsWith("OMX.google.") && !it.name.startsWith("c2.android.")
        } ?: error("No hay codificador H.264 por hardware disponible.")
        val encoder = MediaCodec.createByCodecName(info.name)
        codec = encoder
        val format = MediaFormat.createVideoFormat("video/avc", 1280, 720).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            setInteger(MediaFormat.KEY_BIT_RATE, 3_000_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, 30)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        encoder.start()
        model.beginVideo(rotation)
        lastRotation = rotation
    }
    fun accept(image: ImageProxy) {
        require(image.width == 1280 && image.height == 720) { "La cámara no ofrece 720p en este modo." }
        if (codec == null) start(image.imageInfo.rotationDegrees)
        else if (lastRotation != image.imageInfo.rotationDegrees) {
            model.beginVideo(image.imageInfo.rotationDegrees)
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
                    val width = if (planeIndex == 0) 1280 else 640
                    val height = if (planeIndex == 0) 720 else 360
                    val sourceBuffer = source.buffer.duplicate()
                    val targetBuffer = target.buffer.duplicate()
                    val sourceStart = sourceBuffer.position(); val targetStart = targetBuffer.position()
                    if (source.pixelStride == 1 && target.pixelStride == 1) {
                        val row = ByteArray(width)
                        for (y in 0 until height) {
                            sourceBuffer.position(sourceStart + y * source.rowStride); sourceBuffer.get(row)
                            targetBuffer.position(targetStart + y * target.rowStride); targetBuffer.put(row)
                        }
                    } else for (y in 0 until height) for (x in 0 until width) {
                        targetBuffer.put(targetStart + y * target.rowStride + x * target.pixelStride, sourceBuffer.get(sourceStart + y * source.rowStride + x * source.pixelStride))
                    }
                }
            } finally { input.close() }
            encoder.queueInputBuffer(index, 0, 1280 * 720 * 3 / 2, image.imageInfo.timestamp / 1000, 0)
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
