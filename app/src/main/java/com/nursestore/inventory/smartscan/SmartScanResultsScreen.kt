package com.nursestore.inventory.smartscan

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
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
import com.nursestore.inventory.Palette
import com.nursestore.inventory.R
import com.nursestore.inventory.StatusTag
import com.nursestore.inventory.fieldColors
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

private enum class ActiveDateField { MFG, EXP, BEST_BEFORE, RECEIVED }

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SmartScanResultsScreen(
    state: SmartScanUiState,
    initialDraft: SmartScanDraft,
    confirmButtonLabel: String = "Confirm and Fill Form",
    onSelectAmbiguousDate: (DateType, String, String) -> Unit,
    onAssignExtractedDate: (DetectedDate, DateType) -> Unit,
    onSelectBatch: (DetectedBatch) -> Unit,
    onConfirmDraft: (SmartScanDraft) -> Unit,
    onEditManually: (SmartScanDraft) -> Unit,
    onScanAnotherSide: () -> Unit,
    onScanAgain: () -> Unit,
    onCancel: () -> Unit,
) {
    val result = state.scanResult
    var name by rememberSaveable(result.captureCount) { mutableStateOf(initialDraft.name) }
    var barcode by rememberSaveable(result.captureCount) { mutableStateOf(initialDraft.barcode) }
    var itemCode by rememberSaveable(result.captureCount) { mutableStateOf(initialDraft.itemCode) }
    var brand by rememberSaveable(result.captureCount) { mutableStateOf(initialDraft.brand) }
    var packageSize by rememberSaveable(result.captureCount) { mutableStateOf(initialDraft.packageSize) }
    var unit by rememberSaveable(result.captureCount) { mutableStateOf(initialDraft.unitOfMeasure) }
    var description by rememberSaveable(result.captureCount) { mutableStateOf(initialDraft.description) }

    var mfgDate by rememberSaveable(result.manufacturingDate?.normalizedIsoDate, result.captureCount) {
        mutableStateOf(result.manufacturingDate?.normalizedIsoDate ?: initialDraft.mfgDate)
    }
    var expiryDate by rememberSaveable(result.expiryDate?.normalizedIsoDate, result.captureCount) {
        mutableStateOf(result.expiryDate?.normalizedIsoDate ?: initialDraft.expiryDate)
    }
    var bestBeforeDate by rememberSaveable(result.bestBeforeDate?.normalizedIsoDate, result.captureCount) {
        mutableStateOf(result.bestBeforeDate?.normalizedIsoDate ?: initialDraft.bestBeforeDate)
    }
    var batchNumber by rememberSaveable(result.selectedBatch?.batchNumber, result.captureCount) {
        mutableStateOf(result.selectedBatch?.batchNumber ?: initialDraft.batchNumber)
    }
    var quantity by rememberSaveable { mutableStateOf(initialDraft.quantity.toString()) }
    var dateReceived by rememberSaveable { mutableStateOf(initialDraft.dateReceived) }

    var activePickerField by remember { mutableStateOf<ActiveDateField?>(null) }
    var formError by remember { mutableStateOf<String?>(null) }

    val mfgNeedsConfirm = result.manufacturingDate?.requiresConfirmation == true && mfgDate.isBlank()
    val expNeedsConfirm = result.expiryDate?.requiresConfirmation == true && expiryDate.isBlank()
    val bbNeedsConfirm = result.bestBeforeDate?.requiresConfirmation == true && bestBeforeDate.isBlank()

    val validation = remember(mfgDate, expiryDate, bestBeforeDate, mfgNeedsConfirm, expNeedsConfirm, bbNeedsConfirm) {
        DateValidationEngine.validate(
            mfgIso = mfgDate,
            expIso = expiryDate,
            bestBeforeIso = bestBeforeDate,
            mfgNeedsConfirmation = mfgNeedsConfirm,
            expNeedsConfirmation = expNeedsConfirm,
            bbNeedsConfirmation = bbNeedsConfirm,
        )
    }

    fun buildCurrentDraft(): SmartScanDraft = SmartScanDraft(
        matchedItemId = result.matchResult.matchedItem?.id,
        itemCode = itemCode.trim(),
        barcode = barcode.trim(),
        barcodeFormat = result.barcode?.formatName.orEmpty(),
        name = name.trim(),
        brand = brand.trim(),
        description = description.trim(),
        packageSize = packageSize.trim(),
        unitOfMeasure = unit.trim().ifBlank { "Pieces" },
        mfgDate = mfgDate.trim(),
        expiryDate = expiryDate.trim(),
        bestBeforeDate = bestBeforeDate.trim(),
        batchNumber = batchNumber.trim(),
        quantity = (quantity.toIntOrNull() ?: 1).coerceAtLeast(1),
        dateReceived = dateReceived.trim().ifBlank { LocalDate.now().toString() },
    )

    Column(
        Modifier
            .fillMaxSize()
            .background(Palette.Paper)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        TopAppBar(
            title = {
                Column {
                    Text("Product Scan Results", style = MaterialTheme.typography.titleLarge, color = Palette.Ink)
                    Text(
                        "${result.captureCount} scan(s) · Review and confirm detected fields",
                        style = MaterialTheme.typography.bodySmall,
                        color = Palette.Muted,
                    )
                }
            },
            navigationIcon = {
                IconButton(onClick = onScanAnotherSide) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back to scanner")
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
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Matching & Duplicate Alerts
            if (result.matchResult.matchedItem != null) {
                val matched = result.matchResult.matchedItem
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Palette.OkTint,
                    border = BorderStroke(1.dp, Palette.Ok),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            "Existing Product Matched",
                            style = MaterialTheme.typography.titleSmall,
                            color = Palette.Ok,
                        )
                        Text(
                            "${matched.name} (${matched.itemCode}) · ${matched.currentStock} ${matched.unitOfMeasure} on hand",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = Palette.Ink,
                        )
                        Text(
                            result.matchResult.summaryMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = Palette.Ink,
                        )
                    }
                }
            }

            result.matchResult.duplicateBarcodeItem?.let { conflict ->
                AlertBanner(
                    title = "Duplicate Barcode Warning",
                    message = "Scanned barcode belongs to ${conflict.name} (${conflict.itemCode}). Verify before saving.",
                    isError = true,
                )
            }

            result.matchResult.duplicateBatch?.let { dupBatch ->
                AlertBanner(
                    title = "Existing Batch Found",
                    message = "Batch ${dupBatch.batchNumber} (${dupBatch.quantity} on hand, Exp ${dupBatch.effectiveExpiryDate.ifBlank { "None" }}) already exists. Receiving will add quantity to this batch rather than creating a duplicate.",
                    isError = false,
                )
            }

            if (validation.errors.isNotEmpty() || validation.warnings.isNotEmpty()) {
                validation.errors.forEach { err ->
                    AlertBanner(title = "Date Conflict", message = err, isError = true)
                }
                validation.warnings.forEach { warn ->
                    AlertBanner(title = "Confirmation Needed", message = warn, isError = false)
                }
            }

            // Section A. Product Information
            ResultSectionCard(title = "A. Product Information") {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it; formError = null },
                    label = { Text("Product name") },
                    trailingIcon = { ConfidenceTag(result.product.nameConfidence) },
                    singleLine = true,
                    colors = fieldColors(),
                    modifier = Modifier.fillMaxWidth().testTag("smart_result_name"),
                )
                OutlinedTextField(
                    value = barcode,
                    onValueChange = { barcode = it },
                    label = { Text("Barcode") },
                    supportingText = result.barcode?.formatName?.takeIf { it.isNotBlank() }?.let { fmt ->
                        { Text("Format: $fmt") }
                    },
                    trailingIcon = {
                        ConfidenceTag(result.barcode?.confidence ?: ConfidenceLevel.NONE)
                    },
                    singleLine = true,
                    colors = fieldColors(),
                    modifier = Modifier.fillMaxWidth().testTag("smart_result_barcode"),
                )
                if (result.matchResult.matchedItem == null) {
                    OutlinedTextField(
                        value = itemCode,
                        onValueChange = { itemCode = it },
                        label = { Text("Item code / SKU (optional)") },
                        singleLine = true,
                        colors = fieldColors(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = brand,
                        onValueChange = { brand = it },
                        label = { Text("Brand") },
                        singleLine = true,
                        colors = fieldColors(),
                        modifier = Modifier.weight(1f).testTag("smart_result_brand"),
                    )
                    OutlinedTextField(
                        value = packageSize,
                        onValueChange = { packageSize = it },
                        label = { Text("Package size") },
                        singleLine = true,
                        colors = fieldColors(),
                        modifier = Modifier.weight(1f).testTag("smart_result_package_size"),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = unit,
                        onValueChange = { unit = it },
                        label = { Text("Unit") },
                        singleLine = true,
                        colors = fieldColors(),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = description,
                        onValueChange = { description = it },
                        label = { Text("Description / Notes") },
                        singleLine = true,
                        colors = fieldColors(),
                        modifier = Modifier.weight(1.4f),
                    )
                }
            }

            // Section B. Date Information
            ResultSectionCard(title = "B. Date Information") {
                DateResultField(
                    label = "Manufacturing date (MFG)",
                    isoValue = mfgDate,
                    detected = result.manufacturingDate,
                    onClear = { mfgDate = "" },
                    onPickDate = { activePickerField = ActiveDateField.MFG },
                    onPickAmbiguousOption = { opt ->
                        mfgDate = opt.isoDate
                        onSelectAmbiguousDate(DateType.MFG, opt.isoDate, opt.displayLabel)
                    },
                    testTag = "smart_result_mfg",
                )

                DateResultField(
                    label = "Expiry date (EXP)",
                    isoValue = expiryDate,
                    detected = result.expiryDate,
                    onClear = { expiryDate = "" },
                    onPickDate = { activePickerField = ActiveDateField.EXP },
                    onPickAmbiguousOption = { opt ->
                        expiryDate = opt.isoDate
                        onSelectAmbiguousDate(DateType.EXP, opt.isoDate, opt.displayLabel)
                    },
                    testTag = "smart_result_exp",
                )

                DateResultField(
                    label = "Best Before",
                    isoValue = bestBeforeDate,
                    detected = result.bestBeforeDate,
                    onClear = { bestBeforeDate = "" },
                    onPickDate = { activePickerField = ActiveDateField.BEST_BEFORE },
                    onPickAmbiguousOption = { opt ->
                        bestBeforeDate = opt.isoDate
                        onSelectAmbiguousDate(DateType.BEST_BEFORE, opt.isoDate, opt.displayLabel)
                    },
                    testTag = "smart_result_best_before",
                )

                // If multiple unlabeled or extra dates were scanned, let user assign with 1 tap
                val extraDates = result.allDetectedDates.filter { d ->
                    d.rawText != result.manufacturingDate?.rawText &&
                        d.rawText != result.expiryDate?.rawText &&
                        d.rawText != result.bestBeforeDate?.rawText
                }
                if (extraDates.isNotEmpty()) {
                    HorizontalDivider(color = Palette.Rule)
                    Text(
                        "Additional dates found on packaging (tap to assign):",
                        style = MaterialTheme.typography.labelMedium,
                        color = Palette.Muted,
                    )
                    extraDates.forEach { extra ->
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                "${extra.rawText}${if (extra.normalizedIsoDate.isNotBlank()) " → ${extra.normalizedIsoDate}" else ""}",
                                style = MaterialTheme.typography.bodySmall,
                                color = Palette.Ink,
                                modifier = Modifier.weight(1f),
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                TextButton(onClick = {
                                    if (extra.normalizedIsoDate.isNotBlank()) mfgDate = extra.normalizedIsoDate
                                    onAssignExtractedDate(extra, DateType.MFG)
                                }) { Text("MFG") }
                                TextButton(onClick = {
                                    if (extra.normalizedIsoDate.isNotBlank()) expiryDate = extra.normalizedIsoDate
                                    onAssignExtractedDate(extra, DateType.EXP)
                                }) { Text("EXP") }
                            }
                        }
                    }
                }
            }

            // Section C. Batch Information
            ResultSectionCard(title = "C. Batch Information") {
                if (result.batches.size > 1) {
                    Text(
                        "Multiple batch / lot numbers detected — tap one to select:",
                        style = MaterialTheme.typography.labelMedium,
                        color = Palette.Muted,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        result.batches.forEach { candidate ->
                            val selected = batchNumber.equals(candidate.batchNumber, ignoreCase = true)
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    batchNumber = candidate.batchNumber
                                    onSelectBatch(candidate)
                                },
                                label = { Text("${candidate.label}: ${candidate.batchNumber}") },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = Palette.ScrubTint,
                                    selectedLabelColor = Palette.ScrubDeep,
                                ),
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = batchNumber,
                    onValueChange = { batchNumber = it },
                    label = { Text("Batch / Lot number") },
                    trailingIcon = {
                        ConfidenceTag(result.selectedBatch?.confidence ?: ConfidenceLevel.NONE)
                    },
                    singleLine = true,
                    colors = fieldColors(),
                    modifier = Modifier.fillMaxWidth().testTag("smart_result_batch"),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = quantity,
                        onValueChange = { quantity = it.filter(Char::isDigit).take(6) },
                        label = { Text("Quantity") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        colors = fieldColors(),
                        modifier = Modifier.weight(1f).testTag("smart_result_quantity"),
                    )
                    OutlinedTextField(
                        value = dateReceived,
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("Date received") },
                        singleLine = true,
                        colors = fieldColors(),
                        trailingIcon = {
                            IconButton(onClick = { activePickerField = ActiveDateField.RECEIVED }) {
                                Icon(painterResource(R.drawable.ic_calendar_month), contentDescription = "Pick date received", tint = Palette.Scrub)
                            }
                        },
                        modifier = Modifier.weight(1.3f),
                    )
                }
            }

            // Section D. Recognition Status
            ResultSectionCard(title = "D. Recognition Status") {
                RecognitionRow("Barcode", result.barcode?.confidence ?: ConfidenceLevel.NONE)
                RecognitionRow("Product Name", result.product.nameConfidence)
                RecognitionRow(
                    "Manufacturing Date",
                    when {
                        mfgDate.isNotBlank() && result.manufacturingDate?.requiresConfirmation == false ->
                            result.manufacturingDate.confidence
                        result.manufacturingDate != null -> ConfidenceLevel.LOW
                        else -> ConfidenceLevel.NONE
                    },
                )
                RecognitionRow(
                    "Expiry Date",
                    when {
                        expiryDate.isNotBlank() && result.expiryDate?.requiresConfirmation == false ->
                            result.expiryDate.confidence
                        result.expiryDate != null -> ConfidenceLevel.LOW
                        else -> ConfidenceLevel.NONE
                    },
                )
                RecognitionRow(
                    "Best Before",
                    when {
                        bestBeforeDate.isNotBlank() && result.bestBeforeDate?.requiresConfirmation == false ->
                            result.bestBeforeDate.confidence
                        result.bestBeforeDate != null -> ConfidenceLevel.LOW
                        else -> ConfidenceLevel.NONE
                    },
                )
                RecognitionRow("Batch / Lot Number", result.selectedBatch?.confidence ?: ConfidenceLevel.NONE)
            }

            formError?.let { msg ->
                Text(msg, style = MaterialTheme.typography.bodySmall, color = Palette.Low)
            }
        }

        // Bottom Action Bar with all 5 requested controls
        HorizontalDivider(color = Palette.Rule)
        Column(
            Modifier.fillMaxWidth().background(Palette.Surface).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(
                onClick = {
                    when {
                        !validation.isValid -> {
                            formError = validation.errors.firstOrNull() ?: "Fix invalid dates before continuing."
                        }
                        mfgNeedsConfirm || expNeedsConfirm || bbNeedsConfirm -> {
                            formError = "Confirm or pick the exact calendar date for highlighted ambiguous dates first."
                        }
                        else -> {
                            formError = null
                            onConfirmDraft(buildCurrentDraft())
                        }
                    }
                },
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp).testTag("smart_confirm_fill_button"),
            ) {
                Text(confirmButtonLabel, style = MaterialTheme.typography.titleMedium)
            }

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = onScanAnotherSide,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("smart_scan_another_side_button"),
                ) {
                    Text("Scan Another Side", maxLines = 1)
                }
                OutlinedButton(
                    onClick = onScanAgain,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("smart_scan_again_button"),
                ) {
                    Text("Scan Again", maxLines = 1)
                }
            }

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextButton(
                    onClick = { onEditManually(buildCurrentDraft()) },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("smart_edit_manually_button"),
                ) {
                    Text("Edit Manually")
                }
                TextButton(
                    onClick = onCancel,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("smart_results_cancel_button"),
                ) {
                    Text("Cancel", color = Palette.Muted)
                }
            }
        }
    }

    activePickerField?.let { field ->
        val currentValue = when (field) {
            ActiveDateField.MFG -> mfgDate
            ActiveDateField.EXP -> expiryDate
            ActiveDateField.BEST_BEFORE -> bestBeforeDate
            ActiveDateField.RECEIVED -> dateReceived
        }
        val statePicker = rememberDatePickerState(
            initialSelectedDateMillis = runCatching {
                LocalDate.parse(currentValue).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            }.getOrNull()
        )
        DatePickerDialog(
            onDismissRequest = { activePickerField = null },
            confirmButton = {
                TextButton(onClick = {
                    statePicker.selectedDateMillis?.let { ms ->
                        val picked = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate().toString()
                        when (field) {
                            ActiveDateField.MFG -> mfgDate = picked
                            ActiveDateField.EXP -> expiryDate = picked
                            ActiveDateField.BEST_BEFORE -> bestBeforeDate = picked
                            ActiveDateField.RECEIVED -> dateReceived = picked
                        }
                    }
                    activePickerField = null
                }) { Text("Set date") }
            },
            dismissButton = {
                TextButton(onClick = { activePickerField = null }) { Text("Cancel") }
            },
        ) {
            DatePicker(statePicker)
        }
    }
}

