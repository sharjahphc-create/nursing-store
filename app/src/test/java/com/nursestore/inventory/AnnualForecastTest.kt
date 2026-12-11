package com.nursestore.inventory

import com.google.firebase.Timestamp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Date

class AnnualForecastTest {

    private val dayMs = 86_400_000L
    private val nowMs = 1_765_000_000_000L

    private fun tx(
        itemCode: String,
        itemName: String,
        type: String,
        qty: Int,
        daysAgo: Int,
    ) = StockTransaction(
        id = "$itemCode-$type-$daysAgo-$qty",
        itemId = itemCode,
        itemCode = itemCode,
        itemName = itemName,
        type = type,
        quantity = qty,
        timestamp = Timestamp(Date(nowMs - daysAgo * dayMs)),
    )

    @Test
    fun computeProjectsAnnualDemandWithSafetyBufferAndFiltersByStore() {
        val departments = listOf(
            SupplyDepartment(
                id = "store2", name = "Store 2", normalizedKey = "store2",
                responsiblePerson = "Ahmed Ali", contactNumber = "0501234567", email = "ahmed@clinic.org",
            ),
            SupplyDepartment(id = "store1", name = "Store 1", normalizedKey = "store1"),
        )
        val items = listOf(
            InventoryItem(
                id = "CS-001", itemCode = "CS-001", name = "20G IV Cannula",
                category = "Consumables", unitOfMeasure = "Pieces",
                currentStock = 100, reorderLevel = 50, maxQuantity = 500,
                supplyDepartmentId = "store2", supplyDepartmentName = "Store 2",
            ),
            InventoryItem(
                id = "CS-002", itemCode = "CS-002", name = "Unused Gauze",
                category = "Dressing", unitOfMeasure = "Packs",
                currentStock = 20, reorderLevel = 10,
                supplyDepartmentId = "store2", supplyDepartmentName = "Store 2",
            ),
            InventoryItem(
                id = "CS-003", itemCode = "CS-003", name = "IV Fluid",
                category = "IV Fluids", unitOfMeasure = "Bottles",
                currentStock = 40, reorderLevel = 20,
                supplyDepartmentId = "store1", supplyDepartmentName = "Store 1",
            ),
            InventoryItem(
                id = "CS-OLD", itemCode = "CS-OLD", name = "Discontinued Mask",
                category = "PPE", unitOfMeasure = "Boxes",
                currentStock = 10, discontinued = true,
                supplyDepartmentId = "store2", supplyDepartmentName = "Store 2",
            ),
        )
        val transactions = listOf(
            // Earliest OUT was 364 days ago -> trackingDays = 365 (full year)
            tx("CS-001", "20G IV Cannula", TxType.OUT, 600, daysAgo = 364),
            tx("CS-001", "20G IV Cannula", TxType.OUT, 400, daysAgo = 10),
            // IN and DISPOSED must not count toward forecast demand
            tx("CS-001", "20G IV Cannula", TxType.IN, 2000, daysAgo = 5),
            tx("CS-001", "20G IV Cannula", TxType.DISPOSED, 300, daysAgo = 3),
            tx("CS-003", "IV Fluid", TxType.OUT, 500, daysAgo = 20),
            tx("CS-OLD", "Discontinued Mask", TxType.OUT, 999, daysAgo = 2),
        )

        val store2Forecast = AnnualForecastCalculator.compute(
            items = items,
            transactions = transactions,
            departments = departments,
            bufferPercent = 10,
            filterDepartmentId = "store2",
            includeZeroUsage = false,
            nowMillis = nowMs,
            targetYear = 2027,
        )

        assertEquals(2027, store2Forecast.targetYear)
        assertEquals(365, store2Forecast.trackingDays)
        assertTrue(store2Forecast.dataBasisLabel.startsWith("Full 12 months"))
        assertEquals(1, store2Forecast.items.size)

        val cannula = store2Forecast.items.first()
        assertEquals("CS-001", cannula.itemCode)
        assertEquals(1000, cannula.actualOutRecorded)
        assertEquals(1100, cannula.forecastNextYearQty) // 1000 * 1.10 = 1100
        assertEquals(92, cannula.suggestedMonthlyQty)    // ceil(1100 / 12) = 92
        assertEquals(1000, cannula.suggestedNetRequestQty) // 1100 - 100 currentStock = 1000
        assertEquals("Ahmed Ali", cannula.responsiblePerson)

        val withUnused = AnnualForecastCalculator.compute(
            items = items,
            transactions = transactions,
            departments = departments,
            bufferPercent = 10,
            filterDepartmentId = "store2",
            includeZeroUsage = true,
            nowMillis = nowMs,
            targetYear = 2027,
        )
        assertEquals(2, withUnused.items.size)
        assertEquals("CS-002", withUnused.items[1].itemCode)
        assertEquals(0, withUnused.items[1].forecastNextYearQty)
    }

