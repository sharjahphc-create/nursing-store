package com.nursestore.inventory

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp
import java.security.MessageDigest
import java.time.LocalDate
import java.time.format.DateTimeParseException

object Categories {
    val all = listOf("Consumables", "PPE", "IV Fluids", "Dressing", "Equipment")
}

object TxType {
    const val IN = "IN"
    const val OUT = "OUT"
    const val DISPOSED = "DISPOSED"
}

object DisposalReasons {
    val all = listOf(
        "Biohazard bin",
        "Pharmacy return",
        "Destroyed",
        "Quarantine hold",
    )
}

object UserRole {
    const val ADMIN = "ADMIN"
    const val STAFF = "STAFF"
}

object InviteStatus {
    const val PENDING = "PENDING"
    const val ACCEPTED = "ACCEPTED"
}

object AlertType {
    const val CLINIC_DELETED = "CLINIC_DELETED"
}

/** Firestore collection: clinic_alerts/{alertId}. Deletion notifications delivered to clinic members. */
@Keep
@IgnoreExtraProperties
data class ClinicAlert(
    @DocumentId val id: String = "",
    val type: String = AlertType.CLINIC_DELETED,
    val clinicId: String = "",
    val clinicName: String = "",
    val actorUid: String = "",
    val actorName: String = "",
    val actorEmail: String = "",
    val itemCount: Int = 0,
    val recipientUids: List<String> = emptyList(),
    val dismissedByUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
) {
    val actorDisplay: String
        get() = when {
            actorName.isNotBlank() && actorEmail.isNotBlank() && !actorName.equals(actorEmail, ignoreCase = true) ->
                "$actorName ($actorEmail)"
            actorName.isNotBlank() -> actorName
            actorEmail.isNotBlank() -> actorEmail
            else -> "Clinic Admin"
        }
}

/** Firestore collection: clinics/{clinicId}. Isolated clinic workspace. */
@Keep
@IgnoreExtraProperties
data class Clinic(
    @DocumentId val id: String = "",
    val name: String = "",
    val joinCode: String = "",
    val ownerUid: String = "",
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
)

/** Firestore collection: clinic_invites/{inviteCode}. Personal user invite for a specific clinic. */
@Keep
@IgnoreExtraProperties
data class ClinicInvite(
    @DocumentId val id: String = "",
    val inviteCode: String = "",
    val clinicId: String = "",
    val clinicName: String = "",
    val storeUserId: String = "",
    val staffName: String = "",
    val role: String = UserRole.STAFF,
    val ownerUid: String = "",
    val status: String = InviteStatus.PENDING,
    val acceptedByUid: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
)

/** Firestore subcollection: clinics/{clinicId}/supply_departments. Supplying stores and reorder contacts. */
@Keep
@IgnoreExtraProperties
data class SupplyDepartment(
    @DocumentId val id: String = "",
    val name: String = "",
    val normalizedKey: String = "",
    val responsiblePerson: String = "",
    val contactNumber: String = "",
    val email: String = "",
    val clinicId: String = "",
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
)

/** Firestore subcollection: clinics/{clinicId}/inventory_items. Document ID = sanitised itemCode. */
@Keep
@IgnoreExtraProperties
data class InventoryItem(
    @DocumentId val id: String = "",
    val itemCode: String = "",
    val barcode: String = "",
    val name: String = "",
    val brand: String = "",
    val description: String = "",
    val packageSize: String = "",
    val category: String = "Consumables",
    val unitOfMeasure: String = "Pieces",
    val currentStock: Int = 0,
    /** Incremented atomically with every stock/batch movement to detect stale batch snapshots. */
    val batchRevision: Long = 0L,
    val lastStockOperationId: String = "",
    val reorderLevel: Int = 0,
    val maxQuantity: Int = 0,
    val batchNumber: String = "",
    val mfgDate: String = "", // YYYY-MM-DD, blank when not applicable
    val expiryDate: String = "", // YYYY-MM-DD, blank when not applicable
    val supplyDepartmentId: String = "",
    val supplyDepartmentName: String = "",
    val discontinued: Boolean = false,
    val clinicId: String = "",
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val lastUpdated: Timestamp? = null,
)

