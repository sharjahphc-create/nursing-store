package com.nursestore.inventory.smartscan

import com.nursestore.inventory.InventoryBatch
import com.nursestore.inventory.InventoryItem

enum class ConfidenceLevel { HIGH, MEDIUM, LOW, NONE }

enum class ScanStage(val title: String, val hint: String) {
    FRONT_LABEL(
        title = "1. Front Label",
        hint = "Frame the front packaging so product name, brand, and pack size are sharp",
    ),
    BARCODE(
        title = "2. Barcode",
        hint = "Center the barcode or QR code inside the frame",
    ),
    DATE_AND_BATCH(
        title = "3. Date & Batch",
        hint = "Capture MFG, EXP / Best Before, and LOT / Batch print clearly",
    ),
}

enum class ScanProgressStep(val label: String) {
    IDENTIFYING_BARCODE("Identifying barcode"),
    READING_PRODUCT("Reading product information"),
    DETECTING_MFG("Detecting manufacturing date"),
    DETECTING_EXPIRY("Detecting expiry date"),
    DETECTING_BATCH("Detecting batch number"),
    PREPARING_FORM("Preparing inventory information"),
}

data class OcrBox(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val width: Int get() = (right - left).coerceAtLeast(1)
    val height: Int get() = (bottom - top).coerceAtLeast(1)
    val centerX: Int get() = (left + right) / 2
    val centerY: Int get() = (top + bottom) / 2
}

data class OcrLine(
    val text: String,
    val box: OcrBox = OcrBox(0, 0, 100, 20),
)

data class OcrBlock(
    val text: String,
    val lines: List<OcrLine>,
    val box: OcrBox = OcrBox(0, 0, 100, 20),
)

data class OcrDocument(
    val blocks: List<OcrBlock> = emptyList(),
    val fullText: String = blocks.joinToString("\n") { it.text },
    val imageWidth: Int = 0,
    val imageHeight: Int = 0,
) {
    val allLines: List<OcrLine>
        get() = if (blocks.isNotEmpty()) {
            blocks.flatMap { it.lines }
        } else {
            fullText.lines()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .mapIndexed { idx, line ->
                    val top = idx * 32
                    OcrLine(line, OcrBox(left = 0, top = top, right = 600, bottom = top + 24))
                }
        }
}

data class DetectedBarcode(
    val rawValue: String,
    val formatCode: Int,
    val formatName: String,
    val confidence: ConfidenceLevel = ConfidenceLevel.HIGH,
)

enum class DateType(val displayLabel: String) {
    MFG("Manufacturing Date (MFG)"),
    EXP("Expiry Date (EXP)"),
    BEST_BEFORE("Best Before"),
    UNKNOWN("Unclassified Date"),
}

data class DateCandidateOption(
    val isoDate: String,
    val displayLabel: String,
)

data class DetectedDate(
    val type: DateType,
    val rawText: String,
    val normalizedIsoDate: String,
    val displayText: String,
    val requiresConfirmation: Boolean = false,
    val ambiguousReason: String = "",
    val candidateOptions: List<DateCandidateOption> = emptyList(),
    val confidence: ConfidenceLevel = ConfidenceLevel.MEDIUM,
    val labelMatched: String = "",
    val box: OcrBox? = null,
)

data class DetectedBatch(
    val batchNumber: String,
    val rawText: String,
    val label: String,
    val confidence: ConfidenceLevel = ConfidenceLevel.HIGH,
)

data class DetectedProduct(
    val name: String = "",
    val nameConfidence: ConfidenceLevel = ConfidenceLevel.NONE,
    val brand: String = "",
    val brandConfidence: ConfidenceLevel = ConfidenceLevel.NONE,
    val description: String = "",
    val skuOrModel: String = "",
    val packageSize: String = "",
    val unitOfMeasure: String = "",
    val manufacturer: String = "",
    val confidence: ConfidenceLevel = ConfidenceLevel.NONE,
)

data class ImageQualityReport(
    val brightnessLuma: Double = 128.0,
    val isLowLight: Boolean = false,
    val blurScore: Double = 100.0,
    val isBlurry: Boolean = false,
    val warnings: List<String> = emptyList(),
)

enum class MatchType {
    NONE,
    EXACT_BARCODE,
    EXACT_SKU,
    FUZZY_NAME_BRAND,
}

data class ProductMatchResult(
    val matchedItem: InventoryItem? = null,
    val matchType: MatchType = MatchType.NONE,
    val duplicateBarcodeItem: InventoryItem? = null,
    val duplicateBatch: InventoryBatch? = null,
    val matchScore: Double = 0.0,
    val summaryMessage: String = "",
)

data class DateValidationReport(
    val isValid: Boolean = true,
    val errors: List<String> = emptyList(),
    val warnings: List<String> = emptyList(),
)

data class SmartScanResult(
    val barcode: DetectedBarcode? = null,
    val product: DetectedProduct = DetectedProduct(),
    val manufacturingDate: DetectedDate? = null,
    val expiryDate: DetectedDate? = null,
    val bestBeforeDate: DetectedDate? = null,
    val allDetectedDates: List<DetectedDate> = emptyList(),
    val batches: List<DetectedBatch> = emptyList(),
    val selectedBatch: DetectedBatch? = batches.firstOrNull(),
    val matchResult: ProductMatchResult = ProductMatchResult(),
    val validation: DateValidationReport = DateValidationReport(),
    val completedStages: Set<ScanStage> = emptySet(),
    val captureCount: Int = 0,
    val qualityWarnings: List<String> = emptyList(),
    val rawOcrText: String = "",
) {
    val hasAnyData: Boolean
        get() = barcode != null ||
            product.name.isNotBlank() ||
            product.brand.isNotBlank() ||
            manufacturingDate != null ||
            expiryDate != null ||
            bestBeforeDate != null ||
            batches.isNotEmpty()
}

data class SmartScanDraft(
    val matchedItemId: String? = null,
    val itemCode: String = "",
    val barcode: String = "",
    val barcodeFormat: String = "",
    val name: String = "",
    val brand: String = "",
    val description: String = "",
    val packageSize: String = "",
    val unitOfMeasure: String = "Pieces",
    val mfgDate: String = "",
    val expiryDate: String = "",
    val bestBeforeDate: String = "",
    val batchNumber: String = "",
    val quantity: Int = 1,
    val dateReceived: String = "",
)
