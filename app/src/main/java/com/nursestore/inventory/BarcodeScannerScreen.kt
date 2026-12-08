package com.nursestore.inventory

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FlashOff
import androidx.compose.material.icons.outlined.FlashOn
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.google.accompanist.permissions.ExperimentalPermissionsApi
import com.google.accompanist.permissions.isGranted
import com.google.accompanist.permissions.rememberPermissionState
import com.google.mlkit.vision.barcode.BarcodeScanner
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

private class BarcodeAnalyzer(
    private val scanner: BarcodeScanner,
    private val handled: AtomicBoolean,
    private val onCode: (String) -> Unit,
) : ImageAnalysis.Analyzer {
    @androidx.annotation.OptIn(ExperimentalGetImage::class)
    override fun analyze(proxy: ImageProxy) {
        val media = proxy.image
        if (media == null || handled.get()) {
            proxy.close()
            return
        }
        val image = InputImage.fromMediaImage(media, proxy.imageInfo.rotationDegrees)
        scanner.process(image)
            .addOnSuccessListener { codes ->
                val raw = codes.firstNotNullOfOrNull { it.rawValue?.takeIf(String::isNotBlank) }
                if (raw != null && handled.compareAndSet(false, true)) onCode(raw)
            }
            .addOnCompleteListener { proxy.close() }
    }
}

@OptIn(ExperimentalPermissionsApi::class)
@Composable
fun BarcodeScannerScreen(onResult: (String) -> Unit, onClose: () -> Unit) {
    val permission = rememberPermissionState(Manifest.permission.CAMERA)
    LaunchedEffect(Unit) { if (!permission.status.isGranted) permission.launchPermissionRequest() }

    if (permission.status.isGranted) {
        ScannerContent(onResult, onClose)
    } else {
        val context = LocalContext.current
        Column(
            Modifier.fillMaxSize().background(Palette.Ink).statusBarsPadding().navigationBarsPadding().padding(28.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Text("Camera access is needed", style = MaterialTheme.typography.titleLarge, color = Color.White)
            Text(
                "The camera reads barcodes on packaging. Nothing is recorded or stored.",
                color = Color.White.copy(alpha = 0.75f), modifier = Modifier.padding(top = 8.dp, bottom = 20.dp),
            )
            Button(onClick = { permission.launchPermissionRequest() }, shape = RoundedCornerShape(8.dp),
                modifier = Modifier.fillMaxWidth()) { Text("Allow camera") }
            OutlinedButton(
                onClick = {
                    context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", context.packageName, null)))
                },
                shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            ) { Text("Open app settings", color = Color.White) }
            OutlinedButton(onClick = onClose, shape = RoundedCornerShape(8.dp),
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) { Text("Cancel", color = Color.White) }
        }
    }
}

@Composable
private fun ScannerContent(onResult: (String) -> Unit, onClose: () -> Unit) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val haptic = LocalHapticFeedback.current
    val currentOnResult by rememberUpdatedState(onResult)

    var torchOn by remember { mutableStateOf(false) }
    var camera by remember { mutableStateOf<Camera?>(null) }
    var provider by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    val handled = remember { AtomicBoolean(false) }
    val executor = remember { Executors.newSingleThreadExecutor() }
    val scanner = remember {
        BarcodeScanning.getClient(
            BarcodeScannerOptions.Builder().setBarcodeFormats(
                Barcode.FORMAT_QR_CODE, Barcode.FORMAT_EAN_13, Barcode.FORMAT_UPC_A,
                Barcode.FORMAT_CODE_128, Barcode.FORMAT_DATA_MATRIX,
            ).build()
        )
    }

    DisposableEffect(Unit) {
        onDispose {
            provider?.unbindAll()
            scanner.close()
            executor.shutdown()
        }
    }
    LaunchedEffect(torchOn, camera) { camera?.cameraControl?.enableTorch(torchOn) }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                PreviewView(ctx).apply { scaleType = PreviewView.ScaleType.FILL_CENTER }.also { previewView ->
                    val future = ProcessCameraProvider.getInstance(ctx)
                    future.addListener({
                        val cameraProvider = future.get()
                        provider = cameraProvider
                        val preview = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
                        val analysis = ImageAnalysis.Builder()
                            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                            .build()
                            .also {
                                it.setAnalyzer(executor, BarcodeAnalyzer(scanner, handled) { code ->
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    currentOnResult(code)
                                })
                            }
                        cameraProvider.unbindAll()
                        camera = cameraProvider.bindToLifecycle(
                            lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis,
                        )
                    }, ContextCompat.getMainExecutor(ctx))
                }
            },
        )

        // Dimmed surround with a clear reticle window and corner brackets.
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width * 0.78f
            val h = w * 0.62f
            val left = (size.width - w) / 2f
            val top = (size.height - h) / 2f - size.height * 0.04f
            val dim = Color(0xAA000000)
            drawRect(dim, Offset.Zero, Size(size.width, top))
            drawRect(dim, Offset(0f, top + h), Size(size.width, size.height - top - h))
            drawRect(dim, Offset(0f, top), Size(left, h))
            drawRect(dim, Offset(left + w, top), Size(size.width - left - w, h))
            val arm = 30.dp.toPx()
            val stroke = 3.dp.toPx()
            fun corner(x: Float, y: Float, dx: Float, dy: Float) {
                drawLine(Color.White, Offset(x, y), Offset(x + dx * arm, y), stroke)
                drawLine(Color.White, Offset(x, y), Offset(x, y + dy * arm), stroke)
            }
            corner(left, top, 1f, 1f)
            corner(left + w, top, -1f, 1f)
            corner(left, top + h, 1f, -1f)
            corner(left + w, top + h, -1f, -1f)
        }

        Row(
            Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val chip = IconButtonDefaults.iconButtonColors(containerColor = Color(0x66000000), contentColor = Color.White)
            IconButton(onClick = onClose, colors = chip) { Icon(Icons.Outlined.Close, "Close scanner") }
            if (camera?.cameraInfo?.hasFlashUnit() != false) {
                IconButton(onClick = { torchOn = !torchOn }, colors = chip) {
                    Icon(if (torchOn) Icons.Outlined.FlashOn else Icons.Outlined.FlashOff,
                        if (torchOn) "Turn flashlight off" else "Turn flashlight on")
                }
            }
        }

        Text(
            "Hold the barcode inside the frame",
            color = Color.White, style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 72.dp)
                .background(Color(0x99000000), RoundedCornerShape(6.dp)).padding(horizontal = 14.dp, vertical = 8.dp),
        )
    }
}