    @Test
    fun computeProjectsEarlyPartialYearHistoryAndFormatsCsv() {
        val departments = listOf(
            SupplyDepartment(id = "store2", name = "Store 2", normalizedKey = "store2", responsiblePerson = "Ahmed"),
        )
        val items = listOf(
            InventoryItem(
                id = "CS-010", itemCode = "CS-010", name = "Syringe 5ml",
                category = "Consumables", unitOfMeasure = "Pieces",
                currentStock = 50, reorderLevel = 40, maxQuantity = 1000,
                supplyDepartmentId = "store2", supplyDepartmentName = "Store 2",
            ),
        )
        // Earliest OUT is 72 days ago -> trackingDays = 73 -> 146 / 73 = 2/day -> 730/year -> +10% = 803
        val transactions = listOf(
            tx("CS-010", "Syringe 5ml", TxType.OUT, 146, daysAgo = 72),
        )

        val report = AnnualForecastCalculator.compute(
            items = items,
            transactions = transactions,
            departments = departments,
            bufferPercent = 10,
            nowMillis = nowMs,
            targetYear = 2027,
        )

        assertEquals(73, report.trackingDays)
        assertEquals("Projected from 73 days", report.dataBasisLabel)
        assertEquals(1, report.items.size)
        assertEquals(803, report.items[0].forecastNextYearQty)
        assertEquals(753, report.items[0].suggestedNetRequestQty)

        val csv = CsvHelper.annualForecastCsv(report)
        val rows = CsvHelper.parseRows(csv)
        assertEquals(2, rows.size)
        assertEquals("2027", rows[1][0])
        assertEquals("Store 2", rows[1][1])
        assertEquals("Ahmed", rows[1][2])
        assertEquals("CS-010", rows[1][5])
        assertEquals("Projected from 73 days", rows[1][9])
        assertEquals("10%", rows[1][12])
        assertEquals("803", rows[1][13])
        assertEquals("753", rows[1][16])
    }

    @Test
    fun multiClinicForecastCombinesClinicsIndependentlyAndFormatsCsv() {
        val clinicA = ClinicForecastInput(
            clinicId = "clinic_a",
            clinicName = "Clinic A",
            items = listOf(
                InventoryItem(
                    id = "CS-001", itemCode = "CS-001", name = "20G IV Cannula",
                    category = "Consumables", unitOfMeasure = "Pieces",
                    currentStock = 100, supplyDepartmentId = "store2", supplyDepartmentName = "Store 2",
                ),
            ),
            departments = listOf(SupplyDepartment(id = "store2", name = "Store 2", normalizedKey = "store2")),
            transactions = listOf(
                tx("CS-001", "20G IV Cannula", TxType.OUT, 600, daysAgo = 364),
                tx("CS-001", "20G IV Cannula", TxType.OUT, 400, daysAgo = 10),
            ),
        )
        val clinicB = ClinicForecastInput(
            clinicId = "clinic_b",
            clinicName = "Clinic B",
            items = listOf(
                InventoryItem(
                    id = "cs-001", itemCode = "cs-001", name = "20G IV Cannula",
                    category = "Consumables", unitOfMeasure = "Pieces",
                    currentStock = 50, supplyDepartmentId = "store2", supplyDepartmentName = "Store 2",
                ),
            ),
            departments = listOf(SupplyDepartment(id = "store2", name = "Store 2", normalizedKey = "store2")),
            transactions = listOf(
                // 146 over 73 days = 2/day -> 730/yr -> +10% = 803
                tx("cs-001", "20G IV Cannula", TxType.OUT, 146, daysAgo = 72),
            ),
        )

        val multi = MultiClinicForecastCalculator.compute(
            clinics = listOf(clinicB, clinicA),
            bufferPercent = 10,
            nowMillis = nowMs,
            targetYear = 2027,
        )

        assertEquals(2, multi.clinicSections.size)
        assertEquals("Clinic A", multi.clinicSections[0].clinicName)
        assertEquals("Clinic B", multi.clinicSections[1].clinicName)
        assertEquals(1, multi.combinedItems.size)

        val cannula = multi.combinedItems.first()
        assertEquals(1903, cannula.totalForecastNextYearQty) // 1100 + 803
        assertEquals(150, cannula.totalCurrentStock)
        assertEquals(1753, cannula.totalSuggestedNetRequestQty)
        assertEquals("Clinic A: 1100 | Clinic B: 803", cannula.clinicBreakdownSummary)

        val csv = CsvHelper.multiClinicForecastCsv(multi)
        val rows = CsvHelper.parseRows(csv)
        // header + 1 COMBINED + 2 BY_CLINIC rows
        assertEquals(4, rows.size)
        assertEquals("COMBINED", rows[1][1])
        assertEquals("1903", rows[1][12])
        assertEquals("Clinic A: 1100 | Clinic B: 803", rows[1][16])
        assertEquals("BY_CLINIC", rows[2][1])
        assertEquals("Clinic A", rows[2][2])
        assertEquals("BY_CLINIC", rows[3][1])
        assertEquals("Clinic B", rows[3][2])
    }
}
