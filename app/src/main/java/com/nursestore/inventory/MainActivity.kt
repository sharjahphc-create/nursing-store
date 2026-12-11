package com.nursestore.inventory

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import com.nursestore.inventory.smartscan.ScanStage
import com.nursestore.inventory.smartscan.SmartProductScannerScreen
import com.nursestore.inventory.smartscan.SmartScanMode

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val autoBar = SystemBarStyle.auto(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = autoBar, navigationBarStyle = autoBar)
        setContent { NursingStoreTheme { AppContent() } }
    }
}

private object Routes {
    const val HOME = "home"
    const val HISTORY = "history"
    const val DATA = "data"
    const val USERS = "users"
    const val SCAN = "scan/{purpose}"
    const val SMART_SCAN = "smart_scan?mode={mode}&stage={stage}"
    const val EDIT = "edit?itemId={itemId}&code={code}"
    fun scan(purpose: String) = "scan/$purpose"
    fun smartScan(mode: String = "standalone", stage: String = ScanStage.FRONT_LABEL.name) =
        "smart_scan?mode=$mode&stage=$stage"
    fun edit(itemId: String? = null, code: String? = null): String {
        val parts = buildList {
            if (itemId != null) add("itemId=${Uri.encode(itemId)}")
            if (code != null) add("code=${Uri.encode(code)}")
        }
        return if (parts.isEmpty()) "edit" else "edit?" + parts.joinToString("&")
    }
}

private data class Tab(
    val route: String,
    val label: String,
    @DrawableRes val iconOutlined: Int,
    @DrawableRes val iconFilled: Int,
)

private val staffTabs = listOf(
    Tab(Routes.HOME, "Stock", R.drawable.ic_inventory_outlined, R.drawable.ic_inventory_filled),
    Tab(Routes.HISTORY, "History", R.drawable.ic_history_outlined, R.drawable.ic_history_filled),
    Tab(Routes.DATA, "Data", R.drawable.ic_import_export_outlined, R.drawable.ic_import_export_filled),
)

private val adminTabs = staffTabs + Tab(
    Routes.USERS,
    "Users",
    R.drawable.ic_group_outlined,
    R.drawable.ic_group_filled,
)

@Composable
private fun AppContent() {
    var currentUser by remember { mutableStateOf(Firebase.auth.currentUser) }
    DisposableEffect(Unit) {
        val listener = FirebaseAuth.AuthStateListener { auth -> currentUser = auth.currentUser }
        Firebase.auth.addAuthStateListener(listener)
        onDispose { Firebase.auth.removeAuthStateListener(listener) }
    }

    val user = currentUser
    if (user == null) {
        AuthScreen(onAuthSuccess = { currentUser = Firebase.auth.currentUser })
    } else {
        key(user.uid) {
            AuthenticatedRoot(
                currentUserId = user.uid,
                googleEmail = user.email,
                googleDisplayName = user.displayName,
            )
        }
    }
}

@Composable
private fun AuthenticatedRoot(
    currentUserId: String,
    googleEmail: String?,
    googleDisplayName: String?,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    val vm: InventoryViewModel = viewModel(
        key = currentUserId,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY])
                val databaseId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(databaseId)
                InventoryViewModel(
                    appContext = app.applicationContext,
                    repo = FirestoreRepository(db, Firebase.auth),
                    currentUserId = currentUserId,
                )
            }
        },
    )

    val selectedClinic by vm.selectedClinic.collectAsStateWithLifecycle()
    val activeUser by vm.activeStoreUser.collectAsStateWithLifecycle()
    val pendingDeletionPopup by vm.pendingDeletionPopup.collectAsStateWithLifecycle()

    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ -> }

    LaunchedEffect(currentUserId) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            val notifPrefs = context.getSharedPreferences("nursing_notif_prefs", Context.MODE_PRIVATE)
            val alreadyAsked = notifPrefs.getBoolean("asked_$currentUserId", false)
            if (!granted && !alreadyAsked) {
                notifPrefs.edit().putBoolean("asked_$currentUserId", true).apply()
                notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    pendingDeletionPopup?.let { alert ->
        val itemsLabel = if (alert.itemCount == 1) "1 item" else "${alert.itemCount} items"
        AlertDialog(
            onDismissRequest = vm::dismissDeletionPopup,
            icon = {
                Icon(
                    painterResource(R.drawable.ic_notifications_active),
                    contentDescription = null,
                    tint = Palette.Low,
                )
            },
            title = { Text("Inventory Database Deleted") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "${alert.actorDisplay} deleted ${alert.clinicName}'s inventory database ($itemsLabel).",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        "You have been notified because you were a member of this clinic.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Palette.Muted,
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = vm::dismissDeletionPopup,
                    colors = ButtonDefaults.buttonColors(containerColor = Palette.Low),
                    modifier = Modifier.testTag("dismiss_deleted_clinic_popup_button"),
                ) {
                    Text("OK, Dismiss")
                }
            },
        )
    }

    val clinic = selectedClinic
    val userPin = activeUser
    when {
        clinic == null -> {
            ClinicSelectorScreen(
                vm = vm,
                googleEmail = googleEmail,
                googleDisplayName = googleDisplayName,
                onSignOutGoogle = {
                    vm.clearSelectedClinic()
                    signOutGoogle(credentialManager, scope)
                },
            )
        }
        userPin == null -> {
            key(clinic.id) {
                PinLockScreen(
                    vm = vm,
                    clinic = clinic,
                    googleEmail = googleEmail,
                    onSwitchClinic = vm::clearSelectedClinic,
                    onSignOutGoogle = {
                        vm.clearSelectedClinic()
                        signOutGoogle(credentialManager, scope)
                    },
                )
            }
        }
        else -> {
            key(clinic.id, userPin.id) {
                AppRoot(vm = vm, clinic = clinic, activeUser = userPin)
            }
        }
    }
}

