package com.nursestore.inventory.smartscan

import java.util.Locale

/**
 * Extracts structured product details from OCR lines using bounding box height,
 * vertical hierarchy, and packaging terminology heuristics.
 */
object ProductInformationExtractor {

    private val EXCLUDED_LINE_PATTERNS = listOf(
        Regex("""(?i)\b(MFG|MFD|MAN|MANUFACTURED|MANUFACTURING\s+DATE|PROD|PRODUCTION\s+DATE)\b.*"""),
        Regex("""(?i)\b(EXP|EXPIRY|EXPIRATION|USE\s+BY|USE\s+BEFORE|VALID\s+UNTIL|BB|BBE|BEST\s+BEFORE)\b.*"""),
        Regex("""(?i)\b(LOT|BATCH|SERIAL|S/N|MRP|PRICE|KEEP\s+OUT\s+OF\s+REACH|STORE\s+BELOW|DO\s+NOT|CAUTION|WARNING|FOR\s+EXTERNAL)\b.*"""),
        Regex("""^\d{8,14}$"""),
    )

    private val PACKAGE_SIZE_REGEX = Regex(
        """(?i)\b(\d+(?:[.,]\d+)?\s*(?:x\s*\d+(?:[.,]\d+)?\s*(?:cm|mm|ml|mL|mg|g|mcg|iu|l|L)?)?\s*(?:tablets?|tabs?|capsules?|caps?|bottles?|packs?|boxes?|pieces?|pcs?|vials?|ampoules?|sachets?|rolls?|strips?|pairs?|syringes?|ml|mL|mg|g|kg|mcg|L|l|units?))\b"""
    )

    private val COUNT_UNIT_REGEX = Regex(
        """(?i)\b(box\s+of\s+\d+|pack\s+of\s+\d+|\d+\s*(?:tablets?|tabs?|capsules?|caps?|bottles?|packs?|boxes?|pieces?|pcs?|vials?|ampoules?|sachets?|rolls?|strips?|pairs?|syringes?|units?))\b"""
    )

    private val SKU_REGEX = Regex(
        """(?i)\b(?:SKU|MODEL|REF|CAT\.?\s*NO\.?|ITEM\s*CODE|ART\.?\s*NO\.?|CODE)\s*[:.#\-]?\s*([A-Z0-9][A-Z0-9\-/_]{2,24})"""
    )

    private val BRAND_PREFIX_REGEX = Regex(
        """(?i)\bBRAND\s*[:\-]\s*([A-Za-z0-9&'’\- ]{2,40})"""
    )

    private val MANUFACTURER_REGEX = Regex(
        """(?i)\b(?:MANUFACTURED\s+BY|MFD\.?\s*BY|MFG\.?\s*BY|DISTRIBUTED\s+BY|PRODUCED\s+BY)\s*[:\-]?\s*([A-Za-z0-9&.,'’\- ]{3,60})"""
    )

