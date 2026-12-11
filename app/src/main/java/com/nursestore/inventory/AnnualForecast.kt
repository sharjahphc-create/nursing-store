package com.nursestore.inventory

import java.time.LocalDate
import java.util.Locale

data class AnnualForecastItem(
    val itemId: String,
    val itemCode: String,
    val itemName: String,
    val category: String,
    val unitOfMeasure: String,
    val supplyDepartmentId: String,
    val supplyDepartmentName: String,
    val responsiblePerson: String,
    val contactNumber: String,
    val email: String,
    val currentStock: Int,
    val reorderLevel: Int,
    val maxQuantity: Int,
    val actualOutRecorded: Int,
    val requestCount: Int,
    val avgPerMonth: Double,
    val bufferPercent: Int,
    val forecastNextYearQty: Int,
    val suggestedMonthlyQty: Int,
    val suggestedNetRequestQty: Int,
) {
    val formattedAvgPerMonth: String
        get() = if (avgPerMonth >= 10.0) {
            String.format(Locale.US, "%.0f", avgPerMonth)
        } else {
            String.format(Locale.US, "%.1f", avgPerMonth)
        }
}

data class AnnualForecastReport(
    val targetYear: Int,
    val bufferPercent: Int,
    val trackingDays: Int,
    val dataBasisLabel: String,
    val items: List<AnnualForecastItem>,
) {
    val totalForecastUnits: Int get() = items.sumOf { it.forecastNextYearQty }
    val totalActualOut: Int get() = items.sumOf { it.actualOutRecorded }
}

object AnnualForecastCalculator {

    private const val DAY_MS = 86_400_000L
    private const val YEAR_DAYS = 365

