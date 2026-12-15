package com.nursestore.inventory

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nursestore.inventory.smartscan.DateValidationEngine
import com.nursestore.inventory.smartscan.SmartScanDraft
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

private enum class ScanFieldTarget { ITEM_CODE, BARCODE }
private enum class ItemDateTarget { MFG, EXPIRY }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddEditItemScreen(
    vm: InventoryViewModel,
    padding: PaddingValues,
    itemId: String?,
    presetCode: String?,
    onBack: () -> Unit,
    onScanCode: () -> Unit,
    onSmartScan: () -> Unit = {},
) {
    val items by vm.items.collectAsStateWithLifecycle()
    val batches by vm.batches.collectAsStateWithLifecycle()
    val activeUser by vm.activeStoreUser.collectAsStateWithLifecycle()
    val isFirebaseAdmin by vm.isFirebaseAdmin.collectAsStateWithLifecycle()
    val departments by vm.supplyDepartments.collectAsStateWithLifecycle()
    val existing = itemId?.let { id -> items.firstOrNull { it.id == id } }
    val itemBatches = remember(batches, existing?.id) {
        existing?.let { e -> batches.filter { it.itemId == e.id } }.orEmpty()
    }
    val isEdit = itemId != null
    val canManageDiscontinued = isEdit && isFirebaseAdmin && activeUser?.isAdminRole == true

    // When registering from an unknown scanned barcode, pre-fill Product Barcode so Central Store Item Code stays clean.
    var code by rememberSaveable { mutableStateOf("") }
    var barcode by rememberSaveable { mutableStateOf(presetCode.orEmpty()) }
    var name by rememberSaveable { mutableStateOf("") }
    var brand by rememberSaveable { mutableStateOf("") }
    var packageSize by rememberSaveable { mutableStateOf("") }
    var description by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf(Categories.all.first()) }
    var unit by rememberSaveable { mutableStateOf("Pieces") }
    var stock by rememberSaveable { mutableStateOf("0") }
    var reorder by rememberSaveable { mutableStateOf("10") }
    var maxQty by rememberSaveable { mutableStateOf("") }
    var batch by rememberSaveable { mutableStateOf("") }
    var mfgDate by rememberSaveable { mutableStateOf("") }
    var expiry by rememberSaveable { mutableStateOf("") }
    var bestBeforeDate by rememberSaveable { mutableStateOf("") }
    var dateReceived by rememberSaveable { mutableStateOf(LocalDate.now().toString()) }
    var supplyDeptId by rememberSaveable { mutableStateOf("") }
    var supplyDeptName by rememberSaveable { mutableStateOf("") }
    var discontinued by rememberSaveable { mutableStateOf(false) }
    var initialized by rememberSaveable { mutableStateOf(!isEdit) }
    var scanTarget by rememberSaveable { mutableStateOf(ScanFieldTarget.BARCODE) }
    var overwriteConfirmDraft by remember { mutableStateOf<SmartScanDraft?>(null) }

    LaunchedEffect(existing?.id) {
        if (!initialized && existing != null) {
            code = existing.itemCode
            barcode = existing.barcode
            name = existing.name
            brand = existing.brand
            packageSize = existing.packageSize
            description = existing.description
            category = existing.category
            unit = existing.unitOfMeasure
            stock = existing.currentStock.toString()
            reorder = existing.reorderLevel.toString()
            maxQty = if (existing.maxQuantity > 0) existing.maxQuantity.toString() else ""
            batch = existing.batchNumber
            mfgDate = existing.mfgDate
            expiry = existing.expiryDate
            val matchedDept = CsvHelper.resolveDepartment(existing, departments)
            supplyDeptId = matchedDept?.id ?: existing.supplyDepartmentId
            supplyDeptName = matchedDept?.name?.ifBlank { existing.supplyDepartmentName } ?: existing.supplyDepartmentName
            discontinued = existing.discontinued
            initialized = true
        }
    }

    fun applySmartScanDraft(draft: SmartScanDraft, overwriteManual: Boolean) {
        if (!isEdit && (overwriteManual || code.isBlank()) && draft.itemCode.isNotBlank()) code = draft.itemCode
        if ((overwriteManual || barcode.isBlank()) && draft.barcode.isNotBlank()) barcode = draft.barcode
        if ((overwriteManual || name.isBlank()) && draft.name.isNotBlank()) name = draft.name
        if ((overwriteManual || brand.isBlank()) && draft.brand.isNotBlank()) brand = draft.brand
        if ((overwriteManual || packageSize.isBlank()) && draft.packageSize.isNotBlank()) packageSize = draft.packageSize
        if ((overwriteManual || description.isBlank()) && draft.description.isNotBlank()) description = draft.description
        if ((overwriteManual || unit == "Pieces" || unit.isBlank()) && draft.unitOfMeasure.isNotBlank()) {
            unit = draft.unitOfMeasure
        }
        if (!isEdit && (overwriteManual || stock == "0" || stock.isBlank()) && draft.quantity > 0) {
            stock = draft.quantity.toString()
        }
        if ((overwriteManual || batch.isBlank()) && draft.batchNumber.isNotBlank()) batch = draft.batchNumber
        if ((overwriteManual || mfgDate.isBlank()) && draft.mfgDate.isNotBlank()) mfgDate = draft.mfgDate
        val scannedExpiry = draft.expiryDate.ifBlank { draft.bestBeforeDate }
        if ((overwriteManual || expiry.isBlank()) && scannedExpiry.isNotBlank()) expiry = scannedExpiry
        if (draft.bestBeforeDate.isNotBlank()) bestBeforeDate = draft.bestBeforeDate
        if (draft.dateReceived.isNotBlank()) dateReceived = draft.dateReceived
    }

    // A value returned from the quick barcode scanner fills whichever code field initiated the scan.
    val scanned by vm.pendingBarcode.collectAsStateWithLifecycle()
    LaunchedEffect(scanned) {
        scanned?.let { value ->
            when (scanTarget) {
                ScanFieldTarget.ITEM_CODE -> if (!isEdit) code = value
                ScanFieldTarget.BARCODE -> barcode = value
            }
            vm.consumePendingBarcode()
        }
    }

    // A full draft from Smart Product Scanner populates form without silently overwriting manual entries.
    val smartDraft by vm.pendingSmartScan.collectAsStateWithLifecycle()
    LaunchedEffect(smartDraft) {
        smartDraft?.let { draft ->
            val scannedExpiry = draft.expiryDate.ifBlank { draft.bestBeforeDate }
            val hasManualConflict =
                (!isEdit && code.isNotBlank() && draft.itemCode.isNotBlank() && code != draft.itemCode) ||
                (name.isNotBlank() && draft.name.isNotBlank() && name != draft.name) ||
                (barcode.isNotBlank() && draft.barcode.isNotBlank() && barcode != draft.barcode) ||
                (brand.isNotBlank() && draft.brand.isNotBlank() && brand != draft.brand) ||
                (packageSize.isNotBlank() && draft.packageSize.isNotBlank() && packageSize != draft.packageSize) ||
                (batch.isNotBlank() && draft.batchNumber.isNotBlank() && batch != draft.batchNumber) ||
                (mfgDate.isNotBlank() && draft.mfgDate.isNotBlank() && mfgDate != draft.mfgDate) ||
                (expiry.isNotBlank() && scannedExpiry.isNotBlank() && expiry != scannedExpiry)
            if (hasManualConflict) {
                overwriteConfirmDraft = draft
            } else {
                applySmartScanDraft(draft, overwriteManual = false)
            }
            vm.consumePendingSmartScan()
        }
    }

    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var activeDatePicker by remember { mutableStateOf<ItemDateTarget?>(null) }
    var categoryOpen by remember { mutableStateOf(false) }
    var storeOpen by remember { mutableStateOf(false) }
    var showAddStoreDialog by remember { mutableStateOf(false) }

    val barcodeConflict = remember(barcode, items, existing?.id) {
        vm.findBarcodeConflict(barcode, excludeItemId = existing?.id)
    }

    val dateValidation = remember(mfgDate, expiry) {
        DateValidationEngine.validate(mfgIso = mfgDate, expIso = expiry)
    }

    val stockInt = stock.toIntOrNull()
    val reorderInt = reorder.toIntOrNull()
    val maxQtyInt = if (maxQty.isBlank()) 0 else maxQty.toIntOrNull()
    val maxQtyTooLow = maxQtyInt != null && maxQtyInt > 0 && reorderInt != null && maxQtyInt < reorderInt
    val valid = code.isNotBlank() &&
        name.isNotBlank() &&
        barcodeConflict == null &&
        dateValidation.isValid &&
        reorderInt != null && reorderInt >= 0 &&
        maxQtyInt != null && maxQtyInt >= 0 &&
        !maxQtyTooLow &&
        (isEdit || (stockInt != null && stockInt >= 0)) &&
        !saving

    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(padding)
            .consumeWindowInsets(padding)
            .imePadding(),
    ) {
        TopAppBar(
            title = { Text(if (isEdit) "Edit item" else "New item", style = MaterialTheme.typography.titleLarge) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") } },
            actions = {
                TextButton(
                    onClick = onSmartScan,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("topbar_smart_scan_button"),
                ) {
                    Icon(
                        painterResource(R.drawable.ic_qr_code_scanner),
                        contentDescription = null,
                        tint = Palette.Scrub,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Smart Scan", color = Palette.ScrubDeep, fontWeight = FontWeight.SemiBold)
                }
            },
            windowInsets = WindowInsets(0, 0, 0, 0),
            colors = TopAppBarDefaults.topAppBarColors(containerColor = Palette.Surface),
        )
        HorizontalDivider(color = Palette.Rule)

        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            OutlinedButton(
                onClick = onSmartScan,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, Palette.Scrub),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("open_smart_scanner_from_form"),
            ) {
                Icon(
                    painterResource(R.drawable.ic_qr_code_scanner),
                    contentDescription = null,
                    tint = Palette.Scrub,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    if (isEdit) "Fill missing details with Smart Scan" else "Smart Scan Product Label",
                    color = Palette.ScrubDeep,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            OutlinedTextField(
                value = code,
                onValueChange = { code = it; error = null },
                label = { Text("Item code (Central Store)") },
                placeholder = { Text("e.g. CS-IV-001") },
                singleLine = true,
                readOnly = isEdit,
                colors = fieldColors(),
                modifier = Modifier.fillMaxWidth().testTag("item_code_input"),
                supportingText = {
                    if (isEdit) {
                        Text("Central Store ID stays fixed so CSV imports and history remain linked.")
                    } else if (code.isBlank() && barcode.isNotBlank()) {
                        Text("Enter the Central Store code, or reuse the barcode.")
                    } else {
                        Text("Unique code assigned by the Central Store.")
                    }
                },
                trailingIcon = if (!isEdit) ({
                    IconButton(
                        onClick = {
                            scanTarget = ScanFieldTarget.ITEM_CODE
                            onScanCode()
                        },
                        modifier = Modifier.testTag("scan_item_code_button"),
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_qr_code_scanner),
                            contentDescription = "Scan Central Store item code",
                            tint = Palette.Scrub,
                        )
                    }
                }) else null,
            )

            if (!isEdit && code.isBlank() && barcode.isNotBlank()) {
                TextButton(
                    onClick = { code = barcode },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("use_barcode_as_item_code"),
                ) {
                    Text("No Central Store code? Use barcode as item code")
                }
            }

            OutlinedTextField(
                value = barcode,
                onValueChange = { barcode = it; error = null },
                label = { Text("Product barcode (optional)") },
                placeholder = { Text("Scan box EAN / UPC / GS1 barcode") },
                singleLine = true,
                isError = barcodeConflict != null,
                colors = fieldColors(),
                modifier = Modifier.fillMaxWidth().testTag("product_barcode_input"),
                supportingText = {
                    if (barcodeConflict != null) {
                        Text("Already assigned to ${barcodeConflict.name} (${barcodeConflict.itemCode}).")
                    } else {
                        Text("Editable anytime if a supplier brand changes box barcodes.")
                    }
                },
                trailingIcon = {
                    Row {
                        if (barcode.isNotEmpty()) {
                            IconButton(onClick = { barcode = ""; error = null }) {
                                Icon(Icons.Outlined.Close, "Clear product barcode")
                            }
                        }
                        IconButton(
                            onClick = {
                                scanTarget = ScanFieldTarget.BARCODE
                                onScanCode()
                            },
                            modifier = Modifier.testTag("scan_product_barcode_button"),
                        ) {
                            Icon(
                                painterResource(R.drawable.ic_qr_code_scanner),
                                contentDescription = "Scan product barcode",
                                tint = Palette.Scrub,
                            )
                        }
                    }
                },
            )

            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Item name") },
                singleLine = true,
                colors = fieldColors(),
                modifier = Modifier.fillMaxWidth().testTag("item_name_input"),
            )

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = brand,
                    onValueChange = { brand = it },
                    label = { Text("Brand (optional)") },
                    singleLine = true,
                    colors = fieldColors(),
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = packageSize,
                    onValueChange = { packageSize = it },
                    label = { Text("Package size (optional)") },
                    singleLine = true,
                    colors = fieldColors(),
                    modifier = Modifier.weight(1f),
                )
            }

            OutlinedTextField(
                value = description,
                onValueChange = { description = it },
                label = { Text("Description (optional)") },
                maxLines = 2,
                colors = fieldColors(),
                modifier = Modifier.fillMaxWidth(),
            )

            ExposedDropdownMenuBox(expanded = categoryOpen, onExpandedChange = { categoryOpen = it }) {
                OutlinedTextField(
                    value = category,
                    onValueChange = {},
                    readOnly = true,
                    label = { Text("Category") },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(categoryOpen) },
                    colors = fieldColors(),
                    modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).fillMaxWidth(),
                )
                ExposedDropdownMenu(expanded = categoryOpen, onDismissRequest = { categoryOpen = false }) {
                    Categories.all.forEach { c ->
                        DropdownMenuItem(text = { Text(c) }, onClick = { category = c; categoryOpen = false })
                    }
                }
            }

            ExposedDropdownMenuBox(expanded = storeOpen, onExpandedChange = { storeOpen = it }) {
                OutlinedTextField(
                    value = supplyDeptName.ifBlank { "Not assigned" },
                    onValueChange = {},
                    readOnly = true,
                    label = { Text("Supply store / location (optional)") },
                    supportingText = { Text("Used inside the low-stock reorder CSV only.") },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(storeOpen) },
                    colors = fieldColors(),
                    modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).fillMaxWidth().testTag("supply_store_dropdown"),
                )
                ExposedDropdownMenu(expanded = storeOpen, onDismissRequest = { storeOpen = false }) {
                    DropdownMenuItem(
                        text = { Text("Not assigned") },
                        onClick = {
                            supplyDeptId = ""
                            supplyDeptName = ""
                            storeOpen = false
                        },
                    )
                    departments.forEach { dept ->
                        DropdownMenuItem(
                            text = { Text(dept.name) },
                            onClick = {
                                supplyDeptId = dept.id
                                supplyDeptName = dept.name
                                storeOpen = false
                            },
                        )
                    }
                    HorizontalDivider(color = Palette.Rule)
                    DropdownMenuItem(
                        text = { Text("+ Add new store", color = Palette.ScrubDeep, fontWeight = FontWeight.SemiBold) },
                        onClick = {
                            storeOpen = false
                            showAddStoreDialog = true
                        },
                    )
                }
            }

            OutlinedTextField(
                value = unit,
                onValueChange = { unit = it },
                label = { Text("Unit") },
                singleLine = true,
                colors = fieldColors(),
                modifier = Modifier.fillMaxWidth(),
            )

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = reorder,
                    onValueChange = { reorder = it.filter(Char::isDigit).take(7) },
                    label = { Text("Reorder level") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    colors = fieldColors(),
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = maxQty,
                    onValueChange = { maxQty = it.filter(Char::isDigit).take(7) },
                    label = { Text("Max qty (optional)") },
                    placeholder = { Text("Not set") },
                    singleLine = true,
                    isError = maxQtyTooLow,
                    supportingText = if (maxQtyTooLow) ({
                        Text("Must be \u2265 reorder level")
                    }) else null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    colors = fieldColors(),
                    modifier = Modifier.weight(1f).testTag("max_quantity_input"),
                )
            }

            OutlinedTextField(
                value = stock,
                onValueChange = { stock = it.filter(Char::isDigit).take(7) },
                label = { Text(if (isEdit) "Current stock" else "Opening stock") },
                singleLine = true,
                readOnly = isEdit,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                supportingText = if (isEdit) ({ Text("Change this with Stock IN or OUT so the history stays complete.") }) else null,
                colors = fieldColors(),
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = batch,
                onValueChange = { batch = it },
                label = { Text("Batch number") },
                singleLine = true,
                colors = fieldColors(),
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = mfgDate,
                onValueChange = {},
                readOnly = true,
                label = { Text("Manufacturing date (MFG, optional)") },
                placeholder = { Text("Not set") },
                singleLine = true,
                colors = fieldColors(),
                modifier = Modifier.fillMaxWidth(),
                trailingIcon = {
                    Row {
                        if (mfgDate.isNotEmpty()) {
                            IconButton(onClick = { mfgDate = "" }) { Icon(Icons.Outlined.Close, "Clear MFG date") }
                        }
                        IconButton(onClick = { activeDatePicker = ItemDateTarget.MFG }) {
                            Icon(painterResource(R.drawable.ic_calendar_month), "Pick MFG date", tint = Palette.Scrub)
                        }
                    }
                },
            )

            OutlinedTextField(
                value = expiry,
                onValueChange = {},
                readOnly = true,
                label = { Text("Expiry date") },
                placeholder = { Text("Not set") },
                isError = !dateValidation.isValid,
                supportingText = if (!dateValidation.isValid) ({
                    Text(dateValidation.errors.firstOrNull().orEmpty())
                }) else null,
                singleLine = true,
                colors = fieldColors(),
                modifier = Modifier.fillMaxWidth(),
                trailingIcon = {
                    Row {
                        if (expiry.isNotEmpty()) {
                            IconButton(onClick = { expiry = "" }) { Icon(Icons.Outlined.Close, "Clear date") }
                        }
                        IconButton(onClick = { activeDatePicker = ItemDateTarget.EXPIRY }) {
                            Icon(painterResource(R.drawable.ic_calendar_month), "Pick expiry date", tint = Palette.Scrub)
                        }
                    }
                },
            )

            if (isEdit && itemBatches.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = Palette.Surface,
                    border = BorderStroke(1.dp, Palette.Rule),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "Tracked batches (FEFO order)",
                            style = MaterialTheme.typography.titleSmall,
                            color = Palette.Ink,
                        )
                        itemBatches.forEach { b ->
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        b.batchNumber.ifBlank { "No batch code" },
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = Palette.Ink,
                                    )
                                    val dates = listOfNotNull(
                                        b.mfgDate.takeIf { it.isNotBlank() }?.let { "MFG $it" },
                                        b.effectiveExpiryDate.takeIf { it.isNotBlank() }?.let { "EXP $it" },
                                    ).joinToString(" · ")
                                    if (dates.isNotBlank()) {
                                        Text(dates, style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
                                    }
                                }
                                StatusTag(
                                    text = "${b.quantity} ${unit.lowercase()}",
                                    fg = if (b.quantity > 0) Palette.ScrubDeep else Palette.Muted,
                                    bg = if (b.quantity > 0) Palette.ScrubTint else Palette.Paper,
                                )
                            }
                        }
                    }
                }
            }

            if (canManageDiscontinued) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (discontinued) Palette.WarnTint else Palette.Surface,
                    border = BorderStroke(1.dp, if (discontinued) Palette.Warn else Palette.Rule),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    "Discontinue item",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = Palette.Ink,
                                )
                                if (discontinued) {
                                    StatusTag("Discontinued", Palette.Warn, Palette.WarnTint)
                                }
                            }
                            Text(
                                when {
                                    discontinued ->
                                        "Hidden from active stock lists and blocked from new Stock IN. History stays intact."
                                    (existing?.currentStock ?: 0) > 0 ->
                                        "Stops reorders and new Stock IN. Remaining ${existing?.currentStock} on hand can still be used or disposed."
                                    else ->
                                        "Marks this supply unavailable so nurses do not see or reorder it."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = Palette.Muted,
                            )
                        }
                        Switch(
                            checked = discontinued,
                            onCheckedChange = { discontinued = it },
                            modifier = Modifier.testTag("discontinued_switch"),
                        )
                    }
                }
            } else if (isEdit && discontinued) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = Palette.WarnTint,
                    border = BorderStroke(1.dp, Palette.Warn),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        "This item is marked discontinued by Clinic Admin. New Stock IN is disabled.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Palette.Ink,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }

            error?.let { Text(it, color = Palette.Low) }
        }

        HorizontalDivider(color = Palette.Rule)
        Column(Modifier.fillMaxWidth().background(Palette.Surface).padding(20.dp)) {
            Button(
                enabled = valid,
                onClick = {
                    val item = InventoryItem(
                        id = existing?.id ?: docIdFor(code),
                        itemCode = code.trim(),
                        barcode = barcode.trim(),
                        name = name.trim(),
                        brand = brand.trim(),
                        description = description.trim(),
                        packageSize = packageSize.trim(),
                        category = category,
                        unitOfMeasure = unit.trim().ifBlank { "Pieces" },
                        currentStock = stockInt ?: existing?.currentStock ?: 0,
                        reorderLevel = reorderInt ?: 0,
                        maxQuantity = maxQtyInt ?: 0,
                        batchNumber = batch.trim(),
                        mfgDate = mfgDate.trim(),
                        expiryDate = expiry,
                        supplyDepartmentId = supplyDeptId.trim(),
                        supplyDepartmentName = supplyDeptName.trim(),
                        discontinued = discontinued,
                    )
                    saving = true
                    error = null
                    val done: (String?) -> Unit = { err ->
                        saving = false
                        if (err == null) onBack() else error = err
                    }
                    if (isEdit) {
                        val toggledDiscontinued = existing != null && discontinued != existing.discontinued
                        vm.updateItem(item, includeDiscontinued = toggledDiscontinued, onResult = done)
                    } else {
                        vm.createItem(
                            item = item,
                            bestBeforeDate = bestBeforeDate,
                            dateReceived = dateReceived,
                            onResult = done,
                        )
                    }
                },
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("save_item_button"),
            ) {
                if (saving) {
                    CircularProgressIndicator(Modifier.heightIn(max = 20.dp), strokeWidth = 2.dp, color = Palette.OnAccent)
                } else {
                    Text(if (isEdit) "Save changes" else "Add item", style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }

    activeDatePicker?.let { target ->
        val currentValue = if (target == ItemDateTarget.MFG) mfgDate else expiry
        val state = rememberDatePickerState(
            initialSelectedDateMillis = runCatching {
                LocalDate.parse(currentValue).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            }.getOrNull()
        )
        DatePickerDialog(
            onDismissRequest = { activeDatePicker = null },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let {
                        val picked = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().toString()
                        if (target == ItemDateTarget.MFG) mfgDate = picked else expiry = picked
                    }
                    activeDatePicker = null
                }) { Text("Set date") }
            },
            dismissButton = { TextButton(onClick = { activeDatePicker = null }) { Text("Cancel") } },
        ) { DatePicker(state) }
    }

    overwriteConfirmDraft?.let { pending ->
        AlertDialog(
            onDismissRequest = { overwriteConfirmDraft = null },
            title = { Text("Apply Smart Scan data?") },
            text = {
                Text(
                    "Some fields already contain manually entered text. Choose whether to fill blank fields only or replace them with scanned values."
                )
            },
            confirmButton = {
                Button(onClick = {
                    applySmartScanDraft(pending, overwriteManual = false)
                    overwriteConfirmDraft = null
                }) { Text("Fill blank only") }
            },
            dismissButton = {
                TextButton(onClick = {
                    applySmartScanDraft(pending, overwriteManual = true)
                    overwriteConfirmDraft = null
                }) { Text("Replace with scan") }
            },
        )
    }

    if (showAddStoreDialog) {
        SupplyDepartmentEditorDialog(
            existing = null,
            onDismiss = { showAddStoreDialog = false },
            onSave = { storeName, person, phone, email, onError ->
                vm.saveSupplyDepartment(
                    name = storeName,
                    responsiblePerson = person,
                    contactNumber = phone,
                    email = email,
                ) { res ->
                    res.onSuccess { saved ->
                        supplyDeptId = saved.id
                        supplyDeptName = saved.name
                        showAddStoreDialog = false
                    }.onFailure { err ->
                        onError(err.message ?: "Could not save store.")
                    }
                }
            },
        )
    }
}
