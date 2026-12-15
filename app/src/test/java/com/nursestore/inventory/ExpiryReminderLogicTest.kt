package com.nursestore.inventory

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class ExpiryReminderLogicTest {

    private val today = LocalDate.of(2026, 12, 15)

    private fun batch(
        quantity: Int = 5,
        expiryDate: String = "",
        bestBeforeDate: String = "",
    ) = InventoryBatch(
        id = "b1",
        itemId = "item1",
        itemCode = "CS-001",
        quantity = quantity,
        expiryDate = expiryDate,
        bestBeforeDate = bestBeforeDate,
    )

    @Test
    fun countsAlreadyExpiredBatch() {
        val result = countExpiringBatches(
            batches = listOf(
                batch(quantity = 10, expiryDate = "2026-12-14"),
                batch(quantity = 3, expiryDate = "2025-01-01"),
            ),
            today = today,
            windowDays = 30,
        )
        assertEquals(0, result.soonCount)
        assertEquals(2, result.expiredCount)
        assertEquals(2, result.total)
    }

    @Test
    fun countsBatchExpiringTodayAsExpiringSoon() {
        val result = countExpiringBatches(
            batches = listOf(batch(quantity = 4, expiryDate = "2026-12-15")),
            today = today,
            windowDays = 30,
        )
        assertEquals(1, result.soonCount)
        assertEquals(0, result.expiredCount)
    }

    @Test
    fun includesBoundaryDayAndExcludesDayAfterBoundary() {
        // today = 2026-12-15; +7 days = 2026-12-22; +8 days = 2026-12-23
        val result = countExpiringBatches(
            batches = listOf(
                batch(quantity = 2, expiryDate = "2026-12-22"),
                batch(quantity = 2, expiryDate = "2026-12-23"),
            ),
            today = today,
            windowDays = 7,
        )
        assertEquals(1, result.soonCount)
        assertEquals(0, result.expiredCount)
    }

    @Test
    fun skipsBlankAndInvalidDates() {
        val result = countExpiringBatches(
            batches = listOf(
                batch(quantity = 10, expiryDate = ""),
                batch(quantity = 10, expiryDate = "   "),
                batch(quantity = 10, expiryDate = "15/12/2026"),
                batch(quantity = 10, expiryDate = "not-a-date"),
            ),
            today = today,
            windowDays = 30,
        )
        assertEquals(0, result.soonCount)
        assertEquals(0, result.expiredCount)
        assertEquals(0, result.total)
    }

    @Test
    fun skipsZeroAndNegativeQuantityBatches() {
        val result = countExpiringBatches(
            batches = listOf(
                batch(quantity = 0, expiryDate = "2026-12-01"),
                batch(quantity = 0, expiryDate = "2026-12-20"),
                batch(quantity = -2, expiryDate = "2026-12-01"),
            ),
            today = today,
            windowDays = 30,
        )
        assertEquals(0, result.soonCount)
        assertEquals(0, result.expiredCount)
    }

    @Test
    fun usesBestBeforeDateWhenExpiryDateIsBlank() {
        val result = countExpiringBatches(
            batches = listOf(
                batch(quantity = 5, expiryDate = "", bestBeforeDate = "2026-12-10"),
                batch(quantity = 5, expiryDate = "", bestBeforeDate = "2026-12-25"),
                batch(quantity = 5, expiryDate = "2027-06-01", bestBeforeDate = "2026-12-10"),
            ),
            today = today,
            windowDays = 14,
        )
        assertEquals(1, result.expiredCount)
        assertEquals(1, result.soonCount)
    }

    @Test
    fun computesDelayUntilNext8AmBeforeAtAndAfter8Am() {
        val zone = ZoneId.of("UTC")

        // 06:30 -> 1.5 hours later same day (5,400,000 ms)
        val before = ZonedDateTime.of(2026, 12, 15, 6, 30, 0, 0, zone)
        assertEquals(90L * 60L * 1000L, delayMillisUntilNext8Am(before))

        // Exactly 08:00 -> 24 hours later next day
        val exact = ZonedDateTime.of(2026, 12, 15, 8, 0, 0, 0, zone)
        assertEquals(24L * 60L * 60L * 1000L, delayMillisUntilNext8Am(exact))

        // 20:00 -> 12 hours later next day
        val after = ZonedDateTime.of(2026, 12, 15, 20, 0, 0, 0, zone)
        assertEquals(12L * 60L * 60L * 1000L, delayMillisUntilNext8Am(after))
    }
}
