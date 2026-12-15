package com.nursestore.inventory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CsvHelperSupplyTest {

    @Test
    fun normalizeStoreKeyMergesSpacingCaseAndPunctuation() {
        assertEquals("store2", normalizeStoreKey("Store 2"))
        assertEquals("store2", normalizeStoreKey("store2"))
        assertEquals("store2", normalizeStoreKey(" store 2 "))
        assertEquals("store2", normalizeStoreKey("STORE-2"))
        assertEquals("store2", supplyDepartmentDocId("Store 2"))
        assertEquals("store2", supplyDepartmentDocId("store2"))
    }

    @Test
    fun parseInventoryRequiresStoreLocationAndAllowsBlankPhoneAndDetails() {
        val csv = """
            itemCode,name,supplyDepartment,responsiblePerson,contactNumber,email
            CS-001,20G IV Cannula,Store 2,Ahmed Ali,,
            CS-002,Nitrile Gloves M,store2,,0501234567,ahmed@clinic.org
            CS-003,Missing Store Item,,Sara,,
            CS-004,Placeholder Store Item,N/A,Sara,,
        """.trimIndent()

        val preview = CsvHelper.parseInventory(csv, "suppliers.csv")

        assertNull(preview.fatal)
        assertTrue(preview.isSupplierOnlyLayout)
        assertEquals(2, preview.valid.size)
        assertEquals(1, preview.departments.size)
        assertEquals(2, preview.errors.size)
        assertTrue(preview.errors.all { it.message == "store location is empty" })

        val mergedStore = preview.departments.first()
        assertEquals("store2", mergedStore.id)
        assertEquals("Store 2", mergedStore.name)
        assertEquals("Ahmed Ali", mergedStore.responsiblePerson)
        assertEquals("0501234567", mergedStore.contactNumber)
        assertEquals("ahmed@clinic.org", mergedStore.email)

        // Normalized items inherit the unified display name "Store 2"
        assertTrue(preview.valid.all { it.supplyDepartmentId == "store2" && it.supplyDepartmentName == "Store 2" })
    }

    @Test
    fun parseInventoryRemovesDuplicateItemCodesAndRecordsNonBlockingStoreConflicts() {
        val csv = """
            itemCode,name,supplyDepartment,responsiblePerson,contactNumber,email
            CS-001,20G IV Cannula, store 2 ,Ahmed,0501111111,a@clinic.org
            CS-001,20G IV Cannula Duplicate,Store 2,Ali,0502222222,b@clinic.org
            CS-002,Gauze Swab,store2,,-,
        """.trimIndent()

        val preview = CsvHelper.parseInventory(csv, "dedup.csv")

        assertNull(preview.fatal)
        assertEquals(2, preview.valid.size)
        assertEquals(1, preview.duplicatesRemovedCount)
        assertEquals(1, preview.departments.size)
        assertEquals("Store 2", preview.departments.first().name)
        assertEquals("Ahmed", preview.departments.first().responsiblePerson)
        assertEquals("0501111111", preview.departments.first().contactNumber)
        assertTrue(preview.storeConflicts.isNotEmpty())
        assertEquals(0, preview.errors.size)
    }

    @Test
    fun parseInventoryFailsWhenStoreColumnMissing() {
        val csv = """
            itemCode,name,currentStock
            CS-001,20G IV Cannula,10
        """.trimIndent()

        val preview = CsvHelper.parseInventory(csv, "missing_store.csv")

        assertTrue(preview.fatal?.contains("supplyDepartment") == true)
    }

    @Test
    fun lowStockRequestCsvIncludesContactDetailsAndFiltersByStoreAndExcludesDiscontinued() {
        val departments = listOf(
            SupplyDepartment(
                id = "store2",
                name = "Store 2",
                normalizedKey = "store2",
                responsiblePerson = "Ahmed Ali",
                contactNumber = "0501234567",
                email = "ahmed@clinic.org",
            ),
            SupplyDepartment(
                id = "store1",
                name = "Store 1",
                normalizedKey = "store1",
                responsiblePerson = "Sara",
                contactNumber = "",
                email = "",
            ),
        )
        val items = listOf(
            InventoryItem(
                id = "CS-001", itemCode = "CS-001", name = "Gloves", category = "PPE",
                unitOfMeasure = "Boxes", currentStock = 5, reorderLevel = 20,
                supplyDepartmentId = "store2", supplyDepartmentName = "store2",
            ),
            InventoryItem(
                id = "CS-002", itemCode = "CS-002", name = "Discontinued Mask", category = "PPE",
                unitOfMeasure = "Boxes", currentStock = 0, reorderLevel = 10, discontinued = true,
                supplyDepartmentId = "store2", supplyDepartmentName = "Store 2",
            ),
            InventoryItem(
                id = "CS-003", itemCode = "CS-003", name = "IV Fluid", category = "IV Fluids",
                unitOfMeasure = "Bottles", currentStock = 10, reorderLevel = 10,
                supplyDepartmentId = "store1", supplyDepartmentName = "Store 1",
            ),
            InventoryItem(
                id = "CS-004", itemCode = "CS-004", name = "Healthy Stock", category = "Consumables",
                unitOfMeasure = "Pieces", currentStock = 50, reorderLevel = 10,
                supplyDepartmentId = "store2", supplyDepartmentName = "Store 2",
            ),
        )

        val lowOnly = CsvHelper.lowStockItems(items)
        assertEquals(listOf("CS-001", "CS-003"), lowOnly.map { it.itemCode })

        val store2Csv = CsvHelper.lowStockRequestCsv(items, departments, filterDepartmentId = "store2")
        val rows = CsvHelper.parseRows(store2Csv)
        assertEquals(2, rows.size) // header + Gloves
        assertEquals("Store 2", rows[1][0])
        assertEquals("Ahmed Ali", rows[1][1])
        assertEquals("0501234567", rows[1][2])
        assertEquals("ahmed@clinic.org", rows[1][3])
        assertEquals("CS-001", rows[1][4])
        assertEquals("", rows[1][11]) // maxQuantity left blank when unset
        assertEquals("15", rows[1][12]) // fallback suggestedRequestQty = reorderLevel (20) - currentStock (5)
    }

    @Test
    fun suggestedRequestQuantityUsesMaxQuantityWhenSetAndFallsBackToReorderLevel() {
        val withMax = InventoryItem(currentStock = 15, reorderLevel = 20, maxQuantity = 100)
        assertEquals(85, withMax.suggestedRequestQuantity())

        val alreadyAtOrAboveMax = InventoryItem(currentStock = 120, reorderLevel = 20, maxQuantity = 100)
        assertEquals(0, alreadyAtOrAboveMax.suggestedRequestQuantity())

        val withoutMax = InventoryItem(currentStock = 5, reorderLevel = 20, maxQuantity = 0)
        assertEquals(15, withoutMax.suggestedRequestQuantity())

        val departments = listOf(
            SupplyDepartment(id = "store2", name = "Store 2", normalizedKey = "store2", responsiblePerson = "Ahmed"),
        )
        val csv = CsvHelper.lowStockRequestCsv(
            items = listOf(
                InventoryItem(
                    id = "CS-010", itemCode = "CS-010", name = "Syringe 5ml", category = "Consumables",
                    unitOfMeasure = "Pieces", currentStock = 15, reorderLevel = 20, maxQuantity = 100,
                    supplyDepartmentId = "store2", supplyDepartmentName = "Store 2",
                ),
            ),
            departments = departments,
        )
        val rows = CsvHelper.parseRows(csv)
        assertEquals(2, rows.size)
        assertEquals("100", rows[1][11]) // maxQuantity
        assertEquals("85", rows[1][12])  // suggestedRequestQty = 100 - 15
    }

    @Test
    fun parseInventoryHandlesOptionalMaxQuantityAndRejectsBelowReorderLevel() {
        val csv = """
            itemCode,name,category,unitOfMeasure,currentStock,reorderLevel,maxQuantity,supplyDepartment
            CS-001,Item With Max,Consumables,Pieces,10,20,100,Store 2
            CS-002,Item Blank Max,Consumables,Pieces,10,20,,Store 2
            CS-003,Item Bad Max,Consumables,Pieces,10,50,20,Store 2
        """.trimIndent()

        val preview = CsvHelper.parseInventory(csv, "max_qty.csv")
        assertNull(preview.fatal)
        assertEquals(2, preview.valid.size)
        assertEquals(100, preview.valid[0].maxQuantity)
        assertEquals(0, preview.valid[1].maxQuantity)
        assertEquals(1, preview.errors.size)
        assertTrue(preview.errors[0].message.contains("maxQuantity"))
    }

    @Test
    fun downloadableTemplatesParseCleanlyWithoutErrors() {
        val supplierPreview = CsvHelper.parseInventory(CsvHelper.supplierTemplate(), CsvHelper.SUPPLIER_TEMPLATE_FILE_NAME)
        assertNull(supplierPreview.fatal)
        assertEquals(3, supplierPreview.valid.size)
        assertEquals(2, supplierPreview.departments.size)
        assertEquals(0, supplierPreview.errors.size)
        assertEquals(400, supplierPreview.valid[0].maxQuantity)
        assertEquals(0, supplierPreview.valid[2].maxQuantity)

        val fullPreview = CsvHelper.parseInventory(CsvHelper.template(), CsvHelper.TEMPLATE_FILE_NAME)
        assertNull(fullPreview.fatal)
        assertEquals(3, fullPreview.valid.size)
        assertEquals(2, fullPreview.departments.size)
        assertEquals(0, fullPreview.errors.size)
        assertEquals(400, fullPreview.valid[0].maxQuantity)
        assertEquals(0, fullPreview.valid[2].maxQuantity)
    }

    @Test
    fun parseInventoryGroupsRepeatedItemsByExpiryAndMergesSameExpiryBatches() {
        val csv = """
            itemcode,barcode,name,category,unitOfMeasure,currentStock,reorderLevel,maxQuantity,batchNumber,expiryDate,Discontinue,supplyDepartment
            SSU09107,,Vicryl 2/0,,,1000,0,,,2030-11-30,FALSE,Central Store
            SSU09107,,Vicryl 2/0,,,400,0,,,2030-09-30,FALSE,Central Store
            SSU09107,,Vicryl 2/0,,,1000,0,,,2029-06-30,FALSE,Central Store
            SDRD0101,,Dressing Pad,,,100,0,,,2030-09-30,FALSE,Central Store
            SDRD0101,,Dressing Pad,,,2000,0,,,2030-09-30,FALSE,Central Store
            SNB00101,,Cap Nurse,,,100,0,,,2026-11-30,TRUE,Central Store
        """.trimIndent()

        val preview = CsvHelper.parseInventory(
            text = csv,
            fileName = "open_balance.csv",
            today = java.time.LocalDate.of(2026, 12, 15),
        )

        assertNull(preview.fatal)
        assertEquals(0, preview.errors.size)
        assertEquals(3, preview.valid.size)
        assertEquals(5, preview.totalBatchesCount)
        assertEquals(1, preview.multiBatchItemsCount)
        assertEquals(1, preview.mergedSameBatchRowsCount)
        assertEquals(0, preview.duplicatesRemovedCount)
        assertEquals(1, preview.expiredBatchesCount)

        val vicryl = preview.valid.first { it.itemCode == "SSU09107" }
        assertEquals(2400, vicryl.currentStock)
        assertEquals("2029-06-30", vicryl.expiryDate)
        val vicrylBatches = preview.batchesByItemId["SSU09107"]!!
        assertEquals(listOf("2029-06-30", "2030-09-30", "2030-11-30"), vicrylBatches.map { it.expiryDate })
        assertEquals(listOf(1000, 400, 1000), vicrylBatches.map { it.quantity })

        val pad = preview.valid.first { it.itemCode == "SDRD0101" }
        assertEquals(2100, pad.currentStock)
        assertEquals(1, preview.batchesByItemId["SDRD0101"]!!.size)
        assertEquals(2100, preview.batchesByItemId["SDRD0101"]!![0].quantity)

        val cap = preview.valid.first { it.itemCode == "SNB00101" }
        assertTrue(cap.discontinued)
    }

    @Test
    fun decodeCsvBytesFallsBackToWindows1252ForPlusMinusSymbol() {
        val cp1252Bytes = "itemCode,name,supplyDepartment\nSDRD0101,Dressing size (5x5 \u00B12cm),Central Store\n"
            .toByteArray(java.nio.charset.Charset.forName("windows-1252"))
        val decoded = CsvHelper.decodeCsvBytes(cp1252Bytes)
        val preview = CsvHelper.parseInventory(decoded, "win1252.csv")

        assertNull(preview.fatal)
        assertEquals(1, preview.valid.size)
        assertEquals("Dressing size (5x5 ±2cm)", preview.valid[0].name)
    }
}