    /**
     * Computes an annual demand forecast from Stock OUT movements over up to the past 365 days.
     * Excludes Stock IN, Disposals, and Discontinued items.
     */
    fun compute(
        items: List<InventoryItem>,
        transactions: List<StockTransaction>,
        departments: List<SupplyDepartment>,
        bufferPercent: Int = 10,
        filterDepartmentId: String? = null,
        includeZeroUsage: Boolean = false,
        nowMillis: Long = System.currentTimeMillis(),
        targetYear: Int = LocalDate.now().year + 1,
    ): AnnualForecastReport {
        val cleanBuffer = bufferPercent.coerceIn(0, 100)
        val cutoffMillis = nowMillis - YEAR_DAYS.toLong() * DAY_MS

        val itemsById = items.associateBy { it.id }
        val itemsByCode = items.associateBy { it.itemCode.trim().lowercase() }

        val targetDept = filterDepartmentId
            ?.takeIf { it != CsvHelper.UNASSIGNED_STORE_FILTER }
            ?.let { id -> departments.firstOrNull { it.id == id } }
        val targetStoreKey = targetDept?.let { it.normalizedKey.ifBlank { normalizeStoreKey(it.name) } }.orEmpty()

        data class UsageBucket(
            var totalOut: Int = 0,
            var requests: Int = 0,
        )

        val buckets = mutableMapOf<String, UsageBucket>()
        var earliestOutMillis: Long? = null

        for (tx in transactions) {
            if (tx.type != TxType.OUT || tx.quantity <= 0) continue
            val txMs = tx.timestamp?.toDate()?.time ?: continue
            if (txMs < cutoffMillis) continue

            if (earliestOutMillis == null || txMs < earliestOutMillis) {
                earliestOutMillis = txMs
            }

            val matched = itemsById[tx.itemId]
                ?: itemsByCode[tx.itemCode.trim().lowercase()]
            if (matched?.discontinued == true) continue

            val key = matched?.id ?: tx.itemId.ifBlank { tx.itemCode.trim().lowercase() }
            if (key.isBlank()) continue

            val bucket = buckets.getOrPut(key) { UsageBucket() }
            bucket.totalOut += tx.quantity
            bucket.requests += 1
        }

        val trackingDays = earliestOutMillis?.let { earliest ->
            (((nowMillis - earliest) / DAY_MS).toInt() + 1).coerceIn(1, YEAR_DAYS)
        } ?: 0

        val dataBasisLabel = when {
            trackingDays == 0 -> "No Stock OUT history yet"
            trackingDays >= 330 -> "Full 12 months ($trackingDays days)"
            else -> "Projected from $trackingDays ${if (trackingDays == 1) "day" else "days"}"
        }

        val activeItems = items.filter { !it.discontinued }
        val itemMap = activeItems.associateBy { it.id }.toMutableMap()

        fun exactForecastQty(actualOut: Int): Int {
            if (trackingDays <= 0 || actualOut <= 0) return 0
            val numerator = actualOut.toLong() * YEAR_DAYS.toLong() * (100L + cleanBuffer.toLong())
            val denominator = trackingDays.toLong() * 100L
            return ((numerator + denominator - 1L) / denominator).toInt()
        }

        fun ceilMonthly(annualQty: Int): Int = if (annualQty > 0) (annualQty + 11) / 12 else 0

        // Include historical OUT items that match active or legacy entries cleanly
        val rows = mutableListOf<AnnualForecastItem>()

        fun matchesStoreFilter(dept: SupplyDepartment?, rawStoreName: String): Boolean {
            val resolvedKey = dept?.normalizedKey?.ifBlank { normalizeStoreKey(dept.name) }
                ?: normalizeStoreKey(rawStoreName)
            return when (filterDepartmentId) {
                null -> true
                CsvHelper.UNASSIGNED_STORE_FILTER -> dept == null && rawStoreName.isBlank()
                else -> dept?.id == filterDepartmentId || (targetStoreKey.isNotEmpty() && resolvedKey == targetStoreKey)
            }
        }

        activeItems.forEach { item ->
            val usage = buckets[item.id]
            val actualOut = usage?.totalOut ?: 0
            if (!includeZeroUsage && actualOut <= 0) return@forEach

            val dept = CsvHelper.resolveDepartment(item, departments)
            val storeName = dept?.name?.ifBlank { item.supplyDepartmentName } ?: item.supplyDepartmentName
            if (!matchesStoreFilter(dept, storeName)) return@forEach

            val avgMonthly = if (trackingDays > 0 && actualOut > 0) {
                (actualOut.toDouble() / trackingDays.toDouble()) * (YEAR_DAYS.toDouble() / 12.0)
            } else 0.0

            val forecastQty = exactForecastQty(actualOut)
            val monthlyQty = ceilMonthly(forecastQty)
            val netQty = (forecastQty - item.currentStock).coerceAtLeast(0)

            rows += AnnualForecastItem(
                itemId = item.id,
                itemCode = item.itemCode,
                itemName = item.name,
                category = item.category,
                unitOfMeasure = item.unitOfMeasure,
                supplyDepartmentId = dept?.id ?: item.supplyDepartmentId,
                supplyDepartmentName = storeName,
                responsiblePerson = dept?.responsiblePerson.orEmpty(),
                contactNumber = dept?.contactNumber.orEmpty(),
                email = dept?.email.orEmpty(),
                currentStock = item.currentStock,
                reorderLevel = item.reorderLevel,
                maxQuantity = item.maxQuantity,
                actualOutRecorded = actualOut,
                requestCount = usage?.requests ?: 0,
                avgPerMonth = avgMonthly,
                bufferPercent = cleanBuffer,
                forecastNextYearQty = forecastQty,
                suggestedMonthlyQty = monthlyQty,
                suggestedNetRequestQty = netQty,
            )
        }

        // Also handle any Stock OUT transactions for items deleted/not in activeItems only when filter == All
        if (filterDepartmentId == null && trackingDays > 0) {
            buckets.forEach { (key, usage) ->
                if (itemMap.containsKey(key) || usage.totalOut <= 0) return@forEach
                val matchingTx = transactions.firstOrNull {
                    it.type == TxType.OUT && (it.itemId == key || it.itemCode.trim().lowercase() == key)
                } ?: return@forEach
                val matchedAny = itemsById[matchingTx.itemId] ?: itemsByCode[matchingTx.itemCode.trim().lowercase()]
                if (matchedAny?.discontinued == true) return@forEach

                val avgMonthly = (usage.totalOut.toDouble() / trackingDays.toDouble()) * (YEAR_DAYS.toDouble() / 12.0)
                val forecastQty = exactForecastQty(usage.totalOut)
                val monthlyQty = ceilMonthly(forecastQty)

                rows += AnnualForecastItem(
                    itemId = key,
                    itemCode = matchingTx.itemCode,
                    itemName = matchingTx.itemName.ifBlank { matchingTx.itemCode },
                    category = "Consumables",
                    unitOfMeasure = "Units",
                    supplyDepartmentId = "",
                    supplyDepartmentName = "",
                    responsiblePerson = "",
                    contactNumber = "",
                    email = "",
                    currentStock = 0,
                    reorderLevel = 0,
                    maxQuantity = 0,
                    actualOutRecorded = usage.totalOut,
                    requestCount = usage.requests,
                    avgPerMonth = avgMonthly,
                    bufferPercent = cleanBuffer,
                    forecastNextYearQty = forecastQty,
                    suggestedMonthlyQty = monthlyQty,
                    suggestedNetRequestQty = forecastQty,
                )
            }
        }

        val sorted = rows.sortedWith(
            compareBy<AnnualForecastItem>(
                { it.supplyDepartmentName.ifBlank { "zzzz" }.lowercase() },
                { -it.forecastNextYearQty },
                { it.itemName.lowercase() },
            )
        )

        return AnnualForecastReport(
            targetYear = targetYear,
            bufferPercent = cleanBuffer,
            trackingDays = trackingDays,
            dataBasisLabel = dataBasisLabel,
            items = sorted,
        )
    }
}

