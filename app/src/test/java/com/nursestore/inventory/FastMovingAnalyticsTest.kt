package com.nursestore.inventory

import com.google.firebase.Timestamp
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Date

class FastMovingAnalyticsTest {

    private val dayMs = 86_400_000L
    private val nowMs = 1_765_000_000_000L

    private fun tx(
        itemCode: String,
        itemName: String,
        type: String,
        qty: Int,
        daysAgo: Int,
        ward: String = "",
    ) = StockTransaction(
        id = "$itemCode-$type-$daysAgo-$qty",
        itemId = itemCode,
        itemCode = itemCode,
        itemName = itemName,
        type = type,
        quantity = qty,
        wardOrSupplier = ward,
        timestamp = Timestamp(Date(nowMs - daysAgo * dayMs)),
    )

    @Test
    fun computeRanksOutUsageOnlyExcludesInDisposedAndDiscontinued() {
        val items = listOf(
            InventoryItem(
                id = "CS-001", itemCode = "CS-001", name = "20G IV Cannula",
                category = "Consumables", unitOfMeasure = "Pieces",
                currentStock = 60, reorderLevel = 20, maxQuantity = 300,
                supplyDepartmentId = "store2", supplyDepartmentName = "Store 2",
            ),
            InventoryItem(
                id = "CS-002", itemCode = "CS-002", name = "Nitrile Gloves M",
                category = "PPE", unitOfMeasure = "Boxes",
                currentStock = 10, reorderLevel = 15,
                supplyDepartmentId = "store2", supplyDepartmentName = "Store 2",
            ),
            InventoryItem(
                id = "CS-OLD", itemCode = "CS-OLD", name = "Old Discontinued Tape",
                category = "Dressing", unitOfMeasure = "Rolls",
                currentStock = 5, discontinued = true,
            ),
        )
        val transactions = listOf(
            // CS-001: 150 OUT in last 30 days (90 to ER, 60 to Ward A)
            tx("CS-001", "20G IV Cannula", TxType.OUT, 90, daysAgo = 2, ward = "ER"),
            tx("CS-001", "20G IV Cannula", TxType.OUT, 60, daysAgo = 10, ward = "Ward A"),
            // IN and DISPOSED must not inflate usage
            tx("CS-001", "20G IV Cannula", TxType.IN, 500, daysAgo = 5, ward = "Central Store"),
            tx("CS-002", "Nitrile Gloves M", TxType.DISPOSED, 200, daysAgo = 3, ward = "Biohazard"),
            // CS-002: 30 OUT in last 30 days + 100 OUT outside 30-day window (45 days ago)
            tx("CS-002", "Nitrile Gloves M", TxType.OUT, 30, daysAgo = 4, ward = "ICU"),
            tx("CS-002", "Nitrile Gloves M", TxType.OUT, 100, daysAgo = 45, ward = "ICU"),
            // Discontinued item OUT must be excluded
            tx("CS-OLD", "Old Discontinued Tape", TxType.OUT, 500, daysAgo = 1, ward = "Ward B"),
        )

        val stats30 = FastMovingAnalytics.compute(
            items = items,
            transactions = transactions,
            window = UsageWindow.THIRTY_DAYS,
            nowMillis = nowMs,
        )

        assertEquals(2, stats30.size)
        val first = stats30[0]
        assertEquals(1, first.rank)
        assertEquals("CS-001", first.itemCode)
        assertEquals(150, first.totalUsed)
        assertEquals(2, first.requestCount)
        assertEquals(5.0, first.dailyRate, 0.01)
        assertEquals(12, first.estimatedDaysLeft) // 60 / 5.0 = 12 days
        assertEquals("ER", first.topDestination)

        val second = stats30[1]
        assertEquals(2, second.rank)
        assertEquals("CS-002", second.itemCode)
        assertEquals(30, second.totalUsed)
        assertEquals(1, second.requestCount)
        assertEquals(1.0, second.dailyRate, 0.01)
        assertEquals(10, second.estimatedDaysLeft) // 10 / 1.0 = 10 days

        // Over 90 days, CS-002 includes the 45-day-old 100-unit usage (130 total, still behind 150)
        val stats90 = FastMovingAnalytics.compute(
            items = items,
            transactions = transactions,
            window = UsageWindow.NINETY_DAYS,
            nowMillis = nowMs,
        )
        assertEquals(130, stats90[1].totalUsed)
    }

    @Test
    fun fastMovingCsvIncludesRankPaceAndEstimatedDaysLeft() {
        val items = listOf(
            InventoryItem(
                id = "CS-001", itemCode = "CS-001", name = "20G IV Cannula",
                category = "Consumables", unitOfMeasure = "Pieces",
                currentStock = 21, reorderLevel = 20, maxQuantity = 200,
                supplyDepartmentId = "store2", supplyDepartmentName = "Store 2",
            ),
        )
        val departments = listOf(
            SupplyDepartment(id = "store2", name = "Store 2", normalizedKey = "store2"),
        )
        val transactions = listOf(
            tx("CS-001", "20G IV Cannula", TxType.OUT, 70, daysAgo = 1, ward = "ER"),
        )

        val stats = FastMovingAnalytics.compute(
            items = items,
            transactions = transactions,
            window = UsageWindow.SEVEN_DAYS,
            nowMillis = nowMs,
            departments = departments,
        )
        val csv = CsvHelper.fastMovingCsv(stats, UsageWindow.SEVEN_DAYS.days)
        val rows = CsvHelper.parseRows(csv)

        assertEquals(2, rows.size)
        assertEquals("rank", rows[0][0])
        assertEquals("1", rows[1][0])
        assertEquals("CS-001", rows[1][1])
        assertEquals("70", rows[1][6])  // totalUsed
        assertEquals("10", rows[1][8])  // avgPerDay = 70 / 7 = 10
        assertEquals("21", rows[1][9])  // currentStock
        assertEquals("2", rows[1][10])  // estDaysLeft = floor(21 / 10) = 2
        assertEquals("200", rows[1][12]) // maxQuantity
        assertEquals("ER", rows[1][13]) // topDestination
        assertEquals("Store 2", rows[1][14]) // supplyDepartment
    }
}