@Composable
private fun ResultSectionCard(
    title: String,
    content: @Composable () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = Palette.Surface,
        border = BorderStroke(1.dp, Palette.Rule),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = Palette.Ink)
            content()
        }
    }
}

@Composable
private fun AlertBanner(
    title: String,
    message: String,
    isError: Boolean,
) {
    val fg = if (isError) Palette.Low else Palette.Warn
    val bg = if (isError) Palette.LowTint else Palette.WarnTint
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = bg,
        border = BorderStroke(1.dp, fg),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(Icons.Outlined.Warning, contentDescription = null, tint = fg, modifier = Modifier.size(18.dp))
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall, color = fg)
                Text(message, style = MaterialTheme.typography.bodySmall, color = Palette.Ink)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DateResultField(
    label: String,
    isoValue: String,
    detected: DetectedDate?,
    onClear: () -> Unit,
    onPickDate: () -> Unit,
    onPickAmbiguousOption: (DateCandidateOption) -> Unit,
    testTag: String,
) {
    val needsConfirm = detected?.requiresConfirmation == true && isoValue.isBlank()
    val confidence = when {
        isoValue.isNotBlank() && detected?.requiresConfirmation == false -> detected.confidence
        isoValue.isNotBlank() -> ConfidenceLevel.HIGH
        detected != null -> ConfidenceLevel.LOW
        else -> ConfidenceLevel.NONE
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(
            value = isoValue,
            onValueChange = {},
            readOnly = true,
            label = { Text(label) },
            placeholder = {
                Text(
                    if (detected != null && detected.rawText.isNotBlank()) {
                        "Confirm OCR: ${detected.rawText}"
                    } else {
                        "Not detected"
                    }
                )
            },
            isError = needsConfirm,
            supportingText = if (detected != null) ({
                val info = buildString {
                    if (detected.rawText.isNotBlank()) append("OCR read \"${detected.rawText}\"")
                    if (detected.ambiguousReason.isNotBlank() && isoValue.isBlank()) {
                        if (isNotEmpty()) append(" · ")
                        append(detected.ambiguousReason)
                    }
                }
                if (info.isNotBlank()) Text(info)
            }) else null,
            trailingIcon = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ConfidenceTag(confidence)
                    if (isoValue.isNotEmpty()) {
                        IconButton(onClick = onClear) {
                            Icon(Icons.Outlined.Close, contentDescription = "Clear $label")
                        }
                    }
                    IconButton(onClick = onPickDate) {
                        Icon(
                            painterResource(R.drawable.ic_calendar_month),
                            contentDescription = "Pick $label",
                            tint = Palette.Scrub,
                        )
                    }
                }
            },
            colors = fieldColors(),
            modifier = Modifier.fillMaxWidth().testTag(testTag),
        )

        if (needsConfirm && !detected?.candidateOptions.isNullOrEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                detected!!.candidateOptions.forEach { option ->
                    OutlinedButton(
                        onClick = { onPickAmbiguousOption(option) },
                        shape = RoundedCornerShape(6.dp),
                        border = BorderStroke(1.dp, Palette.Warn),
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(option.displayLabel, color = Palette.Ink)
                    }
                }
            }
        }
    }
}

@Composable
private fun ConfidenceTag(confidence: ConfidenceLevel) {
    val (label, fg, bg) = when (confidence) {
        ConfidenceLevel.HIGH -> Triple("High", Palette.Ok, Palette.OkTint)
        ConfidenceLevel.MEDIUM -> Triple("Medium", Palette.Warn, Palette.WarnTint)
        ConfidenceLevel.LOW -> Triple("Low", Palette.Low, Palette.LowTint)
        ConfidenceLevel.NONE -> Triple("Not detected", Palette.Muted, Palette.Paper)
    }
    StatusTag(text = label, fg = fg, bg = bg, modifier = Modifier.padding(end = 6.dp))
}

@Composable
private fun RecognitionRow(field: String, confidence: ConfidenceLevel) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(field, style = MaterialTheme.typography.bodyMedium, color = Palette.Ink)
        ConfidenceTag(confidence)
    }
}
