package com.nursestore.inventory

import android.app.Application
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class StockFilter { ALL, LOW, EXPIRING }
enum class ExportKind { INVENTORY, TRANSACTIONS, TEMPLATE }

data class Summary(val total: Int = 0, val low: Int = 0, val expiring: Int = 0)
data class SheetRequest(val item: InventoryItem, val type: String)
data class TxForm(
    val type: String, val quantity: Int, val staff: String,
    val wardOrSupplier: String, val notes: String, val batch: String,
)

class InventoryViewModel(app: Application) : AndroidViewModel(app) {

    private val repo = FirestoreRepository(
        FirebaseFirestore.getInstance(app.getString(R.string.firestore_database_id))
    )
    private val prefs = app.getSharedPreferences("nursing_store", Context.MODE_PRIVATE)

    // ---- Live data -------------------------------------------------------------
    private val _items = MutableStateFlow<List<InventoryItem>>(emptyList())
    val items: StateFlow<List<InventoryItem>> = _items.asStateFlow()

    private val _transactions = MutableStateFlow<List<StockTransaction>>(emptyList())
    val transactions: StateFlow<List<StockTransaction>> = _transactions.asStateFlow()

    private val _loaded = MutableStateFlow(false)
    val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    private val _syncError = MutableStateFlow<String?>(null)
    val syncError: StateFlow<String?> = _syncError.asStateFlow()

    // ---- Home state ------------------------------------------------------------
    val query = MutableStateFlow("")
    val filter = MutableStateFlow(StockFilter.ALL)

