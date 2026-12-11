package com.nursestore.inventory

import java.util.Locale
import kotlin.math.floor

enum class UsageWindow(val days: Int, val label: String) {
    SEVEN_DAYS(7, "7 days"),
    THIRTY_DAYS(30, "30 days"),
    NINETY_DAYS(90, "90 days"),
}

data class FastMovingItemStat(
    val rank: Int,
    val itemId: String,
    val itemCode: String,
    val itemName: String,
    val category: String,
    val unitOfMeasure: String,
    val currentStock: Int,
    val reorderLevel: Int,
    val maxQuantity: Int,
    val supplyDepartmentName: String,
    val totalUsed: Int,
    val requestCount: Int,
    val dailyRate: Double,
    val estimatedDaysLeft: Int?,
    val topDestination: String,
    val lastUsedMillis: Long,
) {
    val formattedDailyRate: String
        get() = if (dailyRate >= 10.0) {
            String.format(Locale.US, "%.0f", dailyRate)
        } else {
            String.format(Locale.US, "%.1f", dailyRate)
        }
}

object FastMovingAnalytics {

    private const val DAY_MS = 86_400_000L

    /**
     * Aggregates Stock OUT movements within the lookback window to identify fast-moving items,
     * their daily consumption pace, and estimated days of stock remaining.
     * Excludes IN and DISPOSED movements so expired waste is never counted as demand.
     */
    fun compute(
        items: List<InventoryItem>,
        transactions: List<StockTransaction>,
        window: UsageWindow,
        nowMillis: Long = System.currentTimeMillis(),
        departments: List<SupplyDepartment> = emptyList(),
    ): List<FastMovingItemStat> {
        val windowDays = window.days.coerceAtLeast(1)
        val cutoffMillis = nowMillis - windowDays * DAY_MS

        val itemsById = items.associateBy { it.id }
        val itemsByCode = items.associateBy { it.itemCode.trim().lowercase() }

        data class Accumulator(
            var item: InventoryItem?,
            var itemId: String,
            var itemCode: String,
            var itemName: String,
            var totalUsed: Int = 0,
            var requestCount: Int = 0,
            var lastUsedMillis: Long = 0L,
            val destinationCounts: MutableMap<String, Int> = linkedMapOf(),
        )

        val buckets = linkedMapOf<String, Accumulator>()

        for (tx in transactions) {
            if (tx.type != TxType.OUT || tx.quantity <= 0) continue
            val txMs = tx.timestamp?.toDate()?.time ?: continue
            if (txMs < cutoffMillis) continue

            val matched = itemsById[tx.itemId]
                ?: itemsByCode[tx.itemCode.trim().lowercase()]
            if (matched?.discontinued == true) continue

            val key = matched?.id
                ?: tx.itemId.ifBlank { tx.itemCode.trim().lowercase() }
            if (key.isBlank()) continue

            val acc = buckets.getOrPut(key) {
                Accumulator(
                    item = matched,
                    itemId = matched?.id ?: tx.itemId,
                    itemCode = matched?.itemCode?.ifBlank { tx.itemCode } ?: tx.itemCode,
                    itemName = matched?.name?.ifBlank { tx.itemName } ?: tx.itemName,
                )
            }
            if (acc.item == null && matched != null) {
                acc.item = matched
                acc.itemName = matched.name.ifBlank { acc.itemName }
                acc.itemCode = matched.itemCode.ifBlank { acc.itemCode }
            }

            acc.totalUsed += tx.quantity
            acc.requestCount += 1
            if (txMs > acc.lastUsedMillis) acc.lastUsedMillis = txMs

            val destination = tx.wardOrSupplier.trim()
            if (destination.isNotEmpty()) {
                acc.destinationCounts[destination] = (acc.destinationCounts[destination] ?: 0) + tx.quantity
            }
        }

        val sorted = buckets.values.sortedWith(
            compareByDescending<Accumulator> { it.totalUsed }
                .thenByDescending { it.requestCount }
                .thenByDescending { it.lastUsedMillis }
                .thenBy { it.itemName.lowercase() }
        )

        return sorted.mapIndexed { index, acc ->
            val live = acc.item
            val currentStock = live?.currentStock ?: 0
            val dailyRate = acc.totalUsed.toDouble() / windowDays.toDouble()
            val estDaysLeft = when {
                dailyRate <= 0.0 -> null
                currentStock <= 0 -> 0
                else -> floor(currentStock / dailyRate).toInt()
            }
            val storeName = if (live != null) {
                CsvHelper.resolveDepartment(live, departments)?.name?.ifBlank { live.supplyDepartmentName }
                    ?: live.supplyDepartmentName
            } else {
                ""
            }
            val topDestination = acc.destinationCounts.maxByOrNull { it.value }?.key.orEmpty()

            FastMovingItemStat(
                rank = index + 1,
                itemId = acc.itemId,
                itemCode = acc.itemCode,
                itemName = acc.itemName.ifBlank { acc.itemCode },
                category = live?.category.orEmpty().ifBlank { "Consumables" },
                unitOfMeasure = live?.unitOfMeasure.orEmpty().ifBlank { "Units" },
                currentStock = currentStock,
                reorderLevel = live?.reorderLevel ?: 0,
                maxQuantity = live?.maxQuantity ?: 0,
                supplyDepartmentName = storeName,
                totalUsed = acc.totalUsed,
                requestCount = acc.requestCount,
                dailyRate = dailyRate,
                estimatedDaysLeft = estDaysLeft,
                topDestination = topDestination,
                lastUsedMillis = acc.lastUsedMillis,
            )
        }
    }
}
