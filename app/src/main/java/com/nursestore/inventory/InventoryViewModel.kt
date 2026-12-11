package com.nursestore.inventory

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.firebase.firestore.FirebaseFirestoreException
import com.nursestore.inventory.smartscan.SmartScanDraft
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class StockFilter { ALL, LOW, EXPIRING, DISCONTINUED }
enum class ExportKind { INVENTORY, TRANSACTIONS, AUDIT, TEMPLATE, SUPPLIER_TEMPLATE }

data class Summary(
    val total: Int = 0,
    val low: Int = 0,
    val expiring: Int = 0,
    val expiredWithStock: Int = 0,
    val discontinued: Int = 0,
)
data class SheetRequest(
    val item: InventoryItem,
    val type: String,
    val prefillQty: Int? = null,
    val prefillBatch: String = "",
    val prefillMfgDate: String = "",
    val prefillExpiryDate: String = "",
    val prefillBestBeforeDate: String = "",
    val prefillVersion: Long = 0L,
)
data class TxForm(
    val type: String,
    val quantity: Int,
    val staff: String,
    val wardOrSupplier: String,
    val notes: String,
    val batch: String,
    val newExpiryDate: String = "",
    val preferredBatchId: String? = null,
    val newMfgDate: String = "",
    val newBestBeforeDate: String = "",
)
data class AdminStockNotification(
    val clinicId: String,
    val clinicName: String,
    val transaction: StockTransaction,
    val unread: Boolean,
)

