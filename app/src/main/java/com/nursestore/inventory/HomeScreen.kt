package com.nursestore.inventory

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(
    vm: InventoryViewModel,
    clinicName: String,
    padding: PaddingValues,
    onScan: () -> Unit,
    onEdit: (String) -> Unit,
    onRegister: (String) -> Unit,
    onSmartScanBatch: () -> Unit = {},
) {
    val visible by vm.visibleItems.collectAsStateWithLifecycle()
    val all by vm.items.collectAsStateWithLifecycle()
    val batches by vm.batches.collectAsStateWithLifecycle()
    val batchesByItem = remember(batches) { batches.groupBy { it.itemId } }
    val summary by vm.summary.collectAsStateWithLifecycle()
    val query by vm.query.collectAsStateWithLifecycle()
    val filter by vm.filter.collectAsStateWithLifecycle()
    val loaded by vm.loaded.collectAsStateWithLifecycle()
    val syncError by vm.syncError.collectAsStateWithLifecycle()
    val sheet by vm.sheet.collectAsStateWithLifecycle()
    val unknown by vm.unknownCode.collectAsStateWithLifecycle()
    val activeUser by vm.activeStoreUser.collectAsStateWithLifecycle()
    val isFirebaseAdmin by vm.isFirebaseAdmin.collectAsStateWithLifecycle()
    val departments by vm.supplyDepartments.collectAsStateWithLifecycle()
    val adminAlerts by vm.adminStockAlerts.collectAsStateWithLifecycle()
    val unreadCount by vm.unreadAdminAlertCount.collectAsStateWithLifecycle()
    var showAlertsSheet by remember { mutableStateOf(false) }
    var barcodeToLink by remember { mutableStateOf<String?>(null) }
    var pendingLowStockCsv by remember { mutableStateOf<String?>(null) }
    var showLowStockChooser by remember { mutableStateOf(false) }
    val showAdminBell = activeUser?.isAdminRole == true || isFirebaseAdmin
    val cs = MaterialTheme.colorScheme

    val lowStockSaver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        val data = pendingLowStockCsv
        pendingLowStockCsv = null
        if (uri != null && data != null) vm.writeText(uri, data)
    }

    fun exportLowStock(filterDepartmentId: String?) {
        vm.prepareLowStockExport(filterDepartmentId) { csvText, fileName ->
            pendingLowStockCsv = csvText
            lowStockSaver.launch(fileName)
        }
    }

    LazyColumn(
        Modifier.fillMaxSize().background(cs.background),
        contentPadding = PaddingValues(
            top = padding.calculateTopPadding(),
            bottom = padding.calculateBottomPadding() + 172.dp,
        ),
    ) {
        item {
            Row(
                Modifier.fillMaxWidth().padding(end = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ScreenHeader("Stock", subtitle = clinicName, modifier = Modifier.weight(1f))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (showAdminBell) {
                        IconButton(
                            onClick = { showAlertsSheet = true },
                            modifier = Modifier.size(48.dp).testTag("admin_notifications_button"),
                        ) {
                            BadgedBox(
                                badge = {
                                    if (unreadCount > 0) {
                                        Badge(containerColor = Palette.Low, contentColor = Palette.OnAccent) {
                                            Text(if (unreadCount > 99) "99+" else unreadCount.toString())
                                        }
                                    }
                                },
                            ) {
                                Icon(
                                    Icons.Outlined.Notifications,
                                    contentDescription = "Admin stock notifications",
                                    tint = Palette.Ink,
                                )
                            }
                        }
                    }
                    activeUser?.let { u ->
                        OutlinedButton(
                            onClick = vm::lockSession,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.heightIn(min = 48.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Icon(Icons.Outlined.Lock, contentDescription = null, modifier = Modifier.padding(end = 6.dp))
                            Text("${u.name} · Switch", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }

        val err = syncError
        if (err != null) item {
            Text(
                err, style = MaterialTheme.typography.bodySmall, color = Palette.Low,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp)
                    .background(Palette.LowTint, RoundedCornerShape(4.dp)).padding(10.dp),
            )
        }

        item {
            SearchField(query, vm::setQuery, onScan)
            Spacer(Modifier.height(12.dp))
        }

        // Summary and filter in one control.
        stickyHeader {
            Column(Modifier.background(cs.background).padding(bottom = 10.dp)) {
                FilterSummary(summary, filter, vm::setFilter)
                if (summary.discontinued > 0 || filter == StockFilter.DISCONTINUED) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val selected = filter == StockFilter.DISCONTINUED
                        FilterChip(
                            selected = selected,
                            onClick = { vm.setFilter(StockFilter.DISCONTINUED) },
                            label = {
                                Text("Discontinued (${summary.discontinued})")
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = Palette.WarnTint,
                                selectedLabelColor = Palette.Warn,
                            ),
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = selected,
                                borderColor = Palette.Rule,
                                selectedBorderColor = Palette.Warn,
                            ),
                            modifier = Modifier.testTag("discontinued_filter_chip"),
                        )
                    }
                }
            }
        }

        when {
            !loaded -> item {
                LinearProgressIndicator(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 24.dp),
                    color = cs.primary, trackColor = Palette.Rule,
                )
            }
            visible.isEmpty() -> item {
                val activeCount = all.count { !it.discontinued }
                val hasDiscontinuedMatch = filter != StockFilter.DISCONTINUED &&
                    query.isNotBlank() &&
                    all.any {
                        it.discontinued && (
                            it.name.contains(query.trim(), true) ||
                                it.itemCode.contains(query.trim(), true) ||
                                it.barcode.contains(query.trim(), true)
                            )
                    }
                EmptyState(
                    hasItems = activeCount > 0 || all.isNotEmpty(),
                    filter = filter,
                    hasDiscontinuedMatch = hasDiscontinuedMatch,
                    onShowDiscontinued = { vm.setFilter(StockFilter.DISCONTINUED) },
                    onSeed = vm::seedSamples,
                )
            }
            else -> {
                if (filter == StockFilter.LOW) {
                    item {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp)
                                .padding(bottom = 10.dp),
                        ) {
                            OutlinedButton(
                                onClick = {
                                    val low = CsvHelper.lowStockItems(all)
                                    when {
                                        low.isEmpty() -> vm.notifyMessage("All active items are above reorder levels.")
                                        departments.isEmpty() && low.all { it.supplyDepartmentName.isBlank() } ->
                                            exportLowStock(null)
                                        else -> showLowStockChooser = true
                                    }
                                },
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, Palette.Scrub),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("home_download_low_stock_csv"),
                            ) {
                                Icon(
                                    painterResource(R.drawable.ic_import_export_outlined),
                                    contentDescription = null,
                                    tint = Palette.ScrubDeep,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    "Download low-stock CSV",
                                    color = Palette.ScrubDeep,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                }
                items(visible, key = { it.id }) { item ->
                    val canManageDiscontinued = isFirebaseAdmin && activeUser?.isAdminRole == true
                    val activeBatchCount = batchesByItem[item.id]?.count { it.quantity > 0 } ?: 0
                    ItemRow(
                        item = item,
                        activeBatchCount = activeBatchCount,
                        canManageDiscontinued = canManageDiscontinued,
                        onClick = { onEdit(item.id) },
                        onIn = { vm.openSheet(item, TxType.IN) },
                        onOut = { vm.openSheet(item, TxType.OUT) },
                        onDispose = { vm.openSheet(item, TxType.DISPOSED) },
                        onReactivate = { vm.setItemDiscontinued(item, false) },
                    )
                }
            }
        }
    }

    sheet?.let { req ->
        val live = all.firstOrNull { it.id == req.item.id } ?: req.item
        val itemBatches = batchesByItem[live.id].orEmpty()
        TransactionSheet(
            item = live,
            initialType = req.type,
            savedStaff = vm.savedStaffName,
            activeUser = activeUser,
            itemBatches = itemBatches,
            prefillRequest = req,
            onSmartScanBatch = onSmartScanBatch,
            onDismiss = vm::closeSheet,
            onSubmit = { form, done -> vm.submitTransaction(live, form, done) },
        )
    }

    unknown?.let { code ->
        AlertDialog(
            onDismissRequest = vm::dismissUnknown,
            containerColor = Palette.Surface,
            title = { Text("Item not found") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "No item matches this barcode or item code yet. Register a new item, or link this barcode to an existing Central Store item.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Palette.Ink,
                    )
                    Text(
                        code, style = CodeStyle,
                        modifier = Modifier.background(Palette.ScrubTint, RoundedCornerShape(4.dp)).padding(8.dp),
                    )
                    if (all.isNotEmpty()) {
                        OutlinedButton(
                            onClick = {
                                vm.dismissUnknown()
                                barcodeToLink = code
                            },
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, Palette.Scrub),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("link_existing_item_button"),
                        ) {
                            Text("Link to existing item", color = Palette.ScrubDeep, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { vm.dismissUnknown(); onRegister(code) },
                    modifier = Modifier.testTag("register_new_item_button"),
                ) { Text("Register new item") }
            },
            dismissButton = { TextButton(onClick = vm::dismissUnknown) { Text("Cancel") } },
        )
    }

    barcodeToLink?.let { scannedBarcode ->
        LinkBarcodeSheet(
            barcode = scannedBarcode,
            items = all,
            onDismiss = { barcodeToLink = null },
            onSelect = { targetItem, onError ->
                vm.linkBarcodeToItem(targetItem, scannedBarcode) { err ->
                    if (err == null) barcodeToLink = null else onError(err)
                }
            },
        )
    }

    if (showAlertsSheet) {
        AdminStockAlertsSheet(
            alerts = adminAlerts,
            unreadCount = unreadCount,
            onMarkAllRead = vm::markAdminStockAlertsRead,
            onDismiss = { showAlertsSheet = false },
        )
    }

    if (showLowStockChooser) {
        LowStockExportChooserDialog(
            items = all,
            departments = departments,
            onDismiss = { showLowStockChooser = false },
            onSelect = { deptId ->
                showLowStockChooser = false
                exportLowStock(deptId)
            },
        )
    }
}

@Composable
private fun SearchField(query: String, onChange: (String) -> Unit, onScan: () -> Unit) {
    OutlinedTextField(
        value = query,
        onValueChange = onChange,
        singleLine = true,
        placeholder = { Text("Search name, item code, barcode, batch") },
        leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
        trailingIcon = {
            Row {
                if (query.isNotEmpty()) {
                    IconButton(onClick = { onChange("") }) { Icon(Icons.Outlined.Close, "Clear search") }
                }
                IconButton(onClick = onScan) {
                    Icon(painterResource(R.drawable.ic_qr_code_scanner), "Scan barcode", tint = Palette.Scrub)
                }
            }
        },
        shape = RoundedCornerShape(8.dp),
        colors = fieldColors(),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
    )
}

/** Three counts that double as filters. Tap an active one again to clear it. */
@Composable
private fun FilterSummary(summary: Summary, filter: StockFilter, onSelect: (StockFilter) -> Unit) {
    val shape = RoundedCornerShape(8.dp)
    Row(
        Modifier.padding(horizontal = 20.dp).fillMaxWidth().height(IntrinsicSize.Min)
            .clip(shape).background(Palette.Surface).border(1.dp, Palette.Rule, shape),
    ) {
        Segment("All items", summary.total, Palette.Ink, filter == StockFilter.ALL, Modifier.weight(1f)) { onSelect(StockFilter.ALL) }
        Box(Modifier.width(1.dp).fillMaxSize().background(Palette.Rule))
        Segment("Low stock", summary.low, if (summary.low > 0) Palette.Low else Palette.Ink,
            filter == StockFilter.LOW, Modifier.weight(1f)) { onSelect(StockFilter.LOW) }
        Box(Modifier.width(1.dp).fillMaxSize().background(Palette.Rule))
        val expiryLabel = if (summary.expiredWithStock > 0) "Expired / Soon" else "Expiring soon"
        val expiryCountColor = when {
            summary.expiredWithStock > 0 -> Palette.Low
            summary.expiring > 0 -> Palette.Warn
            else -> Palette.Ink
        }
        Segment(expiryLabel, summary.expiring, expiryCountColor,
            filter == StockFilter.EXPIRING, Modifier.weight(1f)) { onSelect(StockFilter.EXPIRING) }
    }
}

@Composable
private fun Segment(label: String, count: Int, countColor: Color, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.background(if (selected) Palette.ScrubTint else Palette.Surface)
            .clickable(onClick = onClick).padding(vertical = 10.dp, horizontal = 12.dp),
    ) {
        Text(count.toString(), fontSize = 22.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold, color = countColor,
            style = MaterialTheme.typography.titleLarge)
        Text(label, style = MaterialTheme.typography.labelMedium, color = Palette.Muted)
    }
}