data class ClinicForecastInput(
    val clinicId: String,
    val clinicName: String,
    val items: List<InventoryItem>,
    val departments: List<SupplyDepartment>,
    val transactions: List<StockTransaction>,
)

data class ClinicForecastSection(
    val clinicId: String,
    val clinicName: String,
    val report: AnnualForecastReport,
)

data class CombinedForecastItem(
    val itemCode: String,
    val itemName: String,
    val category: String,
    val unitOfMeasure: String,
    val supplyDepartmentNames: String,
    val totalActualOutRecorded: Int,
    val totalAvgPerMonth: Double,
    val bufferPercent: Int,
    val totalForecastNextYearQty: Int,
    val totalSuggestedMonthlyQty: Int,
    val totalCurrentStock: Int,
    val totalSuggestedNetRequestQty: Int,
    val clinicShareBreakdown: List<Pair<String, Int>>,
) {
    val formattedTotalAvgPerMonth: String
        get() = if (totalAvgPerMonth >= 10.0) {
            String.format(Locale.US, "%.0f", totalAvgPerMonth)
        } else {
            String.format(Locale.US, "%.1f", totalAvgPerMonth)
        }

    val clinicBreakdownSummary: String
        get() = clinicShareBreakdown.joinToString(" | ") { (clinic, qty) -> "$clinic: $qty" }
}

data class MultiClinicForecastReport(
    val targetYear: Int,
    val bufferPercent: Int,
    val clinicSections: List<ClinicForecastSection>,
    val combinedItems: List<CombinedForecastItem>,
) {
    val totalForecastUnits: Int get() = combinedItems.sumOf { it.totalForecastNextYearQty }
}

object MultiClinicForecastCalculator {

