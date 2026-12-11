package com.nursestore.inventory

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
fun DataScreen(vm: InventoryViewModel, padding: PaddingValues) {
    val preview by vm.importPreview.collectAsStateWithLifecycle()
    val busy by vm.importBusy.collectAsStateWithLifecycle()
    val auditLogs by vm.auditLogs.collectAsStateWithLifecycle()
    var pendingExport by remember { mutableStateOf<String?>(null) }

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

    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .padding(top = padding.calculateTopPadding()).verticalScroll(rememberScrollState())
            .padding(bottom = padding.calculateBottomPadding() + 24.dp),
    ) {
        ScreenHeader("Data", subtitle = "Move stock lists in and out as CSV files")

        Panel("Export") {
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

        Panel("Audit trail · ${auditLogs.size}") {
            if (auditLogs.isEmpty()) {
                Text("No audit events recorded yet.", style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
            } else {
                auditLogs.take(50).forEachIndexed { index, audit ->
                    if (index > 0) HorizontalDivider(color = Palette.Rule)
                    Column(Modifier.fillMaxWidth().padding(vertical = 9.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(audit.operation.replace('_', ' '), style = MaterialTheme.typography.labelLarge,
                                color = if (audit.operation == "DISPOSAL") Palette.Warn else Palette.ScrubDeep,
                                modifier = Modifier.weight(1f))
                            Text("${audit.itemStockBefore} → ${audit.itemStockAfter}",
                                style = MaterialTheme.typography.labelLarge, color = Palette.Ink)
                        }
                        Text(audit.itemName.ifBlank { audit.itemCode }, style = MaterialTheme.typography.bodyMedium, color = Palette.Ink)
                        Text("${audit.itemCode} · ${audit.staffName} · ${audit.actorFirebaseUid}",
                            style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
                        Text(audit.timestamp?.toDate()?.toString()?.take(16) ?: "Timestamp pending",
                            style = MaterialTheme.typography.labelSmall, color = Palette.Muted)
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
                            Text("Batch $batchLabel · $before → $after",
                                style = MaterialTheme.typography.labelSmall, color = Palette.Muted)
                            if (expiryBefore != expiryAfter && (expiryBefore.isNotBlank() || expiryAfter.isNotBlank())) {
                                Text("Expiry $expiryBefore → $expiryAfter",
                                    style = MaterialTheme.typography.labelSmall, color = Palette.Muted)
                            }
                        }
                        if (audit.batchMovements.size > 4) {
                            Text("and ${audit.batchMovements.size - 4} more batch changes",
                                style = MaterialTheme.typography.labelSmall, color = Palette.Muted)
                        }
                    }
                }
                if (auditLogs.size > 50) {
                    Text("Showing the latest 50 here. Export the audit CSV for the full available history.",
                        style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
                }
            }
        }

        Panel("Import") {
            Text(
                "Choose a CSV with Central Store itemCode and optional product barcode or discontinued status. Blank currentStock cells default to 0, and Excel expiry dates are normalized to YYYY-MM-DD. Import adds new item codes only; it will not overwrite existing stock or batches.",
                style = MaterialTheme.typography.bodyMedium, color = Palette.Muted,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                CsvHelper.INVENTORY_HEADER, style = CodeStyle,
                modifier = Modifier.fillMaxWidth().background(Palette.ScrubTint, RoundedCornerShape(4.dp)).padding(10.dp),
            )
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = { picker.launch(arrayOf("text/csv", "text/comma-separated-values", "application/csv",
                        "application/vnd.ms-excel", "text/plain", "application/octet-stream")) },
                    shape = RoundedCornerShape(6.dp), modifier = Modifier.heightIn(min = 44.dp),
                ) { Text("Choose CSV file") }
                OutlinedButton(
                    onClick = { export(ExportKind.TEMPLATE, CsvHelper.TEMPLATE_FILE_NAME) },
                    shape = RoundedCornerShape(6.dp), modifier = Modifier.heightIn(min = 44.dp),
                ) { Text("Sample template") }
            }

            preview?.let { p ->
                Spacer(Modifier.height(16.dp))
                PreviewPanel(p, busy, onImport = vm::confirmImport, onCancel = vm::clearImport)
            }
        }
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
private fun ExportRow(title: String, body: String, action: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(body, style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
        }
        OutlinedButton(onClick = onClick, shape = RoundedCornerShape(6.dp), modifier = Modifier.heightIn(min = 44.dp)) {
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
            Text("${p.valid.size} of ${p.totalRows} rows are ready to import.", style = MaterialTheme.typography.bodyMedium)
            val adjustments = buildList {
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
                shape = RoundedCornerShape(6.dp), modifier = Modifier.heightIn(min = 44.dp),
            ) {
                if (busy) CircularProgressIndicator(Modifier.height(18.dp), strokeWidth = 2.dp, color = Palette.OnAccent)
                else Text("Import ${p.valid.size} items")
            }
            TextButton(onClick = onCancel, enabled = !busy) { Text("Cancel") }
        }
    }
}
