package com.nursestore.inventory.smartscan

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.ImageAnalysis
import androidx.camera.view.PreviewView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.google.accompanist.permissions.ExperimentalPermissionsApi
import com.google.accompanist.permissions.isGranted
import com.google.accompanist.permissions.rememberPermissionState
import com.nursestore.inventory.CodeStyle
import com.nursestore.inventory.InventoryBatch
import com.nursestore.inventory.InventoryItem
import com.nursestore.inventory.Palette
import com.nursestore.inventory.R
import com.nursestore.inventory.ScannerChipBackground
import com.nursestore.inventory.ScannerHintBackground
import com.nursestore.inventory.ScannerScrim
import java.util.concurrent.Executors
import kotlinx.coroutines.launch

enum class SmartScanMode { STANDALONE, ITEM_FORM, STOCK_IN_BATCH }

@OptIn(ExperimentalPermissionsApi::class)
@Composable
fun SmartProductScannerScreen(
    existingItems: List<InventoryItem>,
    existingBatches: List<InventoryBatch>,
    mode: SmartScanMode = SmartScanMode.STANDALONE,
    initialStage: ScanStage = ScanStage.FRONT_LABEL,
    onConfirmDraft: (SmartScanDraft) -> Unit,
    onEditManually: (SmartScanDraft) -> Unit,
    onCancel: () -> Unit,
    smartVm: SmartScanViewModel = viewModel(),
) {
    val context = LocalContext.current
    LaunchedEffect(initialStage) {
        smartVm.setInitialStage(initialStage)
    }
    LaunchedEffect(existingItems, existingBatches) {
        smartVm.updateCatalog(existingItems, existingBatches)
    }

    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            smartVm.analyzePickedPhotoUri(context, uri)
        }
    }
    val launchPhotoPicker: () -> Unit = {
        photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }

    val state by smartVm.uiState.collectAsStateWithLifecycle()
    val permission = rememberPermissionState(Manifest.permission.CAMERA)

    LaunchedEffect(Unit) {
        if (!permission.status.isGranted) permission.launchPermissionRequest()
    }

    BackHandler {
        if (state.showResultsScreen) {
            smartVm.scanAnotherSide()
        } else {
            onCancel()
        }
    }

    val confirmLabel = when (mode) {
        SmartScanMode.ITEM_FORM -> "Fill Item Form"
        SmartScanMode.STOCK_IN_BATCH -> "Fill Stock IN Batch"
        SmartScanMode.STANDALONE -> "Confirm and Fill Form"
    }

    when {
        state.showResultsScreen -> {
            SmartScanResultsScreen(
                state = state,
                initialDraft = remember(state.scanResult) { smartVm.buildInitialDraft() },
                confirmButtonLabel = confirmLabel,
                onSelectAmbiguousDate = smartVm::selectAmbiguousDateOption,
                onAssignExtractedDate = smartVm::assignExtractedDateAs,
                onSelectBatch = smartVm::selectBatchCandidate,
                onConfirmDraft = onConfirmDraft,
                onEditManually = onEditManually,
                onScanAnotherSide = smartVm::scanAnotherSide,
                onScanAgain = smartVm::resetScan,
                onCancel = onCancel,
            )
        }
        permission.status.isGranted -> {
            SmartScannerCameraView(
                state = state,
                smartVm = smartVm,
                onPickPhoto = launchPhotoPicker,
                onCancel = onCancel,
            )
        }
        else -> {
            CameraPermissionFallback(
                state = state,
                onRequestPermission = { permission.launchPermissionRequest() },
                onPickPhoto = launchPhotoPicker,
                onCancel = onCancel,
            )
        }
    }
}

