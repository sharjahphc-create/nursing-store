package com.nursestore.inventory

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
fun DataScreen(vm: InventoryViewModel, padding: PaddingValues) {
    val preview by vm.importPreview.collectAsStateWithLifecycle()
    val busy by vm.importBusy.collectAsStateWithLifecycle()
    val auditLogs by vm.auditLogs.collectAsStateWithLifecycle()
    val items by vm.items.collectAsStateWithLifecycle()
    val departments by vm.supplyDepartments.collectAsStateWithLifecycle()
    val activeUser by vm.activeStoreUser.collectAsStateWithLifecycle()
    val isFirebaseAdmin by vm.isFirebaseAdmin.collectAsStateWithLifecycle()

    val isAdminPin = activeUser?.isAdminRole == true
    val canDeleteStores = isAdminPin && isFirebaseAdmin

    var pendingExport by remember { mutableStateOf<String?>(null) }
    var showLowStockChooser by remember { mutableStateOf(false) }
    var showFastMovingChooser by remember { mutableStateOf(false) }
    var showAnnualForecastSheet by remember { mutableStateOf(false) }
    var showManageStoresSheet by remember { mutableStateOf(false) }

    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        val data = pendingExport
        pendingExport = null
        if (uri != null && data != null) vm.writeText(uri, data)
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.loadImportFile(uri)
    }
    fun export(kind: ExportKind, fileName: String) =
        vm.prepareExport(kind) { text -> pendingExport = text; saver.launch(fileName) }

    fun exportLowStock(filterDepartmentId: String?) =
        vm.prepareLowStockExport(filterDepartmentId) { text, fileName ->
            pendingExport = text
            saver.launch(fileName)
        }

    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .padding(top = padding.calculateTopPadding()).verticalScroll(rememberScrollState())
            .padding(bottom = padding.calculateBottomPadding() + 24.dp),
    ) {
        ScreenHeader("Data", subtitle = "Move stock lists in and out as CSV files")

        Panel("Export") {
            ExportRow(
                title = "Nearly finished items",
                body = "Low-stock active items with assigned store & contact details.",
                action = "Export",
                buttonTag = "export_low_stock_button",
            ) {
                val low = CsvHelper.lowStockItems(items)
                when {
                    low.isEmpty() -> vm.notifyMessage("All active items are above reorder levels.")
                    departments.isEmpty() && low.all { it.supplyDepartmentName.isBlank() } -> exportLowStock(null)
                    else -> showLowStockChooser = true
                }
            }
            HorizontalDivider(color = Palette.Rule)
            ExportRow(
                title = "Fast-moving usage",
                body = "Top Stock OUT items with daily pace and estimated days left.",
                action = "Export",
                buttonTag = "export_fast_moving_button",
            ) {
                showFastMovingChooser = true
            }
            HorizontalDivider(color = Palette.Rule)
            ExportRow(
                title = "Annual forecast",
                body = "Next-year demand estimate by store with safety buffer for central store.",
                action = "Open",
                buttonTag = "open_annual_forecast_button",
            ) {
                showAnnualForecastSheet = true
            }
            HorizontalDivider(color = Palette.Rule)
            ExportRow("Live stock list", "Every item with its current balance.", "Export") {
                export(ExportKind.INVENTORY, CsvHelper.inventoryFileName())
            }
            HorizontalDivider(color = Palette.Rule)
            ExportRow("Movement log", "Stock IN, OUT and disposal entries.", "Export") {
                export(ExportKind.TRANSACTIONS, CsvHelper.transactionsFileName())
            }
            HorizontalDivider(color = Palette.Rule)
            ExportRow("Detailed audit trail", "Before/after balances, staff identity and batch changes.", "Export") {
                export(ExportKind.AUDIT, CsvHelper.auditFileName())
            }
        }

        if (isAdminPin) {
            Panel("Supply stores") {
                ExportRow(
                    title = "Manage supply stores (${departments.size})",
                    body = "Set responsible person, phone, and email used inside the low-stock reorder CSV.",
                    action = "Manage",
                    buttonTag = "manage_supply_stores_button",
                ) {
                    showManageStoresSheet = true
                }
            }
        }

        Panel("Audit trail · ${auditLogs.size}") {
            if (auditLogs.isEmpty()) {
                Text("No audit events recorded yet.", style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
            } else {
                auditLogs.take(50).forEachIndexed { index, audit ->
                    if (index > 0) HorizontalDivider(color = Palette.Rule)
                    Column(Modifier.fillMaxWidth().padding(vertical = 9.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                audit.operation.replace('_', ' '), style = MaterialTheme.typography.labelLarge,
                                color = if (audit.operation == "DISPOSAL") Palette.Warn else Palette.ScrubDeep,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                "${audit.itemStockBefore} → ${audit.itemStockAfter}",
                                style = MaterialTheme.typography.labelLarge, color = Palette.Ink,
                            )
                        }
                        Text(audit.itemName.ifBlank { audit.itemCode }, style = MaterialTheme.typography.bodyMedium, color = Palette.Ink)
                        Text(
                            "${audit.itemCode} · ${audit.staffName} · ${audit.actorFirebaseUid}",
                            style = MaterialTheme.typography.bodySmall, color = Palette.Muted,
                        )
                        Text(
                            audit.timestamp?.toDate()?.toString()?.take(16) ?: "Timestamp pending",
                            style = MaterialTheme.typography.labelSmall, color = Palette.Muted,
                        )
                        if (audit.reason.isNotBlank()) {
                            Text(audit.reason, style = MaterialTheme.typography.bodySmall, color = Palette.Muted, maxLines = 2)
                        }
                        audit.batchMovements.take(4).forEach { movement ->
                            val batchLabel = movement["batchNumber"]?.toString().orEmpty()
                                .ifBlank { movement["batchId"]?.toString().orEmpty() }
                            val before = movement["quantityBefore"]?.toString().orEmpty()
                            val after = movement["quantityAfter"]?.toString().orEmpty()
                            val expiryBefore = movement["expiryDateBefore"]?.toString().orEmpty()
                            val expiryAfter = movement["expiryDateAfter"]?.toString().orEmpty()
                            Text(
                                "Batch $batchLabel · $before → $after",
                                style = MaterialTheme.typography.labelSmall, color = Palette.Muted,
                            )
                            if (expiryBefore != expiryAfter && (expiryBefore.isNotBlank() || expiryAfter.isNotBlank())) {
                                Text(
                                    "Expiry $expiryBefore → $expiryAfter",
                                    style = MaterialTheme.typography.labelSmall, color = Palette.Muted,
                                )
                            }
                        }
                        if (audit.batchMovements.size > 4) {
                            Text(
                                "and ${audit.batchMovements.size - 4} more batch changes",
                                style = MaterialTheme.typography.labelSmall, color = Palette.Muted,
                            )
                        }
                    }
                }
                if (auditLogs.size > 50) {
                    Text(
                        "Showing the latest 50 here. The audit CSV exports up to the latest 1,000 events.",
                        style = MaterialTheme.typography.bodySmall, color = Palette.Muted,
                    )
                }
            }
        }

        Panel("Import") {
            Text(
                "Choose a supplier list CSV or full inventory CSV. Item code, name, and store location are required; repeated item codes with different expiry dates or lot numbers are grouped into FEFO batches for new items. Existing item stock is never overwritten.",
                style = MaterialTheme.typography.bodyMedium, color = Palette.Muted,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                CsvHelper.SUPPLIER_TEMPLATE_HEADER, style = CodeStyle,
                modifier = Modifier.fillMaxWidth().background(Palette.ScrubTint, RoundedCornerShape(4.dp)).padding(10.dp),
            )
            Spacer(Modifier.height(12.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        picker.launch(
                            arrayOf(
                                "text/csv", "text/comma-separated-values", "application/csv",
                                "application/vnd.ms-excel", "text/plain", "application/octet-stream",
                            )
                        )
                    },
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("choose_csv_file_button"),
                ) { Text("Choose CSV file") }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { export(ExportKind.SUPPLIER_TEMPLATE, CsvHelper.SUPPLIER_TEMPLATE_FILE_NAME) },
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("supplier_template_button"),
                    ) { Text("Supplier template") }
                    OutlinedButton(
                        onClick = { export(ExportKind.TEMPLATE, CsvHelper.TEMPLATE_FILE_NAME) },
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("full_template_button"),
                    ) { Text("Full template") }
                }
            }

            preview?.let { p ->
                Spacer(Modifier.height(16.dp))
                PreviewPanel(p, busy, onImport = vm::confirmImport, onCancel = vm::clearImport)
            }
        }
    }

    if (showLowStockChooser) {
        LowStockExportChooserDialog(
            items = items,
            departments = departments,
            onDismiss = { showLowStockChooser = false },
            onSelect = { deptId ->
                showLowStockChooser = false
                exportLowStock(deptId)
            },
        )
    }

    if (showFastMovingChooser) {
        FastMovingExportDialog(
            onDismiss = { showFastMovingChooser = false },
            onSelect = { window ->
                showFastMovingChooser = false
                vm.prepareFastMovingExport(window) { text, fileName ->
                    pendingExport = text
                    saver.launch(fileName)
                }
            },
        )
    }

    if (showAnnualForecastSheet) {
        AnnualForecastSheet(
            items = items,
            departments = departments,
            loadAllTransactions = vm::loadAllTransactions,
            buildCsv = vm::buildAnnualForecastCsv,
            onExportCsv = { text, fileName ->
                showAnnualForecastSheet = false
                pendingExport = text
                saver.launch(fileName)
            },
            onDismiss = { showAnnualForecastSheet = false },
        )
    }

    if (showManageStoresSheet && isAdminPin) {
        ManageSupplyStoresSheet(
            departments = departments,
            canDelete = canDeleteStores,
            onSave = { name, person, phone, email, existingId, done ->
                vm.saveSupplyDepartment(name, person, phone, email, existingId) { res ->
                    res.onSuccess { done(null) }
                        .onFailure { done(it.message ?: "Could not save store.") }
                }
            },
            onDelete = { dept, done ->
                vm.deleteSupplyDepartment(dept, done)
            },
            onDismiss = { showManageStoresSheet = false },
        )
    }
}

