package com.farolink.app.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import java.util.concurrent.atomic.AtomicBoolean

/** QR scanning is a separate, user-initiated camera use; it never starts camera transmission. */
@Composable
fun QrScannerScreen(onQr: (String) -> Unit, onCancel: () -> Unit) {
    val context = LocalContext.current
    val granted = remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted.value = it }
    LaunchedEffect(Unit) { if (!granted.value) permission.launch(Manifest.permission.CAMERA) }
    if (!granted.value) {
        Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Se requiere la cámara para escanear el QR de vinculación.")
            Button(onClick = { permission.launch(Manifest.permission.CAMERA) }) { Text("Conceder permiso") }
            Button(onClick = onCancel) { Text("Cancelar") }
        }
        return
    }
    Box(Modifier.fillMaxSize()) {
        ScannerPreview(onQr)
        Button(onClick = onCancel, modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp)) { Text("Cancelar escaneo") }
    }
}

@Composable
@androidx.annotation.OptIn(androidx.camera.core.ExperimentalGetImage::class)
private fun ScannerPreview(onQr: (String) -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val previewView = remember { PreviewView(context) }
    val consumed = remember { AtomicBoolean(false) }
    androidx.compose.runtime.DisposableEffect(owner) {
        val disposed = AtomicBoolean(false)
        var provider: ProcessCameraProvider? = null
        val scanner = BarcodeScanning.getClient()
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            if (disposed.get()) return@addListener
            val cameraProvider = future.get()
            provider = cameraProvider
            val preview = Preview.Builder().build().also { it.surfaceProvider = previewView.surfaceProvider }
            val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build().also { useCase ->
                useCase.setAnalyzer(ContextCompat.getMainExecutor(context)) { imageProxy ->
                    val image = imageProxy.image
                    if (image == null || consumed.get() || disposed.get()) {
                        imageProxy.close()
                    } else {
                        scanner.process(InputImage.fromMediaImage(image, imageProxy.imageInfo.rotationDegrees))
                            .addOnSuccessListener { codes ->
                                codes.firstOrNull { it.format == Barcode.FORMAT_QR_CODE }?.rawValue?.let { value ->
                                    if (!disposed.get() && consumed.compareAndSet(false, true)) onQr(value)
                                }
                            }
                            .addOnCompleteListener { imageProxy.close() }
                    }
                }
            }
            cameraProvider.unbindAll()
            cameraProvider.bindToLifecycle(owner, androidx.camera.core.CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
        }, ContextCompat.getMainExecutor(context))
        onDispose { disposed.set(true); provider?.unbindAll(); scanner.close() }
    }
    AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
}