@Composable
private fun CameraPermissionFallback(
    state: SmartScanUiState,
    onRequestPermission: () -> Unit,
    onPickPhoto: () -> Unit,
    onCancel: () -> Unit,
) {
    val context = LocalContext.current
    Box(Modifier.fillMaxSize().background(Palette.Paper)) {
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Text("Smart Product Scanner", style = MaterialTheme.typography.titleLarge, color = Palette.Ink)
            Spacer(Modifier.height(8.dp))
            Text(
                "Camera access lets you scan product barcodes, labels, dates, and batch numbers offline on this device. You can also pick a product label photo without granting camera access.",
                style = MaterialTheme.typography.bodyMedium,
                color = Palette.Muted,
            )
            state.errorMessage?.let { msg ->
                Spacer(Modifier.height(12.dp))
                Text(
                    msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.Low,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Palette.LowTint, RoundedCornerShape(6.dp))
                        .padding(10.dp),
                )
            }
            Spacer(Modifier.height(20.dp))
            Button(
                onClick = onRequestPermission,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
                Text("Allow camera")
            }
            OutlinedButton(
                onClick = onPickPhoto,
                enabled = !state.isCapturing,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, Palette.Scrub),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
                    .heightIn(min = 48.dp)
                    .testTag("smart_scan_pick_photo_button"),
            ) {
                Text("Pick photo from gallery", color = Palette.ScrubDeep, fontWeight = FontWeight.SemiBold)
            }
            OutlinedButton(
                onClick = {
                    context.startActivity(
                        Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", context.packageName, null),
                        )
                    )
                },
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 48.dp),
            ) {
                Text("Open app settings")
            }
            OutlinedButton(
                onClick = onCancel,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 48.dp),
            ) {
                Text("Cancel")
            }
        }
        if (state.isCapturing) {
            AnalysisProgressOverlay(state)
        }
    }
}

