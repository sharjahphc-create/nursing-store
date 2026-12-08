package com.nursestore.inventory

import com.google.firebase.Firebase
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.firestore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await
import java.time.LocalDate

class InventoryException(message: String) : Exception(message)

class FirestoreRepository(private val db: FirebaseFirestore = Firebase.firestore) {

    private val itemsRef = db.collection("inventory_items")
    private val txRef = db.collection("stock_transactions")

    // ---- Real-time listeners -------------------------------------------------

    fun observeItems(): Flow<List<InventoryItem>> = callbackFlow {
        val reg = itemsRef.addSnapshotListener { snap, err ->
            if (err != null) {
                close(err)
                return@addSnapshotListener
            }
            val list = snap?.documents.orEmpty().mapNotNull { d ->
                d.toObject(InventoryItem::class.java)?.copy(id = d.id)
            }
            trySend(list)
        }
        awaitClose { reg.remove() }
    }

    fun observeTransactions(limit: Long = 500): Flow<List<StockTransaction>> = callbackFlow {
        val reg = txRef.orderBy("timestamp", Query.Direction.DESCENDING).limit(limit)
            .addSnapshotListener { snap, err ->
                if (err != null) {
                    close(err)
                    return@addSnapshotListener
                }
                val list = snap?.documents.orEmpty().mapNotNull { d ->
                    d.toObject(
                        StockTransaction::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )?.copy(id = d.id)
                }
                trySend(list)
            }
        awaitClose { reg.remove() }
    }

    // ---- Reads ---------------------------------------------------------------

    suspend fun getItem(code: String): InventoryItem? {
        val d = itemsRef.document(docIdFor(code)).get().await()
        return if (d.exists()) d.toObject(InventoryItem::class.java)?.copy(id = d.id) else null
    }

    suspend fun allTransactions(): List<StockTransaction> =
        txRef.orderBy("timestamp", Query.Direction.DESCENDING).get().await().documents.mapNotNull { d ->
            d.toObject(StockTransaction::class.java)?.copy(id = d.id)
        }

    // ---- Writes: items -------------------------------------------------------

    suspend fun createItem(item: InventoryItem): Result<Unit> = guarded {
        val ref = itemsRef.document(docIdFor(item.itemCode))
        db.runTransaction { t ->
            if (t.get(ref).exists()) {
                throw InventoryException("An item with code ${item.itemCode} already exists.")
            }
            t.set(ref, item.toMap())
            Unit
        }.await()
    }

    /** Stock level is deliberately not editable here; it only changes through IN/OUT transactions. */
    suspend fun updateItem(item: InventoryItem): Result<Unit> = guarded {
        itemsRef.document(item.id).update(
            mapOf(
                "name" to item.name,
                "category" to item.category,
                "unitOfMeasure" to item.unitOfMeasure,
                "reorderLevel" to item.reorderLevel,
                "batchNumber" to item.batchNumber,
                "expiryDate" to item.expiryDate,
                "lastUpdated" to FieldValue.serverTimestamp(),
            )
        ).await()
        Unit
    }

    /** Upserts by itemCode using WriteBatch (max 500 ops per batch, so chunked). */
    suspend fun importItems(list: List<InventoryItem>): Result<Int> = guarded {
        list.chunked(400).forEach { chunk ->
            val batch = db.batch()
            chunk.forEach { batch.set(itemsRef.document(docIdFor(it.itemCode)), it.toMap(), SetOptions.merge()) }
            batch.commit().await()
        }
        list.size
    }

