package com.nursestore.inventory

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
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
fun AllClinicsForecastSheet(
    clinics: List<Clinic>,
    loadInputs: (onResult: (Result<List<ClinicForecastInput>>) -> Unit) -> Unit,
    buildCsv: (MultiClinicForecastReport) -> Pair<String, String>,
    onExportCsv: (csvText: String, fileName: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val targetYear = remember { LocalDate.now().year + 1 }
    val bufferOptions = remember { listOf(0, 10, 15, 20) }

    var viewMode by remember { mutableIntStateOf(0) } // 0 = Combined, 1 = By clinic
    var bufferPercent by remember { mutableIntStateOf(10) }
    var selectedClinicIds by remember(clinics) { mutableStateOf(clinics.map { it.id }.toSet()) }
    var includeZeroUsage by remember { mutableStateOf(false) }

    var loading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var inputs by remember { mutableStateOf<List<ClinicForecastInput>>(emptyList()) }

    fun refreshAllClinics() {
        loading = true
        loadError = null
        loadInputs { result ->
            loading = false
            result
                .onSuccess { inputs = it }
                .onFailure { loadError = it.message ?: "Could not load clinics forecast data." }
        }
    }

    LaunchedEffect(Unit) {
        refreshAllClinics()
    }

    val selectedInputs = remember(inputs, selectedClinicIds) {
        inputs.filter { it.clinicId in selectedClinicIds }
    }

    val report = remember(selectedInputs, bufferPercent, includeZeroUsage, targetYear) {
        MultiClinicForecastCalculator.compute(
            clinics = selectedInputs,
            bufferPercent = bufferPercent,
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
                        "$targetYear All-clinics forecast",
                        style = MaterialTheme.typography.titleLarge,
                        color = Palette.Ink,
                    )
                    Text(
                        "Combined central-store demand across your joined clinics.",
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

            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                listOf(
                    "Combined (${report.combinedItems.size})",
                    "By clinic (${report.clinicSections.size})",
                ).forEachIndexed { idx, label ->
                    SegmentedButton(
                        selected = viewMode == idx,
                        onClick = { viewMode = idx },
                        shape = SegmentedButtonDefaults.itemShape(idx, 2),
                        colors = SegmentedButtonDefaults.colors(
                            activeContainerColor = Palette.ScrubTint,
                            activeContentColor = Palette.ScrubDeep,
                            activeBorderColor = Palette.Scrub,
                            inactiveBorderColor = Palette.Rule,
                        ),
                        modifier = Modifier.testTag("all_clinics_view_tab_$idx"),
                        label = { Text(label, maxLines = 1) },
                    )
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
                            modifier = Modifier.heightIn(min = 48.dp).testTag("all_clinics_buffer_$pct"),
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Clinics included", style = MaterialTheme.typography.labelLarge, color = Palette.Ink)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    clinics.forEach { clinic ->
                        val selected = clinic.id in selectedClinicIds
                        FilterChip(
                            selected = selected,
                            onClick = {
                                selectedClinicIds = if (selected && selectedClinicIds.size > 1) {
                                    selectedClinicIds - clinic.id
                                } else {
                                    selectedClinicIds + clinic.id
                                }
                            },
                            label = { Text(clinic.name, style = MaterialTheme.typography.labelMedium) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = Palette.ScrubTint,
                                selectedLabelColor = Palette.ScrubDeep,
                            ),
                            modifier = Modifier.heightIn(min = 48.dp),
                        )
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
                modifier = Modifier.heightIn(min = 48.dp).testTag("all_clinics_include_zero_chip"),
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
                        Text("Loading all clinics...", style = MaterialTheme.typography.bodyMedium, color = Palette.Muted)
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
                                onClick = { refreshAllClinics() },
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) { Text("Try again") }
                        }
                    }
                }
                report.combinedItems.isEmpty() -> {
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
                            "No Stock OUT usage recorded across the selected clinics yet.",
                            style = MaterialTheme.typography.titleSmall,
                            color = Palette.Ink,
                            textAlign = TextAlign.Center,
                        )
                        Text(
                            "Record Stock OUT movements in a clinic or turn on \"Include active items with 0 Stock OUT\".",
                            style = MaterialTheme.typography.bodySmall,
                            color = Palette.Muted,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
                else -> {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = Palette.Paper,
                        border = BorderStroke(1.dp, Palette.Rule),
                        modifier = Modifier.fillMaxWidth().heightIn(max = 270.dp),
                    ) {
                        if (viewMode == 0) {
                            LazyColumn {
                                items(report.combinedItems, key = { it.itemCode.lowercase() }) { item ->
                                    CombinedForecastRow(item)
                                    HorizontalDivider(color = Palette.Rule)
                                }
                            }
                        } else {
                            LazyColumn {
                                report.clinicSections.forEach { section ->
                                    item(key = "header_${section.clinicId}") {
                                        Row(
                                            Modifier
                                                .fillMaxWidth()
                                                .background(Palette.ScrubTint)
                                                .padding(horizontal = 14.dp, vertical = 8.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                section.clinicName,
                                                style = MaterialTheme.typography.titleSmall,
                                                color = Palette.ScrubDeep,
                                            )
                                            Text(
                                                section.report.dataBasisLabel,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = Palette.ScrubDeep,
                                            )
                                        }
                                        HorizontalDivider(color = Palette.Rule)
                                    }
                                    if (section.report.items.isEmpty()) {
                                        item(key = "empty_${section.clinicId}") {
                                            Text(
                                                "No Stock OUT movements in ${section.clinicName}.",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = Palette.Muted,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .background(Palette.Surface)
                                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                            )
                                            HorizontalDivider(color = Palette.Rule)
                                        }
                                    } else {
                                        items(
                                            section.report.items,
                                            key = { "${section.clinicId}_${it.itemId}_${it.itemCode}" },
                                        ) { item ->
                                            ClinicSectionForecastRow(item)
                                            HorizontalDivider(color = Palette.Rule)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Button(
                enabled = !loading && loadError == null && report.combinedItems.isNotEmpty(),
                onClick = {
                    val (csvText, fileName) = buildCsv(report)
                    onExportCsv(csvText, fileName)
                },
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("export_all_clinics_forecast_csv_button"),
            ) {
                Text("Export combined CSV (${report.combinedItems.size} items)")
            }
        }
    }
}

@Composable
private fun CombinedForecastRow(item: CombinedForecastItem) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(Palette.Surface)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(item.itemName, style = MaterialTheme.typography.titleSmall, color = Palette.Ink)
            val meta = buildList {
                add(item.itemCode)
                if (item.supplyDepartmentNames.isNotBlank()) add(item.supplyDepartmentNames)
            }.joinToString(" · ")
            Text(meta, style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
            Text(
                item.clinicBreakdownSummary,
                style = MaterialTheme.typography.labelSmall,
                color = Palette.ScrubDeep,
            )
            Text(
                "On hand total: ${item.totalCurrentStock} · Net to request: ${item.totalSuggestedNetRequestQty}",
                style = MaterialTheme.typography.labelSmall,
                color = Palette.Muted,
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                item.totalForecastNextYearQty.toString(),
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
                "~${item.totalSuggestedMonthlyQty}/mo",
                style = MaterialTheme.typography.labelSmall,
                color = Palette.ScrubDeep,
                textAlign = TextAlign.End,
            )
        }
    }
}

@Composable
private fun ClinicSectionForecastRow(item: AnnualForecastItem) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(Palette.Surface)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(item.itemName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = Palette.Ink)
            Text(
                "Used ${item.actualOutRecorded} · Avg ${item.formattedAvgPerMonth}/mo · On hand ${item.currentStock}",
                style = MaterialTheme.typography.bodySmall,
                color = Palette.Muted,
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(
                "${item.forecastNextYearQty} / yr",
                style = MaterialTheme.typography.titleSmall,
                color = Palette.Ink,
            )
            Text(
                "~${item.suggestedMonthlyQty}/mo",
                style = MaterialTheme.typography.labelSmall,
                color = Palette.ScrubDeep,
            )
        }
    }
}
