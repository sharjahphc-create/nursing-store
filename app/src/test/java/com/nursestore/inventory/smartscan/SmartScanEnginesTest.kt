package com.nursestore.inventory.smartscan

import com.nursestore.inventory.InventoryBatch
import com.nursestore.inventory.InventoryItem
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartScanEnginesTest {

    private fun makeDoc(vararg lines: String): OcrDocument {
        val ocrLines = lines.mapIndexed { idx, text ->
            val top = idx * 48
            val height = if (idx == 0) 44 else 24
            OcrLine(text, OcrBox(left = 20, top = top, right = 500, bottom = top + height))
        }
        return OcrDocument(
            blocks = listOf(OcrBlock(text = lines.joinToString("\n"), lines = ocrLines)),
            fullText = lines.joinToString("\n"),
        )
    }

    @Test
    fun scenario01_completeProductPackageExtractsAllFields() {
        val doc = makeDoc(
            "Paracetamol 500mg",
            "Brand: MedCare",
            "20 Tablets Oral Analgesic",
            "MFG: 20/10/2026",
            "EXP: 20/10/2028",
            "LOT: B2026-001",
        )
        val barcode = DetectedBarcode("1234567890123", 32, "EAN-13")

        val result = SmartScanMergeEngine.analyzeAndMerge(
            previous = SmartScanResult(),
            ocrDocument = doc,
            detectedBarcode = barcode,
            stage = ScanStage.FRONT_LABEL,
            existingItems = emptyList(),
            existingBatches = emptyList(),
        )

        assertEquals("1234567890123", result.barcode?.rawValue)
        assertTrue(result.product.name.contains("Paracetamol"))
        assertEquals("MedCare", result.product.brand)
        assertEquals("20 Tablets", result.product.packageSize)
        assertEquals("Tablets", result.product.unitOfMeasure)
        assertEquals("2026-10-20", result.manufacturingDate?.normalizedIsoDate)
        assertEquals("2028-10-20", result.expiryDate?.normalizedIsoDate)
        assertEquals("B2026-001", result.selectedBatch?.batchNumber)
        assertTrue(result.validation.isValid)
    }

    @Test
    fun scenario02_unrecognizedBarcodeDoesNotFailAndAllowsNewProduct() {
        val existing = listOf(
            InventoryItem(id = "CS_1", itemCode = "CS-1", barcode = "9999999999999", name = "Existing Saline")
        )
        val doc = makeDoc("Sterile Gauze Pad", "Pack of 10", "EXP: 20-08-2029")
        val unknownBarcode = DetectedBarcode("4006381333931", 32, "EAN-13")

        val result = SmartScanMergeEngine.analyzeAndMerge(
            previous = SmartScanResult(),
            ocrDocument = doc,
            detectedBarcode = unknownBarcode,
            stage = ScanStage.BARCODE,
            existingItems = existing,
            existingBatches = emptyList(),
        )

        assertNull(result.matchResult.matchedItem)
        assertEquals(MatchType.NONE, result.matchResult.matchType)
        assertEquals("4006381333931", result.barcode?.rawValue)
        assertEquals("Sterile Gauze Pad", result.product.name)
    }

    @Test
    fun scenario03_missingBarcodeStillExtractsOcrInformation() {
        val doc = makeDoc(
            "Amoxicillin 250mg Capsules",
            "10 Capsules",
            "MFD: 15-01-2026",
            "EXPIRY: 15-01-2029",
            "BATCH NO: AMX-77",
        )

        val result = SmartScanMergeEngine.analyzeAndMerge(
            previous = SmartScanResult(),
            ocrDocument = doc,
            detectedBarcode = null,
            stage = ScanStage.FRONT_LABEL,
            existingItems = emptyList(),
            existingBatches = emptyList(),
        )

        assertNull(result.barcode)
        assertTrue(result.product.name.contains("Amoxicillin"))
        assertEquals("2026-01-15", result.manufacturingDate?.normalizedIsoDate)
        assertEquals("2029-01-15", result.expiryDate?.normalizedIsoDate)
        assertEquals("AMX-77", result.selectedBatch?.batchNumber)
    }

    @Test
    fun scenario04_mfgAndExpPrintedTogetherOnSameLine() {
        val doc = OcrDocument(
            fullText = "MFG: 20/03/2026   EXP: 20/03/2029"
        )
        val raw = DateExtractionEngine.extractCandidates(doc)
        val classified = DateClassificationEngine.classify(doc, raw)

        assertEquals("2026-03-20", classified.manufacturingDate?.normalizedIsoDate)
        assertEquals("2029-03-20", classified.expiryDate?.normalizedIsoDate)
    }

    @Test
    fun scenario05_multiStageCapturePreservesPreviousDetections() {
        val stage1 = SmartScanMergeEngine.analyzeAndMerge(
            previous = SmartScanResult(),
            ocrDocument = makeDoc("20G IV Cannula", "Brand: Vasofix", "50 Pieces"),
            detectedBarcode = null,
            stage = ScanStage.FRONT_LABEL,
            existingItems = emptyList(),
            existingBatches = emptyList(),
        )

        val stage2 = SmartScanMergeEngine.analyzeAndMerge(
            previous = stage1,
            ocrDocument = OcrDocument(),
            detectedBarcode = DetectedBarcode("8901234500012", 32, "EAN-13"),
            stage = ScanStage.BARCODE,
            existingItems = emptyList(),
            existingBatches = emptyList(),
        )

        val stage3 = SmartScanMergeEngine.analyzeAndMerge(
            previous = stage2,
            ocrDocument = makeDoc("PROD: 18-04-2026", "VALID UNTIL: 18-04-2030", "LOT NO: CN2406A"),
            detectedBarcode = null,
            stage = ScanStage.DATE_AND_BATCH,
            existingItems = emptyList(),
            existingBatches = emptyList(),
        )

        assertEquals("20G IV Cannula", stage3.product.name)
        assertEquals("Vasofix", stage3.product.brand)
        assertEquals("8901234500012", stage3.barcode?.rawValue)
        assertEquals("2026-04-18", stage3.manufacturingDate?.normalizedIsoDate)
        assertEquals("2030-04-18", stage3.expiryDate?.normalizedIsoDate)
        assertEquals("CN2406A", stage3.selectedBatch?.batchNumber)
        assertEquals(3, stage3.captureCount)
        assertTrue(ScanStage.FRONT_LABEL in stage3.completedStages)
        assertTrue(ScanStage.BARCODE in stage3.completedStages)
        assertTrue(ScanStage.DATE_AND_BATCH in stage3.completedStages)
    }

    @Test
    fun scenario06_and_07_multipleDatesAndNoExpirySupported() {
        val multiDoc = OcrDocument(
            fullText = "MAN: 14-05-2026\nEXP: 14-05-2029\n25-05-2026"
        )
        val multiDates = DateClassificationEngine.classify(
            multiDoc,
            DateExtractionEngine.extractCandidates(multiDoc),
        )
        assertEquals(3, multiDates.allDates.size)
        assertEquals("2026-05-14", multiDates.manufacturingDate?.normalizedIsoDate)
        assertEquals("2029-05-14", multiDates.expiryDate?.normalizedIsoDate)

        val noExpiryDoc = makeDoc("Digital Thermometer", "REF: THERM-01")
        val noExpiryResult = SmartScanMergeEngine.analyzeAndMerge(
            previous = SmartScanResult(),
            ocrDocument = noExpiryDoc,
            detectedBarcode = DetectedBarcode("8901234500050", 32, "EAN-13"),
            stage = ScanStage.FRONT_LABEL,
            existingItems = emptyList(),
            existingBatches = emptyList(),
        )
        assertNull(noExpiryResult.expiryDate)
        assertNull(noExpiryResult.bestBeforeDate)
        assertTrue(noExpiryResult.validation.isValid)
    }

    @Test
    fun scenario08_bestBeforeRecognizedDistinctlyFromExpiry() {
        val doc = OcrDocument(
            fullText = "MANUFACTURED: 15 JAN 2026\nBEST BEFORE END: 15-JUL-2028"
        )
        val classified = DateClassificationEngine.classify(doc, DateExtractionEngine.extractCandidates(doc))

        assertEquals("2026-01-15", classified.manufacturingDate?.normalizedIsoDate)
        assertEquals("2028-07-15", classified.bestBeforeDate?.normalizedIsoDate)
        assertNull(classified.expiryDate)
    }

    @Test
    fun scenario09_batchAndMultipleBatchCandidatesExtracted() {
        val doc = OcrDocument(
            fullText = "LOT: B2026-001\nBATCH NO: SEC-9942\nEXP: 25/11/2028"
        )
        val batches = BatchRecognitionEngine.extract(doc)

        assertEquals(2, batches.size)
        assertEquals("B2026-001", batches[0].batchNumber)
        assertEquals("SEC-9942", batches[1].batchNumber)
    }

    @Test
    fun scenario10_and_11_existingProductNewExpiryDuplicateBarcodeAndDuplicateBatch() {
        val existingItem = InventoryItem(
            id = "CS_IV_001",
            itemCode = "CS-IV-001",
            barcode = "8901234500012",
            name = "20G IV Cannula",
            brand = "MedPlus",
            packageSize = "50 Pieces",
            currentStock = 40,
            batchNumber = "B-OLD-1",
            expiryDate = "2027-05-01",
        )
        val secondItem = InventoryItem(
            id = "CS_IV_002",
            itemCode = "CS-IV-002",
            barcode = "1112223334445",
            name = "18G IV Cannula",
        )
        val existingBatches = listOf(
            InventoryBatch(
                id = "b1",
                itemId = "CS_IV_001",
                itemCode = "CS-IV-001",
                batchNumber = "B-OLD-1",
                expiryDate = "2027-05-01",
                quantity = 40,
            )
        )

        // New batch with different expiry -> matches existing product, no duplicate batch
        val newBatchMatch = ProductMatchingEngine.matchProduct(
            barcodeValue = "8901234500012",
            skuOrModel = "",
            productName = "",
            brand = "",
            packageSize = "",
            existingItems = listOf(existingItem, secondItem),
            existingBatches = existingBatches,
            detectedBatchNumber = "B-NEW-2",
            detectedExpiryIso = "2029-05-01",
        )
        assertEquals(MatchType.EXACT_BARCODE, newBatchMatch.matchType)
        assertEquals("CS_IV_001", newBatchMatch.matchedItem?.id)
        assertNull(newBatchMatch.duplicateBatch)

        // Same batch + expiry -> duplicate batch surfaced so UI increments instead of duplicating
        val dupBatchMatch = ProductMatchingEngine.matchProduct(
            barcodeValue = "8901234500012",
            skuOrModel = "",
            productName = "",
            brand = "",
            packageSize = "",
            existingItems = listOf(existingItem, secondItem),
            existingBatches = existingBatches,
            detectedBatchNumber = "B-OLD-1",
            detectedExpiryIso = "2027-05-01",
        )
        assertNotNull(dupBatchMatch.duplicateBatch)

        // Duplicate barcode check when registering a different product
        val barcodeConflict = ProductMatchingEngine.checkDuplicateBarcodeForNewProduct(
            barcodeValue = "1112223334445",
            excludeItemId = "CS_IV_001",
            existingItems = listOf(existingItem, secondItem),
        )
        assertEquals("CS_IV_002", barcodeConflict?.id)
    }

    @Test
    fun scenario12_blurryAndLowLightQualityReportFlagsWarnings() {
        val lowLightBlurry = TextRecognitionManager.evaluateRawStats(
            brightnessLuma = 30.0,
            blurEdgeScore = 4.5,
        )
        assertTrue(lowLightBlurry.isLowLight)
        assertTrue(lowLightBlurry.isBlurry)
        assertEquals(2, lowLightBlurry.warnings.size)

        val goodFrame = TextRecognitionManager.evaluateRawStats(
            brightnessLuma = 140.0,
            blurEdgeScore = 24.0,
        )
        assertFalse(goodFrame.isLowLight)
        assertFalse(goodFrame.isBlurry)
        assertTrue(goodFrame.warnings.isEmpty())
    }

    @Test
    fun scenario13_and_17_curvedSmallOcrNormalizationAndAllDateFormats() {
        val samples = listOf(
            "EXP: 20/12/2028" to "2028-12-20",
            "EXP: 12/20/2028" to "2028-12-20",
            "EXP: 2028/12/20" to "2028-12-20",
            "EXP: 2028-12-20" to "2028-12-20",
            "EXP: 20-12-2028" to "2028-12-20",
            "EXP: 20.12.2028" to "2028-12-20",
            "EXP: 20/12/28" to "2028-12-20",
            "EXP: 20 DEC 2028" to "2028-12-20",
            "EXP: 20-DEC-2028" to "2028-12-20",
            "EXP: 2O / 12 / 2O28" to "2028-12-20", // curved / OCR O->0 & spaces
        )
        samples.forEach { (raw, expectedIso) ->
            val doc = OcrDocument(fullText = raw)
            val classified = DateClassificationEngine.classify(doc, DateExtractionEngine.extractCandidates(doc))
            assertEquals("Failed on $raw", expectedIso, classified.expiryDate?.normalizedIsoDate)
            assertFalse("Unexpected confirmation required on $raw", classified.expiryDate?.requiresConfirmation == true)
        }
    }

    @Test
    fun scenario14_ambiguousDatesMonthOnlyAndInvalidCalendarDatesNeverGuessed() {
        // Ambiguous DD/MM vs MM/DD (04/06/2028) -> MUST preserve raw text & require confirmation
        val ambigDoc = OcrDocument(fullText = "EXP: 04/06/2028")
        val ambig = DateClassificationEngine.classify(ambigDoc, DateExtractionEngine.extractCandidates(ambigDoc))
        assertEquals("04/06/2028", ambig.expiryDate?.rawText)
        assertEquals("", ambig.expiryDate?.normalizedIsoDate)
        assertTrue(ambig.expiryDate?.requiresConfirmation == true)
        assertEquals(2, ambig.expiryDate?.candidateOptions?.size)

        // Month-Year only (MM.YYYY, MM/YY, MMM YYYY) -> NEVER invent missing day silently
        listOf("EXP: 08.2028", "EXP: 08/28", "EXP: AUG 2028").forEach { raw ->
            val doc = OcrDocument(fullText = raw)
            val classified = DateClassificationEngine.classify(doc, DateExtractionEngine.extractCandidates(doc))
            assertEquals("Should preserve raw OCR on $raw", "", classified.expiryDate?.normalizedIsoDate)
            assertTrue("Should ask user confirmation on $raw", classified.expiryDate?.requiresConfirmation == true)
            assertEquals(2, classified.expiryDate?.candidateOptions?.size)
        }

        // Invalid calendar dates (Feb 30, Apr 31, month 13) rejected
        assertTrue(DateExtractionEngine.extractCandidates(OcrDocument(fullText = "EXP: 30/02/2028")).isEmpty())
        assertTrue(DateExtractionEngine.extractCandidates(OcrDocument(fullText = "EXP: 31/04/2028")).isEmpty())
        assertTrue(DateExtractionEngine.extractCandidates(OcrDocument(fullText = "EXP: 20/13/2028")).isEmpty())
    }

    @Test
    fun scenario15_and_16_dateValidationRejectsExpEarlierThanMfgAndFlagsExpired() {
        val invalidOrder = DateValidationEngine.validate(
            mfgIso = "2028-05-01",
            expIso = "2027-05-01",
            today = LocalDate.of(2026, 12, 10),
        )
        assertFalse(invalidOrder.isValid)
        assertTrue(invalidOrder.errors.any { it.contains("earlier than manufacturing", ignoreCase = true) })

        val expiredWarning = DateValidationEngine.validate(
            mfgIso = "2023-01-01",
            expIso = "2025-01-01",
            today = LocalDate.of(2026, 12, 10),
        )
        assertTrue(expiredWarning.isValid)
        assertTrue(expiredWarning.warnings.any { it.contains("expired", ignoreCase = true) })
    }

    @Test
    fun scenario18_fuzzyMatchingPreventsDuplicateProductCreation() {
        val existing = listOf(
            InventoryItem(
                id = "CS_PARA",
                itemCode = "CS-PARA-500",
                name = "Paracetamol 500mg",
                brand = "MedCare",
                packageSize = "20 Tablets",
            )
        )
        val fuzzyMatch = ProductMatchingEngine.matchProduct(
            barcodeValue = "",
            skuOrModel = "",
            productName = "Paracetamol 500mg",
            brand = "MedCare",
            packageSize = "20 Tablets",
            existingItems = existing,
            existingBatches = emptyList(),
        )
        assertEquals(MatchType.FUZZY_NAME_BRAND, fuzzyMatch.matchType)
        assertEquals("CS_PARA", fuzzyMatch.matchedItem?.id)
    }
}
