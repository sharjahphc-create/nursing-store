package com.nursestore.inventory

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun ClinicSelectorScreen(
    vm: InventoryViewModel,
    googleEmail: String?,
    googleDisplayName: String?,
    onSignOutGoogle: () -> Unit,
) {
    val clinics by vm.myClinics.collectAsStateWithLifecycle()
    val clinicsLoaded by vm.clinicsLoaded.collectAsStateWithLifecycle()
    val syncError by vm.syncError.collectAsStateWithLifecycle()
    val clinicAlerts by vm.clinicAlerts.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var notifEnabled by remember { mutableStateOf(NotificationHelper.hasNotificationPermission(context)) }
    var reminderEnabled by remember { mutableStateOf(ExpiryReminderPrefs.isEnabled(context)) }
    var reminderWindowDays by remember { mutableIntStateOf(ExpiryReminderPrefs.windowDays(context)) }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                notifEnabled = NotificationHelper.hasNotificationPermission(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        notifEnabled = granted && NotificationHelper.hasNotificationPermission(context)
        if (!granted) {
            runCatching {
                val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                    putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                }
                context.startActivity(intent)
            }
        }
    }

    var mode by rememberSaveable { mutableIntStateOf(0) } // 0 = Create, 1 = Join
    var pendingDelete by remember { mutableStateOf<Clinic?>(null) }
    var deleteBusy by remember { mutableStateOf(false) }
    var deleteError by remember { mutableStateOf<String?>(null) }
    var showAllClinicsForecast by remember { mutableStateOf(false) }
    var pendingAllClinicsCsv by remember { mutableStateOf<String?>(null) }

    val allClinicsSaver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        val data = pendingAllClinicsCsv
        pendingAllClinicsCsv = null
        if (uri != null && data != null) vm.writeText(uri, data)
    }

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
            Modifier.fillMaxWidth().widthIn(max = 500.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Select Clinic", style = MaterialTheme.typography.headlineMedium, color = Palette.Ink)
                if (!googleEmail.isNullOrBlank()) {
                    Text(googleEmail, style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
                }
            }
            TextButton(
                onClick = onSignOutGoogle,
                modifier = Modifier.testTag("clinic_sign_out_button"),
            ) {
                Icon(painterResource(R.drawable.ic_logout), contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.size(6.dp))
                Text("Sign out")
            }
        }

        Spacer(Modifier.height(14.dp))

        syncError?.let { err ->
            Text(
                err,
                style = MaterialTheme.typography.bodySmall,
                color = Palette.Low,
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 500.dp)
                    .padding(bottom = 12.dp)
                    .background(Palette.LowTint, RoundedCornerShape(6.dp))
                    .padding(10.dp),
            )
        }

        if (!notifEnabled) {
            Surface(
                modifier = Modifier.fillMaxWidth().widthIn(max = 500.dp).padding(bottom = 12.dp),
                shape = RoundedCornerShape(10.dp),
                color = Palette.WarnTint,
                border = BorderStroke(1.dp, Palette.Warn.copy(alpha = 0.35f)),
            ) {
                Row(
                    Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(painterResource(R.drawable.ic_notifications_off), contentDescription = null, tint = Palette.Warn)
                    Column(Modifier.weight(1f)) {
                        Text("Turn on notifications", style = MaterialTheme.typography.titleSmall, color = Palette.Ink)
                        Text(
                            "Receive stock movement alerts (Admin) and clinic deletion notices.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Palette.Muted,
                        )
                    }
                    TextButton(
                        onClick = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else {
                                runCatching {
                                    context.startActivity(
                                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                            data = Uri.fromParts("package", context.packageName, null)
                                        }
                                    )
                                }
                            }
                        },
                    ) { Text("Enable") }
                }
            }
        }

        ExpiryRemindersCard(
            notificationsAllowed = notifEnabled,
            enabled = reminderEnabled,
            windowDays = reminderWindowDays,
            onEnabledChange = { next ->
                reminderEnabled = next
                ExpiryReminderPrefs.setEnabled(context, next)
                if (next) {
                    ExpiryReminderScheduler.scheduleDaily(context)
                } else {
                    ExpiryReminderScheduler.cancel(context)
                }
            },
            onWindowDaysChange = { days ->
                reminderWindowDays = days
                ExpiryReminderPrefs.setWindowDays(context, days)
            },
        )

        if (clinicAlerts.isNotEmpty()) {
            val fmt = remember { DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm") }
            Column(
                Modifier.fillMaxWidth().widthIn(max = 500.dp).padding(bottom = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                clinicAlerts.forEach { alert ->
                    val whenText = (alert.createdAt?.toDate()?.toInstant() ?: Instant.now())
                        .atZone(ZoneId.systemDefault())
                        .format(fmt)
                    val itemsLabel = if (alert.itemCount == 1) "1 item" else "${alert.itemCount} items"
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Palette.LowTint,
                        border = BorderStroke(1.dp, Palette.Low.copy(alpha = 0.45f)),
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(14.dp),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(painterResource(R.drawable.ic_notifications_active), contentDescription = null, tint = Palette.Low)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    "Inventory Deleted · ${alert.clinicName}",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = Palette.Low,
                                )
                                Text(
                                    "${alert.actorDisplay} deleted this clinic's inventory database ($itemsLabel) on $whenText.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Palette.Ink,
                                )
                            }
                            TextButton(
                                onClick = { vm.dismissClinicAlert(alert) },
                                modifier = Modifier.testTag("dismiss_alert_${alert.id}"),
                            ) {
                                Text("Dismiss", color = Palette.Low)
                            }
                        }
                    }
                }
            }
        }

        if (!clinicsLoaded) {
            Surface(
                modifier = Modifier.fillMaxWidth().widthIn(max = 500.dp),
                shape = RoundedCornerShape(14.dp),
                color = Palette.Surface,
                border = BorderStroke(1.dp, Palette.Rule),
            ) {
                Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Loading your clinics...", style = MaterialTheme.typography.titleMedium)
                    LinearProgressIndicator(Modifier.fillMaxWidth(), color = Palette.Scrub, trackColor = Palette.Rule)
                }
            }
            return
        }

        if (clinics.isNotEmpty()) {
            Surface(
                modifier = Modifier.fillMaxWidth().widthIn(max = 500.dp),
                shape = RoundedCornerShape(14.dp),
                color = Palette.Surface,
                border = BorderStroke(1.dp, Palette.Rule),
            ) {
                Column {
                    Text(
                        "Your clinics",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
                    )
                    HorizontalDivider(color = Palette.Rule)
                    clinics.forEachIndexed { idx, clinic ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable { vm.selectClinic(clinic.id) }
                                .padding(horizontal = 18.dp, vertical = 14.dp)
                                .testTag("clinic_card_${clinic.id}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(
                                Modifier.size(40.dp).background(Palette.ScrubTint, RoundedCornerShape(8.dp)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(painterResource(R.drawable.ic_local_hospital), contentDescription = null, tint = Palette.Scrub)
                            }
                            Column(Modifier.weight(1f)) {
                                Text(clinic.name, style = MaterialTheme.typography.titleMedium, color = Palette.Ink)
                                Text(
                                    "Join code: ${clinic.joinCode}",
                                    style = CodeStyle,
                                    color = Palette.Muted,
                                )
                            }
                            if (clinic.ownerUid == vm.currentUserId) {
                                IconButton(
                                    onClick = {
                                        deleteError = null
                                        pendingDelete = clinic
                                    },
                                    modifier = Modifier.size(48.dp).testTag("delete_clinic_${clinic.id}"),
                                ) {
                                    Icon(
                                        painterResource(R.drawable.ic_delete),
                                        contentDescription = "Delete ${clinic.name}",
                                        tint = Palette.Low,
                                    )
                                }
                            }
                            Icon(
                                Icons.AutoMirrored.Outlined.ArrowForward,
                                contentDescription = "Open ${clinic.name}",
                                tint = Palette.Scrub,
                            )
                        }
                        if (idx < clinics.lastIndex) HorizontalDivider(color = Palette.Rule)
                    }
                    if (clinics.size >= 2) {
                        HorizontalDivider(color = Palette.Rule)
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clickable { showAllClinicsForecast = true }
                                .padding(horizontal = 18.dp, vertical = 14.dp)
                                .testTag("open_all_clinics_forecast_button"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    "All-clinics annual forecast",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = Palette.ScrubDeep,
                                )
                                Text(
                                    "Combine yearly central-store demand across all ${clinics.size} clinics",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Palette.Muted,
                                )
                            }
                            Icon(
                                Icons.AutoMirrored.Outlined.ArrowForward,
                                contentDescription = "Open all-clinics annual forecast",
                                tint = Palette.Scrub,
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(18.dp))
        }

        if (showAllClinicsForecast) {
            AllClinicsForecastSheet(
                clinics = clinics,
                loadInputs = vm::loadMultiClinicForecastInputs,
                buildCsv = vm::buildMultiClinicForecastCsv,
                onExportCsv = { csvText, fileName ->
                    showAllClinicsForecast = false
                    pendingAllClinicsCsv = csvText
                    allClinicsSaver.launch(fileName)
                },
                onDismiss = { showAllClinicsForecast = false },
            )
        }

        pendingDelete?.let { target ->
            DeleteClinicDialog(
                clinic = target,
                busy = deleteBusy,
                error = deleteError,
                onDismiss = { if (!deleteBusy) pendingDelete = null },
                onConfirm = {
                    deleteBusy = true
                    deleteError = null
                    vm.deleteClinic(target) { err ->
                        deleteBusy = false
                        if (err == null) pendingDelete = null else deleteError = err
                    }
                },
            )
        }

        Surface(
            modifier = Modifier.fillMaxWidth().widthIn(max = 500.dp),
            shape = RoundedCornerShape(14.dp),
            color = Palette.Surface,
            border = BorderStroke(1.dp, Palette.Rule),
        ) {
            Column(
                Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text(
                    if (clinics.isEmpty()) "Get started with your clinic" else "Add or join another clinic",
                    style = MaterialTheme.typography.titleLarge,
                )

                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    listOf("Create Clinic", "Accept Invite / Join").forEachIndexed { i, label ->
                        SegmentedButton(
                            selected = mode == i,
                            onClick = { mode = i },
                            shape = SegmentedButtonDefaults.itemShape(i, 2),
                            colors = SegmentedButtonDefaults.colors(
                                activeContainerColor = Palette.ScrubTint,
                                activeContentColor = Palette.ScrubDeep,
                                activeBorderColor = Palette.Scrub,
                                inactiveBorderColor = Palette.Rule,
                            ),
                            label = { Text(label) },
                        )
                    }
                }

                if (mode == 0) {
                    CreateClinicForm(
                        defaultAdminName = googleDisplayName.orEmpty(),
                        onCreateClinic = { clinicName, adminName, pin, done ->
                            vm.createClinic(clinicName, adminName, pin, done)
                        },
                    )
                } else {
                    JoinOrAcceptInviteForm(
                        onLookupCode = { code, done -> vm.lookupCode(code, done) },
                        onAcceptInvite = { invite, done -> vm.acceptInvite(invite, done) },
                        onJoinClinic = { code, done -> vm.joinClinicByCode(code, done) },
                    )
                }
            }
        }
    }
}

