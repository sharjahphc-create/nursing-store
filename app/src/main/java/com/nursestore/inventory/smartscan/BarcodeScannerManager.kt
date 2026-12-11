package com.nursestore.inventory.smartscan

import android.graphics.Bitmap
import com.google.mlkit.vision.barcode.BarcodeScanner
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import kotlinx.coroutines.tasks.await
import java.io.Closeable

/**
 * On-device ML Kit Barcode recognition supporting retail, pharmacy, and warehouse 1D/2D symbologies.
 */
class BarcodeScannerManager : Closeable {

    private val scanner: BarcodeScanner = BarcodeScanning.getClient(
        BarcodeScannerOptions.Builder()
            .setBarcodeFormats(
                Barcode.FORMAT_EAN_13,
                Barcode.FORMAT_EAN_8,
                Barcode.FORMAT_UPC_A,
                Barcode.FORMAT_UPC_E,
                Barcode.FORMAT_CODE_128,
                Barcode.FORMAT_CODE_39,
                Barcode.FORMAT_CODE_93,
                Barcode.FORMAT_QR_CODE,
                Barcode.FORMAT_ITF,
                Barcode.FORMAT_CODABAR,
                Barcode.FORMAT_DATA_MATRIX,
            )
            .build()
    )

    suspend fun detectFromInputImage(image: InputImage): DetectedBarcode? {
        val codes = runCatching { scanner.process(image).await() }.getOrDefault(emptyList())
        return pickBestBarcode(codes)
    }

    suspend fun detectFromBitmap(bitmap: Bitmap, rotationDegrees: Int = 0): DetectedBarcode? {
        val image = InputImage.fromBitmap(bitmap, rotationDegrees)
        return detectFromInputImage(image)
    }

    private fun pickBestBarcode(codes: List<Barcode>): DetectedBarcode? {
        val best = codes.firstOrNull { !it.rawValue.isNullOrBlank() } ?: return null
        val raw = best.rawValue?.trim().orEmpty()
        if (raw.isEmpty()) return null
        return DetectedBarcode(
            rawValue = raw,
            formatCode = best.format,
            formatName = formatDisplayName(best.format),
            confidence = ConfidenceLevel.HIGH,
        )
    }

    override fun close() {
        scanner.close()
    }

    companion object {
        fun formatDisplayName(format: Int): String = when (format) {
            Barcode.FORMAT_EAN_13 -> "EAN-13"
            Barcode.FORMAT_EAN_8 -> "EAN-8"
            Barcode.FORMAT_UPC_A -> "UPC-A"
            Barcode.FORMAT_UPC_E -> "UPC-E"
            Barcode.FORMAT_CODE_128 -> "Code 128"
            Barcode.FORMAT_CODE_39 -> "Code 39"
            Barcode.FORMAT_CODE_93 -> "Code 93"
            Barcode.FORMAT_QR_CODE -> "QR Code"
            Barcode.FORMAT_ITF -> "ITF"
            Barcode.FORMAT_CODABAR -> "Codabar"
            Barcode.FORMAT_DATA_MATRIX -> "Data Matrix"
            else -> "Barcode"
        }
    }
}
