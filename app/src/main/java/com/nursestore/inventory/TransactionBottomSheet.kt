package com.nursestore.inventory

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransactionSheet(
    item: InventoryItem,
    initialType: String,
    savedStaff: String,
    activeUser: StoreUser? = null,
    onDismiss: () -> Unit,
    onSubmit: (TxForm, (String?) -> Unit) -> Unit,
) {
    var type by rememberSaveable { mutableStateOf(initialType) }
    var qty by rememberSaveable { mutableStateOf("1") }
    var staff by rememberSaveable(activeUser?.id) { mutableStateOf(activeUser?.name ?: savedStaff) }
    var party by rememberSaveable { mutableStateOf("") }
    var batch by rememberSaveable { mutableStateOf("") }
    var notes by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    val q = qty.toIntOrNull()
    val isOut = type == TxType.OUT
    val overdraw = isOut && q != null && q > item.currentStock
    val valid = q != null && q > 0 && staff.isNotBlank() && !overdraw && !busy

    ModalBottomSheet(
        onDismissRequest = { if (!busy) onDismiss() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Palette.Surface,
        shape = RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp),
    ) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().imePadding()
                .verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Column {
                Text(item.name, style = MaterialTheme.typography.titleLarge)
                Text(item.itemCode, style = CodeStyle, color = Palette.Muted)
                Spacer(Modifier.height(4.dp))
                Text("${item.currentStock} ${item.unitOfMeasure.lowercase()} on hand",
                    style = MaterialTheme.typography.bodyMedium, color = Palette.Muted)
            }

            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                listOf(TxType.OUT to "Stock OUT (\u2212)", TxType.IN to "Stock IN (+)").forEachIndexed { i, (t, label) ->
                    SegmentedButton(
                        selected = type == t,
                        onClick = { type = t; error = null },
                        shape = SegmentedButtonDefaults.itemShape(i, 2),
                        colors = SegmentedButtonDefaults.colors(
                            activeContainerColor = Palette.ScrubTint, activeContentColor = Palette.ScrubDeep,
                            activeBorderColor = Palette.Scrub, inactiveBorderColor = Palette.Rule,
                        ),
                        label = { Text(label) },
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedIconButton(onClick = { qty = ((q ?: 1) - 1).coerceAtLeast(1).toString() }) {
                    Icon(painterResource(R.drawable.ic_remove), "Decrease quantity")
                }
                OutlinedTextField(
                    value = qty,
                    onValueChange = { qty = it.filter(Char::isDigit).take(6) },
                    label = { Text("Quantity") },
                    singleLine = true,
                    isError = overdraw,
                    supportingText = if (overdraw) ({ Text("Only ${item.currentStock} on hand.") }) else null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    textStyle = MaterialTheme.typography.titleLarge.copy(textAlign = TextAlign.Center),
                    colors = fieldColors(),
                    modifier = Modifier.weight(1f),
                )
                OutlinedIconButton(onClick = { qty = ((q ?: 0) + 1).toString() }) {
                    Icon(Icons.Outlined.Add, "Increase quantity")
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
            OutlinedTextField(
                value = party, onValueChange = { party = it },
                label = { Text(if (isOut) "Ward or destination" else "Supplier") },
                singleLine = true, colors = fieldColors(), modifier = Modifier.fillMaxWidth(),
            )
            if (!isOut) {
                OutlinedTextField(
                    value = batch, onValueChange = { batch = it }, label = { Text("New batch number (optional)") },
                    singleLine = true, colors = fieldColors(), modifier = Modifier.fillMaxWidth(),
                )
            }
            OutlinedTextField(
                value = notes, onValueChange = { notes = it }, label = { Text("Notes (optional)") },
                minLines = 2, maxLines = 3, colors = fieldColors(), modifier = Modifier.fillMaxWidth(),
            )

            error?.let {
                Text(it, color = Palette.Low, style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.fillMaxWidth())
            }

            Button(
                enabled = valid,
                onClick = {
                    busy = true; error = null
                    onSubmit(TxForm(type, q!!, staff.trim(), party.trim(), notes.trim(), batch.trim())) { err ->
                        busy = false; error = err
                    }
                },
                shape = RoundedCornerShape(8.dp),
                colors = ButtonDefaults.buttonColors(containerColor = if (isOut) Palette.Low else Palette.Ok),
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
            ) {
                if (busy) CircularProgressIndicator(Modifier.height(20.dp), strokeWidth = 2.dp, color = Palette.OnAccent)
                else Text(if (isOut) "Record stock out" else "Record stock in", style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}