    /**
     * Projects each clinic independently over its own Stock OUT tracking window,
     * then combines matching itemCodes across all selected clinics.
     */
    fun compute(
        clinics: List<ClinicForecastInput>,
        bufferPercent: Int = 10,
        includeZeroUsage: Boolean = false,
        nowMillis: Long = System.currentTimeMillis(),
        targetYear: Int = LocalDate.now().year + 1,
    ): MultiClinicForecastReport {
        val cleanBuffer = bufferPercent.coerceIn(0, 100)
        val sections = clinics
            .sortedBy { it.clinicName.lowercase() }
            .map { input ->
                val report = AnnualForecastCalculator.compute(
                    items = input.items,
                    transactions = input.transactions,
                    departments = input.departments,
                    bufferPercent = cleanBuffer,
                    filterDepartmentId = null,
                    includeZeroUsage = includeZeroUsage,
                    nowMillis = nowMillis,
                    targetYear = targetYear,
                )
                ClinicForecastSection(
                    clinicId = input.clinicId,
                    clinicName = input.clinicName,
                    report = report,
                )
            }

        data class CombinedBucket(
            var itemCode: String,
            var itemName: String,
            var category: String,
            var unitOfMeasure: String,
            val storeNames: LinkedHashSet<String> = linkedSetOf(),
            var totalActualOut: Int = 0,
            var totalAvgPerMonth: Double = 0.0,
            var totalForecastQty: Int = 0,
            var totalCurrentStock: Int = 0,
            val clinicShares: LinkedHashMap<String, Int> = linkedMapOf(),
        )

        val buckets = linkedMapOf<String, CombinedBucket>()

        sections.forEach { section ->
            section.report.items.forEach { item ->
                val normalizedCode = item.itemCode.trim().lowercase()
                    .ifBlank { item.itemName.trim().lowercase() }
                if (normalizedCode.isBlank()) return@forEach

                val bucket = buckets.getOrPut(normalizedCode) {
                    CombinedBucket(
                        itemCode = item.itemCode,
                        itemName = item.itemName,
                        category = item.category,
                        unitOfMeasure = item.unitOfMeasure,
                    )
                }
                if (item.supplyDepartmentName.isNotBlank()) {
                    bucket.storeNames.add(item.supplyDepartmentName)
                }
                bucket.totalActualOut += item.actualOutRecorded
                bucket.totalAvgPerMonth += item.avgPerMonth
                bucket.totalForecastQty += item.forecastNextYearQty
                bucket.totalCurrentStock += item.currentStock
                bucket.clinicShares[section.clinicName] =
                    (bucket.clinicShares[section.clinicName] ?: 0) + item.forecastNextYearQty
            }
        }

        val combined = buckets.values.map { b ->
            val monthly = if (b.totalForecastQty > 0) (b.totalForecastQty + 11) / 12 else 0
            val net = (b.totalForecastQty - b.totalCurrentStock).coerceAtLeast(0)
            val shares = b.clinicShares.entries
                .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key.lowercase() })
                .map { it.key to it.value }

            CombinedForecastItem(
                itemCode = b.itemCode,
                itemName = b.itemName,
                category = b.category,
                unitOfMeasure = b.unitOfMeasure,
                supplyDepartmentNames = b.storeNames.joinToString(", "),
                totalActualOutRecorded = b.totalActualOut,
                totalAvgPerMonth = b.totalAvgPerMonth,
                bufferPercent = cleanBuffer,
                totalForecastNextYearQty = b.totalForecastQty,
                totalSuggestedMonthlyQty = monthly,
                totalCurrentStock = b.totalCurrentStock,
                totalSuggestedNetRequestQty = net,
                clinicShareBreakdown = shares,
            )
        }.sortedWith(
            compareByDescending<CombinedForecastItem> { it.totalForecastNextYearQty }
                .thenBy { it.itemName.lowercase() }
        )

        return MultiClinicForecastReport(
            targetYear = targetYear,
            bufferPercent = cleanBuffer,
            clinicSections = sections,
            combinedItems = combined,
        )
    }
}

