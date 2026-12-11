package com.nursestore.inventory.smartscan

import java.util.Locale
import kotlin.math.abs

data class ClassifiedDatesResult(
    val manufacturingDate: DetectedDate? = null,
    val expiryDate: DetectedDate? = null,
    val bestBeforeDate: DetectedDate? = null,
    val allDates: List<DetectedDate> = emptyList(),
)

/**
 * Classifies extracted dates into MFG, EXP, BEST_BEFORE, or UNKNOWN using inline prefixes,
 * nearby OCR lines, and bounding-box spatial proximity.
 */
object DateClassificationEngine {

    private data class LabelRule(
        val type: DateType,
        val regex: Regex,
        val displayTag: String,
    )

    private val LABEL_RULES = listOf(
        // Best Before first so "BEST BEFORE" does not match partial words
        LabelRule(DateType.BEST_BEFORE, Regex("""(?i)\b(BEST\s+BEFORE\s+END|BEST\s+BEFORE|BBE|BB)\b"""), "BEST BEFORE"),
        // Manufacturing
        LabelRule(DateType.MFG, Regex("""(?i)\b(MANUFACTURING\s+DATE|PRODUCTION\s+DATE|MANUFACTURED|MFG\s*DATE|PROD\s*DATE|MFG|MFD|MAN|PROD)\b"""), "MFG"),
        // Expiry
        LabelRule(DateType.EXP, Regex("""(?i)\b(EXPIRATION\s+DATE|EXPIRY\s+DATE|VALID\s+UNTIL|USE\s+BEFORE|USE\s+BY|EXP\s*DATE|EXPIRY|EXP)\b"""), "EXP"),
    )

    private data class LabelHit(
        val type: DateType,
        val matchedText: String,
        val endIndex: Int,
    )

    fun classify(doc: OcrDocument, candidates: List<RawDateCandidate>): ClassifiedDatesResult {
        if (candidates.isEmpty()) return ClassifiedDatesResult()

        val allLines = doc.allLines
        val detected = candidates.map { candidate ->
            val inline = findInlineLabelBefore(candidate.lineText, candidate.startIndex)
            val spatial = if (inline == null) findSpatialNeighborLabel(candidate, allLines) else null
            val hit = inline ?: spatial

            val type = hit?.type ?: DateType.UNKNOWN
            val baseConfidence = candidate.confidence
            val finalConfidence = when {
                candidate.requiresConfirmation -> ConfidenceLevel.LOW
                type == DateType.UNKNOWN -> ConfidenceLevel.LOW
                inline != null && baseConfidence == ConfidenceLevel.HIGH -> ConfidenceLevel.HIGH
                hit != null && baseConfidence == ConfidenceLevel.HIGH -> ConfidenceLevel.MEDIUM
                else -> baseConfidence
            }

            DetectedDate(
                type = type,
                rawText = candidate.rawText,
                normalizedIsoDate = candidate.normalizedIsoDate,
                displayText = candidate.displayText,
                requiresConfirmation = candidate.requiresConfirmation || type == DateType.UNKNOWN,
                ambiguousReason = when {
                    candidate.ambiguousReason.isNotBlank() -> candidate.ambiguousReason
                    type == DateType.UNKNOWN -> "No MFG/EXP/Best Before label found near \"${candidate.rawText}\"."
                    else -> ""
                },
                candidateOptions = candidate.candidateOptions,
                confidence = finalConfidence,
                labelMatched = hit?.matchedText.orEmpty(),
                box = candidate.box,
            )
        }

        val mfg = bestForType(detected, DateType.MFG)
        val exp = bestForType(detected, DateType.EXP)
        val bb = bestForType(detected, DateType.BEST_BEFORE)

        return ClassifiedDatesResult(
            manufacturingDate = mfg,
            expiryDate = exp,
            bestBeforeDate = bb,
            allDates = detected,
        )
    }

    private fun findInlineLabelBefore(lineText: String, dateStartIndex: Int): LabelHit? {
        val prefixWindowStart = (dateStartIndex - 32).coerceAtLeast(0)
        val prefix = lineText.substring(prefixWindowStart, dateStartIndex)
        var best: LabelHit? = null
        for (rule in LABEL_RULES) {
            rule.regex.findAll(prefix).forEach { m ->
                val absEnd = prefixWindowStart + m.range.last + 1
                // Ensure no separator like '/' splits two unrelated columns badly, allow ':', '.', '-', spaces
                val between = lineText.substring(absEnd, dateStartIndex).trim()
                val looksLinked = between.isEmpty() || between.matches(Regex("""^[:.\-#\s()]+$""")) || between.length <= 6
                if (looksLinked && (best == null || absEnd > best!!.endIndex)) {
                    best = LabelHit(
                        type = rule.type,
                        matchedText = m.value.trim().uppercase(Locale.ENGLISH),
                        endIndex = absEnd,
                    )
                }
            }
        }
        return best
    }

    private fun findSpatialNeighborLabel(candidate: RawDateCandidate, lines: List<OcrLine>): LabelHit? {
        val targetBox = candidate.box ?: return null
        val targetHeight = targetBox.height.coerceAtLeast(16)

        var bestHit: Pair<Int, LabelHit>? = null
        for (line in lines) {
            if (line.text.equals(candidate.lineText, ignoreCase = true) && line.box == targetBox) continue
            val matchedRule = findAnyStandaloneLabel(line.text) ?: continue

            val verticalGap = targetBox.top - line.box.bottom
            val sameRow = abs(line.box.centerY - targetBox.centerY) <= targetHeight * 1.15
            val leftOfDate = sameRow && line.box.right <= targetBox.left + targetHeight
            val aboveDate = verticalGap in -4..(targetHeight * 2) &&
                abs(line.box.centerX - targetBox.centerX) <= (targetBox.width.coerceAtLeast(line.box.width) * 1.5)

            if (leftOfDate || aboveDate) {
                val score = if (leftOfDate) {
                    (targetBox.left - line.box.right).coerceAtLeast(0)
                } else {
                    verticalGap + abs(line.box.centerX - targetBox.centerX) / 2
                }
                if (bestHit == null || score < bestHit.first) {
                    bestHit = score to matchedRule
                }
            }
        }
        return bestHit?.second
    }

    private fun findAnyStandaloneLabel(text: String): LabelHit? {
        val clean = text.trim()
        for (rule in LABEL_RULES) {
            val match = rule.regex.find(clean) ?: continue
            return LabelHit(
                type = rule.type,
                matchedText = match.value.trim().uppercase(Locale.ENGLISH),
                endIndex = match.range.last + 1,
            )
        }
        return null
    }

    private fun bestForType(list: List<DetectedDate>, type: DateType): DetectedDate? =
        list.filter { it.type == type }
            .maxByOrNull { d ->
                val confScore = when (d.confidence) {
                    ConfidenceLevel.HIGH -> 30
                    ConfidenceLevel.MEDIUM -> 20
                    ConfidenceLevel.LOW -> 10
                    ConfidenceLevel.NONE -> 0
                }
                val resolvedBonus = if (!d.requiresConfirmation && d.normalizedIsoDate.isNotBlank()) 10 else 0
                confScore + resolvedBonus
            }
}