    suspend fun seedSamples(): Result<Int> {
        val today = LocalDate.now()
        val samples = listOf(
            InventoryItem(itemCode = "8901234500012", name = "20G IV Cannula", category = "Consumables",
                unitOfMeasure = "Pieces", currentStock = 240, reorderLevel = 100, batchNumber = "CN2406A",
                expiryDate = today.plusMonths(14).toString()),
            InventoryItem(itemCode = "8901234500029", name = "Nitrile Examination Gloves, M", category = "PPE",
                unitOfMeasure = "Boxes", currentStock = 18, reorderLevel = 20, batchNumber = "GL-8841",
                expiryDate = today.plusMonths(22).toString()),
            InventoryItem(itemCode = "8901234500036", name = "0.9% Sodium Chloride 500 ml", category = "IV Fluids",
                unitOfMeasure = "Bottles", currentStock = 64, reorderLevel = 40, batchNumber = "NS5002",
                expiryDate = today.plusMonths(9).toString()),
            InventoryItem(itemCode = "8901234500043", name = "Sterile Gauze Swab 10 x 10 cm", category = "Dressing",
                unitOfMeasure = "Packs", currentStock = 35, reorderLevel = 30, batchNumber = "GZ-1207",
                expiryDate = today.plusDays(20).toString()),
            InventoryItem(itemCode = "8901234500050", name = "Digital Thermometer", category = "Equipment",
                unitOfMeasure = "Pieces", currentStock = 6, reorderLevel = 2),
        )
        return importItems(samples)
    }

    // ---- Writes: stock movement (atomic) -------------------------------------

    /**
     * Reads current stock, validates, updates stock and appends the audit record in ONE Firestore
     * transaction, so concurrent nurses can never oversell stock or push it below zero.
     * Returns the new stock level.
     */
    suspend fun recordTransaction(
        itemId: String,
        type: String,
        quantity: Int,
        staffName: String,
        wardOrSupplier: String,
        notes: String,
        newBatch: String,
    ): Result<Int> = guarded {
        val itemDoc = itemsRef.document(itemId)
        db.runTransaction { t ->
            val snap = t.get(itemDoc)
            if (!snap.exists()) throw InventoryException("This item no longer exists.")
            val current = (snap.getLong("currentStock") ?: 0L).toInt()
            val updated = if (type == TxType.OUT) {
                if (current < quantity) throw InventoryException("Insufficient stock. Only $current on hand.")
                current - quantity
            } else {
                current + quantity
            }
            val changes = mutableMapOf<String, Any>(
                "currentStock" to updated,
                "lastUpdated" to FieldValue.serverTimestamp(),
            )
            if (type == TxType.IN && newBatch.isNotBlank()) changes["batchNumber"] = newBatch
            t.update(itemDoc, changes)

            val log = txRef.document()
            t.set(
                log,
                mapOf(
                    "id" to log.id,
                    "itemId" to itemId,
                    "itemCode" to (snap.getString("itemCode") ?: ""),
                    "itemName" to (snap.getString("name") ?: ""),
                    "type" to type,
                    "quantity" to quantity,
                    "staffName" to staffName,
                    "wardOrSupplier" to wardOrSupplier,
                    "timestamp" to FieldValue.serverTimestamp(),
                    "notes" to notes,
                )
            )
            updated
        }.await()
    }

    // ---- Helpers -------------------------------------------------------------

    private suspend fun <T> guarded(block: suspend () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(friendly(e))
    }

    private fun friendly(e: Throwable): Throwable {
        generateSequence(e) { it.cause }.filterIsInstance<InventoryException>().firstOrNull()?.let { return it }
        val fs = generateSequence(e) { it.cause }.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
        if (fs?.code == FirebaseFirestoreException.Code.UNAVAILABLE) {
            return InventoryException("No connection. Stock changes need a live connection so counts stay accurate.")
        }
        if (fs?.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
            return InventoryException("Permission denied by Firestore security rules.")
        }
        return InventoryException(e.message ?: "Something went wrong. Try again.")
    }

    private fun InventoryItem.toMap(): Map<String, Any> = mapOf(
        "id" to docIdFor(itemCode),
        "itemCode" to itemCode.trim(),
        "name" to name,
        "category" to category,
        "unitOfMeasure" to unitOfMeasure,
        "currentStock" to currentStock,
        "reorderLevel" to reorderLevel,
        "batchNumber" to batchNumber,
        "expiryDate" to expiryDate,
        "lastUpdated" to FieldValue.serverTimestamp(),
    )
}