@Composable
private fun SmartScannerCameraView(
    state: SmartScanUiState,
    smartVm: SmartScanViewModel,
    onPickPhoto: () -> Unit,
    onCancel: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val cameraManager = remember { CameraXManager() }
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }

    DisposableEffect(Unit) {
        onDispose {
            cameraManager.unbind()
            analysisExecutor.shutdown()
        }
    }

    LaunchedEffect(state.torchOn) {
        cameraManager.setTorch(state.torchOn)
    }

    LaunchedEffect(state.zoomRatio) {
        cameraManager.setZoomRatio(state.zoomRatio)
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        cameraManager.focusAt(offset.x, offset.y)
                    }
                },
            factory = { ctx ->
                PreviewView(ctx).apply { scaleType = PreviewView.ScaleType.FILL_CENTER }.also { pv ->
                    cameraManager.bind(
                        context = ctx,
                        lifecycleOwner = lifecycleOwner,
                        targetPreviewView = pv,
                        analysisExecutor = analysisExecutor,
                        analyzer = ImageAnalysis.Analyzer { proxy -> smartVm.processLiveFrame(proxy) },
                        onBound = { hasFlash, _, maxZoom ->
                            smartVm.onCameraBound(hasFlash, maxZoom)
                        },
                        onError = { err ->
                            smartVm.reportError(
                                err.message?.takeIf { it.isNotBlank() }
                                    ?: "Camera could not start. Tap Pick photo below to scan a label image."
                            )
                        },
                    )
                }
            },
        )

        // Scanning reticle frame
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width * 0.84f
            val h = w * 0.66f
            val left = (size.width - w) / 2f
            val top = (size.height - h) / 2f - size.height * 0.03f
            val dim = ScannerScrim
            drawRect(dim, Offset.Zero, Size(size.width, top))
            drawRect(dim, Offset(0f, top + h), Size(size.width, size.height - top - h))
            drawRect(dim, Offset(0f, top), Size(left, h))
            drawRect(dim, Offset(left + w, top), Size(size.width - left - w, h))

            val arm = 28.dp.toPx()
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

        // Top Header + Multi-stage workflow + Live indicators
        Column(
            Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val chipColors = IconButtonDefaults.iconButtonColors(
                    containerColor = ScannerChipBackground,
                    contentColor = Color.White,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    IconButton(
                        onClick = onCancel,
                        colors = chipColors,
                        modifier = Modifier.size(48.dp).testTag("smart_scan_cancel_button"),
                    ) {
                        Icon(Icons.Outlined.Close, contentDescription = "Cancel")
                    }
                    Column {
                        Text(
                            "Smart Product Scanner",
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White,
                        )
                        Text(
                            "Scan Once, Identify Everything · Offline",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.8f),
                        )
                    }
                }
                if (state.hasFlash) {
                    IconButton(
                        onClick = smartVm::toggleTorch,
                        colors = chipColors,
                        modifier = Modifier.size(48.dp).testTag("smart_scan_flash_button"),
                    ) {
                        Icon(
                            painterResource(if (state.torchOn) R.drawable.ic_flash_on else R.drawable.ic_flash_off),
                            contentDescription = if (state.torchOn) "Turn flash off" else "Turn flash on",
                        )
                    }
                }
            }

            // Stage Selector (Stage 1 Front Label, Stage 2 Barcode, Stage 3 Date & Batch)
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ScanStage.entries.forEach { stage ->
                    val selected = state.activeStage == stage
                    val done = stage in state.scanResult.completedStages
                    FilterChip(
                        selected = selected,
                        onClick = { smartVm.selectStage(stage) },
                        leadingIcon = if (done) ({
                            Icon(
                                Icons.Outlined.Check,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        }) else null,
                        label = {
                            Text(
                                stage.title,
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = ScannerHintBackground,
                            labelColor = Color.White,
                            selectedContainerColor = Palette.Scrub,
                            selectedLabelColor = Palette.OnAccent,
                            selectedLeadingIconColor = Palette.OnAccent,
                            iconColor = Palette.Ok,
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = selected,
                            borderColor = Color.White.copy(alpha = 0.25f),
                            selectedBorderColor = Palette.Scrub,
                        ),
                    )
                }
                TextButton(
                    onClick = smartVm::skipCurrentStage,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("smart_scan_skip_stage_button"),
                ) {
                    Text("Skip stage", color = Color.White)
                }
            }

            // Live Detection Indicators
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val liveBarcode = state.liveBarcodeDetected
                DetectionIndicatorChip(
                    detected = liveBarcode != null,
                    label = if (liveBarcode != null) {
                        "Barcode: ${liveBarcode.rawValue}"
                    } else {
                        "Barcode: Searching"
                    },
                    modifier = Modifier.weight(1f),
                )
                DetectionIndicatorChip(
                    detected = state.liveOcrDetected,
                    label = if (state.liveOcrDetected) {
                        "OCR: ${state.liveOcrPreview.ifBlank { "Text ready" }}"
                    } else {
                        "OCR: Frame text"
                    },
                    modifier = Modifier.weight(1f),
                )
            }

            // Quality warnings (low light / blur)
            if (state.qualityReport.warnings.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = Palette.WarnTint,
                    border = BorderStroke(1.dp, Palette.Warn),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            Icons.Outlined.Warning,
                            contentDescription = null,
                            tint = Palette.Warn,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            state.qualityReport.warnings.joinToString(" "),
                            style = MaterialTheme.typography.bodySmall,
                            color = Palette.Ink,
                        )
                    }
                }
            }
        }

        // Bottom Controls: Stage hint, Zoom control, Capture, Add another scan / Results, Cancel
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                state.activeStage.hint,
                color = Color.White,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier
                    .background(ScannerHintBackground, RoundedCornerShape(6.dp))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            )

            // Zoom presets + Pick photo fallback
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                listOf(1f, 1.5f, 2f).filter { it <= state.maxZoomRatio + 0.05f }.forEach { z ->
                    val selected = kotlin.math.abs(state.zoomRatio - z) < 0.15f
                    Surface(
                        onClick = { smartVm.setZoomRatio(z) },
                        shape = RoundedCornerShape(20.dp),
                        color = if (selected) Palette.Scrub else ScannerHintBackground,
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.28f)),
                        modifier = Modifier.heightIn(min = 40.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                            Text(
                                text = if (z == 1f) "1x" else "${z}x",
                                style = MaterialTheme.typography.labelMedium,
                                color = Color.White,
                            )
                        }
                    }
                }
                Surface(
                    onClick = onPickPhoto,
                    enabled = !state.isCapturing,
                    shape = RoundedCornerShape(20.dp),
                    color = ScannerHintBackground,
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.45f)),
                    modifier = Modifier.heightIn(min = 40.dp).testTag("smart_scan_pick_photo_button"),
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                        Text(
                            text = "Pick photo",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White,
                        )
                    }
                }
            }

            state.errorMessage?.let { msg ->
                Text(
                    msg,
                    color = Color.White,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Palette.Low, RoundedCornerShape(6.dp))
                        .padding(10.dp),
                )
            }

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(
                    onClick = onCancel,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.55f)),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = ScannerHintBackground,
                        contentColor = Color.White,
                    ),
                    modifier = Modifier.weight(1f).heightIn(min = 52.dp),
                ) {
                    Text("Cancel")
                }

                Button(
                    enabled = !state.isCapturing,
                    onClick = {
                        scope.launch {
                            runCatching { cameraManager.captureBitmap(context) }
                                .onSuccess { bitmap -> smartVm.analyzeCapturedBitmap(bitmap) }
                                .onFailure { err ->
                                    smartVm.reportError(
                                        err.message?.takeIf { it.isNotBlank() }
                                            ?: "Could not capture photo. Try again or tap Pick photo."
                                    )
                                }
                        }
                    },
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Palette.Scrub,
                        contentColor = Palette.OnAccent,
                    ),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    modifier = Modifier
                        .weight(1.6f)
                        .heightIn(min = 52.dp)
                        .testTag("smart_scan_capture_button"),
                ) {
                    Icon(
                        painterResource(R.drawable.ic_qr_code_scanner),
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (state.scanResult.captureCount > 0) "Add another scan" else "Capture & Scan",
                        style = MaterialTheme.typography.titleSmall,
                    )
                }

                if (state.scanResult.hasAnyData) {
                    OutlinedButton(
                        onClick = smartVm::openResults,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, Palette.Ok),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = ScannerHintBackground,
                            contentColor = Color.White,
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 52.dp)
                            .testTag("smart_scan_review_results_button"),
                    ) {
                        Text("Results")
                    }
                }
            }
        }

        // Multi-step OCR/Barcode Analysis Progress Overlay
        if (state.isCapturing) {
            AnalysisProgressOverlay(state)
        }
    }
}

