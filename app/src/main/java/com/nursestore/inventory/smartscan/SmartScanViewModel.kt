package com.nursestore.inventory.smartscan

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageProxy
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.mlkit.vision.common.InputImage
import com.nursestore.inventory.InventoryBatch
import com.nursestore.inventory.InventoryItem
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class SmartScanUiState(
    val activeStage: ScanStage = ScanStage.FRONT_LABEL,
    val showResultsScreen: Boolean = false,
    val isCapturing: Boolean = false,
    val currentProgressStep: ScanProgressStep? = null,
    val completedProgressSteps: Set<ScanProgressStep> = emptySet(),
    val liveBarcodeDetected: DetectedBarcode? = null,
    val liveOcrDetected: Boolean = false,
    val liveOcrPreview: String = "",
    val qualityReport: ImageQualityReport = ImageQualityReport(),
    val torchOn: Boolean = false,
    val zoomRatio: Float = 1f,
    val maxZoomRatio: Float = 4f,
    val hasFlash: Boolean = true,
    val scanResult: SmartScanResult = SmartScanResult(),
    val errorMessage: String? = null,
)

class SmartScanViewModel : ViewModel() {

    private val barcodeManager = BarcodeScannerManager()
    private val textManager = TextRecognitionManager()
    private val analyzingFrame = AtomicBoolean(false)
    private var lastFrameAnalyzedMs = 0L
    private var initialStageConfigured = false
    private var defaultInitialStage = ScanStage.FRONT_LABEL

    private val _uiState = MutableStateFlow(SmartScanUiState())
    val uiState: StateFlow<SmartScanUiState> = _uiState.asStateFlow()

    private var clinicItems: List<InventoryItem> = emptyList()
    private var clinicBatches: List<InventoryBatch> = emptyList()

    fun setInitialStage(stage: ScanStage) {
        if (initialStageConfigured) return
        initialStageConfigured = true
        defaultInitialStage = stage
        _uiState.update { it.copy(activeStage = stage) }
    }

    fun updateCatalog(items: List<InventoryItem>, batches: List<InventoryBatch>) {
        clinicItems = items
        clinicBatches = batches
        // Re-evaluate matching if scan results already exist
        if (_uiState.value.scanResult.hasAnyData) {
            recomputeMatchAndValidation()
        }
    }

    fun selectStage(stage: ScanStage) {
        _uiState.update { it.copy(activeStage = stage, showResultsScreen = false, errorMessage = null) }
    }

    fun skipCurrentStage() {
        val current = _uiState.value.activeStage
        val next = when (current) {
            ScanStage.FRONT_LABEL -> ScanStage.BARCODE
            ScanStage.BARCODE -> ScanStage.DATE_AND_BATCH
            ScanStage.DATE_AND_BATCH -> null
        }
        if (next != null) {
            _uiState.update { it.copy(activeStage = next) }
        } else {
            _uiState.update { it.copy(showResultsScreen = true) }
        }
    }

    fun openResults() {
        _uiState.update { it.copy(showResultsScreen = true, errorMessage = null) }
    }

    fun scanAnotherSide() {
        val completed = _uiState.value.scanResult.completedStages
        val suggestedNext = when {
            ScanStage.BARCODE !in completed -> ScanStage.BARCODE
            ScanStage.DATE_AND_BATCH !in completed -> ScanStage.DATE_AND_BATCH
            ScanStage.FRONT_LABEL !in completed -> ScanStage.FRONT_LABEL
            else -> ScanStage.DATE_AND_BATCH
        }
        _uiState.update {
            it.copy(
                showResultsScreen = false,
                activeStage = suggestedNext,
                errorMessage = null,
            )
        }
    }

    fun resetScan() {
        _uiState.value = SmartScanUiState(
            activeStage = defaultInitialStage,
            torchOn = _uiState.value.torchOn,
            hasFlash = _uiState.value.hasFlash,
            maxZoomRatio = _uiState.value.maxZoomRatio,
        )
    }

    fun toggleTorch() {
        _uiState.update { it.copy(torchOn = !it.torchOn) }
    }

