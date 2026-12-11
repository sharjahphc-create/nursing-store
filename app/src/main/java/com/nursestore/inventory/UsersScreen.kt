package com.nursestore.inventory

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.random.Random

private data class CreatedInviteBanner(
    val user: StoreUser,
    val pin: String?,
)

@Composable
fun UsersScreen(
    vm: InventoryViewModel,
    clinic: Clinic,
    padding: PaddingValues,
) {
    val users by vm.storeUsers.collectAsStateWithLifecycle()
    val activeUser by vm.activeStoreUser.collectAsStateWithLifecycle()
    val isFirebaseAdmin by vm.isFirebaseAdmin.collectAsStateWithLifecycle()
    val clipboard = LocalClipboardManager.current

    var editingUser by remember { mutableStateOf<StoreUser?>(null) }
    var showCreateSheet by remember { mutableStateOf(false) }
    var showTransferSheet by remember { mutableStateOf(false) }
    var inviteDialog by remember { mutableStateOf<CreatedInviteBanner?>(null) }
    var showDeleteClinic by remember { mutableStateOf(false) }
    var deleteClinicBusy by remember { mutableStateOf(false) }
    var deleteClinicError by remember { mutableStateOf<String?>(null) }
    var showPinMigrationConfirm by remember { mutableStateOf(false) }
    var pinMigrationBusy by remember { mutableStateOf(false) }
    var pinMigrationError by remember { mutableStateOf<String?>(null) }

    LazyColumn(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(
            top = padding.calculateTopPadding(),
            bottom = padding.calculateBottomPadding() + 96.dp,
        ),
    ) {
        item {
            ScreenHeader("Users & Invites", subtitle = "${clinic.name} · Assign staff & invite codes")
        }

        item {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp)
                    .background(Palette.Surface, RoundedCornerShape(10.dp))
                    .border(1.dp, Palette.Rule, RoundedCornerShape(10.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("${clinic.name} Clinic Code", style = MaterialTheme.typography.labelMedium, color = Palette.Muted)
                        Text(clinic.joinCode, style = MaterialTheme.typography.titleLarge, color = Palette.ScrubDeep)
                    }
                    OutlinedButton(
                        onClick = {
                            clipboard.setText(AnnotatedString(clinic.joinCode))
                            vm.notifyMessage("Copied clinic code ${clinic.joinCode}")
                        },
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Icon(painterResource(R.drawable.ic_content_copy), contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("Copy")
                    }
                }
                Text(
                    "Or assign a user below to generate a personal Invite Code that assigns them directly to ${clinic.name}.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.Muted,
                )
            }
        }

        if (isFirebaseAdmin) {
            item {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 8.dp)
                        .background(Palette.ScrubTint, RoundedCornerShape(10.dp))
                        .border(1.dp, Palette.Scrub.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("Secure staff PIN credentials", style = MaterialTheme.typography.titleSmall, color = Palette.ScrubDeep)
                    Text(
                        "Move legacy PIN hashes out of staff profiles into server-only storage. Existing PINs stay the same.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Palette.Muted,
                    )
                    OutlinedButton(
                        onClick = {
                            pinMigrationError = null
                            showPinMigrationConfirm = true
                        },
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, Palette.Scrub),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("migrate_legacy_pins_button"),
                    ) {
                        Text("Migrate legacy PIN credentials")
                    }
                }
            }
        }

        if (!isFirebaseAdmin) {
            item {
                Text(
                    "Note: This Google account is a Staff member on ${clinic.name}. Only a ${clinic.name} Admin account can create invites or edit PINs.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.Warn,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 6.dp)
                        .background(Palette.WarnTint, RoundedCornerShape(6.dp))
                        .padding(12.dp),
                )
            }
        }

        item {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "${users.count { it.active }} active · ${users.count { it.isPendingInvite }} pending",
                    style = MaterialTheme.typography.titleSmall,
                    color = Palette.Muted,
                )
                Button(
                    onClick = { showCreateSheet = true },
                    shape = RoundedCornerShape(8.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Palette.Scrub),
                    modifier = Modifier.heightIn(min = 48.dp).testTag("assign_user_button"),
                ) {
                    Icon(Icons.Outlined.Add, contentDescription = null)
                    Spacer(Modifier.padding(horizontal = 3.dp))
                    Text("Invite user")
                }
            }
        }

        items(users, key = { it.id }) { user ->
            val isSelf = activeUser?.id == user.id
            Column(Modifier.fillMaxWidth().background(Palette.Surface)) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(user.name, style = MaterialTheme.typography.titleMedium, color = Palette.Ink)
                            if (isSelf) {
                                StatusTag("You", Palette.ScrubDeep, Palette.ScrubTint)
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            StatusTag(
                                text = if (user.role == UserRole.ADMIN) "Admin" else "Staff",
                                fg = if (user.role == UserRole.ADMIN) Palette.ScrubDeep else Palette.Ok,
                                bg = if (user.role == UserRole.ADMIN) Palette.ScrubTint else Palette.OkTint,
                            )
                            if (!user.active) {
                                StatusTag("Disabled", Palette.Low, Palette.LowTint)
                            } else if (user.isPendingInvite) {
                                StatusTag("Pending · ${user.inviteCode}", Palette.Warn, Palette.WarnTint)
                            } else {
                                StatusTag("Accepted", Palette.Ok, Palette.OkTint)
                            }
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (user.isPendingInvite) {
                            OutlinedButton(
                                onClick = {
                                    clipboard.setText(AnnotatedString(user.inviteCode))
                                    vm.notifyMessage("Copied invite ${user.inviteCode} for ${user.name}")
                                },
                                shape = RoundedCornerShape(6.dp),
                                border = BorderStroke(1.dp, Palette.Rule),
                                modifier = Modifier.heightIn(min = 48.dp).testTag("copy_invite_${user.id}"),
                            ) {
                                Icon(painterResource(R.drawable.ic_content_copy), contentDescription = "Copy invite code", modifier = Modifier.size(18.dp))
                                Spacer(Modifier.size(4.dp))
                                Text("Invite")
                            }
                        }
                        OutlinedButton(
                            onClick = { editingUser = user },
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(1.dp, Palette.Rule),
                            modifier = Modifier.heightIn(min = 48.dp).testTag("edit_user_${user.id}"),
                        ) {
                            Icon(Icons.Outlined.Edit, contentDescription = null, modifier = Modifier.padding(end = 4.dp))
                            Text("Edit")
                        }
                    }
                }
                HorizontalDivider(color = Palette.Rule)
            }
        }

        if (isFirebaseAdmin) {
            item {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                        .padding(top = 18.dp)
                        .background(Palette.Surface, RoundedCornerShape(10.dp))
                        .border(1.dp, Palette.Rule, RoundedCornerShape(10.dp))
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("Transfer Admin role", style = MaterialTheme.typography.titleMedium, color = Palette.Ink)
                    Text(
                        "Hand over ${clinic.name} Admin permissions to another staff member before transferring or resigning so your team keeps full access to the inventory.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Palette.Muted,
                    )
                    OutlinedButton(
                        onClick = { showTransferSheet = true },
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, Palette.Scrub),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Palette.ScrubDeep),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("open_transfer_admin_button"),
                    ) {
                        Icon(painterResource(R.drawable.ic_admin_panel_settings), contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.size(8.dp))
                        Text("Transfer Admin to another staff")
                    }
                }
            }

            item {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 14.dp)
                        .background(Palette.Surface, RoundedCornerShape(10.dp))
                        .border(1.dp, Palette.Low.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("Close or delete clinic", style = MaterialTheme.typography.titleMedium, color = Palette.Ink)
                    Text(
                        "If this clinic or department is closing permanently, delete ${clinic.name} and all its inventory records.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Palette.Muted,
                    )
                    OutlinedButton(
                        onClick = {
                            deleteClinicError = null
                            showDeleteClinic = true
                        },
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, Palette.Low),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Palette.Low),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("delete_current_clinic_button"),
                    ) {
                        Icon(painterResource(R.drawable.ic_delete), contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.size(8.dp))
                        Text("Delete ${clinic.name}")
                    }
                }
            }
        }
    }

    if (showPinMigrationConfirm) {
        AlertDialog(
            onDismissRequest = { if (!pinMigrationBusy) showPinMigrationConfirm = false },
            containerColor = Palette.Surface,
            title = { Text("Migrate legacy PIN credentials?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Do this only after every device using ${clinic.name} has installed the updated app. Once migrated, older app versions can no longer verify staff PINs. The PINs themselves do not change.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Palette.Muted,
                    )
                    pinMigrationError?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = Palette.Low)
                    }
                    if (pinMigrationBusy) {
                        CircularProgressIndicator(Modifier.size(22.dp), color = Palette.Scrub, strokeWidth = 2.dp)
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = !pinMigrationBusy,
                    onClick = {
                        pinMigrationBusy = true
                        pinMigrationError = null
                        vm.migrateLegacyPinCredentials(clinic.id) { result ->
                            pinMigrationBusy = false
                            result.onSuccess { migrated ->
                                showPinMigrationConfirm = false
                                vm.notifyMessage(
                                    if (migrated > 0) "Secured $migrated legacy PIN credential(s) for ${clinic.name}."
                                    else "PIN migration check completed. No legacy PIN hashes remained for ${clinic.name}."
                                )
                            }.onFailure { error ->
                                pinMigrationError = error.message ?: "PIN migration failed. Please try again."
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Palette.Scrub),
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text("Migrate PINs")
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !pinMigrationBusy,
                    onClick = { showPinMigrationConfirm = false },
                ) { Text("Cancel") }
            },
        )
    }

    if (showTransferSheet) {
        val candidates = users.filter { it.active && it.id != activeUser?.id }
        TransferAdminSheet(
            clinicName = clinic.name,
            currentUid = vm.currentUserId,
            candidates = candidates,
            onDismiss = { showTransferSheet = false },
            onConfirmTransfer = { target, leaveClinic, done ->
                vm.transferClinicAdmin(target, leaveClinic) { err ->
                    if (err == null) showTransferSheet = false
                    done(err)
                }
            },
        )
    }

    if (showDeleteClinic) {
        DeleteClinicDialog(
            clinic = clinic,
            busy = deleteClinicBusy,
            error = deleteClinicError,
            onDismiss = { if (!deleteClinicBusy) showDeleteClinic = false },
            onConfirm = {
                deleteClinicBusy = true
                deleteClinicError = null
                vm.deleteClinic(clinic) { err ->
                    deleteClinicBusy = false
                    if (err == null) showDeleteClinic = false else deleteClinicError = err
                }
            },
        )
    }

    if (showCreateSheet) {
        UserPinSheet(
            existing = null,
            isSelf = false,
            existingUsers = users,
            onDismiss = { showCreateSheet = false },
            onSave = { name, role, pin, _, done ->
                vm.createStoreUser(name, role, pin) { result ->
                    result.onSuccess { created ->
                        showCreateSheet = false
                        inviteDialog = CreatedInviteBanner(created, pin)
                        done(null)
                    }.onFailure { err ->
                        done(err.message ?: "Could not create user.")
                    }
                }
            },
        )
    }

    editingUser?.let { target ->
        val activeAdminCount = users.count { it.active && it.role == UserRole.ADMIN }
        val isLastAdmin = target.active && target.role == UserRole.ADMIN && activeAdminCount <= 1
        UserPinSheet(
            existing = target,
            isSelf = activeUser?.id == target.id,
            isLastActiveAdmin = isLastAdmin,
            existingUsers = users,
            onDismiss = { editingUser = null },
            onRegenerateInvite = { done ->
                vm.regenerateUserInvite(target) { result ->
                    result.onSuccess { code ->
                        editingUser = null
                        inviteDialog = CreatedInviteBanner(
                            target.copy(inviteCode = code, inviteStatus = InviteStatus.PENDING),
                            pin = null,
                        )
                        done(null)
                    }.onFailure { err ->
                        done(err.message ?: "Could not issue new invite.")
                    }
                }
            },
            onSave = { name, role, pin, active, done ->
                vm.updateStoreUser(target, name, role, pin.ifBlank { null }, active) { err ->
                    if (err == null) editingUser = null
                    done(err)
                }
            },
        )
    }

    inviteDialog?.let { banner ->
        AlertDialog(
            onDismissRequest = { inviteDialog = null },
            containerColor = Palette.Surface,
            icon = { Icon(painterResource(R.drawable.ic_mark_email_unread), contentDescription = null, tint = Palette.Scrub) },
            title = { Text("Invite created for ${banner.user.name}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Share this Invite Code so ${banner.user.name} can accept the invitation and be assigned to ${clinic.name} as ${if (banner.user.role == UserRole.ADMIN) "Admin" else "Staff"}.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Palette.Muted,
                    )
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .background(Palette.ScrubTint, RoundedCornerShape(10.dp))
                            .border(1.dp, Palette.Scrub, RoundedCornerShape(10.dp))
                            .padding(14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text("INVITE CODE", style = MaterialTheme.typography.labelSmall, color = Palette.ScrubDeep)
                        Text(
                            banner.user.inviteCode,
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                            color = Palette.ScrubDeep,
                        )
                        banner.pin?.let { p ->
                            Text(
                                "Staff PIN: $p",
                                style = CodeStyle,
                                color = Palette.Ink,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val copyPayload = if (banner.pin != null) {
                            "Clinic: ${clinic.name}\nInvite Code: ${banner.user.inviteCode}\nPIN: ${banner.pin}"
                        } else {
                            banner.user.inviteCode
                        }
                        clipboard.setText(AnnotatedString(copyPayload))
                        vm.notifyMessage("Copied invite details for ${banner.user.name}")
                        inviteDialog = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Palette.Scrub),
                    modifier = Modifier.heightIn(min = 48.dp).testTag("copy_created_invite_button"),
                ) {
                    Text("Copy invite")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { inviteDialog = null },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text("Done")
                }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun UserPinSheet(
    existing: StoreUser?,
    isSelf: Boolean,
    isLastActiveAdmin: Boolean = false,
    existingUsers: List<StoreUser>,
    onDismiss: () -> Unit,
    onRegenerateInvite: (((String?) -> Unit) -> Unit)? = null,
    onSave: (name: String, role: String, pin: String, active: Boolean, done: (String?) -> Unit) -> Unit,
) {
    val isEdit = existing != null
    var name by rememberSaveable { mutableStateOf(existing?.name.orEmpty()) }
    var role by rememberSaveable { mutableStateOf(existing?.role ?: UserRole.STAFF) }
    var pin by rememberSaveable { mutableStateOf("") }
    var active by rememberSaveable { mutableStateOf(existing?.active ?: true) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    val pinValid = if (isEdit && pin.isBlank()) true else (pin.length == 6 && pin.all(Char::isDigit))
    val valid = name.isNotBlank() && pinValid && !busy

    fun generateUniquePin(): String {
        repeat(50) {
            val candidate = "%06d".format(Random.nextInt(100000, 1000000))
            return candidate
        }
        return "%06d".format(Random.nextInt(100000, 1000000))
    }

    ModalBottomSheet(
        onDismissRequest = { if (!busy) onDismiss() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Palette.Surface,
        shape = RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                if (isEdit) "Edit ${existing?.name}" else "Invite & assign user",
                style = MaterialTheme.typography.titleLarge,
            )

            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Staff or Admin name") },
                placeholder = { Text("e.g. Nurse Sara") },
                singleLine = true,
                colors = fieldColors(),
                modifier = Modifier.fillMaxWidth().testTag("user_name_input"),
            )

            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                listOf(UserRole.STAFF to "Staff", UserRole.ADMIN to "Admin").forEachIndexed { idx, (r, label) ->
                    SegmentedButton(
                        selected = role == r,
                        enabled = !(isLastActiveAdmin && r != UserRole.ADMIN),
                        onClick = { role = r },
                        shape = SegmentedButtonDefaults.itemShape(idx, 2),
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

            OutlinedTextField(
                value = pin,
                onValueChange = { pin = it.filter(Char::isDigit).take(6); error = null },
                label = { Text(if (isEdit) "New 6-digit PIN (leave blank to keep)" else "6-digit PIN / Staff ID") },
                placeholder = { Text("6 digits") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                colors = fieldColors(),
                trailingIcon = {
                    IconButton(onClick = { pin = generateUniquePin(); error = null }) {
                        Icon(painterResource(R.drawable.ic_casino), contentDescription = "Generate random PIN", tint = Palette.Scrub)
                    }
                },
                modifier = Modifier.fillMaxWidth().testTag("user_pin_input"),
            )

            if (isEdit) {
                if (onRegenerateInvite != null && !isSelf) {
                    OutlinedButton(
                        enabled = !busy,
                        onClick = {
                            busy = true
                            error = null
                            onRegenerateInvite { err ->
                                busy = false
                                error = err
                            }
                        },
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("regenerate_invite_button"),
                    ) {
                        Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(8.dp))
                        Text(
                            if (existing?.isPendingInvite == true) "Issue new invite code (${existing.inviteCode})"
                            else "Generate new invite code",
                        )
                    }
                }

                Row(
                    Modifier
                        .fillMaxWidth()
                        .border(1.dp, Palette.Rule, RoundedCornerShape(8.dp))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Active user", style = MaterialTheme.typography.titleSmall)
                        Text(
                            if (isLastActiveAdmin) "At least one active Admin is required."
                            else if (isSelf) "You are currently signed in with this PIN."
                            else "Disabled users cannot unlock the store.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Palette.Muted,
                        )
                    }
                    Switch(
                        checked = active,
                        enabled = !isLastActiveAdmin && !isSelf,
                        onCheckedChange = { active = it },
                    )
                }
            }

            error?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = Palette.Low)
            }

            Button(
                enabled = valid,
                onClick = {
                    busy = true
                    error = null
                    onSave(name.trim(), role, pin.trim(), active) { err ->
                        busy = false
                        error = err
                    }
                },
                shape = RoundedCornerShape(8.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Palette.Scrub),
                modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp).testTag("save_user_button"),
            ) {
                if (busy) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Palette.OnAccent)
                } else {
                    Text(if (isEdit) "Save user" else "Create user & invite", style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TransferAdminSheet(
    clinicName: String,
    currentUid: String,
    candidates: List<StoreUser>,
    onDismiss: () -> Unit,
    onConfirmTransfer: (target: StoreUser, leaveClinic: Boolean, done: (String?) -> Unit) -> Unit,
) {
    val orderedCandidates = remember(candidates, currentUid) {
        candidates.sortedByDescending { it.acceptedByUid.isNotBlank() && it.acceptedByUid != currentUid }
    }
    var selectedId by remember(orderedCandidates) { mutableStateOf(orderedCandidates.firstOrNull()?.id.orEmpty()) }
    var leaveClinic by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    val selected = orderedCandidates.firstOrNull { it.id == selectedId }
    val hasOwnDevice = selected != null && selected.acceptedByUid.isNotBlank() && selected.acceptedByUid != currentUid

    ModalBottomSheet(
        onDismissRequest = { if (!busy) onDismiss() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Palette.Surface,
        shape = RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("Transfer $clinicName Admin", style = MaterialTheme.typography.titleLarge)
            Text(
                "Choose the staff member who will take over $clinicName. All clinic stock and audit history stay untouched.",
                style = MaterialTheme.typography.bodySmall,
                color = Palette.Muted,
            )

            if (orderedCandidates.isEmpty()) {
                Text(
                    "No other active staff members found. Tap \"Invite user\" first to add the person taking over.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Palette.Warn,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Palette.WarnTint, RoundedCornerShape(8.dp))
                        .padding(14.dp),
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    orderedCandidates.forEach { candidate ->
                        val isSelected = candidate.id == selectedId
                        val ownPhone = candidate.acceptedByUid.isNotBlank() && candidate.acceptedByUid != currentUid
                        val subtitle = when {
                            ownPhone -> "Linked to their own Google account · Admin & Delete rights transfer exclusively to them"
                            candidate.acceptedByUid == currentUid -> "Shares this device · Transfers Admin PIN on this device"
                            candidate.inviteCode.isNotBlank() -> "Invite pending (${candidate.inviteCode}) · Have them accept on their phone first for full handover"
                            else -> "Active staff profile"
                        }
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .border(
                                    width = if (isSelected) 1.5.dp else 1.dp,
                                    color = if (isSelected) Palette.Scrub else Palette.Rule,
                                    shape = RoundedCornerShape(8.dp),
                                )
                                .background(
                                    if (isSelected) Palette.ScrubTint.copy(alpha = 0.5f) else Palette.Surface,
                                    RoundedCornerShape(8.dp),
                                )
                                .clickable(enabled = !busy) {
                                    selectedId = candidate.id
                                    if (candidate.acceptedByUid.isBlank() || candidate.acceptedByUid == currentUid) {
                                        leaveClinic = false
                                    }
                                    error = null
                                }
                                .padding(horizontal = 10.dp, vertical = 10.dp)
                                .testTag("transfer_candidate_${candidate.id}"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = isSelected,
                                onClick = {
                                    if (!busy) {
                                        selectedId = candidate.id
                                        if (candidate.acceptedByUid.isBlank() || candidate.acceptedByUid == currentUid) {
                                            leaveClinic = false
                                        }
                                        error = null
                                    }
                                },
                                colors = RadioButtonDefaults.colors(selectedColor = Palette.Scrub),
                            )
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(candidate.name, style = MaterialTheme.typography.titleSmall, color = Palette.Ink)
                                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
                            }
                        }
                    }
                }

                if (hasOwnDevice && selected != null) {
                    Text(
                        "Only ${selected.name} will be able to delete $clinicName, manage users, or remove records after transfer. Your previous Admin & Delete rights are revoked immediately.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Palette.ScrubDeep,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Palette.ScrubTint, RoundedCornerShape(8.dp))
                            .padding(12.dp),
                    )
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .border(1.dp, Palette.Rule, RoundedCornerShape(8.dp))
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f).padding(end = 12.dp)) {
                            Text("Leave $clinicName after transfer", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "Use when transferring to another clinic or resigning. Removes your access completely while keeping your past stock logs.",
                                style = MaterialTheme.typography.bodySmall,
                                color = Palette.Muted,
                            )
                        }
                        Switch(
                            checked = leaveClinic,
                            enabled = !busy,
                            onCheckedChange = { leaveClinic = it },
                            modifier = Modifier.testTag("leave_clinic_after_transfer_switch"),
                        )
                    }
                }
            }

            error?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = Palette.Low)
            }

            if (selected != null) {
                Button(
                    enabled = !busy,
                    onClick = {
                        busy = true
                        error = null
                        onConfirmTransfer(selected, leaveClinic && hasOwnDevice) { err ->
                            busy = false
                            error = err
                        }
                    },
                    shape = RoundedCornerShape(8.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Palette.Scrub),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp).testTag("confirm_transfer_admin_button"),
                ) {
                    if (busy) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Palette.OnAccent)
                    } else {
                        Text(
                            if (leaveClinic && hasOwnDevice) "Transfer Admin & Leave $clinicName"
                            else "Transfer Admin to ${selected.name}",
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                }
            }
        }
    }
}
