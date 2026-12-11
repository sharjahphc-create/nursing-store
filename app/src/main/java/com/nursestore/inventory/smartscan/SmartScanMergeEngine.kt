package com.nursestore.inventory.smartscan

import com.nursestore.inventory.InventoryBatch
import com.nursestore.inventory.InventoryItem

/**
 * Pure-Kotlin coordinator that analyzes an OCR + Barcode snapshot and merges
 * findings across multi-stage captures without overwriting existing confident data.
 */
object SmartScanMergeEngine {

    fun analyzeAndMerge(
        previous: SmartScanResult,
        ocrDocument: OcrDocument,
        detectedBarcode: DetectedBarcode?,
        stage: ScanStage,
        existingItems: List<InventoryItem>,
        existingBatches: List<InventoryBatch>,
        qualityReport: ImageQualityReport = ImageQualityReport(),
    ): SmartScanResult {
        val rawDateCandidates = DateExtractionEngine.extractCandidates(ocrDocument)
        val classifiedDates = DateClassificationEngine.classify(ocrDocument, rawDateCandidates)
        val extractedBatches = BatchRecognitionEngine.extract(ocrDocument)
        val extractedProduct = ProductInformationExtractor.extract(ocrDocument)

        val mergedBarcode = when {
            detectedBarcode == null -> previous.barcode
            previous.barcode == null -> detectedBarcode
            detectedBarcode.confidence.rank >= previous.barcode.confidence.rank -> detectedBarcode
            else -> previous.barcode
        }

        val mergedProduct = mergeProduct(previous.product, extractedProduct)
        val mergedMfg = mergeDate(previous.manufacturingDate, classifiedDates.manufacturingDate)
        val mergedExp = mergeDate(previous.expiryDate, classifiedDates.expiryDate)
        val mergedBb = mergeDate(previous.bestBeforeDate, classifiedDates.bestBeforeDate)

        val mergedAllDates = (previous.allDetectedDates + classifiedDates.allDates)
            .distinctBy { "${it.type}_${it.rawText}_${it.normalizedIsoDate}" }

        val mergedBatches = (previous.batches + extractedBatches)
            .distinctBy { it.batchNumber.uppercase() }
        val selectedBatch = previous.selectedBatch ?: mergedBatches.firstOrNull()

        val matchResult = ProductMatchingEngine.matchProduct(
            barcodeValue = mergedBarcode?.rawValue.orEmpty(),
            skuOrModel = mergedProduct.skuOrModel,
            productName = mergedProduct.name,
            brand = mergedProduct.brand,
            packageSize = mergedProduct.packageSize,
            existingItems = existingItems,
            existingBatches = existingBatches,
            detectedBatchNumber = selectedBatch?.batchNumber.orEmpty(),
            detectedExpiryIso = mergedExp?.normalizedIsoDate ?: mergedBb?.normalizedIsoDate.orEmpty(),
        )

        // Never overwrite existing local DB product name silently; retain DB identity when matched.
        val resolvedProduct = if (matchResult.matchedItem != null && mergedProduct.name.isBlank()) {
            mergedProduct.copy(
                name = matchResult.matchedItem.name,
                nameConfidence = ConfidenceLevel.HIGH,
                brand = mergedProduct.brand.ifBlank { matchResult.matchedItem.brand },
                packageSize = mergedProduct.packageSize.ifBlank { matchResult.matchedItem.packageSize },
                unitOfMeasure = mergedProduct.unitOfMeasure.ifBlank { matchResult.matchedItem.unitOfMeasure },
                description = mergedProduct.description.ifBlank { matchResult.matchedItem.description },
            )
        } else {
            mergedProduct
        }

        val validation = DateValidationEngine.validate(
            mfgIso = mergedMfg?.normalizedIsoDate.orEmpty(),
            expIso = mergedExp?.normalizedIsoDate.orEmpty(),
            bestBeforeIso = mergedBb?.normalizedIsoDate.orEmpty(),
            mfgNeedsConfirmation = mergedMfg?.requiresConfirmation == true,
            expNeedsConfirmation = mergedExp?.requiresConfirmation == true,
            bbNeedsConfirmation = mergedBb?.requiresConfirmation == true,
        )

        val completedStages = previous.completedStages.toMutableSet().apply {
            add(stage)
            if (resolvedProduct.name.isNotBlank()) add(ScanStage.FRONT_LABEL)
            if (mergedBarcode != null) add(ScanStage.BARCODE)
            if (mergedMfg != null || mergedExp != null || mergedBb != null || mergedBatches.isNotEmpty()) {
                add(ScanStage.DATE_AND_BATCH)
            }
        }

        val combinedOcr = listOf(previous.rawOcrText, ocrDocument.fullText)
            .filter { it.isNotBlank() }
            .joinToString("\n---\n")

        return SmartScanResult(
            barcode = mergedBarcode,
            product = resolvedProduct,
            manufacturingDate = mergedMfg,
            expiryDate = mergedExp,
            bestBeforeDate = mergedBb,
            allDetectedDates = mergedAllDates,
            batches = mergedBatches,
            selectedBatch = selectedBatch,
            matchResult = matchResult,
            validation = validation,
            completedStages = completedStages,
            captureCount = previous.captureCount + 1,
            qualityWarnings = qualityReport.warnings,
            rawOcrText = combinedOcr,
        )
    }

    private fun mergeProduct(old: DetectedProduct, incoming: DetectedProduct): DetectedProduct {
        val useNewName = old.name.isBlank() ||
            (incoming.name.isNotBlank() && incoming.nameConfidence.rank > old.nameConfidence.rank)
        val useNewBrand = old.brand.isBlank() ||
            (incoming.brand.isNotBlank() && incoming.brandConfidence.rank > old.brandConfidence.rank)

        return DetectedProduct(
            name = if (useNewName) incoming.name else old.name,
            nameConfidence = if (useNewName) incoming.nameConfidence else old.nameConfidence,
            brand = if (useNewBrand) incoming.brand else old.brand,
            brandConfidence = if (useNewBrand) incoming.brandConfidence else old.brandConfidence,
            description = old.description.ifBlank { incoming.description },
            skuOrModel = old.skuOrModel.ifBlank { incoming.skuOrModel },
            packageSize = old.packageSize.ifBlank { incoming.packageSize },
            unitOfMeasure = old.unitOfMeasure.ifBlank { incoming.unitOfMeasure },
            manufacturer = old.manufacturer.ifBlank { incoming.manufacturer },
            confidence = maxOf(old.confidence, incoming.confidence, compareBy { it.rank }),
        )
    }

    private fun mergeDate(old: DetectedDate?, incoming: DetectedDate?): DetectedDate? {
        if (old == null) return incoming
        if (incoming == null) return old
        val oldResolved = old.normalizedIsoDate.isNotBlank() && !old.requiresConfirmation
        val newResolved = incoming.normalizedIsoDate.isNotBlank() && !incoming.requiresConfirmation
        return when {
            newResolved && !oldResolved -> incoming
            oldResolved && !newResolved -> old
            incoming.confidence.rank > old.confidence.rank -> incoming
            else -> old
        }
    }

    private val ConfidenceLevel.rank: Int
        get() = when (this) {
            ConfidenceLevel.HIGH -> 3
            ConfidenceLevel.MEDIUM -> 2
            ConfidenceLevel.LOW -> 1
            ConfidenceLevel.NONE -> 0
        }
}