@Composable
private fun Panel(title: String, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(8.dp)
    Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 16.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(bottom = 8.dp))
        Column(Modifier.fillMaxWidth().background(Palette.Surface, shape).border(1.dp, Palette.Rule, shape).padding(16.dp)) {
            content()
        }
    }
}

@Composable
private fun ExportRow(
    title: String,
    body: String,
    action: String,
    buttonTag: String? = null,
    onClick: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(body, style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
        }
        OutlinedButton(
            onClick = onClick,
            shape = RoundedCornerShape(6.dp),
            modifier = Modifier.heightIn(min = 48.dp).let { if (buttonTag != null) it.testTag(buttonTag) else it },
        ) {
            Text(action)
        }
    }
}

@Composable
private fun PreviewPanel(p: ImportPreview, busy: Boolean, onImport: () -> Unit, onCancel: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(Palette.Paper, RoundedCornerShape(6.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(p.fileName, style = MaterialTheme.typography.titleSmall)
        if (p.fatal != null) {
            Text(p.fatal, color = Palette.Low)
        } else {
            val batchSummary = if (p.totalBatchesCount > p.valid.size) {
                " (${p.totalBatchesCount} expiry/lot batches)"
            } else ""
            Text(
                "${p.valid.size} unique item(s)$batchSummary across ${p.departments.size} store(s) ready to import.",
                style = MaterialTheme.typography.bodyMedium,
            )
            val adjustments = buildList {
                if (p.multiBatchItemsCount > 0) {
                    val itemLabel = if (p.multiBatchItemsCount == 1) "item" else "items"
                    add("Grouped ${p.multiBatchItemsCount} $itemLabel with multiple expiry/lot batches")
                }
                if (p.mergedSameBatchRowsCount > 0) {
                    val rowLabel = if (p.mergedSameBatchRowsCount == 1) "row" else "rows"
                    add("Combined ${p.mergedSameBatchRowsCount} same-expiry $rowLabel")
                }
                if (p.duplicatesRemovedCount > 0) {
                    val rowLabel = if (p.duplicatesRemovedCount == 1) "duplicate row" else "duplicate rows"
                    add("Removed ${p.duplicatesRemovedCount} $rowLabel")
                }
                if (p.mergedStoresCount > 0) {
                    add("Merged ${p.mergedStoresCount} repeated store name(s)")
                }
                if (p.datesFormattedCount > 0) {
                    val label = if (p.datesFormattedCount == 1) "expiry date" else "expiry dates"
                    add("Auto-arranged ${p.datesFormattedCount} $label to YYYY-MM-DD")
                }
                if (p.emptyStockCount > 0) {
                    val label = if (p.emptyStockCount == 1) "blank stock cell" else "blank stock cells"
                    add("Set ${p.emptyStockCount} $label to 0")
                }
            }
            if (adjustments.isNotEmpty()) {
                Text(
                    adjustments.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.Ok,
                )
            }
            if (p.expiredBatchesCount > 0) {
                val batchLabel = if (p.expiredBatchesCount == 1) "batch already has" else "batches already have"
                Text(
                    "Note: ${p.expiredBatchesCount} $batchLabel a past expiry date.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.Warn,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            if (p.storeConflicts.isNotEmpty()) {
                Text(
                    "Store contact differences (kept first non-blank value):",
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.Warn,
                    fontWeight = FontWeight.SemiBold,
                )
                p.storeConflicts.take(3).forEach { msg ->
                    Text(msg, style = MaterialTheme.typography.bodySmall, color = Palette.Warn)
                }
                if (p.storeConflicts.size > 3) {
                    Text(
                        "and ${p.storeConflicts.size - 3} more",
                        style = MaterialTheme.typography.bodySmall,
                        color = Palette.Muted,
                    )
                }
            }
            if (p.errors.isNotEmpty()) {
                Text("${p.errors.size} skipped:", style = MaterialTheme.typography.bodyMedium, color = Palette.Low)
                p.errors.take(6).forEach {
                    Text("Row ${it.line}: ${it.message}", style = MaterialTheme.typography.bodySmall, color = Palette.Low)
                }
                if (p.errors.size > 6) {
                    Text("and ${p.errors.size - 6} more", style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(
                enabled = p.valid.isNotEmpty() && !busy, onClick = onImport,
                shape = RoundedCornerShape(6.dp), modifier = Modifier.heightIn(min = 48.dp).testTag("confirm_import_button"),
            ) {
                if (busy) CircularProgressIndicator(Modifier.height(18.dp), strokeWidth = 2.dp, color = Palette.OnAccent)
                else Text("Import ${p.valid.size} items")
            }
            TextButton(onClick = onCancel, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp)) { Text("Cancel") }
        }
    }
}

@Composable
internal fun LowStockExportChooserDialog(
    items: List<InventoryItem>,
    departments: List<SupplyDepartment>,
    onDismiss: () -> Unit,
    onSelect: (filterDepartmentId: String?) -> Unit,
) {
    val lowItems = remember(items) { CsvHelper.lowStockItems(items) }
    val storeCounts = remember(lowItems, departments) {
        val grouped = LinkedHashMap<String, Pair<String, Int>>()
        var unassignedCount = 0
        lowItems.forEach { item ->
            val resolved = CsvHelper.resolveDepartment(item, departments)
            if (resolved != null) {
                val cur = grouped[resolved.id]
                grouped[resolved.id] = resolved.name to ((cur?.second ?: 0) + 1)
            } else if (item.supplyDepartmentName.isNotBlank()) {
                val fallbackId = supplyDepartmentDocId(item.supplyDepartmentName)
                val cur = grouped[fallbackId]
                grouped[fallbackId] = item.supplyDepartmentName to ((cur?.second ?: 0) + 1)
            } else {
                unassignedCount++
            }
        }
        grouped.entries.sortedBy { it.value.first.lowercase() }.map { (id, pair) ->
            Triple(id, pair.first, pair.second)
        } to unassignedCount
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Palette.Surface,
        title = { Text("Export nearly finished CSV") },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    "Choose all stores or one supply store. Responsible person, phone, and email will be included in the CSV file.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.Muted,
                )
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = Palette.ScrubTint,
                    border = BorderStroke(1.dp, Palette.Scrub.copy(alpha = 0.4f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable { onSelect(null) }
                        .testTag("low_stock_choose_all_stores"),
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("All stores", style = MaterialTheme.typography.titleSmall, color = Palette.ScrubDeep)
                        StatusTag("${lowItems.size} items", Palette.ScrubDeep, Palette.Surface)
                    }
                }
                storeCounts.first.forEach { (id, name, count) ->
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = Palette.Paper,
                        border = BorderStroke(1.dp, Palette.Rule),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable { onSelect(id) },
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(name, style = MaterialTheme.typography.titleSmall, color = Palette.Ink, modifier = Modifier.weight(1f))
                            Spacer(Modifier.width(8.dp))
                            StatusTag("$count items", Palette.Low, Palette.LowTint)
                        }
                    }
                }
                if (storeCounts.second > 0) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = Palette.Paper,
                        border = BorderStroke(1.dp, Palette.Rule),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable { onSelect(CsvHelper.UNASSIGNED_STORE_FILTER) },
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Unassigned", style = MaterialTheme.typography.titleSmall, color = Palette.Muted)
                            StatusTag("${storeCounts.second} items", Palette.Muted, Palette.Surface)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}

@Composable
private fun FastMovingExportDialog(
    onDismiss: () -> Unit,
    onSelect: (UsageWindow) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Palette.Surface,
        title = { Text("Export fast-moving usage") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Choose how many days of Stock OUT usage to measure:",
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.Muted,
                )
                UsageWindow.entries.forEach { window ->
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = Palette.Paper,
                        border = BorderStroke(1.dp, Palette.Rule),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable { onSelect(window) }
                            .testTag("export_fast_moving_${window.days}d"),
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "Last ${window.label}",
                                style = MaterialTheme.typography.titleSmall,
                                color = Palette.Ink,
                            )
                            Text(
                                "${window.days} days",
                                style = MaterialTheme.typography.labelMedium,
                                color = Palette.ScrubDeep,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ManageSupplyStoresSheet(
    departments: List<SupplyDepartment>,
    canDelete: Boolean,
    onSave: (
        name: String,
        person: String,
        phone: String,
        email: String,
        existingId: String?,
        done: (String?) -> Unit,
    ) -> Unit,
    onDelete: (SupplyDepartment, (String?) -> Unit) -> Unit,
    onDismiss: () -> Unit,
) {
    var editingStore by remember { mutableStateOf<SupplyDepartment?>(null) }
    var showCreate by remember { mutableStateOf(false) }
    var deletingStore by remember { mutableStateOf<SupplyDepartment?>(null) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Palette.Surface,
        shape = RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Supply stores", style = MaterialTheme.typography.titleLarge, color = Palette.Ink)
                    Text(
                        "Contact details saved here appear only inside downloaded reorder CSVs.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Palette.Muted,
                    )
                }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(
                    onClick = { showCreate = true },
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.heightIn(min = 48.dp).testTag("add_supply_store_button"),
                ) {
                    Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Add store")
                }
            }

            if (departments.isEmpty()) {
                Text(
                    "No supply stores added yet. Tap Add store or import a supplier list CSV.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Palette.Muted,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
            } else {
                LazyColumn(
                    Modifier.fillMaxWidth().heightIn(max = 380.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(departments, key = { it.id }) { dept ->
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = Palette.Paper,
                            border = BorderStroke(1.dp, Palette.Rule),
                        ) {
                            Row(
                                Modifier.fillMaxWidth().padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(dept.name, style = MaterialTheme.typography.titleSmall, color = Palette.Ink)
                                    val contactSummary = listOfNotNull(
                                        dept.responsiblePerson.takeIf { it.isNotBlank() },
                                        dept.contactNumber.takeIf { it.isNotBlank() },
                                        dept.email.takeIf { it.isNotBlank() },
                                    ).joinToString(" · ")
                                    Text(
                                        contactSummary.ifBlank { "No contact details added" },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Palette.Muted,
                                    )
                                }
                                Row {
                                    IconButton(
                                        onClick = { editingStore = dept },
                                        modifier = Modifier.size(48.dp),
                                    ) {
                                        Icon(Icons.Outlined.Edit, contentDescription = "Edit ${dept.name}", tint = Palette.ScrubDeep)
                                    }
                                    if (canDelete) {
                                        IconButton(
                                            onClick = { deletingStore = dept },
                                            modifier = Modifier.size(48.dp),
                                        ) {
                                            Icon(
                                                painterResource(R.drawable.ic_delete),
                                                contentDescription = "Delete ${dept.name}",
                                                tint = Palette.Low,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreate || editingStore != null) {
        SupplyDepartmentEditorDialog(
            existing = editingStore,
            onDismiss = {
                showCreate = false
                editingStore = null
            },
            onSave = { name, person, phone, email, onError ->
                onSave(name, person, phone, email, editingStore?.id) { err ->
                    if (err == null) {
                        showCreate = false
                        editingStore = null
                    } else {
                        onError(err)
                    }
                }
            },
        )
    }

    deletingStore?.let { target ->
        AlertDialog(
            onDismissRequest = { deletingStore = null },
            containerColor = Palette.Surface,
            title = { Text("Remove ${target.name}?") },
            text = {
                Text(
                    "Items already linked to ${target.name} will keep their stock balances and show as Unassigned in future reorder CSVs.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDelete(target) { deletingStore = null }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Palette.Low),
                ) { Text("Remove") }
            },
            dismissButton = {
                TextButton(onClick = { deletingStore = null }) { Text("Cancel") }
            },
        )
    }
}

@Composable
internal fun SupplyDepartmentEditorDialog(
    existing: SupplyDepartment?,
    onDismiss: () -> Unit,
    onSave: (
        name: String,
        person: String,
        phone: String,
        email: String,
        onError: (String) -> Unit,
    ) -> Unit,
) {
    var name by remember { mutableStateOf(existing?.name.orEmpty()) }
    var person by remember { mutableStateOf(existing?.responsiblePerson.orEmpty()) }
    var phone by remember { mutableStateOf(existing?.contactNumber.orEmpty()) }
    var email by remember { mutableStateOf(existing?.email.orEmpty()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    val nameValid = name.trim().isNotEmpty() && normalizeStoreKey(name).isNotEmpty()

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        containerColor = Palette.Surface,
        title = { Text(if (existing == null) "Add supply store" else "Edit supply store") },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it; error = null },
                    label = { Text("Store location") },
                    placeholder = { Text("e.g. Store 2") },
                    singleLine = true,
                    colors = fieldColors(),
                    modifier = Modifier.fillMaxWidth().testTag("store_name_input"),
                )
                OutlinedTextField(
                    value = person,
                    onValueChange = { person = it },
                    label = { Text("Responsible person (optional)") },
                    singleLine = true,
                    colors = fieldColors(),
                    modifier = Modifier.fillMaxWidth().testTag("store_person_input"),
                )
                OutlinedTextField(
                    value = phone,
                    onValueChange = { phone = it },
                    label = { Text("Contact number (optional)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    colors = fieldColors(),
                    modifier = Modifier.fillMaxWidth().testTag("store_phone_input"),
                )
                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it },
                    label = { Text("Email address (optional)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    colors = fieldColors(),
                    modifier = Modifier.fillMaxWidth().testTag("store_email_input"),
                )
                error?.let { Text(it, color = Palette.Low, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            Button(
                enabled = nameValid && !busy,
                onClick = {
                    busy = true
                    error = null
                    onSave(name, person, phone, email) { err ->
                        busy = false
                        error = err
                    }
                },
                modifier = Modifier.testTag("save_supply_store_button"),
            ) {
                if (busy) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Palette.OnAccent)
                } else {
                    Text(if (existing == null) "Save store" else "Update")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) { Text("Cancel") }
        },
    )
}