@Composable
private fun AppRoot(vm: InventoryViewModel, clinic: Clinic, activeUser: StoreUser) {
    val nav = rememberNavController()
    val snackbar = remember { SnackbarHostState() }
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route

    LaunchedEffect(Unit) { vm.events.collect { snackbar.showSnackbar(it) } }

    val tabs = if (activeUser.isAdminRole) adminTabs else staffTabs
    val onTabs = tabs.any { it.route == route }
    val fullscreen = route == Routes.SCAN || route == Routes.SMART_SCAN

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        contentWindowInsets = if (fullscreen) WindowInsets(0, 0, 0, 0) else ScaffoldDefaults.contentWindowInsets,
        containerColor = Palette.Paper,
        bottomBar = {
            if (onTabs) {
                Column {
                    HorizontalDivider(color = Palette.Rule)
                    NavigationBar(containerColor = Palette.Surface, tonalElevation = 0.dp) {
                        tabs.forEach { t ->
                            val isSelected = route == t.route
                            NavigationBarItem(
                                selected = isSelected,
                                onClick = {
                                    nav.navigate(t.route) {
                                        popUpTo(Routes.HOME) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = {
                                    Icon(
                                        painterResource(if (isSelected) t.iconFilled else t.iconOutlined),
                                        contentDescription = null,
                                    )
                                },
                                label = { Text(t.label) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = Palette.Scrub,
                                    selectedTextColor = Palette.Scrub,
                                    indicatorColor = Palette.ScrubTint,
                                    unselectedIconColor = Palette.Muted,
                                    unselectedTextColor = Palette.Muted,
                                ),
                            )
                        }
                    }
                }
            }
        },
        floatingActionButton = {
            if (route == Routes.HOME) {
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    ExtendedFloatingActionButton(
                        onClick = { nav.navigate(Routes.edit()) },
                        icon = { Icon(Icons.Outlined.Add, contentDescription = null) },
                        text = { Text("Add item") },
                        containerColor = Palette.Surface, contentColor = Palette.ScrubDeep,
                        shape = RoundedCornerShape(10.dp),
                        elevation = FloatingActionButtonDefaults.elevation(1.dp, 1.dp, 1.dp, 1.dp),
                    )
                    ExtendedFloatingActionButton(
                        onClick = { nav.navigate(Routes.smartScan()) },
                        icon = { Icon(painterResource(R.drawable.ic_qr_code_scanner), contentDescription = null) },
                        text = { Text("Smart Scan") },
                        containerColor = Palette.Scrub, contentColor = Palette.OnAccent,
                        shape = RoundedCornerShape(10.dp),
                        elevation = FloatingActionButtonDefaults.elevation(2.dp, 2.dp, 2.dp, 2.dp),
                        modifier = Modifier.testTag("smart_scan_fab"),
                    )
                }
            }
        },
    ) { inner ->
        val items by vm.items.collectAsStateWithLifecycle()
        val batches by vm.batches.collectAsStateWithLifecycle()

        NavHost(nav, startDestination = Routes.HOME, modifier = Modifier.fillMaxSize()) {
            composable(Routes.HOME) {
                HomeScreen(
                    vm = vm,
                    clinicName = clinic.name,
                    padding = inner,
                    onScan = { nav.navigate(Routes.scan("lookup")) },
                    onEdit = { nav.navigate(Routes.edit(itemId = it)) },
                    onRegister = { nav.navigate(Routes.edit(code = it)) },
                    onSmartScanBatch = {
                        nav.navigate(Routes.smartScan(mode = "batch", stage = ScanStage.DATE_AND_BATCH.name))
                    },
                )
            }
            composable(Routes.HISTORY) { HistoryScreen(vm, inner) }
            composable(Routes.DATA) { DataScreen(vm, inner) }
            if (activeUser.isAdminRole) {
                composable(Routes.USERS) { UsersScreen(vm, clinic, inner) }
            }
            composable(
                Routes.SCAN,
                arguments = listOf(navArgument("purpose") { type = NavType.StringType }),
            ) { backEntry ->
                val purpose = backEntry.arguments?.getString("purpose")
                BarcodeScannerScreen(
                    onResult = { code ->
                        if (purpose == "fill") vm.setPendingBarcode(code) else vm.onBarcodeScanned(code)
                        nav.popBackStack()
                    },
                    onClose = { nav.popBackStack() },
                )
            }
            composable(
                Routes.SMART_SCAN,
                arguments = listOf(
                    navArgument("mode") { type = NavType.StringType; defaultValue = "standalone" },
                    navArgument("stage") { type = NavType.StringType; defaultValue = ScanStage.FRONT_LABEL.name },
                ),
            ) { backEntry ->
                val modeArg = backEntry.arguments?.getString("mode").orEmpty()
                val stageArg = backEntry.arguments?.getString("stage").orEmpty()
                val scanMode = when (modeArg) {
                    "form" -> SmartScanMode.ITEM_FORM
                    "batch" -> SmartScanMode.STOCK_IN_BATCH
                    else -> SmartScanMode.STANDALONE
                }
                val initialStage = ScanStage.entries.firstOrNull { it.name == stageArg }
                    ?: ScanStage.FRONT_LABEL

                SmartProductScannerScreen(
                    existingItems = items,
                    existingBatches = batches,
                    mode = scanMode,
                    initialStage = initialStage,
                    onConfirmDraft = { draft ->
                        when (scanMode) {
                            SmartScanMode.ITEM_FORM -> {
                                vm.setPendingSmartScan(draft)
                                nav.popBackStack()
                            }
                            SmartScanMode.STOCK_IN_BATCH -> {
                                vm.applySmartScanToOpenSheet(draft)
                                nav.popBackStack()
                            }
                            SmartScanMode.STANDALONE -> {
                                val matched = draft.matchedItemId?.let { id -> items.firstOrNull { it.id == id } }
                                if (matched != null) {
                                    nav.popBackStack()
                                    vm.openSheetWithSmartScan(matched, draft)
                                } else {
                                    vm.setPendingSmartScan(draft)
                                    nav.navigate(Routes.edit()) {
                                        popUpTo(Routes.SMART_SCAN) { inclusive = true }
                                    }
                                }
                            }
                        }
                    },
                    onEditManually = { draft ->
                        when (scanMode) {
                            SmartScanMode.ITEM_FORM -> {
                                vm.setPendingSmartScan(draft)
                                nav.popBackStack()
                            }
                            SmartScanMode.STOCK_IN_BATCH -> {
                                vm.applySmartScanToOpenSheet(draft)
                                nav.popBackStack()
                            }
                            SmartScanMode.STANDALONE -> {
                                vm.setPendingSmartScan(draft)
                                nav.navigate(Routes.edit(itemId = draft.matchedItemId)) {
                                    popUpTo(Routes.SMART_SCAN) { inclusive = true }
                                }
                            }
                        }
                    },
                    onCancel = { nav.popBackStack() },
                )
            }
            composable(
                Routes.EDIT,
                arguments = listOf(
                    navArgument("itemId") { type = NavType.StringType; nullable = true; defaultValue = null },
                    navArgument("code") { type = NavType.StringType; nullable = true; defaultValue = null },
                ),
            ) { backEntry ->
                AddEditItemScreen(
                    vm = vm, padding = inner,
                    itemId = backEntry.arguments?.getString("itemId"),
                    presetCode = backEntry.arguments?.getString("code"),
                    onBack = { nav.popBackStack() },
                    onScanCode = { nav.navigate(Routes.scan("fill")) },
                    onSmartScan = { nav.navigate(Routes.smartScan(mode = "form")) },
                )
            }
        }
    }
}