    fun setZoomRatio(ratio: Float) {
        _uiState.update {
            it.copy(zoomRatio = ratio.coerceIn(1f, it.maxZoomRatio))
        }
    }

    fun onCameraBound(hasFlash: Boolean, maxZoom: Float) {
        _uiState.update {
            it.copy(
                hasFlash = hasFlash,
                maxZoomRatio = maxZoom.coerceAtLeast(1.5f),
            )
        }
    }

    fun reportError(message: String) {
        _uiState.update {
            it.copy(
                isCapturing = false,
                currentProgressStep = null,
                errorMessage = message,
            )
        }
    }

    fun clearError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    fun analyzePickedPhotoUri(context: Context, uri: Uri) {
        if (_uiState.value.isCapturing) return
        val appContext = context.applicationContext
        viewModelScope.launch {
            val decoded = withContext(Dispatchers.IO) {
                runCatching { decodeBoundedBitmap(appContext, uri, maxDimension = 2048) }.getOrNull()
            }
            if (decoded == null) {
                reportError("Could not open the selected photo. Please try a different image.")
            } else {
                analyzeCapturedBitmap(decoded)
            }
        }
    }

    private fun decodeBoundedBitmap(context: Context, uri: Uri, maxDimension: Int): Bitmap? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val source = ImageDecoder.createSource(context.contentResolver, uri)
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val w = info.size.width
                val h = info.size.height
                val largest = maxOf(w, h)
                if (largest > maxDimension && largest > 0) {
                    val scale = maxDimension.toFloat() / largest.toFloat()
                    decoder.setTargetSize(
                        (w * scale).toInt().coerceAtLeast(1),
                        (h * scale).toInt().coerceAtLeast(1),
                    )
                }
            }
        } else {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            }
            var sampleSize = 1
            var largest = maxOf(bounds.outWidth, bounds.outHeight)
            while (largest > maxDimension) {
                sampleSize *= 2
                largest /= 2
            }
            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            }
        }
    }

    @androidx.annotation.OptIn(ExperimentalGetImage::class)
    fun processLiveFrame(proxy: ImageProxy) {
        val now = System.currentTimeMillis()
        if (_uiState.value.isCapturing || _uiState.value.showResultsScreen ||
            now - lastFrameAnalyzedMs < 450L || !analyzingFrame.compareAndSet(false, true)
        ) {
            proxy.close()
            return
        }
        lastFrameAnalyzedMs = now
        val mediaImage = proxy.image
        if (mediaImage == null) {
            analyzingFrame.set(false)
            proxy.close()
            return
        }

        val quality = TextRecognitionManager.analyzeImageProxyQuality(proxy)
        val rotation = proxy.imageInfo.rotationDegrees
        val inputImage = InputImage.fromMediaImage(mediaImage, rotation)
        val width = proxy.width
        val height = proxy.height

        viewModelScope.launch {
            try {
                val detectedBarcode = withContext(Dispatchers.Default) {
                    barcodeManager.detectFromInputImage(inputImage)
                }
                val ocrDoc = withContext(Dispatchers.Default) {
                    textManager.recognizeFromInputImage(inputImage, width, height)
                }
                val ocrSnippet = ocrDoc.allLines.firstOrNull()?.text.orEmpty().take(48)

                _uiState.update { state ->
                    state.copy(
                        liveBarcodeDetected = detectedBarcode ?: state.liveBarcodeDetected,
                        liveOcrDetected = ocrDoc.fullText.isNotBlank(),
                        liveOcrPreview = ocrSnippet,
                        qualityReport = quality,
                    )
                }
            } finally {
                analyzingFrame.set(false)
                proxy.close()
            }
        }
    }

    fun analyzeCapturedBitmap(bitmap: Bitmap) {
        if (_uiState.value.isCapturing) return
        val activeStage = _uiState.value.activeStage
        val fallbackLiveBarcode = _uiState.value.liveBarcodeDetected

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isCapturing = true,
                    errorMessage = null,
                    currentProgressStep = ScanProgressStep.IDENTIFYING_BARCODE,
                    completedProgressSteps = emptySet(),
                )
            }

            try {
                val quality = withContext(Dispatchers.Default) {
                    TextRecognitionManager.analyzeBitmapQuality(bitmap)
                }

                // 1. Identify barcode
                val stillBarcode = withContext(Dispatchers.Default) {
                    barcodeManager.detectFromBitmap(bitmap)
                } ?: fallbackLiveBarcode
                markStepDone(ScanProgressStep.IDENTIFYING_BARCODE, ScanProgressStep.READING_PRODUCT)

                // 2. OCR & Product Info
                val ocrDoc = withContext(Dispatchers.Default) {
                    textManager.recognizeFromBitmap(bitmap)
                }
                markStepDone(ScanProgressStep.READING_PRODUCT, ScanProgressStep.DETECTING_MFG)

                // 3. Date & Batch progression (instant offline passes with short visual beat so user sees progress)
                delay(70)
                markStepDone(ScanProgressStep.DETECTING_MFG, ScanProgressStep.DETECTING_EXPIRY)
                delay(70)
                markStepDone(ScanProgressStep.DETECTING_EXPIRY, ScanProgressStep.DETECTING_BATCH)
                delay(70)
                markStepDone(ScanProgressStep.DETECTING_BATCH, ScanProgressStep.PREPARING_FORM)

                val merged = withContext(Dispatchers.Default) {
                    SmartScanMergeEngine.analyzeAndMerge(
                        previous = _uiState.value.scanResult,
                        ocrDocument = ocrDoc,
                        detectedBarcode = stillBarcode,
                        stage = activeStage,
                        existingItems = clinicItems,
                        existingBatches = clinicBatches,
                        qualityReport = quality,
                    )
                }

                _uiState.update { state ->
                    state.copy(
                        isCapturing = false,
                        currentProgressStep = null,
                        completedProgressSteps = ScanProgressStep.entries.toSet(),
                        qualityReport = quality,
                        scanResult = merged,
                        liveBarcodeDetected = merged.barcode ?: state.liveBarcodeDetected,
                        showResultsScreen = true,
                    )
                }
            } catch (e: Throwable) {
                _uiState.update {
                    it.copy(
                        isCapturing = false,
                        currentProgressStep = null,
                        errorMessage = e.message ?: "Could not analyze packaging image. Try again.",
                    )
                }
            }
        }
    }

    fun selectAmbiguousDateOption(type: DateType, isoDate: String, displayLabel: String) {
        _uiState.update { state ->
            val current = state.scanResult
            val updatedMfg = if (type == DateType.MFG && current.manufacturingDate != null) {
                current.manufacturingDate.copy(
                    normalizedIsoDate = isoDate,
                    displayText = displayLabel,
                    requiresConfirmation = false,
                    confidence = ConfidenceLevel.HIGH,
                )
            } else current.manufacturingDate

            val updatedExp = if (type == DateType.EXP && current.expiryDate != null) {
                current.expiryDate.copy(
                    normalizedIsoDate = isoDate,
                    displayText = displayLabel,
                    requiresConfirmation = false,
                    confidence = ConfidenceLevel.HIGH,
                )
            } else current.expiryDate

            val updatedBb = if (type == DateType.BEST_BEFORE && current.bestBeforeDate != null) {
                current.bestBeforeDate.copy(
                    normalizedIsoDate = isoDate,
                    displayText = displayLabel,
                    requiresConfirmation = false,
                    confidence = ConfidenceLevel.HIGH,
                )
            } else current.bestBeforeDate

            state.copy(
                scanResult = current.copy(
                    manufacturingDate = updatedMfg,
                    expiryDate = updatedExp,
                    bestBeforeDate = updatedBb,
                )
            )
        }
        recomputeMatchAndValidation()
    }

    fun assignExtractedDateAs(date: DetectedDate, targetType: DateType) {
        val updated = date.copy(
            type = targetType,
            requiresConfirmation = date.normalizedIsoDate.isBlank(),
            confidence = if (date.normalizedIsoDate.isNotBlank()) ConfidenceLevel.HIGH else ConfidenceLevel.LOW,
        )
        _uiState.update { state ->
            val current = state.scanResult
            state.copy(
                scanResult = when (targetType) {
                    DateType.MFG -> current.copy(manufacturingDate = updated)
                    DateType.EXP -> current.copy(expiryDate = updated)
                    DateType.BEST_BEFORE -> current.copy(bestBeforeDate = updated)
                    DateType.UNKNOWN -> current
                }
            )
        }
        recomputeMatchAndValidation()
    }

    fun selectBatchCandidate(batch: DetectedBatch) {
        _uiState.update { state ->
            state.copy(scanResult = state.scanResult.copy(selectedBatch = batch))
        }
        recomputeMatchAndValidation()
    }

    fun buildInitialDraft(): SmartScanDraft {
        val r = _uiState.value.scanResult
        val matched = r.matchResult.matchedItem
        val today = LocalDate.now().toString()
        val chosenUnit = when {
            matched != null && matched.unitOfMeasure.isNotBlank() -> matched.unitOfMeasure
            r.product.unitOfMeasure.isNotBlank() -> r.product.unitOfMeasure
            else -> "Pieces"
        }
        return SmartScanDraft(
            matchedItemId = matched?.id,
            itemCode = matched?.itemCode ?: r.product.skuOrModel,
            barcode = r.barcode?.rawValue ?: matched?.barcode.orEmpty(),
            barcodeFormat = r.barcode?.formatName.orEmpty(),
            name = matched?.name ?: r.product.name,
            brand = matched?.brand?.ifBlank { r.product.brand } ?: r.product.brand,
            description = matched?.description?.ifBlank { r.product.description } ?: r.product.description,
            packageSize = matched?.packageSize?.ifBlank { r.product.packageSize } ?: r.product.packageSize,
            unitOfMeasure = chosenUnit,
            mfgDate = r.manufacturingDate?.normalizedIsoDate.orEmpty(),
            expiryDate = r.expiryDate?.normalizedIsoDate.orEmpty(),
            bestBeforeDate = r.bestBeforeDate?.normalizedIsoDate.orEmpty(),
            batchNumber = r.selectedBatch?.batchNumber.orEmpty(),
            quantity = 1,
            dateReceived = today,
        )
    }

    private fun recomputeMatchAndValidation() {
        _uiState.update { state ->
            val r = state.scanResult
            val match = ProductMatchingEngine.matchProduct(
                barcodeValue = r.barcode?.rawValue.orEmpty(),
                skuOrModel = r.product.skuOrModel,
                productName = r.product.name,
                brand = r.product.brand,
                packageSize = r.product.packageSize,
                existingItems = clinicItems,
                existingBatches = clinicBatches,
                detectedBatchNumber = r.selectedBatch?.batchNumber.orEmpty(),
                detectedExpiryIso = r.expiryDate?.normalizedIsoDate
                    ?: r.bestBeforeDate?.normalizedIsoDate.orEmpty(),
            )
            val validation = DateValidationEngine.validate(
                mfgIso = r.manufacturingDate?.normalizedIsoDate.orEmpty(),
                expIso = r.expiryDate?.normalizedIsoDate.orEmpty(),
                bestBeforeIso = r.bestBeforeDate?.normalizedIsoDate.orEmpty(),
                mfgNeedsConfirmation = r.manufacturingDate?.requiresConfirmation == true,
                expNeedsConfirmation = r.expiryDate?.requiresConfirmation == true,
                bbNeedsConfirmation = r.bestBeforeDate?.requiresConfirmation == true,
            )
            state.copy(scanResult = r.copy(matchResult = match, validation = validation))
        }
    }

    private fun markStepDone(done: ScanProgressStep, next: ScanProgressStep) {
        _uiState.update {
            it.copy(
                completedProgressSteps = it.completedProgressSteps + done,
                currentProgressStep = next,
            )
        }
    }

    override fun onCleared() {
        super.onCleared()
        barcodeManager.close()
        textManager.close()
    }
}
