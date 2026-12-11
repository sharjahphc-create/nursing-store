package com.nursestore.inventory.smartscan

import com.nursestore.inventory.InventoryBatch
import com.nursestore.inventory.InventoryItem
import com.nursestore.inventory.candidateCodes
import java.util.Locale

/**
 * Offline smart matching engine against local clinic InventoryItem and InventoryBatch records.
 * Prevents duplicate products and warns on duplicate barcodes or existing identical batches.
 */
object ProductMatchingEngine {

    fun matchProduct(
        barcodeValue: String,
        skuOrModel: String,
        productName: String,
        brand: String,
        packageSize: String,
        existingItems: List<InventoryItem>,
        existingBatches: List<InventoryBatch>,
        detectedBatchNumber: String = "",
        detectedExpiryIso: String = "",
    ): ProductMatchResult {
        val cleanBarcode = barcodeValue.trim()
        val cleanSku = skuOrModel.trim()

        // 1. Exact Barcode match (using GS1/EAN/UPC candidate expansion)
        if (cleanBarcode.isNotEmpty()) {
            val targets = candidateCodes(cleanBarcode)
            val barcodeMatches = existingItems.filter { item ->
                item.barcode.isNotBlank() && targets.any { target ->
                    item.barcode.equals(target, ignoreCase = true) ||
                        candidateCodes(item.barcode).any { it.equals(target, ignoreCase = true) }
                }
            }
            if (barcodeMatches.isNotEmpty()) {
                val matched = barcodeMatches.first()
                val dupBatch = findDuplicateBatch(matched, detectedBatchNumber, detectedExpiryIso, existingBatches)
                return ProductMatchResult(
                    matchedItem = matched,
                    matchType = MatchType.EXACT_BARCODE,
                    duplicateBatch = dupBatch,
                    matchScore = 1.0,
                    summaryMessage = "Matched existing product by barcode (${matched.itemCode}). Adding a new batch will not duplicate the item.",
                )
            }
            // Fallback: check if barcode matches an itemCode
            val codeFallback = existingItems.firstOrNull { item ->
                targets.any { it.equals(item.itemCode, ignoreCase = true) }
            }
            if (codeFallback != null) {
                val dupBatch = findDuplicateBatch(codeFallback, detectedBatchNumber, detectedExpiryIso, existingBatches)
                return ProductMatchResult(
                    matchedItem = codeFallback,
                    matchType = MatchType.EXACT_SKU,
                    duplicateBatch = dupBatch,
                    matchScore = 0.98,
                    summaryMessage = "Matched existing Central Store item ${codeFallback.itemCode}.",
                )
            }
        }

        // 2. Exact SKU / ItemCode match
        if (cleanSku.isNotEmpty()) {
            val skuMatch = existingItems.firstOrNull {
                it.itemCode.equals(cleanSku, ignoreCase = true) ||
                    (it.barcode.isNotBlank() && it.barcode.equals(cleanSku, ignoreCase = true))
            }
            if (skuMatch != null) {
                val duplicateBarcodeItem = if (cleanBarcode.isNotEmpty() && skuMatch.barcode.isNotBlank() &&
                    !skuMatch.barcode.equals(cleanBarcode, ignoreCase = true)
                ) skuMatch else null
                val dupBatch = findDuplicateBatch(skuMatch, detectedBatchNumber, detectedExpiryIso, existingBatches)
                return ProductMatchResult(
                    matchedItem = skuMatch,
                    matchType = MatchType.EXACT_SKU,
                    duplicateBarcodeItem = duplicateBarcodeItem,
                    duplicateBatch = dupBatch,
                    matchScore = 0.95,
                    summaryMessage = "Matched existing item by SKU / Code (${skuMatch.itemCode}).",
                )
            }
        }

        // 3. Fuzzy Name + Brand + PackageSize matching (never auto-duplicate if strong match exists)
        val cleanName = normalizeText(productName)
        if (cleanName.isNotEmpty()) {
            var bestItem: InventoryItem? = null
            var bestScore = 0.0
            for (item in existingItems) {
                val score = computeSimilarity(
                    scannedName = productName,
                    scannedBrand = brand,
                    scannedPack = packageSize,
                    item = item,
                )
                if (score > bestScore) {
                    bestScore = score
                    bestItem = item
                }
            }
            if (bestItem != null && bestScore >= 0.72) {
                val dupBatch = findDuplicateBatch(bestItem, detectedBatchNumber, detectedExpiryIso, existingBatches)
                return ProductMatchResult(
                    matchedItem = bestItem,
                    matchType = MatchType.FUZZY_NAME_BRAND,
                    duplicateBatch = dupBatch,
                    matchScore = bestScore,
                    summaryMessage = "Possible match: \"${bestItem.name}\" (${bestItem.itemCode}). Review before saving to avoid duplicates.",
                )
            }
        }

        return ProductMatchResult(
            matchedItem = null,
            matchType = MatchType.NONE,
            matchScore = 0.0,
            summaryMessage = "No matching local product found — confirm details to register a new product.",
        )
    }