@Composable
private fun AnalysisProgressOverlay(state: SmartScanUiState) {
    Box(
        Modifier
            .fillMaxSize()
            .background(ScannerScrim),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = Palette.Surface,
            border = BorderStroke(1.dp, Palette.Rule),
            modifier = Modifier.fillMaxWidth().padding(28.dp),
        ) {
            Column(
                Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp, color = Palette.Scrub)
                    Text("Analyzing packaging…", style = MaterialTheme.typography.titleMedium, color = Palette.Ink)
                }
                ScanProgressStep.entries.forEach { step ->
                    val isDone = step in state.completedProgressSteps
                    val isCurrent = step == state.currentProgressStep
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            Modifier
                                .size(18.dp)
                                .background(
                                    when {
                                        isDone -> Palette.OkTint
                                        isCurrent -> Palette.ScrubTint
                                        else -> Palette.Paper
                                    },
                                    CircleShape,
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (isDone) {
                                Icon(
                                    Icons.Outlined.Check,
                                    contentDescription = null,
                                    tint = Palette.Ok,
                                    modifier = Modifier.size(12.dp),
                                )
                            }
                        }
                        Text(
                            step.label,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                            color = when {
                                isDone -> Palette.Ok
                                isCurrent -> Palette.Ink
                                else -> Palette.Muted
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DetectionIndicatorChip(
    detected: Boolean,
    label: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = if (detected) Palette.OkTint.copy(alpha = 0.92f) else ScannerHintBackground,
        border = BorderStroke(1.dp, if (detected) Palette.Ok else Color.White.copy(alpha = 0.25f)),
        modifier = modifier,
    ) {
        Row(
            Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                Modifier
                    .size(8.dp)
                    .background(if (detected) Palette.Ok else Color.White.copy(alpha = 0.45f), CircleShape)
            )
            Text(
                text = label,
                style = if (detected) CodeStyle else MaterialTheme.typography.labelSmall,
                color = if (detected) Palette.Ink else Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
