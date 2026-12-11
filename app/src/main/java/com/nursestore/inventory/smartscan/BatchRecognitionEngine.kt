package com.nursestore.inventory.smartscan

import java.util.Locale
import kotlin.math.abs

/**
 * Pure-Kotlin batch / lot extraction engine supporting inline and neighboring-line OCR boxes.
 */
object BatchRecognitionEngine {

    private val INLINE_BATCH_REGEX = Regex(
        """(?i)\b(LOT\s*NUMBER|LOT\s*NO\.?|BATCH\s*NUMBER|BATCH\s*NO\.?|BATCH\s*#|LOT\s*#|BATCH|LOT|B\.?\s*NO\.?)\s*[:.#\-]?\s*([A-Z0-9][A-Z0-9\-/._]{1,28})"""
    )

    private val STANDALONE_LABEL_REGEX = Regex(
        """(?i)^\s*(LOT\s*NUMBER|LOT\s*NO\.?|BATCH\s*NUMBER|BATCH\s*NO\.?|BATCH\s*#|LOT\s*#|BATCH|LOT|B\.?\s*NO\.?)\s*[:.#\-]?\s*$"""
    )

    private val TRAILING_STOP_WORDS = setOf(
        "MFG", "MFD", "MAN", "PROD", "EXP", "EXPIRY", "BB", "BBE", "BEST", "DATE", "QTY", "MRP"
    )

    fun extract(doc: OcrDocument): List<DetectedBatch> {
        val candidates = linkedMapOf<String, DetectedBatch>()
        val lines = doc.allLines

        // 1. Inline label + code (e.g. "LOT: B2026-001", "Batch No. CN2406A")
        lines.forEach { line ->
            INLINE_BATCH_REGEX.findAll(line.text).forEach { m ->
                val label = m.groupValues[1].trim().uppercase(Locale.ENGLISH)
                val rawValue = cleanBatchToken(m.groupValues[2])
                if (isPlausibleBatch(rawValue)) {
                    val key = rawValue.uppercase(Locale.ENGLISH)
                    candidates.putIfAbsent(
                        key,
                        DetectedBatch(
                            batchNumber = rawValue,
                            rawText = m.value.trim(),
                            label = label,
                            confidence = ConfidenceLevel.HIGH,
                        )
                    )
                }
            }
        }

        // 2. Label on one OCR box and batch code in the box directly to the right or below
        lines.forEachIndexed { idx, labelLine ->
            val labelMatch = STANDALONE_LABEL_REGEX.matchEntire(labelLine.text.trim()) ?: return@forEachIndexed
            val label = labelMatch.groupValues[1].trim().uppercase(Locale.ENGLISH)
            val labelHeight = labelLine.box.height.coerceAtLeast(16)

            val neighbor = lines.withIndex()
                .filter { (otherIdx, other) ->
                    if (otherIdx == idx) return@filter false
                    val token = cleanBatchToken(other.text)
                    if (!isPlausibleBatch(token)) return@filter false

                    val sameRowRight = abs(other.box.centerY - labelLine.box.centerY) <= labelHeight * 1.1 &&
                        other.box.left >= labelLine.box.left
                    val directlyBelow = (other.box.top - labelLine.box.bottom) in -4..(labelHeight * 2) &&
                        abs(other.box.centerX - labelLine.box.centerX) <= labelLine.box.width.coerceAtLeast(120)
                    sameRowRight || directlyBelow
                }
                .minByOrNull { (_, other) ->
                    abs(other.box.centerY - labelLine.box.centerY) + abs(other.box.left - labelLine.box.right)
                }

            if (neighbor != null) {
                val token = cleanBatchToken(neighbor.value.text)
                val key = token.uppercase(Locale.ENGLISH)
                candidates.putIfAbsent(
                    key,
                    DetectedBatch(
                        batchNumber = token,
                        rawText = "${labelLine.text.trim()} ${neighbor.value.text.trim()}",
                        label = label,
                        confidence = ConfidenceLevel.MEDIUM,
                    )
                )
            }
        }

        return candidates.values.toList()
    }

    private fun cleanBatchToken(raw: String): String {
        val firstToken = raw.trim().split(Regex("\\s+")).firstOrNull().orEmpty()
        val trimmedPunctuation = firstToken.trim(',', ';', ':', '.', ')', '(')
        val upper = trimmedPunctuation.uppercase(Locale.ENGLISH)
        return if (upper in TRAILING_STOP_WORDS) "" else trimmedPunctuation.take(40)
    }

    private fun isPlausibleBatch(token: String): Boolean {
        if (token.length !in 2..32) return false
        if (token.uppercase(Locale.ENGLISH) in TRAILING_STOP_WORDS) return false
        if (!token.any(Char::isLetterOrDigit)) return false
        // Reject full ISO or slashed dates accidentally captured after LOT
        if (token.matches(Regex("""\d{2,4}[/.\-]\d{1,2}[/.\-]\d{2,4}"""))) return false
        return true
    }
}