/** Firestore subcollection: clinics/{clinicId}/inventory_batches. Tracks batch-level MFG, EXP, Best Before, and FEFO stock. */
@Keep
@IgnoreExtraProperties
data class InventoryBatch(
    @DocumentId val id: String = "",
    val itemId: String = "",
    val itemCode: String = "",
    val batchNumber: String = "",
    val mfgDate: String = "",
    val expiryDate: String = "",
    val bestBeforeDate: String = "",
    val quantity: Int = 0,
    val dateReceived: String = "",
    val clinicId: String = "",
    val memberUids: List<String> = emptyList(),
    val lastOperationId: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val lastUpdated: Timestamp? = null,
) {
    /** Effective date used for FEFO ordering and expiry checks (EXP takes priority over Best Before). */
    val effectiveExpiryDate: String
        get() = expiryDate.ifBlank { bestBeforeDate }
}

/** Firestore subcollection: clinics/{clinicId}/stock_transactions. Append-only audit trail. */
@Keep
@IgnoreExtraProperties
data class StockTransaction(
    @DocumentId val id: String = "",
    val itemId: String = "",
    val itemCode: String = "",
    val itemName: String = "",
    val type: String = TxType.OUT,
    val auditOperationId: String = "",
    val quantity: Int = 0,
    val staffName: String = "",
    val staffUserId: String = "",
    val staffRole: String = "",
    val wardOrSupplier: String = "",
    val clinicId: String = "",
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val timestamp: Timestamp? = null,
    val notes: String = "",
)

/** Firestore subcollection: clinics/{clinicId}/inventory_audit_logs. Append-only detail for inventory and batch changes. */
@Keep
@IgnoreExtraProperties
data class InventoryAuditLog(
    @DocumentId val id: String = "",
    val operationId: String = "",
    val operation: String = "",
    val itemId: String = "",
    val itemCode: String = "",
    val itemName: String = "",
    val batchIds: List<String> = emptyList(),
    val batchMovements: List<Map<String, Any>> = emptyList(),
    val itemStockBefore: Int = 0,
    val itemStockAfter: Int = 0,
    val quantityChanged: Int = 0,
    val oldValues: Map<String, Any> = emptyMap(),
    val newValues: Map<String, Any> = emptyMap(),
    val actorFirebaseUid: String = "",
    val staffName: String = "",
    val staffUserId: String = "",
    val staffRole: String = "",
    val reason: String = "",
    val clinicId: String = "",
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val timestamp: Timestamp? = null,
)

/** Firestore subcollection: clinics/{clinicId}/store_users. Assigned Admin and Staff users identified by personal PIN. */
@Keep
@IgnoreExtraProperties
data class StoreUser(
    @DocumentId val id: String = "",
    val name: String = "",
    val role: String = UserRole.STAFF,
    val pinHash: String = "",
    val active: Boolean = true,
    val clinicId: String = "",
    val memberUids: List<String> = emptyList(),
    val createdByUid: String = "",
    val inviteCode: String = "",
    val inviteStatus: String = InviteStatus.ACCEPTED,
    val acceptedByUid: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
) {
    val isAdminRole: Boolean get() = role == UserRole.ADMIN
    val isPendingInvite: Boolean get() = inviteStatus == InviteStatus.PENDING && inviteCode.isNotBlank()
}

enum class ExpiryState { NONE, OK, SOON, EXPIRED }

fun InventoryItem.isLowStock(): Boolean = !discontinued && currentStock <= reorderLevel

fun InventoryItem.suggestedRequestQuantity(): Int =
    if (maxQuantity > 0) (maxQuantity - currentStock).coerceAtLeast(0)
    else (reorderLevel - currentStock).coerceAtLeast(0)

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

/** Firestore document IDs matched against ^[a-zA-Z0-9_-]+$. */
fun docIdFor(code: String): String =
    code.trim().replace(Regex("[^a-zA-Z0-9_\\-]"), "_").ifBlank { "item" }.take(128)

/** Normalizes store names so "Store 2", "store2", and " store 2 " resolve to the same store. */
fun normalizeStoreKey(raw: String): String =
    raw.trim().lowercase().replace(Regex("[^a-z0-9]"), "")

/** Deterministic Firestore document ID for a supply store/department. */
fun supplyDepartmentDocId(name: String): String {
    val normalized = normalizeStoreKey(name)
    if (normalized.isNotEmpty()) return normalized.take(128)
    return docIdFor(name)
}

/** Deterministic SHA-256 hex digest for 6-digit user PINs / Staff IDs. */
fun hashPin(pin: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(pin.trim().toByteArray(Charsets.UTF_8))
    return digest.joinToString("") { "%02x".format(it) }
}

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
