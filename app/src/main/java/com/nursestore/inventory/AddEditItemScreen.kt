package com.nursestore.inventory

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.QrCodeScanner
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
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddEditItemScreen(
    vm: InventoryViewModel,
    padding: PaddingValues,
    itemId: String?,
    presetCode: String?,
    onBack: () -> Unit,
    onScanCode: () -> Unit,
) {
    val items by vm.items.collectAsStateWithLifecycle()
    val existing = itemId?.let { id -> items.firstOrNull { it.id == id } }
    val isEdit = itemId != null

    var code by rememberSaveable { mutableStateOf(presetCode.orEmpty()) }
    var name by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf(Categories.all.first()) }
    var unit by rememberSaveable { mutableStateOf("Pieces") }
    var stock by rememberSaveable { mutableStateOf("0") }
    var reorder by rememberSaveable { mutableStateOf("10") }
    var batch by rememberSaveable { mutableStateOf("") }
    var expiry by rememberSaveable { mutableStateOf("") }
    var initialized by rememberSaveable { mutableStateOf(!isEdit) }

    LaunchedEffect(existing?.id) {
        if (!initialized && existing != null) {
            code = existing.itemCode; name = existing.name; category = existing.category
            unit = existing.unitOfMeasure; stock = existing.currentStock.toString()
            reorder = existing.reorderLevel.toString(); batch = existing.batchNumber
            expiry = existing.expiryDate; initialized = true
        }
    }

    // A barcode returned from the scanner fills the code field.
    val scanned by vm.pendingBarcode.collectAsStateWithLifecycle()
    LaunchedEffect(scanned) { scanned?.let { code = it; vm.consumePendingBarcode() } }

    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var showPicker by remember { mutableStateOf(false) }
    var categoryOpen by remember { mutableStateOf(false) }

    val stockInt = stock.toIntOrNull()
    val reorderInt = reorder.toIntOrNull()
    val valid = code.isNotBlank() && name.isNotBlank() && reorderInt != null && reorderInt >= 0 &&
        (isEdit || (stockInt != null && stockInt >= 0)) && !saving

    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .padding(padding).consumeWindowInsets(padding).imePadding(),
    ) {
        TopAppBar(
            title = { Text(if (isEdit) "Edit item" else "New item", style = MaterialTheme.typography.titleLarge) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") } },
            windowInsets = WindowInsets(0, 0, 0, 0),
            colors = TopAppBarDefaults.topAppBarColors(containerColor = Palette.Surface),
        )
        HorizontalDivider(color = Palette.Rule)

        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            OutlinedTextField(
                value = code, onValueChange = { code = it }, label = { Text("Item code or barcode") },
                singleLine = true, readOnly = isEdit, colors = fieldColors(), modifier = Modifier.fillMaxWidth(),
                supportingText = if (isEdit) ({ Text("The code identifies the item and can't be changed.") }) else null,
                trailingIcon = if (!isEdit) ({
                    IconButton(onClick = onScanCode) { Icon(Icons.Outlined.QrCodeScanner, "Scan barcode", tint = Palette.Scrub) }
                }) else null,
            )
            OutlinedTextField(
                value = name, onValueChange = { name = it }, label = { Text("Item name") },
                singleLine = true, colors = fieldColors(), modifier = Modifier.fillMaxWidth(),
            )

            ExposedDropdownMenuBox(expanded = categoryOpen, onExpandedChange = { categoryOpen = it }) {
                OutlinedTextField(
                    value = category, onValueChange = {}, readOnly = true, label = { Text("Category") },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(categoryOpen) },
                    colors = fieldColors(), modifier = Modifier.menuAnchor().fillMaxWidth(),
                )
                ExposedDropdownMenu(expanded = categoryOpen, onDismissRequest = { categoryOpen = false }) {
                    Categories.all.forEach { c ->
                        DropdownMenuItem(text = { Text(c) }, onClick = { category = c; categoryOpen = false })
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = unit, onValueChange = { unit = it }, label = { Text("Unit") },
                    singleLine = true, colors = fieldColors(), modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = reorder, onValueChange = { reorder = it.filter(Char::isDigit).take(7) },
                    label = { Text("Reorder level") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    colors = fieldColors(), modifier = Modifier.weight(1f),
                )
            }

            OutlinedTextField(
                value = stock, onValueChange = { stock = it.filter(Char::isDigit).take(7) },
                label = { Text(if (isEdit) "Current stock" else "Opening stock") }, singleLine = true,
                readOnly = isEdit,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                supportingText = if (isEdit) ({ Text("Change this with Stock IN or OUT so the history stays complete.") }) else null,
                colors = fieldColors(), modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = batch, onValueChange = { batch = it }, label = { Text("Batch number") },
                singleLine = true, colors = fieldColors(), modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = expiry, onValueChange = {}, readOnly = true, label = { Text("Expiry date") },
                placeholder = { Text("Not set") }, singleLine = true, colors = fieldColors(),
                modifier = Modifier.fillMaxWidth(),
                trailingIcon = {
                    Row {
                        if (expiry.isNotEmpty()) IconButton(onClick = { expiry = "" }) { Icon(Icons.Outlined.Close, "Clear date") }
                        IconButton(onClick = { showPicker = true }) { Icon(Icons.Outlined.CalendarMonth, "Pick expiry date", tint = Palette.Scrub) }
                    }
                },
            )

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
                    name = name.trim(),
                    category = category,
                    unitOfMeasure = unit.trim().ifBlank { "Pieces" },
                    currentStock = stockInt ?: existing?.currentStock ?: 0,
                    reorderLevel = reorderInt ?: 0,
                    batchNumber = batch.trim(),
                    expiryDate = expiry,
                )
                saving = true; error = null
                val done: (String?) -> Unit = { err -> saving = false; if (err == null) onBack() else error = err }
                if (isEdit) vm.updateItem(item, done) else vm.createItem(item, done)
            },
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
        ) {
            if (saving) CircularProgressIndicator(Modifier.heightIn(max = 20.dp), strokeWidth = 2.dp, color = Color.White)
            else Text(if (isEdit) "Save changes" else "Add item", style = MaterialTheme.typography.titleMedium)
        }
        }
    }

    if (showPicker) {
        val state = rememberDatePickerState(
            initialSelectedDateMillis = runCatching {
                LocalDate.parse(expiry).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            }.getOrNull()
        )
        DatePickerDialog(
            onDismissRequest = { showPicker = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let {
                        expiry = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().toString()
                    }
                    showPicker = false
                }) { Text("Set date") }
            },
            dismissButton = { TextButton(onClick = { showPicker = false }) { Text("Cancel") } },
        ) { DatePicker(state) }
    }
}
