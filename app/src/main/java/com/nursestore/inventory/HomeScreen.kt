package com.nursestore.inventory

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(
    vm: InventoryViewModel,
    padding: PaddingValues,
    onScan: () -> Unit,
    onEdit: (String) -> Unit,
    onRegister: (String) -> Unit,
) {
    val visible by vm.visibleItems.collectAsStateWithLifecycle()
    val all by vm.items.collectAsStateWithLifecycle()
    val summary by vm.summary.collectAsStateWithLifecycle()
    val query by vm.query.collectAsStateWithLifecycle()
    val filter by vm.filter.collectAsStateWithLifecycle()
    val loaded by vm.loaded.collectAsStateWithLifecycle()
    val syncError by vm.syncError.collectAsStateWithLifecycle()
    val sheet by vm.sheet.collectAsStateWithLifecycle()
    val unknown by vm.unknownCode.collectAsStateWithLifecycle()
    val cs = MaterialTheme.colorScheme

    LazyColumn(
        Modifier.fillMaxSize().background(cs.background),
        contentPadding = PaddingValues(
            top = padding.calculateTopPadding(),
            bottom = padding.calculateBottomPadding() + 172.dp,
        ),
    ) {
        item { ScreenHeader("Stock") }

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
            Box(Modifier.background(cs.background).padding(bottom = 10.dp)) {
                FilterSummary(summary, filter, vm::setFilter)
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
                EmptyState(hasItems = all.isNotEmpty(), onSeed = vm::seedSamples)
            }
            else -> items(visible, key = { it.id }) { item ->
                ItemRow(
                    item = item,
                    onClick = { onEdit(item.id) },
                    onIn = { vm.openSheet(item, TxType.IN) },
                    onOut = { vm.openSheet(item, TxType.OUT) },
                )
            }
        }
    }

    sheet?.let { req ->
        val live = all.firstOrNull { it.id == req.item.id } ?: req.item
        TransactionSheet(
            item = live,
            initialType = req.type,
            savedStaff = vm.savedStaffName,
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
                Column {
                    Text("No item uses this barcode. Register it as a new item?")
                    Spacer(Modifier.height(10.dp))
                    Text(
                        code, style = CodeStyle,
                        modifier = Modifier.background(Palette.ScrubTint, RoundedCornerShape(4.dp)).padding(8.dp),
                    )
                }
            },
            confirmButton = { TextButton(onClick = { vm.dismissUnknown(); onRegister(code) }) { Text("Register item") } },
            dismissButton = { TextButton(onClick = vm::dismissUnknown) { Text("Cancel") } },
        )
    }
}

@Composable
private fun SearchField(query: String, onChange: (String) -> Unit, onScan: () -> Unit) {
    OutlinedTextField(
        value = query,
        onValueChange = onChange,
        singleLine = true,
        placeholder = { Text("Search name, code, batch") },
        leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
        trailingIcon = {
            Row {
                if (query.isNotEmpty()) {
                    IconButton(onClick = { onChange("") }) { Icon(Icons.Outlined.Close, "Clear search") }
                }
                IconButton(onClick = onScan) { Icon(Icons.Outlined.QrCodeScanner, "Scan barcode", tint = Palette.Scrub) }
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
        Segment("Expiring soon", summary.expiring, if (summary.expiring > 0) Palette.Warn else Palette.Ink,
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
private fun ItemRow(item: InventoryItem, onClick: () -> Unit, onIn: () -> Unit, onOut: () -> Unit) {
    val low = item.isLowStock()
    val expiry = item.expiryState()
    Column(Modifier.fillMaxWidth().background(Palette.Surface).clickable(onClick = onClick)) {
        Row(Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp)) {
            // The count is the primary datum: a fixed-width ledger cell, coloured by status.
            Column(
                Modifier.width(72.dp).clip(RoundedCornerShape(6.dp)).background(if (low) Palette.LowTint else Palette.ScrubTint)
                    .padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    item.currentStock.toString(), fontSize = 26.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold,
                    color = if (low) Palette.Low else Palette.ScrubDeep, style = MaterialTheme.typography.titleLarge,
                )
                Text(item.unitOfMeasure.lowercase(), style = MaterialTheme.typography.labelSmall,
                    color = Palette.Muted, maxLines = 1, textAlign = TextAlign.Center)
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(item.name, style = MaterialTheme.typography.titleMedium, color = Palette.Ink, maxLines = 2)
                Text(item.itemCode, style = CodeStyle, color = Palette.Muted, maxLines = 1)
                Spacer(Modifier.height(6.dp))
                Text(item.category, style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
                if (item.batchNumber.isNotBlank()) {
                    Text("Batch ${item.batchNumber}", style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
                }
                if (expiry != ExpiryState.NONE) {
                    val (text, color) = when (expiry) {
                        ExpiryState.EXPIRED -> "Expired ${item.expiryDate}" to Palette.Low
                        ExpiryState.SOON -> "Expires ${item.expiryDate}" to Palette.Warn
                        else -> "Expires ${item.expiryDate}" to Palette.Muted
                    }
                    Text(text, style = MaterialTheme.typography.bodySmall, color = color,
                        fontWeight = if (expiry == ExpiryState.OK) FontWeight.Normal else FontWeight.SemiBold)
                }
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (low) StatusTag("Low stock", Palette.Low, Palette.LowTint)
                else StatusTag("OK", Palette.Ok, Palette.OkTint)
                Text("Reorder at ${item.reorderLevel}", style = MaterialTheme.typography.labelMedium, color = Palette.Muted)
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OutlinedButton(
                onClick = onIn, shape = RoundedCornerShape(6.dp), modifier = Modifier.weight(1f).heightIn(min = 44.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, Palette.Ok),
            ) { Text("+ IN", color = Palette.Ok, fontWeight = FontWeight.Bold) }
            OutlinedButton(
                onClick = onOut, shape = RoundedCornerShape(6.dp), modifier = Modifier.weight(1f).heightIn(min = 44.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, Palette.Low),
            ) { Text("\u2212 OUT", color = Palette.Low, fontWeight = FontWeight.Bold) }
        }
        HorizontalDivider(color = Palette.Rule)
    }
}

@Composable
private fun EmptyState(hasItems: Boolean, onSeed: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 32.dp)) {
        if (hasItems) {
            Text("Nothing matches", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text("Try a different word, or clear the filter above.", color = Palette.Muted)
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