@OptIn(ExperimentalCoroutinesApi::class)
class InventoryViewModel(
    private val appContext: Context,
    private val repo: FirestoreRepository,
    val currentUserId: String,
) : ViewModel() {

    private val prefs = appContext.getSharedPreferences("nursing_store_$currentUserId", Context.MODE_PRIVATE)

    // ---- Clinic & Auth / PIN Session ------------------------------------------
    private val _myClinics = MutableStateFlow<List<Clinic>>(emptyList())
    val myClinics: StateFlow<List<Clinic>> = _myClinics.asStateFlow()

    private val _clinicsLoaded = MutableStateFlow(false)
    val clinicsLoaded: StateFlow<Boolean> = _clinicsLoaded.asStateFlow()

    private val _selectedClinicId = MutableStateFlow<String?>(prefs.getString("last_clinic_id", null))
    private var autoPickedClinic = false

    val selectedClinic: StateFlow<Clinic?> = combine(myClinics, _selectedClinicId) { list, id ->
        if (id == null) null else list.firstOrNull { it.id == id }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _isFirebaseAdmin = MutableStateFlow(false)
    val isFirebaseAdmin: StateFlow<Boolean> = _isFirebaseAdmin.asStateFlow()

    private val _storeUsers = MutableStateFlow<List<StoreUser>>(emptyList())
    val storeUsers: StateFlow<List<StoreUser>> = _storeUsers.asStateFlow()

    private val _usersLoaded = MutableStateFlow(false)
    val usersLoaded: StateFlow<Boolean> = _usersLoaded.asStateFlow()

    private val _sessionInitializationComplete = MutableStateFlow(false)
    val sessionInitializationComplete: StateFlow<Boolean> = _sessionInitializationComplete.asStateFlow()

    private val _activeStoreUser = MutableStateFlow<StoreUser?>(null)
    val activeStoreUser: StateFlow<StoreUser?> = _activeStoreUser.asStateFlow()

    // ---- Clinic-Scoped Live Data -----------------------------------------------
    private val _items = MutableStateFlow<List<InventoryItem>>(emptyList())
    val items: StateFlow<List<InventoryItem>> = _items.asStateFlow()

    private val _batches = MutableStateFlow<List<InventoryBatch>>(emptyList())
    val batches: StateFlow<List<InventoryBatch>> = _batches.asStateFlow()

    private val _transactions = MutableStateFlow<List<StockTransaction>>(emptyList())
    val transactions: StateFlow<List<StockTransaction>> = _transactions.asStateFlow()

    private val _auditLogs = MutableStateFlow<List<InventoryAuditLog>>(emptyList())
    val auditLogs: StateFlow<List<InventoryAuditLog>> = _auditLogs.asStateFlow()

    private val _supplyDepartments = MutableStateFlow<List<SupplyDepartment>>(emptyList())
    val supplyDepartments: StateFlow<List<SupplyDepartment>> = _supplyDepartments.asStateFlow()

    private val _loaded = MutableStateFlow(false)
    val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    private val _syncError = MutableStateFlow<String?>(null)
    val syncError: StateFlow<String?> = _syncError.asStateFlow()

    // ---- Notifications & Alerts ------------------------------------------------
    private val _clinicAlerts = MutableStateFlow<List<ClinicAlert>>(emptyList())
    val clinicAlerts: StateFlow<List<ClinicAlert>> = _clinicAlerts.asStateFlow()

    private val _pendingDeletionPopup = MutableStateFlow<ClinicAlert?>(null)
    val pendingDeletionPopup: StateFlow<ClinicAlert?> = _pendingDeletionPopup.asStateFlow()

    private val _adminStockAlerts = MutableStateFlow<List<AdminStockNotification>>(emptyList())
    val adminStockAlerts: StateFlow<List<AdminStockNotification>> = _adminStockAlerts.asStateFlow()

    val unreadAdminAlertCount: StateFlow<Int> = _adminStockAlerts
        .map { list -> list.count { it.unread } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    private val adminAlertsReadVersion = MutableStateFlow(0)

    // ---- Home state ------------------------------------------------------------
    val query = MutableStateFlow("")
    val filter = MutableStateFlow(StockFilter.ALL)

    val summary: StateFlow<Summary> = items.map { list ->
        val active = list.filter { !it.discontinued }
        Summary(
            total = active.size,
            low = active.count { it.isLowStock() },
            expiring = active.count {
                it.currentStock > 0 && (it.expiryState() == ExpiryState.SOON || it.expiryState() == ExpiryState.EXPIRED)
            },
            expiredWithStock = active.count {
                it.currentStock > 0 && it.expiryState() == ExpiryState.EXPIRED
            },
            discontinued = list.count { it.discontinued },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Summary())

    val visibleItems: StateFlow<List<InventoryItem>> = combine(items, query, filter) { list, q, f ->
        val needle = q.trim()
        val filtered = list.asSequence()
            .filter {
                needle.isEmpty() || it.name.contains(needle, true) || it.itemCode.contains(needle, true) ||
                    it.barcode.contains(needle, true) || it.batchNumber.contains(needle, true) ||
                    it.category.contains(needle, true)
            }
            .filter {
                when (f) {
                    StockFilter.ALL -> !it.discontinued
                    StockFilter.LOW -> !it.discontinued && it.isLowStock()
                    StockFilter.EXPIRING -> !it.discontinued && it.currentStock > 0 &&
                        it.expiryState().let { s -> s == ExpiryState.SOON || s == ExpiryState.EXPIRED }
                    StockFilter.DISCONTINUED -> it.discontinued
                }
            }
        if (f == StockFilter.EXPIRING) {
            filtered.sortedWith(
                compareBy<InventoryItem>(
                    {
                        when {
                            it.expiryState() == ExpiryState.EXPIRED && it.currentStock > 0 -> 0
                            it.expiryState() == ExpiryState.EXPIRED -> 1
                            else -> 2
                        }
                    },
                    { it.expiryDate.ifBlank { "9999-12-31" } },
                    { it.name.lowercase() },
                )
            ).toList()
        } else {
            filtered.sortedBy { it.name.lowercase() }.toList()
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // ---- Fast-moving analytics --------------------------------------------------
    private val _usageWindow = MutableStateFlow(UsageWindow.THIRTY_DAYS)
    val usageWindow: StateFlow<UsageWindow> = _usageWindow.asStateFlow()

    val fastMovingItems: StateFlow<List<FastMovingItemStat>> = combine(
        items,
        transactions,
        usageWindow,
        supplyDepartments,
    ) { itemList, txList, window, depts ->
        FastMovingAnalytics.compute(
            items = itemList,
            transactions = txList,
            window = window,
            departments = depts,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun setUsageWindow(window: UsageWindow) {
        _usageWindow.value = window
    }

    // ---- Scan routing / sheets ---------------------------------------------------
    val sheet = MutableStateFlow<SheetRequest?>(null)
    val unknownCode = MutableStateFlow<String?>(null)
    val pendingBarcode = MutableStateFlow<String?>(null)
    val pendingSmartScan = MutableStateFlow<SmartScanDraft?>(null)

    // ---- One-off messages for the snackbar ---------------------------------------
    private val eventChannel = Channel<String>(Channel.BUFFERED)
    val events = eventChannel.receiveAsFlow()

    // ---- CSV import ----------------------------------------------------------------
    val importPreview = MutableStateFlow<ImportPreview?>(null)
    val importBusy = MutableStateFlow(false)

    val savedStaffName: String
        get() = _activeStoreUser.value?.name ?: prefs.getString("staff", "").orEmpty()

    init {
        viewModelScope.launch {
            _selectedClinicId.value?.takeIf { it.isNotBlank() }?.let { savedId ->
                repo.revokeStaffSession(savedId)
                repo.ensureUserClinicPointer(savedId)
            }
            _sessionInitializationComplete.value = true
            repo.observeMyClinics()
                .catch { handleFlowError(it) }
                .collect { list ->
                    _myClinics.value = list
                    _clinicsLoaded.value = true
                    val currentId = _selectedClinicId.value
                    if (currentId != null && list.none { it.id == currentId }) {
                        _selectedClinicId.value = null
                        prefs.edit().remove("last_clinic_id").apply()
                    } else if (!autoPickedClinic && currentId == null && list.size == 1) {
                        autoPickedClinic = true
                        selectClinic(list.first().id)
                    }
                }
        }

        viewModelScope.launch {
            selectedClinic
                .flatMapLatest { clinic ->
                    if (clinic == null) flowOf(false)
                    else repo.observeIsClinicFirebaseAdmin(clinic.id)
                }
                .catch { handleFlowError(it) }
                .collect { isAdmin ->
                    _isFirebaseAdmin.value = isAdmin
                }
        }

        viewModelScope.launch {
            combine(selectedClinic, isFirebaseAdmin) { clinic, isAdmin -> clinic to isAdmin }
                .collect { (clinic, isAdmin) ->
                    if (isAdmin && clinic != null) {
                        repo.syncClinicMembers(clinic.id, clinic.memberUids)
                    }
                }
        }

        viewModelScope.launch {
            combine(_selectedClinicId, isFirebaseAdmin) { clinicId, isAdmin -> clinicId to isAdmin }
                .flatMapLatest { (clinicId, isAdmin) ->
                    _usersLoaded.value = false
                    _storeUsers.value = emptyList()
                    _activeStoreUser.value = null
                    if (clinicId.isNullOrBlank()) flowOf(emptyList())
                    else repo.observeStoreUsers(clinicId, isFirebaseAdmin = isAdmin)
                }
                .catch { handleFlowError(it) }
                .collect { list ->
                    _storeUsers.value = list
                    _usersLoaded.value = true
                    val current = _activeStoreUser.value
                    if (current != null) {
                        val updated = list.firstOrNull { it.id == current.id }
                        _activeStoreUser.value = if (updated != null && updated.active) updated else null
                    }
                }
        }

        viewModelScope.launch {
            _selectedClinicId
                .flatMapLatest { clinicId ->
                    _loaded.value = false
                    _items.value = emptyList()
                    if (clinicId.isNullOrBlank()) flowOf(emptyList())
                    else repo.observeItems(clinicId)
                }
                .catch { handleFlowError(it) }
                .collect { list ->
                    _items.value = list
                    _loaded.value = true
                    _syncError.value = null
                }
        }

        viewModelScope.launch {
            _selectedClinicId
                .flatMapLatest { clinicId ->
                    _batches.value = emptyList()
                    if (clinicId.isNullOrBlank()) flowOf(emptyList())
                    else repo.observeBatches(clinicId)
                }
                .catch { handleFlowError(it) }
                .collect { _batches.value = it }
        }

        viewModelScope.launch {
            _selectedClinicId
                .flatMapLatest { clinicId ->
                    _transactions.value = emptyList()
                    if (clinicId.isNullOrBlank()) flowOf(emptyList())
                    else repo.observeTransactions(clinicId)
                }
                .catch { handleFlowError(it) }
                .collect { _transactions.value = it }
        }

        viewModelScope.launch {
            _selectedClinicId
                .flatMapLatest { clinicId ->
                    _auditLogs.value = emptyList()
                    if (clinicId.isNullOrBlank()) flowOf(emptyList())
                    else repo.observeAuditLogs(clinicId)
                }
                .catch { handleFlowError(it) }
                .collect { _auditLogs.value = it }
        }

        viewModelScope.launch {
            _selectedClinicId
                .flatMapLatest { clinicId ->
                    _supplyDepartments.value = emptyList()
                    if (clinicId.isNullOrBlank()) flowOf(emptyList())
                    else repo.observeSupplyDepartments(clinicId)
                }
                .catch { handleFlowError(it) }
                .collect { _supplyDepartments.value = it }
        }

        // Observe clinic deletion alerts for this signed-in Google account across all clinics.
        viewModelScope.launch {
            repo.observeClinicAlerts()
                .catch { error ->
                    val fs = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (fs == null && error is CancellationException) throw error
                }
                .collect { alerts ->
                    _clinicAlerts.value = alerts
                    alerts.forEach { alert ->
                        val key = "notified_clinic_alert_${alert.id}"
                        if (!prefs.getBoolean(key, false)) {
                            prefs.edit().putBoolean(key, true).apply()
                            if (alert.actorUid != currentUserId) {
                                NotificationHelper.notifyClinicDeleted(appContext, alert)
                                _pendingDeletionPopup.value = alert
                            }
                        }
                    }
                }
        }

        // Watch stock IN/OUT movements across all clinics where this user is an Admin.
        viewModelScope.launch {
            combine(
                myClinics,
                _selectedClinicId,
                isFirebaseAdmin,
                activeStoreUser,
                adminAlertsReadVersion,
            ) { clinics, selectedId, isFbAdmin, activeUser, _ ->
                clinics.filter { clinic ->
                    clinic.ownerUid == currentUserId ||
                        (clinic.id == selectedId && (isFbAdmin || activeUser?.isAdminRole == true))
                }
            }
                .flatMapLatest { adminClinics ->
                    if (adminClinics.isEmpty()) {
                        flowOf(emptyList<Pair<Clinic, List<StockTransaction>>>())
                    } else {
                        val flows = adminClinics.take(10).map { clinic ->
                            repo.observeTransactions(clinic.id)
                                .map { txs -> clinic to txs }
                                .catch { err ->
                                    val fs = generateSequence(err) { it.cause }
                                        .filterIsInstance<FirebaseFirestoreException>()
                                        .firstOrNull()
                                    if (fs == null && err is CancellationException) throw err
                                    emit(clinic to emptyList())
                                }
                        }
                        combine(flows) { it.toList() }
                    }
                }
                .collect { clinicTxPairs ->
                    processAdminStockFeed(clinicTxPairs)
                }
        }
    }

    private fun processAdminStockFeed(clinicTxPairs: List<Pair<Clinic, List<StockTransaction>>>) {
        val currentActiveUser = _activeStoreUser.value
        val feed = mutableListOf<AdminStockNotification>()

        clinicTxPairs.forEach { (clinic, txs) ->
            val initKey = "tx_init_${clinic.id}"
            val baselineKey = "tx_baseline_ms_${clinic.id}"
            val readKey = "tx_read_ms_${clinic.id}"
            val seenKey = "seen_tx_ids_${clinic.id}"

            val newestMs = txs.maxOfOrNull { it.timestamp?.toDate()?.time ?: 0L } ?: 0L
            val isInitialized = prefs.getBoolean(initKey, false)
            val seenIds = prefs.getStringSet(seenKey, emptySet())?.toMutableSet() ?: mutableSetOf()
            var baselineMs = prefs.getLong(baselineKey, 0L)
            var readMs = prefs.getLong(readKey, -1L)

            if (!isInitialized) {
                prefs.edit()
                    .putBoolean(initKey, true)
                    .putLong(baselineKey, newestMs)
                    .putLong(readKey, if (readMs >= 0L) readMs else newestMs)
                    .putStringSet(seenKey, txs.take(200).mapNotNull { it.id.takeIf(String::isNotBlank) }.toSet())
                    .apply()
                readMs = if (readMs >= 0L) readMs else newestMs
            } else {
                val newlyArrived = txs.filter { tx ->
                    val txMs = tx.timestamp?.toDate()?.time ?: 0L
                    tx.id.isNotBlank() && tx.id !in seenIds && (baselineMs == 0L || txMs >= baselineMs)
                }
                if (newlyArrived.isNotEmpty()) {
                    val toNotify = newlyArrived.filter { tx ->
                        !(currentActiveUser?.isAdminRole == true && tx.staffUserId == currentActiveUser.id)
                    }
                    toNotify.take(5).forEach { tx ->
                        NotificationHelper.notifyStockMovement(appContext, clinic.name, tx)
                    }
                    newlyArrived.forEach { seenIds.add(it.id) }
                    val trimmedSeen = if (seenIds.size > 250) {
                        txs.take(200).mapNotNull { it.id.takeIf(String::isNotBlank) }.toSet()
                    } else seenIds
                    baselineMs = maxOf(baselineMs, newestMs)
                    prefs.edit()
                        .putLong(baselineKey, baselineMs)
                        .putStringSet(seenKey, trimmedSeen)
                        .apply()
                }
                if (readMs < 0L) {
                    readMs = baselineMs
                    prefs.edit().putLong(readKey, readMs).apply()
                }
            }

            txs.take(20).forEach { tx ->
                val txMs = tx.timestamp?.toDate()?.time ?: 0L
                val isSelfAdminTap = currentActiveUser?.isAdminRole == true && tx.staffUserId == currentActiveUser.id
                val unread = !isSelfAdminTap && txMs > readMs
                feed += AdminStockNotification(
                    clinicId = clinic.id,
                    clinicName = clinic.name,
                    transaction = tx,
                    unread = unread,
                )
            }
        }

        _adminStockAlerts.value = feed
            .sortedByDescending { it.transaction.timestamp?.toDate()?.time ?: 0L }
            .take(30)
    }

    fun markAdminStockAlertsRead() {
        val editor = prefs.edit()
        val now = System.currentTimeMillis()
        val grouped = _adminStockAlerts.value.groupBy { it.clinicId }
        _myClinics.value.forEach { clinic ->
            val maxTx = grouped[clinic.id]?.maxOfOrNull { it.transaction.timestamp?.toDate()?.time ?: 0L } ?: 0L
            editor.putLong("tx_read_ms_${clinic.id}", maxOf(now, maxTx))
        }
        editor.apply()
        adminAlertsReadVersion.value += 1
    }

    fun dismissDeletionPopup() {
        val alert = _pendingDeletionPopup.value ?: return
        _pendingDeletionPopup.value = null
        dismissClinicAlert(alert)
    }

    fun dismissClinicAlert(alert: ClinicAlert) {
        if (_pendingDeletionPopup.value?.id == alert.id) {
            _pendingDeletionPopup.value = null
        }
        viewModelScope.launch {
            repo.dismissClinicAlert(alert.id)
        }
    }

    private fun handleFlowError(error: Throwable) {
        val fs = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (fs == null && error is CancellationException) throw error
        val root = fs ?: error
        _syncError.value = root.message ?: "Sync stopped. Check your connection."
    }

    // ---- Clinic Selection & Lifecycle ------------------------------------------

    fun selectClinic(clinicId: String, preserveNewSession: Boolean = false) {
        val previousClinicId = _selectedClinicId.value
        val sessionsToRevoke = buildSet {
            previousClinicId?.takeIf { it.isNotBlank() }?.let { add(it) }
            if (!preserveNewSession) add(clinicId)
        }
        _sessionInitializationComplete.value = false
        viewModelScope.launch {
            sessionsToRevoke.forEach { repo.revokeStaffSession(it) }
            _sessionInitializationComplete.value = true
        }
        autoPickedClinic = true
        sheet.value = null
        unknownCode.value = null
        _activeStoreUser.value = null
        query.value = ""
        filter.value = StockFilter.ALL
        _selectedClinicId.value = clinicId
        prefs.edit().putString("last_clinic_id", clinicId).apply()
    }

    fun clearSelectedClinic() {
        val previousClinicId = _selectedClinicId.value
        if (!previousClinicId.isNullOrBlank()) {
            viewModelScope.launch { repo.revokeStaffSession(previousClinicId) }
        }
        autoPickedClinic = true
        sheet.value = null
        unknownCode.value = null
        _activeStoreUser.value = null
        _selectedClinicId.value = null
        prefs.edit().remove("last_clinic_id").apply()
    }

    fun createClinic(
        clinicName: String,
        adminName: String,
        adminPin: String,
        onResult: (String?) -> Unit,
    ) {
        viewModelScope.launch {
            repo.createClinic(clinicName, adminName, adminPin)
                .onSuccess { (clinic, adminUser) ->
                    selectClinic(clinic.id, preserveNewSession = true)
                    _activeStoreUser.value = adminUser
                    prefs.edit().putString("staff", adminUser.name).apply()
                    eventChannel.send("${clinic.name} created. Join code: ${clinic.joinCode}")
                    onResult(null)
                }
                .onFailure { onResult(it.message ?: "Could not create clinic.") }
        }
    }

    fun lookupCode(code: String, onResult: (Result<CodeLookupResult>) -> Unit) {
        viewModelScope.launch {
            onResult(repo.lookupCode(code))
        }
    }

    fun acceptInvite(invite: ClinicInvite, onResult: (String?) -> Unit) {
        viewModelScope.launch {
            repo.acceptInvite(invite)
                .onSuccess { clinic ->
                    selectClinic(clinic.id)
                    eventChannel.send("Joined ${clinic.name} as ${invite.staffName}. Enter your PIN.")
                    onResult(null)
                }
                .onFailure { onResult(it.message ?: "Could not accept invite.") }
        }
    }

    fun joinClinicByCode(code: String, onResult: (String?) -> Unit) {
        viewModelScope.launch {
            repo.joinClinicByCode(code)
                .onSuccess { clinic ->
                    selectClinic(clinic.id)
                    eventChannel.send("Joined ${clinic.name}. Enter your PIN.")
                    onResult(null)
                }
                .onFailure { onResult(it.message ?: "Could not join clinic.") }
        }
    }

    fun deleteClinic(clinic: Clinic, onResult: (String?) -> Unit) {
        val actorName = _activeStoreUser.value?.name.orEmpty()
        viewModelScope.launch {
            repo.deleteClinic(clinic, actorName)
                .onSuccess {
                    if (_selectedClinicId.value == clinic.id) {
                        clearSelectedClinic()
                    }
                    eventChannel.send("${clinic.name} deleted.")
                    onResult(null)
                }
                .onFailure { onResult(it.message ?: "Could not delete clinic.") }
        }
    }

    fun notifyMessage(message: String) {
        viewModelScope.launch { eventChannel.send(message) }
    }

    fun migrateLegacyPinCredentials(clinicId: String, onResult: (Result<Int>) -> Unit) {
        viewModelScope.launch {
            repo.migrateLegacyPinCredentials(clinicId).also(onResult)
        }
    }

    // ---- PIN & Store User Management --------------------------------------------

    fun unlockWithPin(pin: String, onResult: (Result<StoreUser>) -> Unit) {
        val clinicId = selectedClinic.value?.id
            ?: return onResult(Result.failure(InventoryException("No clinic selected.")))
        viewModelScope.launch {
            repo.verifyStaffPin(clinicId, pin)
                .onSuccess { matched ->
                    _activeStoreUser.value = matched
                    prefs.edit().putString("staff", matched.name).apply()
                    onResult(Result.success(matched))
                }
                .onFailure { onResult(Result.failure(it)) }
        }
    }

    fun lockSession() {
        val clinicId = _selectedClinicId.value
        if (!clinicId.isNullOrBlank()) {
            _sessionInitializationComplete.value = false
            viewModelScope.launch {
                repo.revokeStaffSession(clinicId)
                _sessionInitializationComplete.value = true
            }
        }
        sheet.value = null
        unknownCode.value = null
        _activeStoreUser.value = null
    }

    fun createStoreUser(
        name: String,
        role: String,
        pin: String,
        onResult: (Result<StoreUser>) -> Unit,
    ) {
        val clinic = selectedClinic.value
            ?: return onResult(Result.failure(InventoryException("No clinic selected.")))
        viewModelScope.launch {
            repo.createStoreUser(clinic.id, clinic.name, name, role, pin)
                .onSuccess { created ->
                    eventChannel.send("Assigned ${created.name} · Invite ${created.inviteCode}")
                    onResult(Result.success(created))
                }
                .onFailure { onResult(Result.failure(it)) }
        }
    }

    fun regenerateUserInvite(user: StoreUser, onResult: (Result<String>) -> Unit) {
        val clinic = selectedClinic.value
            ?: return onResult(Result.failure(InventoryException("No clinic selected.")))
        viewModelScope.launch {
            repo.regenerateUserInvite(clinic.id, clinic.name, user)
                .onSuccess { code ->
                    eventChannel.send("New invite code for ${user.name}: $code")
                    onResult(Result.success(code))
                }
                .onFailure { onResult(Result.failure(it)) }
        }
    }

    fun updateStoreUser(
        user: StoreUser,
        name: String,
        role: String,
        newPin: String?,
        active: Boolean,
        onResult: (String?) -> Unit,
    ) {
        val clinicId = _selectedClinicId.value ?: return onResult("No clinic selected.")
        val isCurrentSession = _activeStoreUser.value?.id == user.id
        viewModelScope.launch {
            repo.updateStoreUser(clinicId, user.id, name, role, newPin, active, user.inviteCode)
                .onSuccess {
                    if (isCurrentSession && (!active || role != user.role || !newPin.isNullOrBlank())) {
                        lockSession()
                    }
                    eventChannel.send(
                        if (isCurrentSession && (!active || role != user.role || !newPin.isNullOrBlank())) {
                            "Updated $name. Enter the PIN again to continue."
                        } else {
                            "Updated $name."
                        }
                    )
                    onResult(null)
                }
                .onFailure { onResult(it.message ?: "Could not update user.") }
        }
    }

    fun transferClinicAdmin(
        targetUser: StoreUser,
        leaveClinicAfterTransfer: Boolean,
        onResult: (String?) -> Unit,
    ) {
        val clinic = selectedClinic.value ?: return onResult("No clinic selected.")
        val outgoingUser = _activeStoreUser.value
        viewModelScope.launch {
            repo.transferClinicAdmin(
                clinicId = clinic.id,
                targetUser = targetUser,
                outgoingUserId = outgoingUser?.id,
                leaveClinicAfterTransfer = leaveClinicAfterTransfer,
            ).onSuccess { leftClinic ->
                if (leftClinic) {
                    clearSelectedClinic()
                    eventChannel.send("Transferred ${clinic.name} Admin to ${targetUser.name} and left clinic.")
                } else {
                    lockSession()
                    eventChannel.send("Transferred ${clinic.name} Admin to ${targetUser.name}.")
                }
                onResult(null)
            }.onFailure {
                onResult(it.message ?: "Could not transfer Admin.")
            }
        }
    }

    fun setQuery(q: String) { query.value = q }
    fun setFilter(f: StockFilter) { filter.value = if (filter.value == f && f != StockFilter.ALL) StockFilter.ALL else f }

    // ---- Barcode ---------------------------------------------------------------------
    fun onBarcodeScanned(raw: String) {
        viewModelScope.launch {
            val code = raw.trim()
            val item = findByCode(code)
            if (item != null) {
                val initialType = if (item.expiryState() == ExpiryState.EXPIRED && item.currentStock > 0) {
                    TxType.DISPOSED
                } else {
                    TxType.OUT
                }
                sheet.value = SheetRequest(item, initialType)
            } else {
                unknownCode.value = code
            }
        }
    }

    private suspend fun findByCode(code: String): InventoryItem? {
        val clinicId = _selectedClinicId.value ?: return null
        val candidates = candidateCodes(code)
        // 1. Check product barcode first (handles GS1 DataMatrix / GTIN-14 / EAN-13 / UPC-A)
        for (c in candidates) {
            _items.value.firstOrNull { item ->
                item.barcode.isNotBlank() && (
                    item.barcode.equals(c, ignoreCase = true) ||
                        candidateCodes(item.barcode).any { it.equals(c, ignoreCase = true) }
                    )
            }?.let { return it }
        }
        // 2. Check Central Store itemCode
        for (c in candidates) {
            _items.value.firstOrNull { it.itemCode.equals(c, ignoreCase = true) }?.let { return it }
        }
        // 3. Fallback direct Firestore lookup by itemCode document ID
        for (c in candidates) {
            val remote = try { repo.getItem(clinicId, c) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
            if (remote != null) return remote
        }
        return null
    }

    fun findBarcodeConflict(barcode: String, excludeItemId: String? = null): InventoryItem? {
        val clean = barcode.trim()
        if (clean.isEmpty()) return null
        val targets = candidateCodes(clean)
        return _items.value.firstOrNull { item ->
            item.id != excludeItemId && item.barcode.isNotBlank() && targets.any { t ->
                item.barcode.equals(t, ignoreCase = true) ||
                    candidateCodes(item.barcode).any { it.equals(t, ignoreCase = true) }
            }
        }
    }

    fun linkBarcodeToItem(item: InventoryItem, rawBarcode: String, onResult: (String?) -> Unit) {
        val clinicId = _selectedClinicId.value ?: return onResult("No clinic selected.")
        val cleaned = rawBarcode.trim().take(128)
        if (cleaned.isEmpty()) return onResult("Barcode cannot be empty.")
        findBarcodeConflict(cleaned, excludeItemId = item.id)?.let { conflict ->
            return onResult("Barcode $cleaned is already assigned to ${conflict.name} (${conflict.itemCode}).")
        }
        viewModelScope.launch {
            repo.updateItemBarcode(clinicId, item.id, cleaned)
                .onSuccess {
                    unknownCode.value = null
                    val updatedItem = item.copy(barcode = cleaned)
                    val initialType = if (updatedItem.expiryState() == ExpiryState.EXPIRED && updatedItem.currentStock > 0) {
                        TxType.DISPOSED
                    } else {
                        TxType.OUT
                    }
                    sheet.value = SheetRequest(updatedItem, initialType)
                    eventChannel.send("Linked barcode $cleaned to ${item.name}.")
                    onResult(null)
                }
                .onFailure { onResult(it.message ?: "Could not link barcode.") }
        }
    }

    fun setPendingBarcode(code: String) { pendingBarcode.value = code.trim() }
    fun consumePendingBarcode() { pendingBarcode.value = null }
    fun setPendingSmartScan(draft: SmartScanDraft) { pendingSmartScan.value = draft }
    fun consumePendingSmartScan() { pendingSmartScan.value = null }
    fun openSheet(item: InventoryItem, type: String) { sheet.value = SheetRequest(item, type) }
    fun openSheetWithSmartScan(item: InventoryItem, draft: SmartScanDraft) {
        sheet.value = SheetRequest(
            item = item,
            type = TxType.IN,
            prefillQty = draft.quantity,
            prefillBatch = draft.batchNumber,
            prefillMfgDate = draft.mfgDate,
            prefillExpiryDate = draft.expiryDate.ifBlank { draft.bestBeforeDate },
            prefillBestBeforeDate = draft.bestBeforeDate,
            prefillVersion = System.nanoTime(),
        )
    }
    fun applySmartScanToOpenSheet(draft: SmartScanDraft) {
        val current = sheet.value ?: return
        val scannedExpiry = draft.expiryDate.ifBlank { draft.bestBeforeDate }
        sheet.value = current.copy(
            type = TxType.IN,
            prefillQty = draft.quantity.takeIf { it > 1 } ?: current.prefillQty,
            prefillBatch = draft.batchNumber.ifBlank { current.prefillBatch },
            prefillMfgDate = draft.mfgDate.ifBlank { current.prefillMfgDate },
            prefillExpiryDate = scannedExpiry.ifBlank { current.prefillExpiryDate },
            prefillBestBeforeDate = draft.bestBeforeDate.ifBlank { current.prefillBestBeforeDate },
            prefillVersion = System.nanoTime(),
        )
    }
    fun closeSheet() { sheet.value = null }
    fun dismissUnknown() { unknownCode.value = null }

    // ---- Stock movement ----------------------------------------------------------------
    fun submitTransaction(item: InventoryItem, form: TxForm, onResult: (String?) -> Unit) {
        val clinicId = _selectedClinicId.value ?: return onResult("No clinic selected.")
        viewModelScope.launch {
            val activeUser = _activeStoreUser.value
            val resolvedStaff = activeUser?.name ?: form.staff
            repo.recordTransaction(
                clinicId = clinicId,
                itemId = item.id,
                type = form.type,
                quantity = form.quantity,
                staffName = resolvedStaff,
                staffUserId = activeUser?.id.orEmpty(),
                staffRole = activeUser?.role.orEmpty(),
                wardOrSupplier = form.wardOrSupplier,
                notes = form.notes,
                newBatch = form.batch,
                newExpiryDate = form.newExpiryDate,
                preferredBatchId = form.preferredBatchId,
                newMfgDate = form.newMfgDate,
                newBestBeforeDate = form.newBestBeforeDate,
            ).onSuccess { newStock ->
                prefs.edit().putString("staff", resolvedStaff).apply()
                sheet.value = null
                val message = when (form.type) {
                    TxType.DISPOSED -> if (newStock == 0) {
                        "Disposed ${form.quantity} x ${item.name}. Stock cleared — ready for a new batch."
                    } else {
                        "Disposed ${form.quantity} x ${item.name}. $newStock on hand."
                    }
                    TxType.OUT -> "Stock out recorded: ${form.quantity} x ${item.name}. $newStock on hand."
                    else -> "Stock in recorded: ${form.quantity} x ${item.name}. $newStock on hand."
                }
                eventChannel.send(message)
                onResult(null)
            }.onFailure { onResult(it.message ?: "Could not record the movement.") }
        }
    }

    // ---- Items ---------------------------------------------------------------------------
    fun createItem(
        item: InventoryItem,
        bestBeforeDate: String = "",
        dateReceived: String = "",
        onResult: (String?) -> Unit,
    ) {
        val clinicId = _selectedClinicId.value ?: return onResult("No clinic selected.")
        val staff = _activeStoreUser.value ?: return onResult("Enter your staff PIN before creating items.")
        findBarcodeConflict(item.barcode)?.let { conflict ->
            return onResult("Barcode ${item.barcode} is already assigned to ${conflict.name} (${conflict.itemCode}).")
        }
        viewModelScope.launch {
            val effectiveDateReceived = dateReceived.ifBlank { java.time.LocalDate.now().toString() }
            repo.createItem(
                clinicId = clinicId,
                item = item,
                bestBeforeDate = bestBeforeDate,
                dateReceived = effectiveDateReceived,
                staffName = staff.name,
                staffUserId = staff.id,
                staffRole = staff.role,
            )
                .onSuccess { eventChannel.send("${item.name} added."); onResult(null) }
                .onFailure { onResult(it.message) }
        }
    }

    fun updateItem(
        item: InventoryItem,
        includeDiscontinued: Boolean = false,
        onResult: (String?) -> Unit,
    ) {
        val clinicId = _selectedClinicId.value ?: return onResult("No clinic selected.")
        findBarcodeConflict(item.barcode, excludeItemId = item.id)?.let { conflict ->
            return onResult("Barcode ${item.barcode} is already assigned to ${conflict.name} (${conflict.itemCode}).")
        }
        viewModelScope.launch {
            repo.updateItem(clinicId, item, includeDiscontinued = includeDiscontinued)
                .onSuccess { eventChannel.send("${item.name} updated."); onResult(null) }
                .onFailure { onResult(it.message) }
        }
    }

    fun setItemDiscontinued(
        item: InventoryItem,
        discontinued: Boolean,
        onResult: (String?) -> Unit = {},
    ) {
        val clinicId = _selectedClinicId.value ?: return onResult("No clinic selected.")
        viewModelScope.launch {
            repo.updateItemDiscontinued(clinicId, item.id, discontinued)
                .onSuccess {
                    val msg = if (discontinued) {
                        "${item.name} marked as discontinued."
                    } else {
                        "${item.name} reactivated in active stock."
                    }
                    eventChannel.send(msg)
                    onResult(null)
                }
                .onFailure { err ->
                    val msg = err.message ?: "Could not update discontinued status."
                    eventChannel.send(msg)
                    onResult(msg)
                }
        }
    }

    fun seedSamples() {
        val clinicId = _selectedClinicId.value ?: return
        viewModelScope.launch {
            repo.seedSamples(clinicId)
                .onSuccess { eventChannel.send("Loaded $it sample items.") }
                .onFailure { eventChannel.send(it.message ?: "Could not load sample items.") }
        }
    }

    // ---- Supply Stores / Departments ------------------------------------------------------
    fun saveSupplyDepartment(
        name: String,
        responsiblePerson: String,
        contactNumber: String,
        email: String,
        existingId: String? = null,
        onResult: (Result<SupplyDepartment>) -> Unit = {},
    ) {
        val clinicId = _selectedClinicId.value
            ?: return onResult(Result.failure(InventoryException("No clinic selected.")))
        viewModelScope.launch {
            repo.saveSupplyDepartment(
                clinicId = clinicId,
                name = name,
                responsiblePerson = responsiblePerson,
                contactNumber = contactNumber,
                email = email,
                existingId = existingId,
            ).onSuccess { saved ->
                eventChannel.send("Saved store ${saved.name}.")
                onResult(Result.success(saved))
            }.onFailure { err ->
                onResult(Result.failure(err))
            }
        }
    }

    fun deleteSupplyDepartment(
        dept: SupplyDepartment,
        onResult: (String?) -> Unit = {},
    ) {
        val clinicId = _selectedClinicId.value ?: return onResult("No clinic selected.")
        viewModelScope.launch {
            repo.deleteSupplyDepartment(clinicId, dept.id)
                .onSuccess {
                    eventChannel.send("Removed store ${dept.name}.")
                    onResult(null)
                }
                .onFailure { onResult(it.message ?: "Could not delete store.") }
        }
    }

    // ---- CSV -------------------------------------------------------------------------------
    fun prepareExport(kind: ExportKind, onReady: (String) -> Unit) {
        val clinicId = _selectedClinicId.value ?: return
        viewModelScope.launch {
            try {
                val text = when (kind) {
                    ExportKind.INVENTORY -> CsvHelper.inventoryCsv(_items.value, _supplyDepartments.value)
                    ExportKind.TRANSACTIONS -> CsvHelper.transactionsCsv(repo.allTransactions(clinicId))
                    ExportKind.AUDIT -> CsvHelper.auditCsv(_auditLogs.value)
                    ExportKind.TEMPLATE -> CsvHelper.template()
                    ExportKind.SUPPLIER_TEMPLATE -> CsvHelper.supplierTemplate()
                }
                onReady(text)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                eventChannel.send("Export failed: ${e.message}")
            }
        }
    }

    fun prepareLowStockExport(
        filterDepartmentId: String? = null,
        onReady: (csvText: String, fileName: String) -> Unit,
    ) {
        viewModelScope.launch {
            try {
                val allLow = CsvHelper.lowStockItems(_items.value)
                if (allLow.isEmpty()) {
                    eventChannel.send("All active items are above reorder levels.")
                    return@launch
                }
                val depts = _supplyDepartments.value
                val matchingCount = when (filterDepartmentId) {
                    null -> allLow.size
                    CsvHelper.UNASSIGNED_STORE_FILTER -> allLow.count {
                        CsvHelper.resolveDepartment(it, depts) == null && it.supplyDepartmentName.isBlank()
                    }
                    else -> {
                        val target = depts.firstOrNull { it.id == filterDepartmentId }
                        val targetKey = target?.let { it.normalizedKey.ifBlank { normalizeStoreKey(it.name) } }.orEmpty()
                        allLow.count { item ->
                            val resolved = CsvHelper.resolveDepartment(item, depts)
                            val itemKey = resolved?.normalizedKey?.ifBlank { normalizeStoreKey(resolved.name) }
                                ?: normalizeStoreKey(item.supplyDepartmentName)
                            resolved?.id == filterDepartmentId || (targetKey.isNotEmpty() && itemKey == targetKey)
                        }
                    }
                }
                val storeLabel = when (filterDepartmentId) {
                    null -> "all_stores"
                    CsvHelper.UNASSIGNED_STORE_FILTER -> "unassigned"
                    else -> depts.firstOrNull { it.id == filterDepartmentId }?.name.orEmpty()
                }
                if (matchingCount == 0) {
                    val label = if (storeLabel.isBlank()) "this store" else storeLabel
                    eventChannel.send("No nearly finished items for $label.")
                    return@launch
                }
                val csv = CsvHelper.lowStockRequestCsv(
                    items = _items.value,
                    departments = depts,
                    filterDepartmentId = filterDepartmentId,
                )
                onReady(csv, CsvHelper.lowStockFileName(storeLabel))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                eventChannel.send("Export failed: ${e.message}")
            }
        }
    }

    fun prepareFastMovingExport(
        window: UsageWindow,
        onReady: (csvText: String, fileName: String) -> Unit,
    ) {
        val clinicId = _selectedClinicId.value ?: return
        viewModelScope.launch {
            try {
                val allTx = repo.allTransactions(clinicId)
                val stats = FastMovingAnalytics.compute(
                    items = _items.value,
                    transactions = allTx,
                    window = window,
                    departments = _supplyDepartments.value,
                )
                if (stats.isEmpty()) {
                    eventChannel.send("No Stock OUT movements in the last ${window.label}.")
                    return@launch
                }
                val csv = CsvHelper.fastMovingCsv(stats, window.days)
                onReady(csv, CsvHelper.fastMovingFileName(window.days))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                eventChannel.send("Export failed: ${e.message}")
            }
        }
    }

    fun loadAllTransactions(onResult: (Result<List<StockTransaction>>) -> Unit) {
        val clinicId = _selectedClinicId.value
            ?: return onResult(Result.failure(InventoryException("No clinic selected.")))
        viewModelScope.launch {
            try {
                onResult(Result.success(repo.allTransactions(clinicId)))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onResult(Result.failure(e))
            }
        }
    }

    fun loadAnnualForecast(
        bufferPercent: Int,
        filterDepartmentId: String?,
        includeZeroUsage: Boolean,
        onResult: (Result<AnnualForecastReport>) -> Unit,
    ) {
        val clinicId = _selectedClinicId.value
            ?: return onResult(Result.failure(InventoryException("No clinic selected.")))
        viewModelScope.launch {
            try {
                val allTx = repo.allTransactions(clinicId)
                val report = AnnualForecastCalculator.compute(
                    items = _items.value,
                    transactions = allTx,
                    departments = _supplyDepartments.value,
                    bufferPercent = bufferPercent,
                    filterDepartmentId = filterDepartmentId,
                    includeZeroUsage = includeZeroUsage,
                )
                onResult(Result.success(report))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onResult(Result.failure(e))
            }
        }
    }

    fun buildAnnualForecastCsv(
        report: AnnualForecastReport,
        filterDepartmentId: String?,
    ): Pair<String, String> {
        val storeLabel = when (filterDepartmentId) {
            null -> "all_stores"
            CsvHelper.UNASSIGNED_STORE_FILTER -> "unassigned"
            else -> _supplyDepartments.value.firstOrNull { it.id == filterDepartmentId }?.name.orEmpty()
        }
        return CsvHelper.annualForecastCsv(report) to
            CsvHelper.annualForecastFileName(report.targetYear, storeLabel)
    }

    fun loadMultiClinicForecastInputs(
        onResult: (Result<List<ClinicForecastInput>>) -> Unit,
    ) {
        val clinics = _myClinics.value
        if (clinics.isEmpty()) {
            return onResult(Result.failure(InventoryException("No clinics available.")))
        }
        viewModelScope.launch {
            try {
                onResult(Result.success(repo.loadForecastInputsForClinics(clinics)))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onResult(Result.failure(e))
            }
        }
    }

    fun buildMultiClinicForecastCsv(report: MultiClinicForecastReport): Pair<String, String> =
        CsvHelper.multiClinicForecastCsv(report) to CsvHelper.multiClinicForecastFileName(report.targetYear)

    fun writeText(uri: Uri, text: String) {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    appContext.contentResolver.openOutputStream(uri, "wt")!!
                        .use { it.write(text.toByteArray(Charsets.UTF_8)) }
                }.isSuccess
            }
            eventChannel.send(if (ok) "File saved." else "The file could not be saved.")
        }
    }

    fun loadImportFile(uri: Uri) {
        viewModelScope.launch {
            val preview = withContext(Dispatchers.IO) {
                val name = runCatching {
                    appContext.contentResolver.query(uri, null, null, null, null)?.use { c ->
                        val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (c.moveToFirst() && i >= 0) c.getString(i) else null
                    }
                }.getOrNull() ?: "selected file"
                val text = runCatching {
                    appContext.contentResolver.openInputStream(uri)!!.bufferedReader(Charsets.UTF_8).use { it.readText() }
                }.getOrNull()
                if (text == null) ImportPreview(fileName = name, fatal = "The file could not be opened.")
                else CsvHelper.parseInventory(text, name)
            }
            importPreview.value = preview
        }
    }

    fun clearImport() { importPreview.value = null }

    fun confirmImport() {
        val clinicId = _selectedClinicId.value ?: return
        val preview = importPreview.value ?: return
        if (preview.valid.isEmpty() || importBusy.value) return
        val staff = _activeStoreUser.value
        if (staff == null) {
            notifyMessage("Enter your staff PIN before importing inventory.")
            return
        }
        viewModelScope.launch {
            importBusy.value = true
            repo.importCatalog(
                clinicId = clinicId,
                items = preview.valid,
                departments = preview.departments,
                staffName = staff.name,
                staffUserId = staff.id,
                staffRole = staff.role,
            )
                .onSuccess { summary ->
                    val msg = when {
                        summary.createdCount > 0 && summary.updatedCount > 0 ->
                            "Added ${summary.createdCount} new items, updated ${summary.updatedCount} existing stores."
                        summary.createdCount > 0 ->
                            "Imported ${summary.createdCount} new items."
                        summary.updatedCount > 0 ->
                            "Updated supply stores on ${summary.updatedCount} existing items."
                        else ->
                            "All ${summary.unchangedCount} existing items were already up to date."
                    }
                    eventChannel.send(msg)
                    importPreview.value = null
                }
                .onFailure { eventChannel.send(it.message ?: "Import failed.") }
            importBusy.value = false
        }
    }
}