    fun extract(doc: OcrDocument): DetectedProduct {
        val lines = doc.allLines
        if (lines.isEmpty()) return DetectedProduct()

        val fullText = lines.joinToString("\n") { it.text }

        val sku = SKU_REGEX.find(fullText)?.groupValues?.getOrNull(1)?.trim().orEmpty()
        val manufacturer = MANUFACTURER_REGEX.find(fullText)?.groupValues?.getOrNull(1)?.trim()
            ?.trimEnd('.', ',')?.orEmpty().orEmpty()
        val explicitBrand = BRAND_PREFIX_REGEX.find(fullText)?.groupValues?.getOrNull(1)?.trim().orEmpty()

        val packageSize = extractPackageSize(lines)
        val inferredUnit = inferUnitOfMeasure(packageSize.ifBlank { fullText })

        // Candidate lines suitable for product name / brand / description
        val informativeLines = lines.filter { line ->
            val t = line.text.trim()
            t.length >= 3 &&
                t.any(Char::isLetter) &&
                EXCLUDED_LINE_PATTERNS.none { it.matches(t) } &&
                SKU_REGEX.matchEntire(t) == null &&
                MANUFACTURER_REGEX.find(t)?.range?.first == 0 == false &&
                !isPureBrandTag(t)
        }

        val maxBoxHeight = informativeLines.maxOfOrNull { it.box.height }?.coerceAtLeast(1) ?: 1
        val docTop = lines.minOfOrNull { it.box.top } ?: 0
        val docBottom = lines.maxOfOrNull { it.box.bottom } ?: 1000
        val span = (docBottom - docTop).coerceAtLeast(100)

        data class ScoredLine(val line: OcrLine, val score: Double)

        val scored = informativeLines.map { line ->
            val heightRatio = line.box.height.toDouble() / maxBoxHeight.toDouble()
            val topProgress = ((line.box.centerY - docTop).toDouble() / span.toDouble()).coerceIn(0.0, 1.0)
            val upperBonus = (1.0 - topProgress) * 0.35
            val medicalStrengthBonus = if (line.text.contains(Regex("""(?i)\b\d+\s*(mg|ml|mcg|g|%)\b"""))) 0.25 else 0.0
            val packageOnlyPenalty = if (PACKAGE_SIZE_REGEX.matchEntire(line.text.trim()) != null) -0.35 else 0.0
            val shortPenalty = if (line.text.trim().length < 5) -0.2 else 0.0
            val score = (heightRatio * 1.0) + upperBonus + medicalStrengthBonus + packageOnlyPenalty + shortPenalty
            ScoredLine(line, score)
        }.sortedByDescending { it.score }

        val bestNameLine = scored.firstOrNull()?.line
        var productName = bestNameLine?.text?.trim().orEmpty()

        // If the immediately following line is almost the same font height and complements dosage/subtitle (e.g. "500mg" or "10 x 10 cm"), merge concisely.
        if (bestNameLine != null) {
            val nextSubtitle = informativeLines.firstOrNull { candidate ->
                candidate !== bestNameLine &&
                    candidate.box.top >= bestNameLine.box.bottom - 6 &&
                    candidate.box.top - bestNameLine.box.bottom <= bestNameLine.box.height * 1.1 &&
                    candidate.box.height >= bestNameLine.box.height * 0.65 &&
                    candidate.text.trim().length in 3..30 &&
                    !candidate.text.equals(explicitBrand, ignoreCase = true) &&
                    PACKAGE_SIZE_REGEX.matchEntire(candidate.text.trim()) == null &&
                    (candidate.text.contains(Regex("""(?i)\b\d+\s*(mg|ml|mcg|g|%|cm)\b""")) ||
                        !productName.contains(Regex("""(?i)\b\d+\s*(mg|ml|mcg|g|%)\b""")))
            }
            if (nextSubtitle != null && productName.length + nextSubtitle.text.length <= 70) {
                // Only merge if it doesn't look like a generic marketing subtitle
                if (!nextSubtitle.text.contains("brand", ignoreCase = true)) {
                    productName = "$productName ${nextSubtitle.text.trim()}"
                }
            }
        }

        // Brand heuristic: explicit "Brand:" first, then ®/™ line, then shorter line directly above the product name.
        val trademarkLine = lines.firstOrNull {
            (it.text.contains("®") || it.text.contains("™")) &&
                !it.text.equals(productName, ignoreCase = true)
        }?.text?.replace("®", "")?.replace("™", "")?.trim().orEmpty()

        val aboveNameBrand = if (bestNameLine != null) {
            informativeLines.firstOrNull { candidate ->
                candidate !== bestNameLine &&
                    candidate.box.bottom <= bestNameLine.box.top + 8 &&
                    bestNameLine.box.top - candidate.box.bottom <= bestNameLine.box.height * 2.2 &&
                    candidate.text.trim().length in 2..28 &&
                    candidate.text.split(Regex("\\s+")).size <= 3 &&
                    !candidate.text.any(Char::isDigit)
            }?.text?.trim().orEmpty()
        } else ""

        val brand = when {
            explicitBrand.isNotBlank() -> explicitBrand
            trademarkLine.isNotBlank() -> trademarkLine
            aboveNameBrand.isNotBlank() && !productName.startsWith(aboveNameBrand, ignoreCase = true) -> aboveNameBrand
            else -> ""
        }

        val description = informativeLines
            .firstOrNull { candidate ->
                val t = candidate.text.trim()
                t != bestNameLine?.text?.trim() &&
                    !productName.contains(t, ignoreCase = true) &&
                    !t.equals(brand, ignoreCase = true) &&
                    !t.equals(packageSize, ignoreCase = true) &&
                    t.length in 6..80
            }
            ?.text?.trim().orEmpty()

        val nameConfidence = when {
            productName.length >= 6 -> ConfidenceLevel.HIGH
            productName.isNotBlank() -> ConfidenceLevel.MEDIUM
            else -> ConfidenceLevel.NONE
        }
        val brandConfidence = when {
            explicitBrand.isNotBlank() -> ConfidenceLevel.HIGH
            brand.isNotBlank() -> ConfidenceLevel.MEDIUM
            else -> ConfidenceLevel.NONE
        }
        val overallConfidence = when {
            nameConfidence == ConfidenceLevel.HIGH && (packageSize.isNotBlank() || brand.isNotBlank()) -> ConfidenceLevel.HIGH
            productName.isNotBlank() -> ConfidenceLevel.MEDIUM
            else -> ConfidenceLevel.NONE
        }

        return DetectedProduct(
            name = productName.take(200),
            nameConfidence = nameConfidence,
            brand = brand.take(120),
            brandConfidence = brandConfidence,
            description = description.take(300),
            skuOrModel = sku.take(64),
            packageSize = packageSize.take(80),
            unitOfMeasure = inferredUnit,
            manufacturer = manufacturer.take(120),
            confidence = overallConfidence,
        )
    }

    private fun extractPackageSize(lines: List<OcrLine>): String {
        for (line in lines) {
            COUNT_UNIT_REGEX.find(line.text)?.value?.trim()?.let { return it }
        }
        for (line in lines) {
            PACKAGE_SIZE_REGEX.find(line.text)?.value?.trim()?.let { return it }
        }
        return ""
    }

    private fun inferUnitOfMeasure(source: String): String {
        val lower = source.lowercase(Locale.ENGLISH)
        return when {
            "tablet" in lower || Regex("""\btabs?\b""").containsMatchIn(lower) -> "Tablets"
            "capsule" in lower || Regex("""\bcaps?\b""").containsMatchIn(lower) -> "Capsules"
            "bottle" in lower -> "Bottles"
            "box" in lower -> "Boxes"
            "pack" in lower -> "Packs"
            "vial" in lower -> "Vials"
            "ampoule" in lower -> "Ampoules"
            "sachet" in lower -> "Sachets"
            "roll" in lower -> "Rolls"
            "pair" in lower -> "Pairs"
            "syringe" in lower -> "Syringes"
            "piece" in lower || Regex("""\bpcs?\b""").containsMatchIn(lower) -> "Pieces"
            else -> ""
        }
    }

    private fun isPureBrandTag(text: String): Boolean =
        text.trim().matches(Regex("""(?i)^BRAND\s*[:\-].*$"""))
}