    fun findDuplicateBatch(
        item: InventoryItem,
        batchNumber: String,
        expiryIso: String,
        existingBatches: List<InventoryBatch>,
    ): InventoryBatch? {
        val cleanBatch = batchNumber.trim()
        val cleanExpiry = expiryIso.trim()
        if (cleanBatch.isEmpty() && cleanExpiry.isEmpty()) return null

        val itemBatches = existingBatches.filter { it.itemId == item.id && it.quantity > 0 }
        val exactBatchRecord = itemBatches.firstOrNull { batch ->
            val batchMatches = cleanBatch.isNotEmpty() && batch.batchNumber.equals(cleanBatch, ignoreCase = true)
            val expiryMatches = cleanExpiry.isEmpty() || batch.effectiveExpiryDate.isEmpty() || batch.effectiveExpiryDate == cleanExpiry
            batchMatches && expiryMatches
        }
        if (exactBatchRecord != null) return exactBatchRecord

        // Legacy fallback when parent InventoryItem has batchNumber/expiryDate without sub-batch records
        if (itemBatches.isEmpty() && item.currentStock > 0 && cleanBatch.isNotEmpty() &&
            item.batchNumber.equals(cleanBatch, ignoreCase = true) &&
            (cleanExpiry.isEmpty() || item.expiryDate.isEmpty() || item.expiryDate == cleanExpiry)
        ) {
            return InventoryBatch(
                id = "legacy_${item.id}",
                itemId = item.id,
                itemCode = item.itemCode,
                batchNumber = item.batchNumber,
                mfgDate = item.mfgDate,
                expiryDate = item.expiryDate,
                quantity = item.currentStock,
                clinicId = item.clinicId,
            )
        }
        return null
    }

    fun checkDuplicateBarcodeForNewProduct(
        barcodeValue: String,
        excludeItemId: String?,
        existingItems: List<InventoryItem>,
    ): InventoryItem? {
        val clean = barcodeValue.trim()
        if (clean.isEmpty()) return null
        val targets = candidateCodes(clean)
        return existingItems.firstOrNull { item ->
            item.id != excludeItemId && item.barcode.isNotBlank() && targets.any { t ->
                item.barcode.equals(t, ignoreCase = true) ||
                    candidateCodes(item.barcode).any { it.equals(t, ignoreCase = true) }
            }
        }
    }

    private fun computeSimilarity(
        scannedName: String,
        scannedBrand: String,
        scannedPack: String,
        item: InventoryItem,
    ): Double {
        val sTokens = tokenize(scannedName)
        val iTokens = tokenize(item.name)
        if (sTokens.isEmpty() || iTokens.isEmpty()) return 0.0

        val intersection = sTokens.intersect(iTokens).size.toDouble()
        val union = sTokens.union(iTokens).size.toDouble()
        val nameJaccard = if (union > 0.0) intersection / union else 0.0
        val containment = maxOf(
            intersection / sTokens.size.toDouble(),
            intersection / iTokens.size.toDouble(),
        )
        var score = (nameJaccard * 0.65) + (containment * 0.35)

        if (scannedBrand.isNotBlank() && item.brand.isNotBlank()) {
            if (normalizeText(scannedBrand) == normalizeText(item.brand)) {
                score = (score + 0.12).coerceAtMost(1.0)
            } else {
                score *= 0.85
            }
        }
        if (scannedPack.isNotBlank() && item.packageSize.isNotBlank()) {
            if (normalizeText(scannedPack) == normalizeText(item.packageSize)) {
                score = (score + 0.08).coerceAtMost(1.0)
            }
        }
        return score
    }

    private fun tokenize(text: String): Set<String> =
        normalizeText(text)
            .split(' ')
            .map { it.trim() }
            .filter { it.length >= 2 }
            .toSet()

    private fun normalizeText(text: String): String =
        text.lowercase(Locale.ENGLISH)
            .replace(Regex("""[^a-z0-9\s]"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
}