@Composable
private fun ItemRow(
    item: InventoryItem,
    activeBatchCount: Int,
    canManageDiscontinued: Boolean,
    onClick: () -> Unit,
    onIn: () -> Unit,
    onOut: () -> Unit,
    onDispose: () -> Unit,
    onReactivate: () -> Unit,
) {
    val low = item.isLowStock()
    val expiry = item.expiryState()
    val isExpired = expiry == ExpiryState.EXPIRED
    val hasExpiredStock = isExpired && item.currentStock > 0
    val countBg = when {
        item.discontinued -> Palette.Paper
        low || hasExpiredStock -> Palette.LowTint
        else -> Palette.ScrubTint
    }
    val countFg = when {
        item.discontinued -> Palette.Muted
        low || hasExpiredStock -> Palette.Low
        else -> Palette.ScrubDeep
    }
    Column(Modifier.fillMaxWidth().background(Palette.Surface).clickable(onClick = onClick)) {
        Row(Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp)) {
            // The count is the primary datum: a fixed-width ledger cell, coloured by status.
            Column(
                Modifier.width(72.dp).clip(RoundedCornerShape(6.dp)).background(countBg)
                    .padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    item.currentStock.toString(), fontSize = 26.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold,
                    color = countFg, style = MaterialTheme.typography.titleLarge,
                )
                Text(item.unitOfMeasure.lowercase(), style = MaterialTheme.typography.labelSmall,
                    color = Palette.Muted, maxLines = 1, textAlign = TextAlign.Center)
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(item.name, style = MaterialTheme.typography.titleMedium, color = Palette.Ink, maxLines = 2)
                val codeSummary = if (item.barcode.isNotBlank() && !item.barcode.equals(item.itemCode, ignoreCase = true)) {
                    "${item.itemCode} · ${item.barcode}"
                } else {
                    item.itemCode
                }
                Text(codeSummary, style = CodeStyle, color = Palette.Muted, maxLines = 1)
                Spacer(Modifier.height(6.dp))
                val metaLine = listOfNotNull(
                    item.category.takeIf { it.isNotBlank() },
                    item.brand.takeIf { it.isNotBlank() },
                    item.packageSize.takeIf { it.isNotBlank() },
                ).joinToString(" · ")
                Text(metaLine, style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
                if (item.batchNumber.isNotBlank() || activeBatchCount > 1) {
                    val batchSummary = buildString {
                        if (item.batchNumber.isNotBlank()) append("Batch ${item.batchNumber}")
                        if (activeBatchCount > 1) {
                            if (isNotEmpty()) append(" · ")
                            append("$activeBatchCount batches (FEFO)")
                        }
                    }
                    Text(batchSummary, style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
                }
                if (expiry != ExpiryState.NONE) {
                    val (text, color) = when {
                        item.discontinued -> "Expires ${item.expiryDate}" to Palette.Muted
                        expiry == ExpiryState.EXPIRED -> "Expired ${item.expiryDate}" to Palette.Low
                        expiry == ExpiryState.SOON -> "Expires ${item.expiryDate}" to Palette.Warn
                        else -> "Expires ${item.expiryDate}" to Palette.Muted
                    }
                    Text(text, style = MaterialTheme.typography.bodySmall, color = color,
                        fontWeight = if (expiry == ExpiryState.OK || item.discontinued) FontWeight.Normal else FontWeight.SemiBold)
                }
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                when {
                    item.discontinued -> StatusTag("Discontinued", Palette.Warn, Palette.WarnTint)
                    hasExpiredStock -> StatusTag("Expired", Palette.Low, Palette.LowTint)
                    isExpired -> StatusTag("Needs batch", Palette.Warn, Palette.WarnTint)
                    low -> StatusTag("Low stock", Palette.Low, Palette.LowTint)
                    else -> StatusTag("OK", Palette.Ok, Palette.OkTint)
                }
                Text(
                    if (item.discontinued) "Unavailable" else "Reorder at ${item.reorderLevel}",
                    style = MaterialTheme.typography.labelMedium,
                    color = Palette.Muted,
                )
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            when {
                item.discontinued && item.currentStock > 0 -> {
                    if (hasExpiredStock) {
                        OutlinedButton(
                            onClick = onClick,
                            shape = RoundedCornerShape(6.dp),
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                            border = BorderStroke(1.dp, Palette.Rule),
                        ) { Text("Details", color = Palette.Ink, fontWeight = FontWeight.Medium) }
                    } else {
                        OutlinedButton(
                            onClick = onOut,
                            shape = RoundedCornerShape(6.dp),
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                            border = BorderStroke(1.dp, Palette.Low),
                        ) { Text("\u2212 OUT", color = Palette.Low, fontWeight = FontWeight.Bold) }
                    }
                    Button(
                        onClick = onDispose,
                        shape = RoundedCornerShape(6.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Palette.Low,
                            contentColor = Palette.OnAccent,
                        ),
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    ) {
                        Icon(painterResource(R.drawable.ic_delete), contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Dispose", fontWeight = FontWeight.Bold)
                    }
                }
                item.discontinued -> {
                    if (canManageDiscontinued) {
                        OutlinedButton(
                            onClick = onReactivate,
                            shape = RoundedCornerShape(6.dp),
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("reactivate_item_${item.id}"),
                            border = BorderStroke(1.dp, Palette.Scrub),
                        ) { Text("Reactivate", color = Palette.ScrubDeep, fontWeight = FontWeight.SemiBold) }
                    }
                    OutlinedButton(
                        onClick = onClick,
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        border = BorderStroke(1.dp, Palette.Rule),
                    ) { Text("Details", color = Palette.Ink, fontWeight = FontWeight.Medium) }
                }
                hasExpiredStock -> {
                    OutlinedButton(
                        onClick = onIn,
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        border = BorderStroke(1.dp, Palette.Ok),
                    ) { Text("+ New batch", color = Palette.Ok, fontWeight = FontWeight.Bold) }
                    Button(
                        onClick = onDispose,
                        shape = RoundedCornerShape(6.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Palette.Low,
                            contentColor = Palette.OnAccent,
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("dispose_item_${item.id}"),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_delete),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Dispose", fontWeight = FontWeight.Bold)
                    }
                }
                isExpired -> {
                    OutlinedButton(
                        onClick = onIn,
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        border = BorderStroke(1.dp, Palette.Ok),
                    ) { Text("+ Restock batch", color = Palette.Ok, fontWeight = FontWeight.Bold) }
                    OutlinedButton(
                        onClick = onClick,
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        border = BorderStroke(1.dp, Palette.Rule),
                    ) { Text("Edit item", color = Palette.Ink, fontWeight = FontWeight.Medium) }
                }
                else -> {
                    OutlinedButton(
                        onClick = onIn, shape = RoundedCornerShape(6.dp), modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        border = BorderStroke(1.dp, Palette.Ok),
                    ) { Text("+ IN", color = Palette.Ok, fontWeight = FontWeight.Bold) }
                    OutlinedButton(
                        onClick = onOut, shape = RoundedCornerShape(6.dp), modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        border = BorderStroke(1.dp, Palette.Low),
                    ) { Text("\u2212 OUT", color = Palette.Low, fontWeight = FontWeight.Bold) }
                }
            }
        }
        HorizontalDivider(color = Palette.Rule)
    }
}

@Composable
private fun EmptyState(
    hasItems: Boolean,
    filter: StockFilter,
    hasDiscontinuedMatch: Boolean,
    onShowDiscontinued: () -> Unit,
    onSeed: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 32.dp)) {
        if (hasItems) {
            val (title, body) = when (filter) {
                StockFilter.EXPIRING -> "No expiring or expired stock on hand" to
                    "All items with remaining stock are within safe expiry dates."
                StockFilter.LOW -> "No low-stock active items" to
                    "All active supplies are above their reorder levels."
                StockFilter.DISCONTINUED -> "No discontinued items" to
                    "Items marked discontinued by a Clinic Admin will appear here."
                StockFilter.ALL -> "Nothing matches" to
                    "Try a different word, or clear the search above."
            }
            Text(title, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text(body, color = Palette.Muted)
            if (hasDiscontinuedMatch) {
                Spacer(Modifier.height(10.dp))
                OutlinedButton(
                    onClick = onShowDiscontinued,
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text("View matching discontinued items") }
            }
        } else {
            Text("The store is empty", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text(
                "Add an item, import a CSV from the Data tab, or load five sample items to try the app.",
                color = Palette.Muted,
            )
            Spacer(Modifier.height(12.dp))
            OutlinedButton(onClick = onSeed, shape = RoundedCornerShape(6.dp)) { Text("Load sample items") }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AdminStockAlertsSheet(
    alerts: List<AdminStockNotification>,
    unreadCount: Int,
    onMarkAllRead: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var notifEnabled by remember { mutableStateOf(NotificationHelper.hasNotificationPermission(context)) }
    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        notifEnabled = granted && NotificationHelper.hasNotificationPermission(context)
        if (!granted) {
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                    }
                )
            }
        }
    }
    val fmt = remember { DateTimeFormatter.ofPattern("d MMM, HH:mm") }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Palette.Surface,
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
                    Text("Stock Activity Alerts", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "Live feed of stock IN, OUT, and expired disposals across your clinics",
                        style = MaterialTheme.typography.bodySmall,
                        color = Palette.Muted,
                    )
                }
                if (unreadCount > 0) {
                    TextButton(
                        onClick = onMarkAllRead,
                        modifier = Modifier.testTag("mark_all_admin_alerts_read"),
                    ) { Text("Mark read") }
                }
            }

            if (!notifEnabled) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Palette.WarnTint,
                    border = BorderStroke(1.dp, Palette.Warn.copy(alpha = 0.35f)),
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(painterResource(R.drawable.ic_notifications_off), contentDescription = null, tint = Palette.Warn)
                        Text(
                            "Device notifications are off. Enable to receive stock alerts.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Palette.Ink,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            onClick = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                } else {
                                    runCatching {
                                        context.startActivity(
                                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                                data = Uri.fromParts("package", context.packageName, null)
                                            }
                                        )
                                    }
                                }
                            },
                        ) { Text("Enable") }
                    }
                }
            }

            if (alerts.isEmpty()) {
                Text(
                    "No stock movements yet.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Palette.Muted,
                    modifier = Modifier.padding(vertical = 16.dp),
                )
            } else {
                LazyColumn(
                    Modifier.fillMaxWidth().heightIn(max = 380.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(alerts, key = { "${it.clinicId}_${it.transaction.id}" }) { entry ->
                        val tx = entry.transaction
                        val isIn = tx.type == TxType.IN
                        val isDisposed = tx.type == TxType.DISPOSED
                        val tagText = when {
                            isIn -> "+${tx.quantity} IN"
                            isDisposed -> "\u2212${tx.quantity} DISPOSED"
                            else -> "\u2212${tx.quantity} OUT"
                        }
                        val tagFg = when {
                            isIn -> Palette.Ok
                            isDisposed -> Palette.Warn
                            else -> Palette.Low
                        }
                        val tagBg = when {
                            isIn -> Palette.OkTint
                            isDisposed -> Palette.WarnTint
                            else -> Palette.LowTint
                        }
                        val verb = when {
                            isIn -> "Added by"
                            isDisposed -> "Disposed by"
                            else -> "Taken by"
                        }
                        val whenText = (tx.timestamp?.toDate()?.toInstant() ?: Instant.now())
                            .atZone(ZoneId.systemDefault())
                            .format(fmt)
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (entry.unread) Palette.ScrubTint.copy(alpha = 0.45f) else Palette.Paper,
                            border = BorderStroke(1.dp, if (entry.unread) Palette.Scrub.copy(alpha = 0.35f) else Palette.Rule),
                        ) {
                            Row(
                                Modifier.fillMaxWidth().padding(12.dp),
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                if (entry.unread) {
                                    Box(
                                        Modifier.padding(top = 6.dp).size(8.dp).background(Palette.Low, CircleShape)
                                    )
                                }
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Row(
                                        Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            entry.clinicName,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = Palette.ScrubDeep,
                                        )
                                        StatusTag(
                                            text = tagText,
                                            fg = tagFg,
                                            bg = tagBg,
                                        )
                                    }
                                    Text(tx.itemName, style = MaterialTheme.typography.titleSmall, color = Palette.Ink)
                                    val ward = tx.wardOrSupplier.trim().takeIf { it.isNotEmpty() }?.let { " · $it" }.orEmpty()
                                    Text(
                                        "$verb ${tx.staffName}$ward · $whenText",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Palette.Muted,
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LinkBarcodeSheet(
    barcode: String,
    items: List<InventoryItem>,
    onDismiss: () -> Unit,
    onSelect: (InventoryItem, (String) -> Unit) -> Unit,
) {
    var search by remember { mutableStateOf("") }
    var busyId by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    val filtered = remember(items, search) {
        val needle = search.trim()
        items.asSequence()
            .filter { !it.discontinued }
            .filter {
                needle.isEmpty() ||
                    it.name.contains(needle, ignoreCase = true) ||
                    it.itemCode.contains(needle, ignoreCase = true) ||
                    it.barcode.contains(needle, ignoreCase = true) ||
                    it.category.contains(needle, ignoreCase = true)
            }
            .sortedBy { it.name.lowercase() }
            .toList()
    }

    ModalBottomSheet(
        onDismissRequest = { if (busyId == null) onDismiss() },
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
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Link barcode to existing item", style = MaterialTheme.typography.titleLarge, color = Palette.Ink)
                Text(
                    "Choose the Central Store item for this box barcode:",
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.Muted,
                )
                Text(
                    barcode,
                    style = CodeStyle,
                    color = Palette.ScrubDeep,
                    modifier = Modifier.background(Palette.ScrubTint, RoundedCornerShape(4.dp)).padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }

            OutlinedTextField(
                value = search,
                onValueChange = { search = it; error = null },
                singleLine = true,
                placeholder = { Text("Search item name or Central Store code") },
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                trailingIcon = if (search.isNotEmpty()) ({
                    IconButton(onClick = { search = "" }) { Icon(Icons.Outlined.Close, "Clear search") }
                }) else null,
                shape = RoundedCornerShape(8.dp),
                colors = fieldColors(),
                modifier = Modifier.fillMaxWidth().testTag("link_barcode_search_input"),
            )

            error?.let {
                Text(it, color = Palette.Low, style = MaterialTheme.typography.bodySmall)
            }

            if (filtered.isEmpty()) {
                Text(
                    "No matching items found.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Palette.Muted,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
            } else {
                LazyColumn(
                    Modifier.fillMaxWidth().heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(filtered, key = { it.id }) { item ->
                        val isBusy = busyId == item.id
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = Palette.Paper,
                            border = BorderStroke(1.dp, Palette.Rule),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = busyId == null) {
                                    busyId = item.id
                                    error = null
                                    onSelect(item) { err ->
                                        busyId = null
                                        error = err
                                    }
                                }
                                .testTag("link_barcode_item_${item.id}"),
                        ) {
                            Row(
                                Modifier.fillMaxWidth().padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(item.name, style = MaterialTheme.typography.titleSmall, color = Palette.Ink, maxLines = 2)
                                    Text(
                                        if (item.barcode.isNotBlank()) {
                                            "${item.itemCode} · Current barcode: ${item.barcode}"
                                        } else {
                                            "${item.itemCode} · No barcode yet"
                                        },
                                        style = CodeStyle,
                                        color = Palette.Muted,
                                        maxLines = 2,
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    if (isBusy) "Linking…" else "Link",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = Palette.Scrub,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

