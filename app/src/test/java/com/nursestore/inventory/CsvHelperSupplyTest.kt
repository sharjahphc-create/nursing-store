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
        assertEquals("15", rows[1][11]) // shortage = 20 - 5
    }

    @Test
    fun downloadableTemplatesParseCleanlyWithoutErrors() {
        val supplierPreview = CsvHelper.parseInventory(CsvHelper.supplierTemplate(), CsvHelper.SUPPLIER_TEMPLATE_FILE_NAME)
        assertNull(supplierPreview.fatal)
        assertEquals(3, supplierPreview.valid.size)
        assertEquals(2, supplierPreview.departments.size)
        assertEquals(0, supplierPreview.errors.size)

        val fullPreview = CsvHelper.parseInventory(CsvHelper.template(), CsvHelper.TEMPLATE_FILE_NAME)
        assertNull(fullPreview.fatal)
        assertEquals(3, fullPreview.valid.size)
        assertEquals(2, fullPreview.departments.size)
        assertEquals(0, fullPreview.errors.size)
    }
}