    val summary: StateFlow<Summary> = items.map { list ->
        Summary(
            total = list.size,
            low = list.count { it.isLowStock() },
            expiring = list.count { it.expiryState() == ExpiryState.SOON || it.expiryState() == ExpiryState.EXPIRED },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Summary())

    val visibleItems: StateFlow<List<InventoryItem>> = combine(items, query, filter) { list, q, f ->
        val needle = q.trim()
        list.asSequence()
            .filter {
                needle.isEmpty() || it.name.contains(needle, true) || it.itemCode.contains(needle, true) ||
                    it.batchNumber.contains(needle, true) || it.category.contains(needle, true)
            }
            .filter {
                when (f) {
                    StockFilter.ALL -> true
                    StockFilter.LOW -> it.isLowStock()
                    StockFilter.EXPIRING -> it.expiryState().let { s -> s == ExpiryState.SOON || s == ExpiryState.EXPIRED }
                }
            }
            .sortedBy { it.name.lowercase() }
            .toList()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // ---- Scan routing / sheets ---------------------------------------------------
    val sheet = MutableStateFlow<SheetRequest?>(null)
    val unknownCode = MutableStateFlow<String?>(null)
    val pendingBarcode = MutableStateFlow<String?>(null)

    // ---- One-off messages for the snackbar ---------------------------------------
    private val eventChannel = Channel<String>(Channel.BUFFERED)
    val events = eventChannel.receiveAsFlow()

    // ---- CSV import ----------------------------------------------------------------
    val importPreview = MutableStateFlow<ImportPreview?>(null)
    val importBusy = MutableStateFlow(false)

    val savedStaffName: String get() = prefs.getString("staff", "").orEmpty()

    init {
        viewModelScope.launch {
            repo.observeItems()
                .catch { _syncError.value = it.message ?: "Sync stopped. Check your connection." }
                .collect { list ->
                    _items.value = list
                    _loaded.value = true
                    _syncError.value = null
                }
        }
        viewModelScope.launch {
            repo.observeTransactions()
                .catch { _syncError.value = it.message ?: "Sync stopped. Check your connection." }
                .collect { _transactions.value = it }
        }
    }

    fun setQuery(q: String) { query.value = q }
    fun setFilter(f: StockFilter) { filter.value = if (filter.value == f && f != StockFilter.ALL) StockFilter.ALL else f }

    // ---- Barcode ---------------------------------------------------------------------
    fun onBarcodeScanned(raw: String) {
        viewModelScope.launch {
            val code = raw.trim()
            val item = findByCode(code)
            if (item != null) sheet.value = SheetRequest(item, TxType.OUT) else unknownCode.value = code
        }
    }

    private suspend fun findByCode(code: String): InventoryItem? {
        val candidates = candidateCodes(code)
        for (c in candidates) {
            _items.value.firstOrNull { it.itemCode.equals(c, ignoreCase = true) }?.let { return it }
        }
        for (c in candidates) {
            val remote = try { repo.getItem(c) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
            if (remote != null) return remote
        }
        return null
    }

    fun setPendingBarcode(code: String) { pendingBarcode.value = code.trim() }
    fun consumePendingBarcode() { pendingBarcode.value = null }
    fun openSheet(item: InventoryItem, type: String) { sheet.value = SheetRequest(item, type) }
    fun closeSheet() { sheet.value = null }
    fun dismissUnknown() { unknownCode.value = null }

    // ---- Stock movement ----------------------------------------------------------------
    fun submitTransaction(item: InventoryItem, form: TxForm, onResult: (String?) -> Unit) {
        viewModelScope.launch {
            repo.recordTransaction(
                itemId = item.id, type = form.type, quantity = form.quantity, staffName = form.staff,
                wardOrSupplier = form.wardOrSupplier, notes = form.notes, newBatch = form.batch,
            ).onSuccess { newStock ->
                prefs.edit().putString("staff", form.staff).apply()
                sheet.value = null
                val verb = if (form.type == TxType.OUT) "Stock out" else "Stock in"
                eventChannel.send("$verb recorded: ${form.quantity} x ${item.name}. $newStock on hand.")
                onResult(null)
            }.onFailure { onResult(it.message ?: "Could not record the movement.") }
        }
    }

    // ---- Items ---------------------------------------------------------------------------
    fun createItem(item: InventoryItem, onResult: (String?) -> Unit) {
        viewModelScope.launch {
            repo.createItem(item)
                .onSuccess { eventChannel.send("${item.name} added."); onResult(null) }
                .onFailure { onResult(it.message) }
        }
    }

    fun updateItem(item: InventoryItem, onResult: (String?) -> Unit) {
        viewModelScope.launch {
            repo.updateItem(item)
                .onSuccess { eventChannel.send("${item.name} updated."); onResult(null) }
                .onFailure { onResult(it.message) }
        }
    }

    fun seedSamples() {
        viewModelScope.launch {
            repo.seedSamples()
                .onSuccess { eventChannel.send("Loaded $it sample items.") }
                .onFailure { eventChannel.send(it.message ?: "Could not load sample items.") }
        }
    }

    // ---- CSV -------------------------------------------------------------------------------
    fun prepareExport(kind: ExportKind, onReady: (String) -> Unit) {
        viewModelScope.launch {
            try {
                val text = when (kind) {
                    ExportKind.INVENTORY -> CsvHelper.inventoryCsv(_items.value)
                    ExportKind.TRANSACTIONS -> CsvHelper.transactionsCsv(repo.allTransactions())
                    ExportKind.TEMPLATE -> CsvHelper.template()
                }
                onReady(text)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                eventChannel.send("Export failed: ${e.message}")
            }
        }
    }

    fun writeText(uri: Uri, text: String) {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    getApplication<Application>().contentResolver.openOutputStream(uri, "wt")!!
                        .use { it.write(text.toByteArray(Charsets.UTF_8)) }
                }.isSuccess
            }
            eventChannel.send(if (ok) "File saved." else "The file could not be saved.")
        }
    }

    fun loadImportFile(uri: Uri) {
        viewModelScope.launch {
            val ctx = getApplication<Application>()
            val preview = withContext(Dispatchers.IO) {
                val name = runCatching {
                    ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
                        val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (c.moveToFirst() && i >= 0) c.getString(i) else null
                    }
                }.getOrNull() ?: "selected file"
                val text = runCatching {
                    ctx.contentResolver.openInputStream(uri)!!.bufferedReader(Charsets.UTF_8).use { it.readText() }
                }.getOrNull()
                if (text == null) ImportPreview(fileName = name, fatal = "The file could not be opened.")
                else CsvHelper.parseInventory(text, name)
            }
            importPreview.value = preview
        }
    }

    fun clearImport() { importPreview.value = null }

    fun confirmImport() {
        val preview = importPreview.value ?: return
        if (preview.valid.isEmpty() || importBusy.value) return
        viewModelScope.launch {
            importBusy.value = true
            repo.importItems(preview.valid)
                .onSuccess { eventChannel.send("Imported $it items."); importPreview.value = null }
                .onFailure { eventChannel.send(it.message ?: "Import failed.") }
            importBusy.value = false
        }
    }
}
