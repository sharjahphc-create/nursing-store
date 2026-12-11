package com.nursestore.inventory

import java.time.DateTimeException
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class RowError(val line: Int, val message: String)

data class ImportPreview(
    val fileName: String = "",
    val valid: List<InventoryItem> = emptyList(),
    val errors: List<RowError> = emptyList(),
    val totalRows: Int = 0,
    val fatal: String? = null,
    val datesFormattedCount: Int = 0,
    val emptyStockCount: Int = 0,
)

object CsvHelper {
    const val INVENTORY_HEADER =
        "itemCode,barcode,name,category,unitOfMeasure,currentStock,reorderLevel,batchNumber,expiryDate,discontinued"
    private const val TRANSACTION_HEADER =
        "timestamp,type,itemCode,itemName,quantity,staffName,wardOrSupplier,notes"
    private const val BOM = "\uFEFF" // lets Excel detect UTF-8

    private const val MAX_STOCK = 10_000_000

    private val BLANK_PLACEHOLDERS = setOf("-", "--", "—", "n/a", "na", "none", "null", "nil")

    private val MONTH_NAMES = mapOf(
        "jan" to 1, "january" to 1,
        "feb" to 2, "february" to 2,
        "mar" to 3, "march" to 3,
        "apr" to 4, "april" to 4,
        "may" to 5,
        "jun" to 6, "june" to 6,
        "jul" to 7, "july" to 7,
        "aug" to 8, "august" to 8,
        "sep" to 9, "sept" to 9, "september" to 9,
        "oct" to 10, "october" to 10,
        "nov" to 11, "november" to 11,
        "dec" to 12, "december" to 12,
    )

