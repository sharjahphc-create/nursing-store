package com.nursestore.inventory

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.nursestore.inventory.smartscan.DateValidationEngine

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TransactionSheet(
    item: InventoryItem,
    initialType: String,
    savedStaff: String,
    activeUser: StoreUser? = null,
    itemBatches: List<InventoryBatch> = emptyList(),
    prefillRequest: SheetRequest? = null,
    onSmartScanBatch: () -> Unit = {},
    onDismiss: () -> Unit,
    onSubmit: (TxForm, (String?) -> Unit) -> Unit,
) {
    val activeBatches = remember(itemBatches) {
        itemBatches.filter { it.quantity > 0 }.sortedWith(
            compareBy<InventoryBatch>(
                { it.effectiveExpiryDate.ifBlank { "9999-12-31" } },
                { it.dateReceived.ifBlank { "9999-12-31" } },
            )
        )
    }

    var type by rememberSaveable(item.id, initialType) { mutableStateOf(initialType) }
    var qty by rememberSaveable(item.id, initialType, prefillRequest?.prefillQty) {
        val defaultQty = when {
            prefillRequest?.prefillQty != null && prefillRequest.prefillQty > 0 ->
                prefillRequest.prefillQty.toString()
            initialType == TxType.DISPOSED && item.currentStock > 0 ->
                item.currentStock.toString()
            else -> "1"
        }
        mutableStateOf(defaultQty)
    }
    var staff by rememberSaveable(activeUser?.id) { mutableStateOf(activeUser?.name ?: savedStaff) }
    var party by rememberSaveable(item.id, initialType) {
        mutableStateOf(if (initialType == TxType.DISPOSED) DisposalReasons.all.first() else "")
    }
    var batch by rememberSaveable(item.id, prefillRequest?.prefillBatch) {
        mutableStateOf(prefillRequest?.prefillBatch.orEmpty())
    }
    var newMfg by rememberSaveable(item.id, prefillRequest?.prefillMfgDate) {
        mutableStateOf(prefillRequest?.prefillMfgDate.orEmpty())
    }
    var newExpiry by rememberSaveable(item.id, prefillRequest?.prefillExpiryDate) {
        mutableStateOf(prefillRequest?.prefillExpiryDate.orEmpty())
    }
    var selectedBatchId by rememberSaveable(item.id, initialType) {
        mutableStateOf<String?>(null)
    }
    var notes by rememberSaveable(item.id) { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(prefillRequest?.prefillVersion) {
        val req = prefillRequest ?: return@LaunchedEffect
        if (req.prefillVersion != 0L) {
            type = req.type
            if (req.prefillQty != null && req.prefillQty > 0) qty = req.prefillQty.toString()
            if (req.prefillBatch.isNotBlank()) batch = req.prefillBatch
            if (req.prefillMfgDate.isNotBlank()) newMfg = req.prefillMfgDate
            if (req.prefillExpiryDate.isNotBlank()) newExpiry = req.prefillExpiryDate
            error = null
        }
    }

    val q = qty.toIntOrNull()
    val isOut = type == TxType.OUT
    val isIn = type == TxType.IN
    val isDisposed = type == TxType.DISPOSED
    val subtractsStock = isOut || isDisposed
    val expiryState = item.expiryState()
    val isExpired = expiryState == ExpiryState.EXPIRED

    val expiryParse = remember(newExpiry) {
        if (newExpiry.isBlank()) null else CsvHelper.parseExpiryDate(newExpiry)
    }
    val mfgParse = remember(newMfg) {
        if (newMfg.isBlank()) null else CsvHelper.parseExpiryDate(newMfg)
    }
    val invalidNewExpiry = isIn && expiryParse != null && !expiryParse.valid
    val invalidNewMfg = isIn && mfgParse != null && !mfgParse.valid
    val dateValidation = remember(mfgParse, expiryParse, isIn) {
        if (!isIn || mfgParse == null || !mfgParse.valid || expiryParse == null || !expiryParse.valid) {
            null
        } else {
            DateValidationEngine.validate(mfgIso = mfgParse.isoDate, expIso = expiryParse.isoDate)
        }
    }
    val dateOrderError = dateValidation?.errors?.firstOrNull()

    val blockedExpiredOut = isExpired && isOut
    val blockedDiscontinuedIn = item.discontinued && isIn
    val blockedDiscontinuedEmpty = item.discontinued && item.currentStock == 0
    val overdraw = subtractsStock && q != null && q > item.currentStock
    val needsDisposalMethod = isDisposed && party.isBlank()
    val valid = q != null &&
        q > 0 &&
        staff.isNotBlank() &&
        !overdraw &&
        !blockedExpiredOut &&
        !blockedDiscontinuedIn &&
        !blockedDiscontinuedEmpty &&
        !needsDisposalMethod &&
        !invalidNewExpiry &&
        !invalidNewMfg &&
        dateOrderError == null &&
        !busy

    fun switchTo(target: String) {
        type = target
        error = null
        if (target == TxType.DISPOSED) {
            if (item.currentStock > 0) qty = item.currentStock.toString()
            if (party.isBlank() || party !in DisposalReasons.all) {
                party = DisposalReasons.all.first()
            }
        } else if (party in DisposalReasons.all) {
            party = ""
        }
    }

    ModalBottomSheet(
        onDismissRequest = { if (!busy) onDismiss() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Palette.Surface,
        shape = RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(item.name, style = MaterialTheme.typography.titleLarge, color = Palette.Ink)
                val codeLine = if (item.barcode.isNotBlank() && !item.barcode.equals(item.itemCode, ignoreCase = true)) {
                    "${item.itemCode} · ${item.barcode}"
                } else {
                    item.itemCode
                }
                Text(codeLine, style = CodeStyle, color = Palette.Muted)
                Spacer(Modifier.height(4.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        "${item.currentStock} ${item.unitOfMeasure.lowercase()} on hand",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Palette.Muted,
                    )
                    if (item.discontinued) {
                        StatusTag("Discontinued", Palette.Warn, Palette.WarnTint)
                    }
                    if (isExpired) {
                        StatusTag("Expired ${item.expiryDate}", Palette.Low, Palette.LowTint)
                    } else if (expiryState == ExpiryState.SOON) {
                        StatusTag("Expires ${item.expiryDate}", Palette.Warn, Palette.WarnTint)
                    }
                }
            }

            if (item.discontinued) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = Palette.WarnTint,
                    border = BorderStroke(1.dp, Palette.Warn),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            "Discontinued item",
                            style = MaterialTheme.typography.titleSmall,
                            color = Palette.Warn,
                        )
                        Text(
                            if (item.currentStock > 0) {
                                "New Stock IN is blocked for discontinued supplies. You can still issue usable stock OUT or Dispose expired units."
                            } else {
                                "This item is discontinued with 0 on hand. An Admin must reactivate it in Edit item before restocking."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = Palette.Ink,
                        )
                    }
                }
            }

            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                val options = listOf(
                    Triple(TxType.OUT, "OUT (\u2212)", "tx_type_out"),
                    Triple(TxType.IN, "IN (+)", "tx_type_in"),
                    Triple(TxType.DISPOSED, "Dispose", "tx_type_disposed"),
                )
                options.forEachIndexed { i, (t, label, tag) ->
                    SegmentedButton(
                        selected = type == t,
                        enabled = !(item.discontinued && t == TxType.IN),
                        onClick = { switchTo(t) },
                        shape = SegmentedButtonDefaults.itemShape(i, options.size),
                        colors = SegmentedButtonDefaults.colors(
                            activeContainerColor = Palette.ScrubTint,
                            activeContentColor = Palette.ScrubDeep,
                            activeBorderColor = Palette.Scrub,
                            inactiveBorderColor = Palette.Rule,
                        ),
                        label = { Text(label, maxLines = 1) },
                        modifier = Modifier.testTag(tag),
                    )
                }
            }

            if (subtractsStock && activeBatches.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        if (activeBatches.size > 1) {
                            "Batch deduction (FEFO earliest expiry first, or pick a batch):"
                        } else {
                            "Batch on hand:"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = Palette.Muted,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        FilterChip(
                            selected = selectedBatchId == null,
                            onClick = { selectedBatchId = null },
                            label = { Text("Auto FEFO") },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = Palette.ScrubTint,
                                selectedLabelColor = Palette.ScrubDeep,
                            ),
                        )
                        activeBatches.forEach { b ->
                            val label = buildString {
                                append(b.batchNumber.ifBlank { "Batch" })
                                append(" (${b.quantity})")
                                if (b.effectiveExpiryDate.isNotBlank()) {
                                    append(" · Exp ${b.effectiveExpiryDate}")
                                }
                            }
                            FilterChip(
                                selected = selectedBatchId == b.id,
                                onClick = {
                                    selectedBatchId = b.id
                                    if (isDisposed) qty = b.quantity.toString()
                                },
                                label = { Text(label) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = Palette.ScrubTint,
                                    selectedLabelColor = Palette.ScrubDeep,
                                ),
                            )
                        }
                    }
                }
            }

            if (blockedExpiredOut) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = Palette.LowTint,
                    border = BorderStroke(1.dp, Palette.Low),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_delete),
                                contentDescription = null,
                                tint = Palette.Low,
                                modifier = Modifier.size(20.dp),
                            )
                            Text(
                                "Expired on ${item.expiryDate} — do not dispense",
                                style = MaterialTheme.typography.titleSmall,
                                color = Palette.Low,
                            )
                        }
                        Text(
                            if (item.currentStock > 0) {
                                "Expired supplies cannot be issued to patients. Record a disposal to deplete this batch, or switch to IN (+) to log a fresh batch."
                            } else {
                                "This batch is expired and out of stock. Switch to IN (+) to restock a new batch with an updated expiry date."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = Palette.Ink,
                        )
                        if (item.currentStock > 0) {
                            OutlinedButton(
                                onClick = { switchTo(TxType.DISPOSED) },
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, Palette.Low),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("switch_to_dispose_button"),
                            ) {
                                Text("Switch to Dispose (${item.currentStock} on hand)", color = Palette.Low, fontWeight = FontWeight.SemiBold)
                            }
                        } else {
                            OutlinedButton(
                                onClick = { switchTo(TxType.IN) },
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, Palette.Ok),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("switch_to_restock_button"),
                            ) {
                                Text("Switch to Stock IN (New Batch)", color = Palette.Ok, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            } else if (isDisposed && item.currentStock == 0) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = Palette.ScrubTint,
                    border = BorderStroke(1.dp, Palette.Rule),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            "No stock left to dispose. Switch to IN (+) when a fresh batch arrives to update the stock count and expiry date.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Palette.Ink,
                        )
                        OutlinedButton(
                            onClick = { switchTo(TxType.IN) },
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, Palette.Scrub),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        ) {
                            Text("Restock new batch", color = Palette.ScrubDeep, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedIconButton(
                        onClick = { qty = ((q ?: 1) - 1).coerceAtLeast(1).toString() },
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(painterResource(R.drawable.ic_remove), "Decrease quantity")
                    }
                    OutlinedTextField(
                        value = qty,
                        onValueChange = { qty = it.filter(Char::isDigit).take(6) },
                        label = { Text(if (isDisposed) "Quantity to dispose" else "Quantity") },
                        singleLine = true,
                        isError = overdraw,
                        supportingText = if (overdraw) ({ Text("Only ${item.currentStock} on hand.") }) else null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        textStyle = MaterialTheme.typography.titleLarge.copy(textAlign = TextAlign.Center),
                        colors = fieldColors(),
                        modifier = Modifier.weight(1f).testTag("tx_quantity_input"),
                    )
                    OutlinedIconButton(
                        onClick = {
                            val next = (q ?: 0) + 1
                            qty = if (subtractsStock && item.currentStock > 0) {
                                next.coerceAtMost(item.currentStock).toString()
                            } else {
                                next.toString()
                            }
                        },
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(Icons.Outlined.Add, "Increase quantity")
                    }
                }
                if (isDisposed && item.currentStock > 0 && q != item.currentStock) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(
                            onClick = { qty = item.currentStock.toString() },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("dispose_all_button"),
                        ) {
                            Text("Dispose all (${item.currentStock})")
                        }
                    }
                }
            }

            OutlinedTextField(
                value = staff,
                onValueChange = { if (activeUser == null) staff = it },
                readOnly = activeUser != null,
                label = { Text(if (activeUser != null) "Recorded by (PIN verified)" else "Nurse name or ID (required)") },
                supportingText = if (activeUser != null) ({
                    Text("Role: ${if (activeUser.isAdminRole) "Admin" else "Staff"}")
                }) else null,
                singleLine = true,
                colors = fieldColors(),
                modifier = Modifier.fillMaxWidth(),
            )

            if (isDisposed) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Disposal method",
                        style = MaterialTheme.typography.labelLarge,
                        color = Palette.Ink,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        DisposalReasons.all.forEach { reason ->
                            val selected = party.equals(reason, ignoreCase = true)
                            FilterChip(
                                selected = selected,
                                onClick = { party = reason },
                                label = { Text(reason) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = Palette.ScrubTint,
                                    selectedLabelColor = Palette.ScrubDeep,
                                ),
                                border = FilterChipDefaults.filterChipBorder(
                                    enabled = true,
                                    selected = selected,
                                    borderColor = Palette.Rule,
                                    selectedBorderColor = Palette.Scrub,
                                ),
                            )
                        }
                    }
                    OutlinedTextField(
                        value = party,
                        onValueChange = { party = it },
                        label = { Text("Disposal destination / method (required)") },
                        singleLine = true,
                        colors = fieldColors(),
                        modifier = Modifier.fillMaxWidth().testTag("tx_disposal_method_input"),
                    )
                }
            } else {
                OutlinedTextField(
                    value = party,
                    onValueChange = { party = it },
                    label = { Text(if (isOut) "Ward or destination" else "Supplier") },
                    singleLine = true,
                    colors = fieldColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            if (isIn) {
                OutlinedButton(
                    onClick = onSmartScanBatch,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, Palette.Scrub),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("tx_smart_scan_batch_button"),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_qr_code_scanner),
                        contentDescription = null,
                        tint = Palette.Scrub,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "Smart Scan Box (LOT / MFG / EXP)",
                        color = Palette.ScrubDeep,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                OutlinedTextField(
                    value = batch,
                    onValueChange = { batch = it },
                    label = { Text("New batch / lot number (optional)") },
                    singleLine = true,
                    colors = fieldColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = newMfg,
                    onValueChange = { newMfg = it; error = null },
                    label = { Text("Manufacturing date MFG (optional)") },
                    placeholder = { Text("YYYY-MM-DD (e.g. 2026-10-12)") },
                    isError = invalidNewMfg,
                    supportingText = if (invalidNewMfg) ({
                        Text("Enter a valid date like 2026-10-12 or 12-10-2026.")
                    }) else if (mfgParse != null && mfgParse.reformatted) ({
                        Text("Will save as ${mfgParse.isoDate}")
                    }) else null,
                    singleLine = true,
                    colors = fieldColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = newExpiry,
                    onValueChange = { newExpiry = it; error = null },
                    label = { Text("New expiry / best before date (optional)") },
                    placeholder = { Text("YYYY-MM-DD (e.g. 2028-12-20)") },
                    leadingIcon = {
                        Icon(
                            painter = painterResource(R.drawable.ic_calendar_month),
                            contentDescription = null,
                            tint = Palette.Muted,
                        )
                    },
                    isError = invalidNewExpiry || dateOrderError != null,
                    supportingText = {
                        when {
                            dateOrderError != null -> Text(dateOrderError)
                            invalidNewExpiry -> Text("Enter a valid date like 2028-12-20 or 20-12-2028.")
                            expiryParse != null && expiryParse.reformatted ->
                                Text("Will save as ${expiryParse.isoDate}")
                            isExpired ->
                                Text("Adds a separate batch; FEFO updates expiry once expired batch is cleared.")
                        }
                    },
                    singleLine = true,
                    colors = fieldColors(),
                    modifier = Modifier.fillMaxWidth().testTag("tx_new_expiry_input"),
                )
            }

            OutlinedTextField(
                value = notes,
                onValueChange = { notes = it },
                label = { Text(if (isDisposed) "Disposal notes / witness (optional)" else "Notes (optional)") },
                supportingText = if (isDisposed && (item.batchNumber.isNotBlank() || item.expiryDate.isNotBlank())) ({
                    val snapshot = listOfNotNull(
                        item.batchNumber.takeIf { it.isNotBlank() }?.let { "Batch $it" },
                        item.expiryDate.takeIf { it.isNotBlank() }?.let { "Exp $it" },
                    ).joinToString(" · ")
                    Text("Audit log automatically records: $snapshot")
                }) else null,
                minLines = 2,
                maxLines = 3,
                colors = fieldColors(),
                modifier = Modifier.fillMaxWidth(),
            )

            error?.let {
                Text(
                    it,
                    color = Palette.Low,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            val buttonColor = when {
                isIn -> Palette.Ok
                else -> Palette.Low
            }
            val buttonLabel = when {
                isDisposed && isExpired -> "Dispose expired stock"
                isDisposed -> "Record disposal"
                isOut -> "Record stock out"
                else -> "Record stock in"
            }

            Button(
                enabled = valid,
                onClick = {
                    busy = true
                    error = null
                    onSubmit(
                        TxForm(
                            type = type,
                            quantity = q!!,
                            staff = staff.trim(),
                            wardOrSupplier = party.trim(),
                            notes = notes.trim(),
                            batch = batch.trim(),
                            newExpiryDate = if (isIn) newExpiry.trim() else "",
                            preferredBatchId = if (subtractsStock) selectedBatchId else null,
                            newMfgDate = if (isIn && mfgParse?.valid == true) mfgParse.isoDate else "",
                            newBestBeforeDate = if (isIn) prefillRequest?.prefillBestBeforeDate.orEmpty() else "",
                        )
                    ) { err ->
                        busy = false
                        error = err
                    }
                },
                shape = RoundedCornerShape(8.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = buttonColor,
                    contentColor = Palette.OnAccent,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .testTag("tx_submit_button"),
            ) {
                if (busy) {
                    CircularProgressIndicator(
                        Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = Palette.OnAccent,
                    )
                } else {
                    Text(buttonLabel, style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }
}
