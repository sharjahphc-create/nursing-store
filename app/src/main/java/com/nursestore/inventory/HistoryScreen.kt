package com.nursestore.inventory

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private fun StockTransaction.dateTime(): LocalDateTime =
    (timestamp?.toDate()?.toInstant() ?: Instant.now()).atZone(ZoneId.systemDefault()).toLocalDateTime()

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HistoryScreen(vm: InventoryViewModel, padding: PaddingValues) {
    val all by vm.transactions.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val shown = remember(all, tab) {
        when (tab) {
            1 -> all.filter { it.type == TxType.IN }
            2 -> all.filter { it.type == TxType.OUT }
            3 -> all.filter { it.type == TxType.DISPOSED }
            else -> all
        }
    }
    val grouped = remember(shown) { shown.groupBy { it.dateTime().toLocalDate() } }
    val dayFmt = remember { DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.getDefault()) }
    val timeFmt = remember { DateTimeFormatter.ofPattern("HH:mm") }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(top = padding.calculateTopPadding())) {
        ScreenHeader("History", subtitle = "Every movement, newest first")
        TabRow(selectedTabIndex = tab, containerColor = Palette.Surface, contentColor = Palette.Scrub) {
            listOf("All", "IN (+)", "OUT (\u2212)", "Disposed").forEachIndexed { i, label ->
                Tab(
                    selected = tab == i,
                    onClick = { tab = i },
                    text = { Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1) },
                    selectedContentColor = Palette.Scrub,
                    unselectedContentColor = Palette.Muted,
                )
            }
        }
        HorizontalDivider(color = Palette.Rule)

        if (shown.isEmpty()) {
            val emptyMessage = if (tab == 3) {
                "No disposed items recorded yet."
            } else {
                "No movements yet. Record stock in, out, or disposal from the Stock tab."
            }
            Text(emptyMessage, color = Palette.Muted, modifier = Modifier.padding(20.dp))
        }

        LazyColumn(contentPadding = PaddingValues(bottom = padding.calculateBottomPadding())) {
            grouped.forEach { (day: LocalDate, list) ->
                stickyHeader(key = day.toString()) {
                    Text(
                        day.format(dayFmt), style = MaterialTheme.typography.titleSmall, color = Palette.Muted,
                        modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background)
                            .padding(horizontal = 20.dp, vertical = 8.dp),
                    )
                }
                items(list.size, key = { list[it].id }) { i ->
                    val t = list[i]
                    val isIn = t.type == TxType.IN
                    val isDisposed = t.type == TxType.DISPOSED
                    val qtyColor = when {
                        isIn -> Palette.Ok
                        isDisposed -> Palette.Warn
                        else -> Palette.Low
                    }
                    Column(Modifier.fillMaxWidth().background(Palette.Surface)) {
                        Row(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.Top) {
                            Text(t.dateTime().format(timeFmt), style = MaterialTheme.typography.bodySmall,
                                color = Palette.Muted, modifier = Modifier.width(46.dp).padding(top = 2.dp))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(t.itemName, style = MaterialTheme.typography.titleSmall, color = Palette.Ink)
                                val who = if (t.staffRole.isNotBlank()) {
                                    "${t.staffName} · ${if (t.staffRole == UserRole.ADMIN) "Admin" else "Staff"}"
                                } else t.staffName
                                Text(who, style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
                                if (t.wardOrSupplier.isNotBlank()) {
                                    val destination = when {
                                        isIn -> "From ${t.wardOrSupplier}"
                                        isDisposed -> "Method: ${t.wardOrSupplier}"
                                        else -> "To ${t.wardOrSupplier}"
                                    }
                                    Text(destination, style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
                                }
                                if (t.notes.isNotBlank()) {
                                    Text(t.notes, style = MaterialTheme.typography.bodySmall, color = Palette.Muted, maxLines = 2)
                                }
                            }
                            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    (if (isIn) "+" else "\u2212") + t.quantity,
                                    fontSize = 20.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = qtyColor,
                                    textAlign = TextAlign.End,
                                    style = MaterialTheme.typography.titleLarge,
                                )
                                if (isDisposed) {
                                    StatusTag("Disposed", Palette.Warn, Palette.WarnTint)
                                }
                            }
                        }
                        HorizontalDivider(color = Palette.Rule)
                    }
                }
            }
        }
    }
}
