package com.nursestore.inventory.smartscan

import android.graphics.Bitmap
import androidx.camera.core.ImageProxy
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.tasks.await
import java.io.Closeable
import kotlin.math.abs

/**
 * On-device ML Kit OCR manager plus frame brightness & blur quality analyzer.
 */
class TextRecognitionManager : Closeable {

    private val recognizer: TextRecognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    suspend fun recognizeFromInputImage(
        image: InputImage,
        imageWidth: Int,
        imageHeight: Int,
    ): OcrDocument {
        val visionText = runCatching { recognizer.process(image).await() }.getOrNull()
            ?: return OcrDocument()
        return toOcrDocument(visionText, imageWidth, imageHeight)
    }

    suspend fun recognizeFromBitmap(bitmap: Bitmap, rotationDegrees: Int = 0): OcrDocument {
        val image = InputImage.fromBitmap(bitmap, rotationDegrees)
        return recognizeFromInputImage(image, bitmap.width, bitmap.height)
    }

    private fun toOcrDocument(
        visionText: Text,
        imageWidth: Int,
        imageHeight: Int,
    ): OcrDocument {
        val blocks = visionText.textBlocks.map { block ->
            val lines = block.lines.map { line ->
                val rect = line.boundingBox
                OcrLine(
                    text = line.text,
                    box = if (rect != null) {
                        OcrBox(rect.left, rect.top, rect.right, rect.bottom)
                    } else {
                        OcrBox(0, 0, 100, 20)
                    },
                )
            }
            val bRect = block.boundingBox
            OcrBlock(
                text = block.text,
                lines = lines,
                box = if (bRect != null) {
                    OcrBox(bRect.left, bRect.top, bRect.right, bRect.bottom)
                } else {
                    OcrBox(0, 0, 100, 20)
                },
            )
        }
        return OcrDocument(
            blocks = blocks,
            fullText = visionText.text,
            imageWidth = imageWidth,
            imageHeight = imageHeight,
        )
    }

    override fun close() {
        recognizer.close()
    }

    companion object {
        private const val LOW_LIGHT_LUMA_THRESHOLD = 52.0
        private const val BLUR_EDGE_THRESHOLD = 9.5

        fun analyzeImageProxyQuality(proxy: ImageProxy): ImageQualityReport {
            val plane = proxy.planes.firstOrNull() ?: return ImageQualityReport()
            val buffer = plane.buffer
            val bytes = ByteArray(buffer.remaining())
            buffer.duplicate().get(bytes)

            val width = proxy.width
            val height = proxy.height
            val rowStride = plane.rowStride
            if (width <= 8 || height <= 8 || bytes.isEmpty()) return ImageQualityReport()

            val stepX = (width / 64).coerceAtLeast(2)
            val stepY = (height / 64).coerceAtLeast(2)
            var sumLuma = 0L
            var sampleCount = 0
            var edgeEnergy = 0L
            var edgeCount = 0

            var y = stepY
            while (y < height - stepY) {
                val rowOffset = y * rowStride
                var x = stepX
                while (x < width - stepX) {
                    val idx = rowOffset + x
                    if (idx + stepX < bytes.size && idx + rowStride < bytes.size) {
                        val center = bytes[idx].toInt() and 0xFF
                        val right = bytes[idx + stepX].toInt() and 0xFF
                        val down = bytes[idx + rowStride].toInt() and 0xFF
                        sumLuma += center
                        sampleCount++
                        edgeEnergy += abs(center - right) + abs(center - down)
                        edgeCount++
                    }
                    x += stepX
                }
                y += stepY
            }

            return buildReport(
                avgLuma = if (sampleCount > 0) sumLuma.toDouble() / sampleCount else 128.0,
                avgEdge = if (edgeCount > 0) edgeEnergy.toDouble() / edgeCount else 40.0,
            )
        }

        fun analyzeBitmapQuality(bitmap: Bitmap): ImageQualityReport {
            val width = bitmap.width
            val height = bitmap.height
            if (width <= 8 || height <= 8) return ImageQualityReport()

            val stepX = (width / 64).coerceAtLeast(2)
            val stepY = (height / 64).coerceAtLeast(2)
            var sumLuma = 0.0
            var sampleCount = 0
            var edgeEnergy = 0.0
            var edgeCount = 0

            var y = stepY
            while (y < height - stepY) {
                var x = stepX
                while (x < width - stepX) {
                    val c = luma(bitmap.getPixel(x, y))
                    val r = luma(bitmap.getPixel(x + stepX, y))
                    val d = luma(bitmap.getPixel(x, y + stepY))
                    sumLuma += c
                    sampleCount++
                    edgeEnergy += abs(c - r) + abs(c - d)
                    edgeCount++
                    x += stepX
                }
                y += stepY
            }

            return buildReport(
                avgLuma = if (sampleCount > 0) sumLuma / sampleCount else 128.0,
                avgEdge = if (edgeCount > 0) edgeEnergy / edgeCount else 40.0,
            )
        }

        fun evaluateRawStats(brightnessLuma: Double, blurEdgeScore: Double): ImageQualityReport =
            buildReport(brightnessLuma, blurEdgeScore)

        private fun buildReport(avgLuma: Double, avgEdge: Double): ImageQualityReport {
            val lowLight = avgLuma < LOW_LIGHT_LUMA_THRESHOLD
            val blurry = avgEdge < BLUR_EDGE_THRESHOLD
            val warnings = buildList {
                if (lowLight) add("Low light detected — turn on flash or move near brighter light.")
                if (blurry) add("Image looks blurry — hold steady and tap the label to focus.")
            }
            return ImageQualityReport(
                brightnessLuma = avgLuma,
                isLowLight = lowLight,
                blurScore = avgEdge,
                isBlurry = blurry,
                warnings = warnings,
            )
        }

        private fun luma(pixel: Int): Double {
            val r = (pixel shr 16) and 0xFF
            val g = (pixel shr 8) and 0xFF
            val b = pixel and 0xFF
            return 0.299 * r + 0.587 * g + 0.114 * b
        }
    }
}