    private fun stamp(): String = LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE)
    fun inventoryFileName() = "nursing_inventory_${stamp()}.csv"
    fun transactionsFileName() = "nursing_transactions_${stamp()}.csv"
    const val TEMPLATE_FILE_NAME = "nursing_inventory_template.csv"
    fun auditFileName() = "nursing_inventory_audit_${stamp()}.csv"

    // ---- Writing -------------------------------------------------------------

    private fun esc(v: String): String =
        if (v.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"${v.replace("\"", "\"\"")}\"" else v

    private fun line(vararg cells: Any): String = cells.joinToString(",") { esc(it.toString()) }

    fun inventoryCsv(items: List<InventoryItem>): String = buildString {
        append(BOM).append(INVENTORY_HEADER).append("\r\n")
        items.sortedBy { it.name.lowercase() }.forEach {
            append(
                line(
                    it.itemCode, it.barcode, it.name, it.category, it.unitOfMeasure, it.currentStock,
                    it.reorderLevel, it.batchNumber, it.expiryDate, it.discontinued,
                )
            ).append("\r\n")
        }
    }

    fun transactionsCsv(list: List<StockTransaction>): String {
        val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
        return buildString {
            append(BOM).append(TRANSACTION_HEADER).append("\r\n")
            list.forEach {
                val ts = it.timestamp?.toDate()?.toInstant()?.atZone(ZoneId.systemDefault())?.format(fmt) ?: ""
                append(
                    line(
                        ts, it.type, it.itemCode, it.itemName, it.quantity, it.staffName,
                        it.wardOrSupplier, it.notes,
                    )
                ).append("\r\n")
            }
        }
    }

    fun auditCsv(list: List<InventoryAuditLog>): String {
        val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
        return buildString {
            append(BOM).append("timestamp,operation,itemCode,itemName,stockBefore,stockAfter,quantityChanged,actorFirebaseUid,staffName,staffUserId,reason,batchMovements\r\n")
            list.sortedByDescending { it.timestamp?.toDate()?.time ?: 0L }.forEach { audit ->
                val ts = audit.timestamp?.toDate()?.toInstant()?.atZone(ZoneId.systemDefault())?.format(fmt) ?: ""
                val batches = audit.batchMovements.joinToString("; ") { movement ->
                    val name = movement["batchNumberAfter"]?.toString().orEmpty()
                        .ifBlank { movement["batchNumber"]?.toString().orEmpty() }
                        .ifBlank { movement["batchId"]?.toString().orEmpty() }
                    val before = movement["quantityBefore"]?.toString().orEmpty()
                    val after = movement["quantityAfter"]?.toString().orEmpty()
                    val expiryBefore = movement["expiryDateBefore"]?.toString().orEmpty()
                    val expiryAfter = movement["expiryDateAfter"]?.toString().orEmpty()
                    val expiry = if (expiryBefore != expiryAfter && (expiryBefore.isNotBlank() || expiryAfter.isNotBlank())) {
                        " expiry $expiryBefore->$expiryAfter"
                    } else ""
                    "$name ($before -> $after)$expiry"
                }
                append(line(
                    ts, audit.operation, audit.itemCode, audit.itemName,
                    audit.itemStockBefore, audit.itemStockAfter, audit.quantityChanged,
                    audit.actorFirebaseUid, audit.staffName, audit.staffUserId,
                    audit.reason, batches,
                )).append("\r\n")
            }
        }
    }

    fun template(): String = buildString {
        append(BOM).append(INVENTORY_HEADER).append("\r\n")
        append("CS-IV-001,8901234500012,20G IV Cannula,Consumables,Pieces,240,100,CN2406A,2028-02-29,false\r\n")
        append("CS-PPE-002,8901234500029,\"Nitrile Gloves, Medium\",PPE,Boxes,18,20,GL-8841,2028-10-31,false\r\n")
        append("CS-EQP-005,8901234500050,Digital Thermometer,Equipment,Pieces,6,2,,,false\r\n")
    }

    // ---- Reading -------------------------------------------------------------

    /** RFC 4180 style parser: quoted fields, escaped quotes, embedded commas/newlines, CRLF, BOM. */
    internal fun parseRows(text: String): List<List<String>> {
        val s = text.removePrefix(BOM)
        val firstLine = s.lineSequence().firstOrNull().orEmpty()
        val delimiter = when {
            firstLine.count { it == ';' } > firstLine.count { it == ',' } -> ';'
            firstLine.count { it == '\t' } > firstLine.count { it == ',' } -> '\t'
            else -> ','
        }
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val cell = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < s.length && s[i + 1] == '"') {
                        cell.append('"')
                        i++
                    } else {
                        inQuotes = false
                    }
                } else {
                    cell.append(c)
                }
            } else when (c) {
                '"' -> inQuotes = true
                delimiter -> {
                    row.add(cell.toString())
                    cell.setLength(0)
                }
                '\r' -> Unit
                '\n' -> {
                    row.add(cell.toString())
                    cell.setLength(0)
                    rows.add(row)
                    row = mutableListOf()
                }
                else -> cell.append(c)
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) {
            row.add(cell.toString())
            rows.add(row)
        }
        return rows
    }

    private fun normalizeHeader(raw: String): String =
        raw.removePrefix(BOM).trim().lowercase().replace(Regex("[\\s_\\-]+"), "")

    /** Never throws: malformed rows are reported in [ImportPreview.errors] and skipped. */
    fun parseInventory(text: String, fileName: String): ImportPreview {
        val rows = try {
            parseRows(text)
        } catch (_: Exception) {
            return ImportPreview(fileName = fileName, fatal = "This file could not be read as CSV.")
        }
        if (rows.isEmpty()) return ImportPreview(fileName = fileName, fatal = "The file is empty.")

        val index = rows[0].withIndex().associate { (i, h) -> normalizeHeader(h) to i }

        fun colIndex(vararg aliases: String): Int? = aliases.firstNotNullOfOrNull { index[it] }

        val explicitCodeIdx = colIndex("itemcode", "centralstorecode", "storecode", "code", "sku", "itemid")
        val explicitBarcodeIdx = colIndex("barcode", "productbarcode", "ean", "upc", "gtin")
        // Backward compatibility: if a legacy CSV has only a barcode column and no itemCode column, use it as itemCode.
        val codeIdx = explicitCodeIdx ?: explicitBarcodeIdx
        val barcodeIdx = if (explicitCodeIdx != null) explicitBarcodeIdx else null
        val nameIdx = colIndex("name", "itemname", "product", "productname", "description", "item")
        val categoryIdx = colIndex("category", "cat", "type", "group")
        val unitIdx = colIndex("unitofmeasure", "unit", "uom", "units", "measure")
        val stockIdx = colIndex("currentstock", "stock", "qty", "quantity", "onhand", "balance", "count")
        val reorderIdx = colIndex("reorderlevel", "reorder", "minstock", "minimumstock", "minlevel")
        val batchIdx = colIndex("batchnumber", "batch", "batchno", "lot", "lotnumber", "lotno")
        val expiryIdx = colIndex("expirydate", "expiry", "exp", "expdate", "expiration", "expirationdate", "validuntil")
        val discontinuedIdx = colIndex("discontinued", "inactive", "archived")

        val missing = buildList {
            if (codeIdx == null) add("itemCode")
            if (nameIdx == null) add("name")
        }
        if (missing.isNotEmpty()) {
            return ImportPreview(
                fileName = fileName,
                fatal = "Missing required column(s): ${missing.joinToString()}. Use the sample template for the exact format.",
            )
        }

        fun cell(r: List<String>, idx: Int?): String = idx?.let { r.getOrNull(it) }?.trim().orEmpty()

        val dataRows = rows.drop(1)
        val preferDayFirst = detectColumnPrefersDayFirst(
            dataRows.map { cell(it, expiryIdx) }
        )

        val valid = LinkedHashMap<String, InventoryItem>()
        val firstSeen = HashMap<String, Int>()
        val firstSeenBarcode = HashMap<String, Int>()
        val errors = mutableListOf<RowError>()
        var counted = 0
        var datesFormatted = 0
        var emptyStockDefaults = 0

        dataRows.forEachIndexed { i, r ->
            val lineNo = i + 2
            if (r.all { it.isBlank() }) return@forEachIndexed
            counted++

            val code = cell(r, codeIdx).take(128)
            val rawBarcode = cell(r, barcodeIdx)
            val barcode = if (isBlankValue(rawBarcode)) "" else rawBarcode.take(128)
            val barcodeKey = barcode.lowercase()
            val name = cell(r, nameIdx).take(200)
            val stockRaw = cell(r, stockIdx)
            val stockWasBlank = isBlankValue(stockRaw)
            val stock = parseWholeNumber(stockRaw)

            val reorderRaw = cell(r, reorderIdx)
            val reorder = parseWholeNumber(reorderRaw)

            val expiryRaw = cell(r, expiryIdx)
            val expiryParsed = parseExpiryDate(expiryRaw, preferDayFirst)
            val discontinuedRaw = cell(r, discontinuedIdx).lowercase()
            val discontinued = discontinuedRaw in setOf("true", "yes", "y", "1", "discontinued", "inactive")

            val docId = docIdFor(code)

            val problem = when {
                code.isEmpty() -> "itemCode is empty"
                name.isEmpty() -> "name is empty"
                stock == null || stock < 0 || stock > MAX_STOCK ->
                    "currentStock '$stockRaw' must be a whole number (0 or more)"
                reorder == null || reorder < 0 || reorder > MAX_STOCK ->
                    "reorderLevel '$reorderRaw' must be a whole number (0 or more)"
                !expiryParsed.valid ->
                    "expiryDate '$expiryRaw' could not be recognized as a valid date"
                docId in firstSeen ->
                    "duplicate of itemCode on row ${firstSeen[docId]}"
                barcodeKey.isNotEmpty() && barcodeKey in firstSeenBarcode ->
                    "duplicate barcode '$barcode' already used on row ${firstSeenBarcode[barcodeKey]}"
                else -> null
            }

            if (problem != null) {
                errors += RowError(lineNo, problem)
            } else {
                firstSeen[docId] = lineNo
                if (barcodeKey.isNotEmpty()) firstSeenBarcode[barcodeKey] = lineNo
                if (stockWasBlank) emptyStockDefaults++
                if (expiryParsed.reformatted) datesFormatted++

                valid[docId] = InventoryItem(
                    id = docId,
                    itemCode = code,
                    barcode = barcode,
                    name = name,
                    category = cell(r, categoryIdx).ifEmpty { "Consumables" }.take(80),
                    unitOfMeasure = cell(r, unitIdx).ifEmpty { "Pieces" }.take(40),
                    currentStock = stock!!,
                    reorderLevel = reorder!!,
                    batchNumber = cell(r, batchIdx).take(80),
                    expiryDate = expiryParsed.isoDate.take(20),
                    discontinued = discontinued,
                )
            }
        }
        return ImportPreview(
            fileName = fileName,
            valid = valid.values.toList(),
            errors = errors,
            totalRows = counted,
            datesFormattedCount = datesFormatted,
            emptyStockCount = emptyStockDefaults,
        )
    }

    private fun isBlankValue(raw: String): Boolean {
        val cleaned = raw.trim()
        return cleaned.isEmpty() || cleaned.lowercase() in BLANK_PLACEHOLDERS
    }

    /** Parses empty/placeholder cells as 0, handles Excel commas ("1,200") and ".0" decimals ("15.0"). */
    internal fun parseWholeNumber(raw: String): Int? {
        if (isBlankValue(raw)) return 0
        val cleaned = raw.trim().replace(",", "").replace(" ", "")
        cleaned.toIntOrNull()?.let { return it }
        val decimal = cleaned.toDoubleOrNull() ?: return null
        if (!decimal.isFinite()) return null
        val rounded = kotlin.math.truncate(decimal)
        if (decimal != rounded) return null
        if (rounded < Int.MIN_VALUE || rounded > Int.MAX_VALUE) return null
        return rounded.toInt()
    }

    // ---- Smart Expiry Date Analyzer ------------------------------------------

    internal data class ExpiryParseResult(
        val isoDate: String,
        val valid: Boolean,
        val reformatted: Boolean = false,
    )

    /**
     * Scans the entire expiry column first to infer whether ambiguous numeric dates like
     * 04/06/2028 use day-first (DD/MM/YYYY) or month-first (MM/DD/YYYY).
     */
    internal fun detectColumnPrefersDayFirst(rawValues: List<String>): Boolean {
        var dmyEvidence = 0
        var mdyEvidence = 0
        val threePartRegex = Regex("^(\\d{1,2})[-/.\\s](\\d{1,2})[-/.\\s](\\d{2,4})$")
        rawValues.forEach { raw ->
            val cleaned = stripTimeSuffix(raw.trim())
            val match = threePartRegex.matchEntire(cleaned) ?: return@forEach
            val a = match.groupValues[1].toIntOrNull() ?: return@forEach
            val b = match.groupValues[2].toIntOrNull() ?: return@forEach
            if (a in 13..31 && b in 1..12) dmyEvidence++
            else if (b in 13..31 && a in 1..12) mdyEvidence++
        }
        return dmyEvidence >= mdyEvidence
    }

    /**
     * Analyzes and arranges Excel / medical supply expiry dates into canonical ISO YYYY-MM-DD.
     * Supports:
     * - YYYY-MM-DD and swapped YYYY-DD-MM (e.g. 2028-20-12 -> 2028-12-20)
     * - DD-MM-YYYY / DD/MM/YYYY / DD.MM.YYYY (e.g. 20-12-2028 -> 2028-12-20)
     * - MM/DD/YYYY / MM-DD-YYYY (e.g. 12/20/2028 -> 2028-12-20)
     * - 2-digit years (e.g. 20-12-28, 12/20/28)
     * - Named months (e.g. 20-Dec-2028, Dec 20, 2028, 2028-Dec-20, Dec-2028, Dec 28)
     * - Month/Year only (e.g. 12/2028, 2028-12, 12/28 -> last day of month)
     * - Compact 8-digit dates (e.g. 20281220, 20282012, 20122028)
     * - Excel serial date numbers (e.g. 47107 -> 2028-12-20)
     * - Trailing timestamps (e.g. 2028-12-20 00:00:00, 20/12/2028 12:00:00 AM)
     */
    internal fun parseExpiryDate(raw: String, preferDayFirst: Boolean = true): ExpiryParseResult {
        val original = raw.trim()
        if (isBlankValue(original)) return ExpiryParseResult("", valid = true, reformatted = false)

        val cleaned = stripTimeSuffix(original)
        val parsedDate: LocalDate? =
            parseExcelSerialDate(cleaned)
                ?: parseCompactEightDigit(cleaned, preferDayFirst)
                ?: parseNamedMonthDate(cleaned)
                ?: parseNumericThreePart(cleaned, preferDayFirst)
                ?: parseMonthYearOnly(cleaned)

        if (parsedDate == null || parsedDate.year !in 1900..2199) {
            return ExpiryParseResult("", valid = false)
        }
        val iso = parsedDate.toString() // always YYYY-MM-DD
        return ExpiryParseResult(isoDate = iso, valid = true, reformatted = iso != original)
    }

    private fun stripTimeSuffix(s: String): String {
        val withoutIsoTime = s.replace(Regex("[T\\s]+\\d{1,2}:\\d{2}(:\\d{2})?(\\.\\d+)?(\\s*[APap][Mm])?(Z|[+-]\\d{2}:?\\d{2})?$"), "")
        return withoutIsoTime.trim()
    }

    private fun parseExcelSerialDate(s: String): LocalDate? {
        if (!s.matches(Regex("^\\d{5}(\\.0+)?$"))) return null
        val serial = s.substringBefore('.').toLongOrNull() ?: return null
        // Excel serial range for years 2000..2099 (36526..73050)
        if (serial !in 36526L..73050L) return null
        return LocalDate.of(1899, 12, 30).plusDays(serial)
    }

    private fun parseCompactEightDigit(s: String, preferDayFirst: Boolean): LocalDate? {
        if (!s.matches(Regex("^\\d{8}$"))) return null
        val firstFour = s.substring(0, 4).toInt()
        val lastFour = s.substring(4, 8).toInt()
        if (firstFour in 1900..2199) {
            val a = s.substring(4, 6).toInt()
            val b = s.substring(6, 8).toInt()
            return resolveYearFirst(firstFour, a, b)
        }
        if (lastFour in 1900..2199) {
            val a = s.substring(0, 2).toInt()
            val b = s.substring(2, 4).toInt()
            return resolveYearLast(a, b, lastFour, preferDayFirst)
        }
        return null
    }

    private fun parseNumericThreePart(s: String, preferDayFirst: Boolean): LocalDate? {
        val match = Regex("^(\\d{1,4})[-/.\\s]+(\\d{1,2})[-/.\\s]+(\\d{1,4})$").matchEntire(s) ?: return null
        val t1 = match.groupValues[1]
        val t2 = match.groupValues[2]
        val t3 = match.groupValues[3]
        val p1 = t1.toIntOrNull() ?: return null
        val p2 = t2.toIntOrNull() ?: return null
        val p3 = t3.toIntOrNull() ?: return null

        return when {
            // 4-digit year first: YYYY-MM-DD or swapped YYYY-DD-MM (e.g. 2028-20-12)
            t1.length == 4 -> resolveYearFirst(p1, p2, p3)
            // 4-digit year last: DD-MM-YYYY or MM/DD/YYYY (e.g. 20-12-2028 or 12/20/2028)
            t3.length == 4 -> resolveYearLast(p1, p2, p3, preferDayFirst)
            // 2-digit year where first part cannot be a day (> 31): YY-MM-DD / YY-DD-MM
            p1 > 31 && t1.length == 2 -> resolveYearFirst(expandTwoDigitYear(p1), p2, p3)
            // 2-digit year last (e.g. 20-12-28 or 12/20/28)
            t3.length == 2 -> resolveYearLast(p1, p2, expandTwoDigitYear(p3), preferDayFirst)
            else -> null
        }
    }

    private fun parseMonthYearOnly(s: String): LocalDate? {
        val match = Regex("^(\\d{1,4})[-/.\\s]+(\\d{1,4})$").matchEntire(s) ?: return null
        val t1 = match.groupValues[1]
        val t2 = match.groupValues[2]
        val p1 = t1.toIntOrNull() ?: return null
        val p2 = t2.toIntOrNull() ?: return null

        val ym: YearMonth? = when {
            t1.length == 4 && p2 in 1..12 -> safeYearMonth(p1, p2)
            t2.length == 4 && p1 in 1..12 -> safeYearMonth(p2, p1)
            t1.length in 1..2 && t2.length == 2 && p1 in 1..12 -> safeYearMonth(expandTwoDigitYear(p2), p1)
            else -> null
        }
        return ym?.atEndOfMonth()
    }

    private fun parseNamedMonthDate(s: String): LocalDate? {
        val tokens = s.replace(",", " ")
            .split(Regex("[-/.\\s]+"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (tokens.size !in 2..3) return null

        val monthIdx = tokens.indexOfFirst { it.lowercase() in MONTH_NAMES }
        if (monthIdx < 0) return null
        val month = MONTH_NAMES[tokens[monthIdx].lowercase()] ?: return null

        val others = tokens.filterIndexed { idx, _ -> idx != monthIdx }
        if (others.any { !it.all(Char::isDigit) }) return null

        if (others.size == 1) {
            val yToken = others[0]
            val year = when (yToken.length) {
                4 -> yToken.toInt()
                2 -> expandTwoDigitYear(yToken.toInt())
                else -> return null
            }
            return safeYearMonth(year, month)?.atEndOfMonth()
        }

        val aToken = others[0]
        val bToken = others[1]
        val a = aToken.toIntOrNull() ?: return null
        val b = bToken.toIntOrNull() ?: return null

        return when {
            aToken.length == 4 -> safeDate(a, month, b) // 2028-Dec-20
            bToken.length == 4 -> safeDate(b, month, a) // 20-Dec-2028 or Dec 20, 2028
            a > 31 && aToken.length == 2 -> safeDate(expandTwoDigitYear(a), month, b)
            bToken.length == 2 -> safeDate(expandTwoDigitYear(b), month, a) // 20-Dec-28 or Dec 20, 28
            else -> null
        }
    }

    private fun resolveYearFirst(year: Int, second: Int, third: Int): LocalDate? {
        if (second in 1..12 && third in 1..31) {
            safeDate(year, second, third)?.let { return it }
        }
        // Automatically rearrange swapped YYYY-DD-MM (e.g. 2028-20-12 -> 2028-12-20)
        if (second in 13..31 && third in 1..12) {
            safeDate(year, third, second)?.let { return it }
        }
        return null
    }

    private fun resolveYearLast(first: Int, second: Int, year: Int, preferDayFirst: Boolean): LocalDate? {
        if (first in 13..31 && second in 1..12) {
            return safeDate(year, second, first) // definitely DD-MM-YYYY
        }
        if (second in 13..31 && first in 1..12) {
            return safeDate(year, first, second) // definitely MM-DD-YYYY
        }
        if (first in 1..12 && second in 1..12) {
            return if (preferDayFirst) {
                safeDate(year, second, first) ?: safeDate(year, first, second)
            } else {
                safeDate(year, first, second) ?: safeDate(year, second, first)
            }
        }
        return null
    }

    private fun expandTwoDigitYear(yy: Int): Int = 2000 + yy

    private fun safeDate(year: Int, month: Int, day: Int): LocalDate? =
        try {
            LocalDate.of(year, month, day)
        } catch (_: DateTimeException) {
            null
        }

    private fun safeYearMonth(year: Int, month: Int): YearMonth? =
        try {
            YearMonth.of(year, month)
        } catch (_: DateTimeException) {
            null
        }
}
