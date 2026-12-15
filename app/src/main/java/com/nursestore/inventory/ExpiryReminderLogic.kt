package com.nursestore.inventory

import java.time.Duration
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.format.DateTimeParseException

val EXPIRY_REMINDER_WINDOWS = listOf(7, 14, 30)
const val DEFAULT_EXPIRY_WINDOW_DAYS = 30

data class ExpiryBatchCounts(
    val soonCount: Int,
    val expiredCount: Int,
) {
    val total: Int get() = soonCount + expiredCount
}

/**
 * Counts stocked batches (quantity > 0) that are already expired (before [today])
 * or expiring within [windowDays] (from [today] through [today] + [windowDays], inclusive).
 * Blank or unparseable dates are skipped.
 */
fun countExpiringBatches(
    batches: List<InventoryBatch>,
    today: LocalDate,
    windowDays: Int,
): ExpiryBatchCounts {
    val safeWindow = windowDays.coerceAtLeast(0).toLong()
    val cutoffDate = today.plusDays(safeWindow)
    var soonCount = 0
    var expiredCount = 0

    batches.forEach { batch ->
        if (batch.quantity <= 0) return@forEach
        val rawDate = batch.effectiveExpiryDate.trim()
        if (rawDate.isEmpty()) return@forEach
        val parsed = try {
            LocalDate.parse(rawDate)
        } catch (_: DateTimeParseException) {
            return@forEach
        }
        when {
            parsed.isBefore(today) -> expiredCount++
            !parsed.isAfter(cutoffDate) -> soonCount++
        }
    }

    return ExpiryBatchCounts(soonCount = soonCount, expiredCount = expiredCount)
}

/** Computes milliseconds from [now] until the next 08:00 in [now]'s time zone. */
fun delayMillisUntilNext8Am(now: ZonedDateTime): Long {
    val todayTarget = now.toLocalDate().atTime(8, 0).atZone(now.zone)
    val nextTarget = if (now.isBefore(todayTarget)) {
        todayTarget
    } else {
        now.toLocalDate().plusDays(1).atTime(8, 0).atZone(now.zone)
    }
    return Duration.between(now, nextTarget).toMillis().coerceAtLeast(0L)
}
