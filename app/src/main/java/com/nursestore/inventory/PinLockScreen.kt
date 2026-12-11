package com.nursestore.inventory

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
fun PinLockScreen(
    vm: InventoryViewModel,
    clinic: Clinic,
    googleEmail: String?,
    onSwitchClinic: () -> Unit,
    onSignOutGoogle: () -> Unit,
) {
    val users by vm.storeUsers.collectAsStateWithLifecycle()
    val usersLoaded by vm.usersLoaded.collectAsStateWithLifecycle()
    val sessionInitializationComplete by vm.sessionInitializationComplete.collectAsStateWithLifecycle()
    val syncError by vm.syncError.collectAsStateWithLifecycle()
    var isPinVerifying by remember { mutableStateOf(false) }

    Column(
        Modifier
            .fillMaxSize()
            .background(Palette.Paper)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            Modifier.fillMaxWidth().widthIn(max = 460.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    Modifier.size(38.dp).background(Palette.ScrubTint, RoundedCornerShape(8.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(painterResource(R.drawable.ic_local_hospital), contentDescription = null, tint = Palette.Scrub)
                }
                Column {
                    Text(clinic.name, style = MaterialTheme.typography.titleLarge, color = Palette.Ink)
                    if (!googleEmail.isNullOrBlank()) {
                        Text(googleEmail, style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(
                    enabled = !isPinVerifying,
                    onClick = onSwitchClinic,
                    modifier = Modifier.testTag("switch_clinic_button"),
                ) {
                    Icon(painterResource(R.drawable.ic_swap_horiz), contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.size(4.dp))
                    Text("Clinics")
                }
                TextButton(
                    enabled = !isPinVerifying,
                    onClick = onSignOutGoogle,
                    modifier = Modifier.testTag("sign_out_google_button"),
                ) {
                    Icon(painterResource(R.drawable.ic_logout), contentDescription = "Sign out", modifier = Modifier.size(20.dp))
                }
            }
        }

        Spacer(Modifier.height(20.dp))

        syncError?.let { err ->
            Text(
                err,
                style = MaterialTheme.typography.bodySmall,
                color = Palette.Low,
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 460.dp)
                    .padding(bottom = 12.dp)
                    .background(Palette.LowTint, RoundedCornerShape(6.dp))
                    .padding(10.dp),
            )
        }

        when {
            !usersLoaded -> {
                Surface(
                    modifier = Modifier.fillMaxWidth().widthIn(max = 460.dp),
                    shape = RoundedCornerShape(14.dp),
                    color = Palette.Surface,
                    border = BorderStroke(1.dp, Palette.Rule),
                ) {
                    Column(
                        Modifier.padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text("Loading ${clinic.name}...", style = MaterialTheme.typography.titleMedium)
                        LinearProgressIndicator(Modifier.fillMaxWidth(), color = Palette.Scrub, trackColor = Palette.Rule)
                    }
                }
            }

            users.isEmpty() -> {
                Surface(
                    modifier = Modifier.fillMaxWidth().widthIn(max = 460.dp),
                    shape = RoundedCornerShape(14.dp),
                    color = Palette.Surface,
                    border = BorderStroke(1.dp, Palette.Rule),
                ) {
                    Column(
                        Modifier.padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text("Waiting for clinic access sync", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "You joined ${clinic.name}. Ask the ${clinic.name} Admin to open the app once on their device to finish syncing staff PINs to this phone.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Palette.Muted,
                        )
                        OutlinedButton(
                            onClick = onSwitchClinic,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        ) {
                            Text("Back to clinic list")
                        }
                    }
                }
            }

            else -> {
                if (sessionInitializationComplete) {
                    PinPadCard(
                        clinicName = clinic.name,
                        activeUserCount = users.count { it.active },
                        onSubmitPin = { pin, onResult ->
                            isPinVerifying = true
                            vm.unlockWithPin(pin) { result ->
                                isPinVerifying = false
                                onResult(result)
                            }
                        },
                    )
                } else {
                    Surface(
                        modifier = Modifier.fillMaxWidth().widthIn(max = 460.dp),
                        shape = RoundedCornerShape(14.dp),
                        color = Palette.Surface,
                        border = BorderStroke(1.dp, Palette.Rule),
                    ) {
                        Column(
                            Modifier.padding(24.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text("Securing previous session...", style = MaterialTheme.typography.titleMedium)
                            LinearProgressIndicator(Modifier.fillMaxWidth(), color = Palette.Scrub, trackColor = Palette.Rule)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PinPadCard(
    clinicName: String,
    activeUserCount: Int,
    onSubmitPin: (String, (Result<StoreUser>) -> Unit) -> Unit,
) {
    var digits by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var isChecking by remember { mutableStateOf(false) }

    fun pushDigit(d: Char) {
        if (digits.length >= 6) return
        val next = digits + d
        digits = next
        error = null
        if (next.length == 6) {
            isChecking = true
            onSubmitPin(next) { result ->
                isChecking = false
                result.onSuccess {
                    digits = ""
                    error = null
                }.onFailure { failure ->
                    error = failure.message ?: "PIN could not be verified. Please try again."
                    digits = ""
                }
            }
        }
    }

    Surface(
        modifier = Modifier.fillMaxWidth().widthIn(max = 460.dp),
        shape = RoundedCornerShape(14.dp),
        color = Palette.Surface,
        border = BorderStroke(1.dp, Palette.Rule),
    ) {
        Column(
            Modifier.padding(22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Box(
                Modifier.size(48.dp).background(Palette.ScrubTint, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Outlined.Lock, contentDescription = null, tint = Palette.Scrub)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Enter your 6-digit PIN", style = MaterialTheme.typography.titleLarge)
                Text(
                    "$clinicName · $activeUserCount active user${if (activeUserCount == 1) "" else "s"}",
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.Muted,
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                repeat(6) { idx ->
                    val filled = idx < digits.length
                    Box(
                        Modifier
                            .size(16.dp)
                            .clip(CircleShape)
                            .background(if (filled) Palette.Scrub else Color.Transparent)
                            .border(2.dp, if (filled) Palette.Scrub else Palette.Rule, CircleShape)
                    )
                }
            }

            if (isChecking) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    color = Palette.Scrub,
                    trackColor = Palette.Rule,
                )
                Text("Verifying PIN securely...", style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
            }

            error?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.Low,
                    textAlign = TextAlign.Center,
                )
            }

            val rows = listOf(
                listOf("1", "2", "3"),
                listOf("4", "5", "6"),
                listOf("7", "8", "9"),
                listOf("CLR", "0", "DEL"),
            )

            Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                rows.forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        row.forEach { key ->
                            Surface(
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 56.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable {
                                        when (key) {
                                            "CLR" -> { digits = ""; error = null }
                                            "DEL" -> {
                                                if (digits.isNotEmpty()) digits = digits.dropLast(1)
                                                error = null
                                            }
                                            else -> pushDigit(key[0])
                                        }
                                    }
                                    .testTag("pin_key_$key"),
                                shape = RoundedCornerShape(10.dp),
                                color = if (key == "CLR" || key == "DEL") Palette.Paper else Palette.Surface,
                                border = BorderStroke(1.dp, Palette.Rule),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    if (key == "DEL") {
                                        Icon(painterResource(R.drawable.ic_backspace), contentDescription = "Delete digit", tint = Palette.Ink)
                                    } else {
                                        Text(
                                            text = if (key == "CLR") "Clear" else key,
                                            style = if (key == "CLR") MaterialTheme.typography.labelLarge else MaterialTheme.typography.titleLarge,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (key == "CLR") Palette.Muted else Palette.Ink,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
