package com.nursestore.inventory

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AnnualForecastSheet(
    items: List<InventoryItem>,
    departments: List<SupplyDepartment>,
    loadAllTransactions: (onResult: (Result<List<StockTransaction>>) -> Unit) -> Unit,
    buildCsv: (AnnualForecastReport, filterDepartmentId: String?) -> Pair<String, String>,
    onExportCsv: (csvText: String, fileName: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val targetYear = remember { LocalDate.now().year + 1 }
    val bufferOptions = remember { listOf(0, 10, 15, 20) }

    var bufferPercent by remember { mutableIntStateOf(10) }
    var filterDeptId by remember { mutableStateOf<String?>(null) }
    var includeZeroUsage by remember { mutableStateOf(false) }

    var loading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var allTransactions by remember { mutableStateOf<List<StockTransaction>>(emptyList()) }

    fun refreshTransactions() {
        loading = true
        loadError = null
        loadAllTransactions { result ->
            loading = false
            result
                .onSuccess { allTransactions = it }
                .onFailure { loadError = it.message ?: "Could not load movement history." }
        }
    }

    LaunchedEffect(Unit) {
        refreshTransactions()
    }

    val hasUnassignedActive = remember(items, departments) {
        items.any {
            !it.discontinued &&
                CsvHelper.resolveDepartment(it, departments) == null &&
                it.supplyDepartmentName.isBlank()
        }
    }

    val report = remember(
        items,
        allTransactions,
        departments,
        bufferPercent,
        filterDeptId,
        includeZeroUsage,
        targetYear,
    ) {
        AnnualForecastCalculator.compute(
            items = items,
            transactions = allTransactions,
            departments = departments,
            bufferPercent = bufferPercent,
            filterDepartmentId = filterDeptId,
            includeZeroUsage = includeZeroUsage,
            targetYear = targetYear,
        )
    }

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
                verticalAlignment = Alignment.Top,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "$targetYear Annual forecast",
                        style = MaterialTheme.typography.titleLarge,
                        color = Palette.Ink,
                    )
                    Text(
                        "Estimated yearly request for central store based on Stock OUT history.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Palette.Muted,
                    )
                }
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text("Close")
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Safety / growth buffer", style = MaterialTheme.typography.labelLarge, color = Palette.Ink)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    bufferOptions.forEach { pct ->
                        FilterChip(
                            selected = bufferPercent == pct,
                            onClick = { bufferPercent = pct },
                            label = {
                                Text(
                                    if (pct == 0) "0% (Exact)" else "+$pct%",
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = Palette.ScrubTint,
                                selectedLabelColor = Palette.ScrubDeep,
                            ),
                            modifier = Modifier.heightIn(min = 48.dp).testTag("forecast_buffer_$pct"),
                        )
                    }
                }
            }

            if (departments.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Supply store", style = MaterialTheme.typography.labelLarge, color = Palette.Ink)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        FilterChip(
                            selected = filterDeptId == null,
                            onClick = { filterDeptId = null },
                            label = { Text("All stores", style = MaterialTheme.typography.labelMedium) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = Palette.ScrubTint,
                                selectedLabelColor = Palette.ScrubDeep,
                            ),
                            modifier = Modifier.heightIn(min = 48.dp).testTag("forecast_store_all"),
                        )
                        departments.forEach { dept ->
                            FilterChip(
                                selected = filterDeptId == dept.id,
                                onClick = { filterDeptId = dept.id },
                                label = { Text(dept.name, style = MaterialTheme.typography.labelMedium) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = Palette.ScrubTint,
                                    selectedLabelColor = Palette.ScrubDeep,
                                ),
                                modifier = Modifier.heightIn(min = 48.dp),
                            )
                        }
                        if (hasUnassignedActive) {
                            FilterChip(
                                selected = filterDeptId == CsvHelper.UNASSIGNED_STORE_FILTER,
                                onClick = { filterDeptId = CsvHelper.UNASSIGNED_STORE_FILTER },
                                label = { Text("Unassigned", style = MaterialTheme.typography.labelMedium) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = Palette.ScrubTint,
                                    selectedLabelColor = Palette.ScrubDeep,
                                ),
                                modifier = Modifier.heightIn(min = 48.dp),
                            )
                        }
                    }
                }
            }

            FilterChip(
                selected = includeZeroUsage,
                onClick = { includeZeroUsage = !includeZeroUsage },
                label = {
                    Text("Include active items with 0 Stock OUT", style = MaterialTheme.typography.labelMedium)
                },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = Palette.ScrubTint,
                    selectedLabelColor = Palette.ScrubDeep,
                ),
                modifier = Modifier.heightIn(min = 48.dp).testTag("forecast_include_zero_chip"),
            )

            when {
                loading -> {
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 28.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = Palette.Scrub)
                        Spacer(Modifier.width(12.dp))
                        Text("Calculating yearly forecast...", style = MaterialTheme.typography.bodyMedium, color = Palette.Muted)
                    }
                }
                loadError != null -> {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = Palette.LowTint,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(loadError!!, style = MaterialTheme.typography.bodySmall, color = Palette.Low)
                            TextButton(
                                onClick = { refreshTransactions() },
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) { Text("Try again") }
                        }
                    }
                }
                else -> {
                    val isEarly = report.trackingDays in 1..89
                    val bannerBg = if (isEarly) Palette.WarnTint else Palette.ScrubTint
                    val bannerFg = if (isEarly) Palette.Warn else Palette.ScrubDeep
                    val bannerText = when {
                        report.trackingDays == 0 ->
                            "No Stock OUT movements recorded yet. Record ward issues from Stock to build a forecast."
                        isEarly ->
                            "Early estimate (${report.dataBasisLabel}). Review numbers in Excel before sending to central store."
                        else ->
                            "${report.dataBasisLabel} · +${report.bufferPercent}% buffer · ${report.items.size} items"
                    }

                    Box(
                        Modifier
                            .fillMaxWidth()
                            .background(bannerBg, RoundedCornerShape(8.dp))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        Text(bannerText, style = MaterialTheme.typography.bodySmall, color = bannerFg)
                    }

                    if (report.items.isEmpty()) {
                        Column(
                            Modifier.fillMaxWidth().padding(vertical = 20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_history_outlined),
                                contentDescription = null,
                                tint = Palette.Muted,
                                modifier = Modifier.size(32.dp),
                            )
                            Text(
                                "No matching items to forecast yet.",
                                style = MaterialTheme.typography.titleSmall,
                                color = Palette.Ink,
                                textAlign = TextAlign.Center,
                            )
                            Text(
                                "Try selecting All stores or turning on \"Include active items with 0 Stock OUT\".",
                                style = MaterialTheme.typography.bodySmall,
                                color = Palette.Muted,
                                textAlign = TextAlign.Center,
                            )
                        }
                    } else {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = Palette.Paper,
                            border = BorderStroke(1.dp, Palette.Rule),
                            modifier = Modifier.fillMaxWidth().heightIn(max = 280.dp),
                        ) {
                            LazyColumn {
                                items(report.items, key = { it.itemId.ifBlank { it.itemCode } }) { row ->
                                    ForecastPreviewRow(row)
                                    HorizontalDivider(color = Palette.Rule)
                                }
                            }
                        }
                    }
                }
            }

            Button(
                enabled = !loading && loadError == null && report.items.isNotEmpty(),
                onClick = {
                    val (csvText, fileName) = buildCsv(report, filterDeptId)
                    onExportCsv(csvText, fileName)
                },
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("export_annual_forecast_csv_button"),
            ) {
                Text("Export CSV (${report.items.size} items)")
            }
        }
    }
}

@Composable
private fun ForecastPreviewRow(item: AnnualForecastItem) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(Palette.Surface)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(item.itemName, style = MaterialTheme.typography.titleSmall, color = Palette.Ink)
            val storeLabel = item.supplyDepartmentName.ifBlank { "Unassigned store" }
            Text(
                "$storeLabel · Used ${item.actualOutRecorded} · Avg ${item.formattedAvgPerMonth}/mo",
                style = MaterialTheme.typography.bodySmall,
                color = Palette.Muted,
            )
            Text(
                "On hand: ${item.currentStock} · Net to request: ${item.suggestedNetRequestQty}",
                style = MaterialTheme.typography.labelSmall,
                color = Palette.Muted,
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                item.forecastNextYearQty.toString(),
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = Palette.Ink,
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.End,
            )
            Text(
                "${item.unitOfMeasure} / yr",
                style = MaterialTheme.typography.labelSmall,
                color = Palette.Muted,
                textAlign = TextAlign.End,
            )
            Text(
                "~${item.suggestedMonthlyQty}/mo",
                style = MaterialTheme.typography.labelSmall,
                color = Palette.ScrubDeep,
                textAlign = TextAlign.End,
            )
        }
    }
}
