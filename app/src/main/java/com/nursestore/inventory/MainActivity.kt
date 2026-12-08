package com.nursestore.inventory

import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.ImportExport
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val transparentLight = SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = transparentLight, navigationBarStyle = transparentLight)
        setContent { NursingStoreTheme { AppRoot() } }
    }
}

private object Routes {
    const val HOME = "home"
    const val HISTORY = "history"
    const val DATA = "data"
    const val SCAN = "scan/{purpose}"
    const val EDIT = "edit?itemId={itemId}&code={code}"
    fun scan(purpose: String) = "scan/$purpose"
    fun edit(itemId: String? = null, code: String? = null): String {
        val parts = buildList {
            if (itemId != null) add("itemId=${Uri.encode(itemId)}")
            if (code != null) add("code=${Uri.encode(code)}")
        }
        return if (parts.isEmpty()) "edit" else "edit?" + parts.joinToString("&")
    }
}

private data class Tab(val route: String, val label: String, val icon: ImageVector)

private val tabs = listOf(
    Tab(Routes.HOME, "Stock", Icons.Outlined.Inventory2),
    Tab(Routes.HISTORY, "History", Icons.Outlined.History),
    Tab(Routes.DATA, "Data", Icons.Outlined.ImportExport),
)

@Composable
private fun AppRoot(vm: InventoryViewModel = viewModel()) {
    val nav = rememberNavController()
    val snackbar = remember { SnackbarHostState() }
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route

    LaunchedEffect(Unit) { vm.events.collect { snackbar.showSnackbar(it) } }

    val onTabs = tabs.any { it.route == route }
    val fullscreen = route == Routes.SCAN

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
                            NavigationBarItem(
                                selected = route == t.route,
                                onClick = {
                                    nav.navigate(t.route) {
                                        popUpTo(Routes.HOME) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = { Icon(t.icon, contentDescription = null) },
                                label = { Text(t.label) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = Palette.ScrubDeep, selectedTextColor = Palette.ScrubDeep,
                                    indicatorColor = Palette.ScrubTint,
                                    unselectedIconColor = Palette.Muted, unselectedTextColor = Palette.Muted,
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
                        onClick = { nav.navigate(Routes.scan("lookup")) },
                        icon = { Icon(Icons.Outlined.QrCodeScanner, contentDescription = null) },
                        text = { Text("Scan barcode") },
                        containerColor = Palette.Scrub, contentColor = androidx.compose.ui.graphics.Color.White,
                        shape = RoundedCornerShape(10.dp),
                        elevation = FloatingActionButtonDefaults.elevation(2.dp, 2.dp, 2.dp, 2.dp),
                    )
                }
            }
        },
    ) { inner ->
        NavHost(nav, startDestination = Routes.HOME, modifier = Modifier.fillMaxSize()) {
            composable(Routes.HOME) {
                HomeScreen(
                    vm = vm, padding = inner,
                    onScan = { nav.navigate(Routes.scan("lookup")) },
                    onEdit = { nav.navigate(Routes.edit(itemId = it)) },
                    onRegister = { nav.navigate(Routes.edit(code = it)) },
                )
            }
            composable(Routes.HISTORY) { HistoryScreen(vm, inner) }
            composable(Routes.DATA) { DataScreen(vm, inner) }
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
                )
            }
        }
    }
}
