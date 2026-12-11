package com.nursestore.inventory

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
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
    val fastMoving by vm.fastMovingItems.collectAsStateWithLifecycle()
    val usageWindow by vm.usageWindow.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var pendingFastMovingCsv by remember { mutableStateOf<String?>(null) }

    BackHandler(enabled = tab != 0) { tab = 0 }

    val fastMovingSaver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        val data = pendingFastMovingCsv
        pendingFastMovingCsv = null
        if (uri != null && data != null) vm.writeText(uri, data)
    }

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

    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(top = padding.calculateTopPadding()),
    ) {
        ScreenHeader("History", subtitle = "Movements & fast-moving usage")
        ScrollableTabRow(
            selectedTabIndex = tab,
            containerColor = Palette.Surface,
            contentColor = Palette.Scrub,
            edgePadding = 12.dp,
        ) {
            listOf("All", "IN (+)", "OUT (\u2212)", "Disposed", "Fast moving").forEachIndexed { i, label ->
                Tab(
                    selected = tab == i,
                    onClick = { tab = i },
                    modifier = Modifier.testTag("history_tab_$i"),
                    text = { Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1) },
                    selectedContentColor = Palette.Scrub,
                    unselectedContentColor = Palette.Muted,
                )
            }
        }
        HorizontalDivider(color = Palette.Rule)

        if (tab == 4) {
            FastMovingTabContent(
                stats = fastMoving,
                window = usageWindow,
                bottomPadding = padding.calculateBottomPadding(),
                onSelectWindow = vm::setUsageWindow,
                onExportCsv = {
                    vm.prepareFastMovingExport(usageWindow) { csvText, fileName ->
                        pendingFastMovingCsv = csvText
                        fastMovingSaver.launch(fileName)
                    }
                },
            )
        } else {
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
                                Text(
                                    t.dateTime().format(timeFmt), style = MaterialTheme.typography.bodySmall,
                                    color = Palette.Muted, modifier = Modifier.width(46.dp).padding(top = 2.dp),
                                )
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
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FastMovingTabContent(
    stats: List<FastMovingItemStat>,
    window: UsageWindow,
    bottomPadding: androidx.compose.ui.unit.Dp,
    onSelectWindow: (UsageWindow) -> Unit,
    onExportCsv: () -> Unit,
) {
    val totalUnitsOut = remember(stats) { stats.sumOf { it.totalUsed } }

    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxWidth()
                .background(Palette.Surface)
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                FlowRow(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    UsageWindow.entries.forEach { w ->
                        val selected = w == window
                        FilterChip(
                            selected = selected,
                            onClick = { onSelectWindow(w) },
                            label = { Text(w.label, style = MaterialTheme.typography.labelMedium) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = Palette.ScrubTint,
                                selectedLabelColor = Palette.ScrubDeep,
                            ),
                            modifier = Modifier.heightIn(min = 48.dp).testTag("usage_window_${w.days}d"),
                        )
                    }
                }
                if (stats.isNotEmpty()) {
                    TextButton(
                        onClick = onExportCsv,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("history_export_fast_moving_button"),
                    ) {
                        Text("Export CSV", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }

            Text(
                if (stats.isEmpty()) {
                    "Based on Stock OUT in the last ${window.label}"
                } else {
                    "$totalUnitsOut units out across ${stats.size} ${if (stats.size == 1) "item" else "items"} · Last ${window.label}"
                },
                style = MaterialTheme.typography.bodySmall,
                color = Palette.Muted,
            )
        }
        HorizontalDivider(color = Palette.Rule)

        if (stats.isEmpty()) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 28.dp, vertical = 40.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_history_outlined),
                    contentDescription = null,
                    tint = Palette.Muted,
                    modifier = Modifier.size(36.dp),
                )
                Text(
                    "No Stock OUT movements in the last ${window.label}",
                    style = MaterialTheme.typography.titleSmall,
                    color = Palette.Ink,
                    textAlign = TextAlign.Center,
                )
                Text(
                    "Record Stock OUT when issuing items to wards. Fast-moving pace and days of stock left will appear here automatically.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.Muted,
                    textAlign = TextAlign.Center,
                )
            }
        } else {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = bottomPadding + 16.dp),
            ) {
                items(stats, key = { it.itemId.ifBlank { it.itemCode } }) { stat ->
                    FastMovingRow(stat)
                    HorizontalDivider(color = Palette.Rule)
                }
            }
        }
    }
}

@Composable
private fun FastMovingRow(stat: FastMovingItemStat) {
    val isTopThree = stat.rank <= 3
    val rankBg = if (isTopThree) Palette.ScrubTint else Palette.Paper
    val rankFg = if (isTopThree) Palette.ScrubDeep else Palette.Muted

    val stockLow = stat.currentStock <= stat.reorderLevel

    Row(
        Modifier
            .fillMaxWidth()
            .background(Palette.Surface)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            Modifier
                .widthIn(min = 34.dp)
                .background(rankBg, RoundedCornerShape(6.dp))
                .padding(horizontal = 8.dp, vertical = 5.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                "#${stat.rank}",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = rankFg,
            )
        }

        Spacer(Modifier.width(12.dp))

        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stat.itemName, style = MaterialTheme.typography.titleSmall, color = Palette.Ink)

            val metaParts = buildList {
                add(stat.category)
                add("${stat.requestCount} ${if (stat.requestCount == 1) "request" else "requests"}")
                if (stat.topDestination.isNotBlank()) add("Most to ${stat.topDestination}")
            }
            Text(
                metaParts.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = Palette.Muted,
            )

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Avg ${stat.formattedDailyRate} / day",
                    style = MaterialTheme.typography.labelMedium,
                    color = Palette.ScrubDeep,
                )
                val estDays = stat.estimatedDaysLeft
                when {
                    stat.currentStock <= 0 ->
                        StatusTag("Out of stock", Palette.Low, Palette.LowTint)
                    estDays != null && estDays <= 3 ->
                        StatusTag("~${estDays}d left", Palette.Low, Palette.LowTint)
                    estDays != null && estDays <= 7 ->
                        StatusTag("~${estDays}d left", Palette.Warn, Palette.WarnTint)
                    estDays != null ->
                        StatusTag("~${estDays}d left", Palette.Ok, Palette.OkTint)
                }
            }
        }

        Spacer(Modifier.width(12.dp))

        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                stat.totalUsed.toString(),
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                color = Palette.Ink,
                textAlign = TextAlign.End,
                style = MaterialTheme.typography.titleLarge,
            )
            Text(
                "${stat.unitOfMeasure} out",
                style = MaterialTheme.typography.bodySmall,
                color = Palette.Muted,
                textAlign = TextAlign.End,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                "On hand: ${stat.currentStock}",
                style = MaterialTheme.typography.labelSmall,
                color = if (stockLow) Palette.Low else Palette.Muted,
                textAlign = TextAlign.End,
            )
        }
    }
}