@Composable
private fun CreateClinicForm(
    defaultAdminName: String,
    onCreateClinic: (String, String, String, (String?) -> Unit) -> Unit,
) {
    var clinicName by rememberSaveable { mutableStateOf("") }
    var adminName by rememberSaveable { mutableStateOf(defaultAdminName) }
    var pin by rememberSaveable { mutableStateOf("") }
    var confirmPin by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    val pinValid = pin.length == 6 && pin.all(Char::isDigit)
    val match = pin == confirmPin
    val valid = clinicName.isNotBlank() && adminName.isNotBlank() && pinValid && match && !busy

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(painterResource(R.drawable.ic_add_business), contentDescription = null, tint = Palette.Scrub)
            Text(
                "Creates an isolated inventory and Admin PIN for this clinic.",
                style = MaterialTheme.typography.bodySmall,
                color = Palette.Muted,
            )
        }

        OutlinedTextField(
            value = clinicName,
            onValueChange = { clinicName = it; error = null },
            label = { Text("Clinic name") },
            placeholder = { Text("e.g. Clinic A or Ward 2 Store") },
            singleLine = true,
            colors = fieldColors(),
            modifier = Modifier.fillMaxWidth().testTag("create_clinic_name_input"),
        )

        OutlinedTextField(
            value = adminName,
            onValueChange = { adminName = it; error = null },
            label = { Text("Admin name") },
            placeholder = { Text("e.g. Dr. Sara / Store Admin") },
            singleLine = true,
            colors = fieldColors(),
            modifier = Modifier.fillMaxWidth().testTag("create_clinic_admin_input"),
        )

        OutlinedTextField(
            value = pin,
            onValueChange = { pin = it.filter(Char::isDigit).take(6); error = null },
            label = { Text("Create 6-digit Admin PIN") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
            colors = fieldColors(),
            modifier = Modifier.fillMaxWidth().testTag("create_clinic_pin_input"),
        )

        OutlinedTextField(
            value = confirmPin,
            onValueChange = { confirmPin = it.filter(Char::isDigit).take(6); error = null },
            label = { Text("Confirm 6-digit PIN") },
            singleLine = true,
            isError = confirmPin.isNotEmpty() && !match,
            supportingText = if (confirmPin.isNotEmpty() && !match) ({ Text("PINs do not match.") }) else null,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
            colors = fieldColors(),
            modifier = Modifier.fillMaxWidth().testTag("create_clinic_confirm_pin_input"),
        )

        error?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = Palette.Low)
        }

        Button(
            enabled = valid,
            onClick = {
                busy = true
                error = null
                onCreateClinic(clinicName.trim(), adminName.trim(), pin) { err ->
                    busy = false
                    error = err
                }
            },
            shape = RoundedCornerShape(8.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Palette.Scrub),
            modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp).testTag("create_clinic_submit_button"),
        ) {
            if (busy) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Palette.OnAccent)
            } else {
                Text("Create Clinic & Open Store", style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

@Composable
private fun JoinOrAcceptInviteForm(
    onLookupCode: (String, (Result<CodeLookupResult>) -> Unit) -> Unit,
    onAcceptInvite: (ClinicInvite, (String?) -> Unit) -> Unit,
    onJoinClinic: (String, (String?) -> Unit) -> Unit,
) {
    var code by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var found by remember { mutableStateOf<CodeLookupResult?>(null) }

    val cleanCode = code.trim().uppercase().replace(Regex("[^A-Z0-9]"), "")
    val valid = cleanCode.length in 4..12 && !busy

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val currentFound = found
        if (currentFound == null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(painterResource(R.drawable.ic_pin), contentDescription = null, tint = Palette.Scrub)
                Text(
                    "Enter your personal Invite Code (or a Clinic Code) from your Clinic Admin.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.Muted,
                )
            }

            OutlinedTextField(
                value = code,
                onValueChange = { code = it.uppercase().filter { c -> c.isLetterOrDigit() }.take(12); error = null },
                label = { Text("Invite or clinic code") },
                placeholder = { Text("e.g. A7K9M2") },
                singleLine = true,
                textStyle = CodeStyle.copy(fontWeight = FontWeight.Bold),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                colors = fieldColors(),
                modifier = Modifier.fillMaxWidth().testTag("join_clinic_code_input"),
            )

            error?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = Palette.Low)
            }

            Button(
                enabled = valid,
                onClick = {
                    busy = true
                    error = null
                    onLookupCode(cleanCode) { result ->
                        busy = false
                        result.onSuccess { found = it }
                            .onFailure { error = it.message ?: "Code not found." }
                    }
                },
                shape = RoundedCornerShape(8.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Palette.Scrub),
                modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp).testTag("lookup_invite_button"),
            ) {
                if (busy) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Palette.OnAccent)
                } else {
                    Text("Check Invite Code", style = MaterialTheme.typography.titleMedium)
                }
            }
        } else {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                color = Palette.ScrubTint,
                border = BorderStroke(1.dp, Palette.Scrub),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    when (currentFound) {
                        is CodeLookupResult.PersonalInvite -> {
                            val inv = currentFound.invite
                            Text("INVITATION FOUND", style = MaterialTheme.typography.labelSmall, color = Palette.ScrubDeep)
                            Text(inv.clinicName, style = MaterialTheme.typography.titleLarge, color = Palette.Ink)
                            Text(
                                "Assigned user: ${inv.staffName} · Role: ${if (inv.role == UserRole.ADMIN) "Admin" else "Staff"}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = Palette.ScrubDeep,
                            )
                            Text(
                                "Accepting assigns this device to ${inv.clinicName} so you can unlock with your 6-digit PIN.",
                                style = MaterialTheme.typography.bodySmall,
                                color = Palette.Muted,
                            )
                        }
                        is CodeLookupResult.ClinicJoin -> {
                            Text("CLINIC FOUND", style = MaterialTheme.typography.labelSmall, color = Palette.ScrubDeep)
                            Text(currentFound.clinicName, style = MaterialTheme.typography.titleLarge, color = Palette.Ink)
                            Text(
                                "Join ${currentFound.clinicName} to access its inventory using your assigned PIN.",
                                style = MaterialTheme.typography.bodySmall,
                                color = Palette.Muted,
                            )
                        }
                    }
                }
            }

            error?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = Palette.Low)
            }

            Button(
                enabled = !busy,
                onClick = {
                    busy = true
                    error = null
                    when (currentFound) {
                        is CodeLookupResult.PersonalInvite -> {
                            onAcceptInvite(currentFound.invite) { err ->
                                busy = false
                                error = err
                            }
                        }
                        is CodeLookupResult.ClinicJoin -> {
                            onJoinClinic(currentFound.code) { err ->
                                busy = false
                                error = err
                            }
                        }
                    }
                },
                shape = RoundedCornerShape(8.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Palette.Scrub),
                modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp).testTag("accept_invite_button"),
            ) {
                if (busy) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Palette.OnAccent)
                } else {
                    Text(
                        when (currentFound) {
                            is CodeLookupResult.PersonalInvite -> "Accept Invite & Open ${currentFound.invite.clinicName}"
                            is CodeLookupResult.ClinicJoin -> "Join ${currentFound.clinicName}"
                        },
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
            }

            TextButton(
                enabled = !busy,
                onClick = { found = null; error = null },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
                Text("Use a different code")
            }
        }
    }
}

