package com.nursestore.inventory

import com.google.firebase.Timestamp
import java.time.LocalDate
import java.time.format.DateTimeParseException

object Categories {
    val all = listOf("Consumables", "PPE", "IV Fluids", "Dressing", "Equipment")
}

object TxType {
    const val IN = "IN"
    const val OUT = "OUT"
}

/** Firestore collection: inventory_items. Document ID = sanitised itemCode. */
data class InventoryItem(
    val id: String = "",
    val itemCode: String = "",
    val name: String = "",
    val category: String = "Consumables",
    val unitOfMeasure: String = "Pieces",
    val currentStock: Int = 0,
    val reorderLevel: Int = 0,
    val batchNumber: String = "",
    val expiryDate: String = "", // YYYY-MM-DD, blank when not applicable
    val lastUpdated: Timestamp? = null,
)

/** Firestore collection: stock_transactions. Append-only audit trail. */
data class StockTransaction(
    val id: String = "",
    val itemId: String = "",
    val itemCode: String = "",
    val itemName: String = "",
    val type: String = TxType.OUT,
    val quantity: Int = 0,
    val staffName: String = "",
    val wardOrSupplier: String = "",
    val timestamp: Timestamp? = null,
    val notes: String = "",
)

enum class ExpiryState { NONE, OK, SOON, EXPIRED }

fun InventoryItem.isLowStock(): Boolean = currentStock <= reorderLevel

fun InventoryItem.expiryState(today: LocalDate = LocalDate.now(), soonDays: Long = 30): ExpiryState {
    if (expiryDate.isBlank()) return ExpiryState.NONE
    val date = try {
        LocalDate.parse(expiryDate)
    } catch (e: DateTimeParseException) {
        return ExpiryState.NONE
    }
    return when {
        date.isBefore(today) -> ExpiryState.EXPIRED
        !date.isAfter(today.plusDays(soonDays)) -> ExpiryState.SOON
        else -> ExpiryState.OK
    }
}

/** Firestore document IDs cannot contain '/'. */
fun docIdFor(code: String): String = code.trim().replace("/", "_")

/**
 * A scanned value may be a plain EAN/UPC/SKU or a GS1 DataMatrix string ("01" + 14-digit GTIN + ...).
 * Returns the codes worth trying, most specific first.
 */
fun candidateCodes(raw: String): List<String> {
    val code = raw.trim()
    val out = linkedSetOf(code)
    if (code.length >= 16 && code.startsWith("01") && code.substring(2, 16).all(Char::isDigit)) {
        val gtin14 = code.substring(2, 16)
        out += gtin14
        out += gtin14.removePrefix("0") // EAN-13 inside a GTIN-14
        out += gtin14.removePrefix("00") // UPC-A / 12-digit
    }
    return out.toList()
}
