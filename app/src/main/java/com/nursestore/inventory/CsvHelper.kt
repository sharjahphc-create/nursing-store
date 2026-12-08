package com.nursestore.inventory

import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

data class RowError(val line: Int, val message: String)

data class ImportPreview(
    val fileName: String = "",
    val valid: List<InventoryItem> = emptyList(),
    val errors: List<RowError> = emptyList(),
    val totalRows: Int = 0,
    val fatal: String? = null,
)

object CsvHelper {
    const val INVENTORY_HEADER =
        "itemCode,name,category,unitOfMeasure,currentStock,reorderLevel,batchNumber,expiryDate"
    private const val TRANSACTION_HEADER =
        "timestamp,type,itemCode,itemName,quantity,staffName,wardOrSupplier,notes"
    private const val BOM = "\uFEFF" // lets Excel detect UTF-8

    private fun stamp(): String = LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE)
    fun inventoryFileName() = "nursing_inventory_${stamp()}.csv"
    fun transactionsFileName() = "nursing_transactions_${stamp()}.csv"
    const val TEMPLATE_FILE_NAME = "nursing_inventory_template.csv"

    // ---- Writing -------------------------------------------------------------

    private fun esc(v: String): String =
        if (v.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"${v.replace("\"", "\"\"")}\"" else v

    private fun line(vararg cells: Any): String = cells.joinToString(",") { esc(it.toString()) }

    fun inventoryCsv(items: List<InventoryItem>): String = buildString {
        append(BOM).append(INVENTORY_HEADER).append("\r\n")
        items.sortedBy { it.name.lowercase() }.forEach {
            append(line(it.itemCode, it.name, it.category, it.unitOfMeasure, it.currentStock,
                it.reorderLevel, it.batchNumber, it.expiryDate)).append("\r\n")
        }
    }

    fun transactionsCsv(list: List<StockTransaction>): String {
        val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
        return buildString {
            append(BOM).append(TRANSACTION_HEADER).append("\r\n")
            list.forEach {
                val ts = it.timestamp?.toDate()?.toInstant()?.atZone(ZoneId.systemDefault())?.format(fmt) ?: ""
                append(line(ts, it.type, it.itemCode, it.itemName, it.quantity, it.staffName,
                    it.wardOrSupplier, it.notes)).append("\r\n")
            }
        }
    }

    fun template(): String = buildString {
        append(BOM).append(INVENTORY_HEADER).append("\r\n")
        append("8901234500012,20G IV Cannula,Consumables,Pieces,240,100,CN2406A,2028-02-29\r\n")
        append("8901234500029,\"Nitrile Gloves, Medium\",PPE,Boxes,18,20,GL-8841,2028-10-31\r\n")
        append("8901234500050,Digital Thermometer,Equipment,Pieces,6,2,,\r\n")
    }

    // ---- Reading -------------------------------------------------------------

    /** RFC 4180 style parser: quoted fields, escaped quotes, embedded commas/newlines, CRLF, BOM. */
    internal fun parseRows(text: String): List<List<String>> {
        val s = text.removePrefix(BOM)
        val firstLine = s.lineSequence().firstOrNull().orEmpty()
        val delimiter = if (firstLine.count { it == ';' } > firstLine.count { it == ',' }) ';' else ','
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val cell = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < s.length && s[i + 1] == '"') { cell.append('"'); i++ } else inQuotes = false
                } else cell.append(c)
            } else when (c) {
                '"' -> inQuotes = true
                delimiter -> { row.add(cell.toString()); cell.setLength(0) }
                '\r' -> Unit
                '\n' -> { row.add(cell.toString()); cell.setLength(0); rows.add(row); row = mutableListOf() }
                else -> cell.append(c)
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) { row.add(cell.toString()); rows.add(row) }
        return rows
    }

    /** Never throws: malformed rows are reported in [ImportPreview.errors] and skipped. */
    fun parseInventory(text: String, fileName: String): ImportPreview {
        val rows = try { parseRows(text) } catch (e: Exception) {
            return ImportPreview(fileName = fileName, fatal = "This file could not be read as CSV.")
        }
        if (rows.isEmpty()) return ImportPreview(fileName = fileName, fatal = "The file is empty.")

        val header = rows[0].map { it.trim().lowercase() }
        val index = header.withIndex().associate { (i, h) -> h to i }
        val missing = listOf("itemcode", "name", "currentstock").filter { it !in index }
        if (missing.isNotEmpty()) {
            return ImportPreview(fileName = fileName,
                fatal = "Missing required column(s): ${missing.joinToString()}. Use the sample template for the exact format.")
        }

        fun cell(r: List<String>, col: String) = index[col]?.let { r.getOrNull(it) }?.trim().orEmpty()

        val valid = LinkedHashMap<String, InventoryItem>()
        val firstSeen = HashMap<String, Int>()
        val errors = mutableListOf<RowError>()
        var counted = 0

        rows.drop(1).forEachIndexed { i, r ->
            val lineNo = i + 2
            if (r.all { it.isBlank() }) return@forEachIndexed
            counted++
            val code = cell(r, "itemcode")
            val name = cell(r, "name")
            val stock = cell(r, "currentstock").toIntOrNull()
            val reorderRaw = cell(r, "reorderlevel")
            val reorder = if (reorderRaw.isEmpty()) 0 else reorderRaw.toIntOrNull()
            val expiry = cell(r, "expirydate")

            val problem = when {
                code.isEmpty() -> "itemCode is empty"
                name.isEmpty() -> "name is empty"
                stock == null || stock < 0 -> "currentStock must be a whole number, 0 or more"
                reorder == null || reorder < 0 -> "reorderLevel must be a whole number, 0 or more"
                expiry.isNotEmpty() && !isIsoDate(expiry) -> "expiryDate must be YYYY-MM-DD"
                docIdFor(code) in firstSeen -> "duplicate of itemCode on row ${firstSeen[docIdFor(code)]}"
                else -> null
            }
            if (problem != null) {
                errors += RowError(lineNo, problem)
            } else {
                firstSeen[docIdFor(code)] = lineNo
                valid[docIdFor(code)] = InventoryItem(
                    id = docIdFor(code),
                    itemCode = code,
                    name = name,
                    category = cell(r, "category").ifEmpty { "Consumables" },
                    unitOfMeasure = cell(r, "unitofmeasure").ifEmpty { "Pieces" },
                    currentStock = stock!!,
                    reorderLevel = reorder!!,
                    batchNumber = cell(r, "batchnumber"),
                    expiryDate = expiry,
                )
            }
        }
        return ImportPreview(fileName, valid.values.toList(), errors, counted)
    }

    private fun isIsoDate(v: String): Boolean = try { LocalDate.parse(v); true } catch (e: DateTimeParseException) { false }
}