@Composable
internal fun DeleteClinicDialog(
    clinic: Clinic,
    busy: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        containerColor = Palette.Surface,
        icon = { Icon(painterResource(R.drawable.ic_delete), contentDescription = null, tint = Palette.Low) },
        title = { Text("Delete ${clinic.name}?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "This permanently deletes ${clinic.name}, including all its inventory items, stock history, staff PINs, join code (${clinic.joinCode}), and pending invites. All connected devices will lose access to this clinic.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Palette.Muted,
                )
                error?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = Palette.Low)
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !busy,
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(containerColor = Palette.Low),
                modifier = Modifier.heightIn(min = 48.dp).testTag("confirm_delete_clinic_button"),
            ) {
                if (busy) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Palette.OnAccent)
                } else {
                    Text("Delete Clinic")
                }
            }
        },
        dismissButton = {
            TextButton(
                enabled = !busy,
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text("Cancel")
            }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExpiryRemindersCard(
    notificationsAllowed: Boolean,
    enabled: Boolean,
    windowDays: Int,
    onEnabledChange: (Boolean) -> Unit,
    onWindowDaysChange: (Int) -> Unit,
) {
    val switchDescription = stringResource(R.string.expiry_reminder_switch_cd)
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(max = 500.dp)
            .padding(bottom = 12.dp)
            .testTag("expiry_reminders_card"),
        shape = RoundedCornerShape(12.dp),
        color = Palette.Surface,
        border = BorderStroke(1.dp, Palette.Rule),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.expiry_reminder_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = Palette.Ink,
                    modifier = Modifier.weight(1f).padding(end = 12.dp),
                )
                Switch(
                    checked = enabled,
                    enabled = notificationsAllowed,
                    onCheckedChange = onEnabledChange,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Palette.OnAccent,
                        checkedTrackColor = Palette.Scrub,
                        uncheckedThumbColor = Palette.Muted,
                        uncheckedTrackColor = Palette.Paper,
                        uncheckedBorderColor = Palette.Rule,
                        disabledCheckedThumbColor = Palette.OnAccent.copy(alpha = 0.6f),
                        disabledCheckedTrackColor = Palette.Rule,
                        disabledUncheckedThumbColor = Palette.Muted.copy(alpha = 0.5f),
                        disabledUncheckedTrackColor = Palette.Paper,
                        disabledUncheckedBorderColor = Palette.Rule,
                    ),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .semantics { contentDescription = switchDescription }
                        .testTag("expiry_reminder_switch"),
                )
            }

            if (!notificationsAllowed) {
                Text(
                    text = stringResource(R.string.expiry_reminder_allow_notifications_first),
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.Muted,
                    modifier = Modifier.testTag("expiry_reminder_permission_note"),
                )
            } else if (enabled) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    EXPIRY_REMINDER_WINDOWS.forEach { days ->
                        val selected = windowDays == days
                        val chipLabel = stringResource(R.string.expiry_reminder_window_days, days)
                        val chipDesc = stringResource(R.string.expiry_reminder_window_cd, days)
                        FilterChip(
                            selected = selected,
                            onClick = { onWindowDaysChange(days) },
                            label = {
                                Text(
                                    text = chipLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = Palette.Surface,
                                labelColor = Palette.Ink,
                                selectedContainerColor = Palette.ScrubTint,
                                selectedLabelColor = Palette.ScrubDeep,
                            ),
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = selected,
                                borderColor = Palette.Rule,
                                selectedBorderColor = Palette.Scrub,
                            ),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .semantics { contentDescription = chipDesc }
                                .testTag("expiry_window_${days}d_chip"),
                        )
                    }
                }
                Text(
                    text = stringResource(R.string.expiry_reminder_schedule_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.Muted,
                    modifier = Modifier.testTag("expiry_reminder_schedule_hint"),
                )
            }
        }
    }
}
