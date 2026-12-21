package com.aegissoft.dolphyx

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.os.Build
import android.os.Bundle
import android.graphics.drawable.ColorDrawable
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.core.view.WindowCompat
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.aegissoft.dolphyx.core.security.AppLocaleManager
import com.aegissoft.dolphyx.core.security.SecurePreferences
import com.aegissoft.dolphyx.ui.DolphyXViewModel
import com.aegissoft.dolphyx.ui.components.DolphyDockItem
import com.aegissoft.dolphyx.ui.components.DolphyFloatingDock
import com.aegissoft.dolphyx.ui.screens.BleScreen
import com.aegissoft.dolphyx.ui.screens.CameraScreen
import com.aegissoft.dolphyx.ui.screens.CastScreen
import com.aegissoft.dolphyx.ui.screens.ChatScreen
import com.aegissoft.dolphyx.ui.screens.HidRemoteScreen
import com.aegissoft.dolphyx.ui.screens.HomeScreen
import com.aegissoft.dolphyx.ui.screens.IrRemoteScreen
import com.aegissoft.dolphyx.ui.screens.LanScannerScreen
import com.aegissoft.dolphyx.ui.screens.LedScreen
import com.aegissoft.dolphyx.ui.screens.NetworkQrScreen
import com.aegissoft.dolphyx.ui.screens.NfcScreen
import com.aegissoft.dolphyx.ui.screens.PlayerScreen
import com.aegissoft.dolphyx.ui.screens.PluginsScreen
import com.aegissoft.dolphyx.ui.screens.PrinterScreen
import com.aegissoft.dolphyx.ui.screens.ScooterScreen
import com.aegissoft.dolphyx.ui.screens.SettingsScreen
import com.aegissoft.dolphyx.ui.screens.UsbIrScreen
import com.aegissoft.dolphyx.ui.screens.ToolsScreen
import com.aegissoft.dolphyx.ui.theme.DolphyAccent
import com.aegissoft.dolphyx.ui.theme.DolphyXTheme

object DolphyRoutes {
    const val HOME = "home"
    const val TOOLS = "tools"
    const val SETTINGS = "settings"
    const val BLE = "ble"
    const val IR = "ir"
    const val NFC = "nfc"
    const val NETWORK = "network"
    const val PLUGINS = "plugins"
    const val HID = "hid"
    const val LAN = "lan"
    const val PRINTER = "printer"
    const val CAMERA = "camera"
    const val CAST = "cast"
    const val CHAT = "chat"
    const val PLAYER = "player"
    const val LED = "led"
    const val SCOOTER = "scooter"
    const val USB_IR = "usb_ir"

    val primary = setOf(HOME, TOOLS, SETTINGS)
    val detail = setOf(BLE, IR, NFC, NETWORK, PLUGINS, HID, LAN, PRINTER, CAMERA, CAST, CHAT, PLAYER, LED, SCOOTER, USB_IR)

    /** Every route the NavHost can resolve; anything else is rejected before navigation. */
    val all = primary + detail

    fun isKnown(route: String?): Boolean = route != null && route in all
}

private val primaryRoutes = DolphyRoutes.primary

private val dockItems = listOf(
    Triple(DolphyRoutes.HOME, R.string.nav_home, Icons.Rounded.Bluetooth),
    Triple(DolphyRoutes.TOOLS, R.string.nav_tools, Icons.Rounded.Extension),
    Triple(DolphyRoutes.SETTINGS, R.string.nav_settings, Icons.Rounded.Settings),
)

class MainActivity : ComponentActivity() {

    private val viewModel: DolphyXViewModel by viewModels()
    private var widgetRoute by mutableStateOf<String?>(null)
    private var pendingPermissionAction: (() -> Unit)? = null

    private val nfcStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != NfcAdapter.ACTION_ADAPTER_STATE_CHANGED) return
            viewModel.nfcEngine.refreshAvailability()
            // Turning NFC on from quick settings while the app is visible must arm
            // reader mode without waiting for the next pause/resume cycle.
            if (viewModel.nfcEngine.isNfcEnabled()) {
                viewModel.nfcEngine.enableReaderMode(this@MainActivity)
            }
        }
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { _ ->
        viewModel.bleEngine.refreshBondedDevices()
        val action = pendingPermissionAction
        pendingPermissionAction = null
        // Only continue when the Bluetooth permissions actually landed; otherwise
        // the caller would run a scan that throws SecurityException again.
        if (missingBlePermissions().isEmpty()) action?.invoke()
    }

    override fun attachBaseContext(newBase: Context) {
        val lang = try {
            SecurePreferences(newBase).getLanguage()
        } catch (_: Exception) {
            "tr"
        }
        super.attachBaseContext(AppLocaleManager.wrapContext(newBase, lang))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Apply the stored scheme before the first frame so a light-theme user
        // never sees the dark cold-start window (and vice versa).
        val storedTheme = runCatching { SecurePreferences(applicationContext).getThemeMode() }
            .getOrDefault(SecurePreferences.THEME_SYSTEM)
        setTheme(
            when (storedTheme) {
                SecurePreferences.THEME_LIGHT -> R.style.Theme_DolphyX_Light
                SecurePreferences.THEME_DARK -> R.style.Theme_DolphyX_Dark
                else -> R.style.Theme_DolphyX
            },
        )
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val widgetExtra = intent?.getStringExtra(com.aegissoft.dolphyx.ui.widget.DolphyXQuickWidgetProvider.EXTRA_ROUTE)
        // A widget/third-party intent must not be able to push an unknown route into
        // the NavHost: the navigator throws IllegalArgumentException and the app dies.
        widgetRoute = widgetExtra?.takeIf { DolphyRoutes.isKnown(it) }
        handleNfcIntent(intent)

        setContent {
            val themeMode by viewModel.themeMode.collectAsState()
            val accent by viewModel.accent.collectAsState()
            val uiScale by viewModel.uiScale.collectAsState()
            val reduceMotion by viewModel.reduceMotion.collectAsState()
            val flipperFont by viewModel.flipperFont.collectAsState()
            val systemDark = isSystemInDarkTheme()
            val darkTheme = when (themeMode) {
                SecurePreferences.THEME_LIGHT -> false
                SecurePreferences.THEME_DARK -> true
                else -> systemDark
            }
            val accentEnum = when (accent) {
                SecurePreferences.ACCENT_ORANGE -> DolphyAccent.ORANGE
                SecurePreferences.ACCENT_RED -> DolphyAccent.RED
                SecurePreferences.ACCENT_GREEN -> DolphyAccent.GREEN
                SecurePreferences.ACCENT_PURPLE -> DolphyAccent.PURPLE
                SecurePreferences.ACCENT_CYAN -> DolphyAccent.CYAN
                SecurePreferences.ACCENT_DYNAMIC -> DolphyAccent.DYNAMIC
                else -> DolphyAccent.RAINBOW
            }
            DolphyXTheme(
                darkTheme = darkTheme,
                accent = accentEnum,
                uiScale = uiScale,
                reduceMotion = reduceMotion,
                flipperFont = flipperFont,
            ) {
                val view = LocalView.current
                val windowBackground = MaterialTheme.colorScheme.background
                SideEffect {
                    window.setBackgroundDrawable(ColorDrawable(windowBackground.toArgb()))
                    WindowCompat.getInsetsController(window, view).apply {
                        isAppearanceLightStatusBars = !darkTheme
                        isAppearanceLightNavigationBars = !darkTheme
                    }
                }
                DolphyXAppShell(
                    viewModel = viewModel,
                    onRequestPermissions = ::withHardwarePermissions,
                    onRecreateActivity = ::recreate,
                    initialRoute = widgetRoute,
                    onRouteConsumed = {
                        widgetRoute = null
                        intent?.removeExtra(com.aegissoft.dolphyx.ui.widget.DolphyXQuickWidgetProvider.EXTRA_ROUTE)
                    },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.nfcEngine.refreshAvailability()
        viewModel.nfcEngine.enableReaderMode(this)
        runCatching {
            ContextCompat.registerReceiver(
                this,
                nfcStateReceiver,
                IntentFilter(NfcAdapter.ACTION_ADAPTER_STATE_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        }
        viewModel.refreshNetwork()
    }

    override fun onPause() {
        runCatching { unregisterReceiver(nfcStateReceiver) }
        viewModel.nfcEngine.disableReaderMode(this)
        super.onPause()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.getStringExtra(com.aegissoft.dolphyx.ui.widget.DolphyXQuickWidgetProvider.EXTRA_ROUTE)
            ?.takeIf { DolphyRoutes.isKnown(it) }
            ?.let { widgetRoute = it }
        handleNfcIntent(intent)
    }

    private fun handleNfcIntent(intent: Intent?) {
        if (intent == null) return
        val tag = IntentCompat.getParcelableExtra(intent, NfcAdapter.EXTRA_TAG, Tag::class.java)
        if (tag != null) {
            viewModel.nfcEngine.parseTag(tag, intent)
        }
    }

    /**
     * Runs [action] once the Bluetooth permissions are held, requesting them first
     * when needed. The old flow fired the action immediately and the dialog arrived
     * afterwards, so the first tap did nothing after the user granted access.
     */
    private fun withHardwarePermissions(action: () -> Unit) {
        val missing = missingBlePermissions()
        if (missing.isEmpty()) {
            action()
            return
        }
        pendingPermissionAction = action
        val request = missing.toMutableList()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            request += Manifest.permission.POST_NOTIFICATIONS
        }
        permissionLauncher.launch(request.toTypedArray())
    }

    private fun missingBlePermissions(): List<String> {
        val required = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            listOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_ADVERTISE,
            )
        } else {
            listOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        return required.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
    }
}

@Composable
private fun DolphyXAppShell(
    viewModel: DolphyXViewModel,
    onRequestPermissions: (() -> Unit) -> Unit,
    onRecreateActivity: () -> Unit,
    initialRoute: String?,
    onRouteConsumed: () -> Unit,
) {
    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route ?: DolphyRoutes.HOME
    val fabVisible by viewModel.fabVisible.collectAsState()
    val fabAction by viewModel.fabAction.collectAsState()
    val reduceMotion by viewModel.reduceMotion.collectAsState()

    LaunchedEffect(initialRoute) {
        if (!initialRoute.isNullOrBlank()) {
            navController.navigate(initialRoute) { launchSingleTop = true }
            onRouteConsumed()
        }
    }

    val back: () -> Unit = { navController.popBackStack() }
    val primarySelection = when (currentRoute) {
        DolphyRoutes.HOME -> DolphyRoutes.HOME
        DolphyRoutes.SETTINGS -> DolphyRoutes.SETTINGS
        else -> DolphyRoutes.TOOLS
    }
    // Dock taps must always land on the tapped tab: pop everything above the
    // start destination first, then navigate without restoring a saved stack.
    val navigatePrimary: (String) -> Unit = { route ->
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) { saveState = false }
            launchSingleTop = true
            restoreState = false
        }
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding(),
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            DolphyFloatingDock(
                items = dockItems.map { (route, labelRes, icon) ->
                    DolphyDockItem(route = route, label = stringResource(labelRes), icon = icon)
                },
                selectedRoute = primarySelection,
                onSelect = navigatePrimary,
                fabIcon = if (fabAction == SecurePreferences.FAB_ACTION_SETTINGS) Icons.Rounded.Settings else Icons.Rounded.Extension,
                onFabClick = {
                    val target = if (fabAction == SecurePreferences.FAB_ACTION_SETTINGS) DolphyRoutes.SETTINGS else DolphyRoutes.TOOLS
                    navigatePrimary(target)
                },
                fabContentDescription = stringResource(
                    if (fabAction == SecurePreferences.FAB_ACTION_SETTINGS) R.string.nav_settings else R.string.nav_tools,
                ),
                showFab = fabVisible,
            )
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            NavHost(
                navController = navController,
                startDestination = DolphyRoutes.HOME,
                enterTransition = {
                    val tabSwitch = targetState.destination.route in primaryRoutes ||
                        initialState.destination.route in primaryRoutes
                    when {
                        reduceMotion -> EnterTransition.None
                        tabSwitch -> fadeIn(tween(260, easing = FastOutSlowInEasing)) +
                            scaleIn(tween(280, easing = FastOutSlowInEasing), initialScale = 0.94f)
                        else -> fadeIn(tween(240, easing = FastOutSlowInEasing)) +
                            slideInHorizontally(tween(300, easing = FastOutSlowInEasing)) { it / 8 }
                    }
                },
                exitTransition = {
                    val tabSwitch = targetState.destination.route in primaryRoutes ||
                        initialState.destination.route in primaryRoutes
                    when {
                        reduceMotion -> ExitTransition.None
                        tabSwitch -> fadeOut(tween(180, easing = FastOutSlowInEasing)) +
                            scaleOut(tween(200, easing = FastOutSlowInEasing), targetScale = 1.04f)
                        else -> fadeOut(tween(180, easing = FastOutSlowInEasing)) +
                            slideOutHorizontally(tween(260, easing = FastOutSlowInEasing)) { -it / 12 }
                    }
                },
                popEnterTransition = {
                    when {
                        reduceMotion -> EnterTransition.None
                        else -> fadeIn(tween(240, easing = FastOutSlowInEasing)) +
                            slideInHorizontally(tween(300, easing = FastOutSlowInEasing)) { -it / 8 }
                    }
                },
                popExitTransition = {
                    when {
                        reduceMotion -> ExitTransition.None
                        else -> fadeOut(tween(180, easing = FastOutSlowInEasing)) +
                            slideOutHorizontally(tween(260, easing = FastOutSlowInEasing)) { it / 12 }
                    }
                },
            ) {
                composable(DolphyRoutes.HOME) {
                    HomeScreen(
                        viewModel = viewModel,
                        onNavigate = { route -> navController.navigate(route) { launchSingleTop = true } },
                        onRequestPermissions = onRequestPermissions,
                    )
                }
                composable(DolphyRoutes.TOOLS) {
                    ToolsScreen(
                        viewModel = viewModel,
                        onNavigate = { route -> navController.navigate(route) { launchSingleTop = true } },
                    )
                }
                composable(DolphyRoutes.SETTINGS) {
                    SettingsScreen(
                        viewModel = viewModel,
                        onRecreateActivity = onRecreateActivity,
                        onOpenPlugins = {
                            navController.navigate(DolphyRoutes.PLUGINS) { launchSingleTop = true }
                        },
                    )
                }
                composable(DolphyRoutes.BLE) {
                    BleScreen(
                        viewModel = viewModel,
                        onRequestBlePermissions = onRequestPermissions,
                        onBack = back,
                    )
                }
                composable(DolphyRoutes.IR) {
                    IrRemoteScreen(viewModel = viewModel, onBack = back)
                }
                composable(DolphyRoutes.NFC) {
                    NfcScreen(viewModel = viewModel, onBack = back)
                }
                composable(DolphyRoutes.NETWORK) {
                    NetworkQrScreen(viewModel = viewModel, onBack = back)
                }
                composable(DolphyRoutes.PLUGINS) {
                    PluginsScreen(viewModel = viewModel, onBack = back)
                }
                composable(DolphyRoutes.HID) {
                    HidRemoteScreen(viewModel = viewModel, onBack = back)
                }
                composable(DolphyRoutes.LAN) {
                    LanScannerScreen(onBack = back)
                }
                composable(DolphyRoutes.PRINTER) {
                    PrinterScreen(onBack = back)
                }
                composable(DolphyRoutes.CAMERA) {
                    CameraScreen(
                        onBack = back,
                        onPlay = { url ->
                            com.aegissoft.dolphyx.engine.media.RtspUrl.encode(url)?.let { token ->
                                navController.navigate("${DolphyRoutes.PLAYER}/$token")
                            }
                        },
                    )
                }
                composable("${DolphyRoutes.PLAYER}/{token}") { entry ->
                    val token = entry.arguments?.getString("token").orEmpty()
                    PlayerScreen(token = token, onBack = back)
                }
                composable(DolphyRoutes.LED) {
                    LedScreen(onBack = back)
                }
                composable(DolphyRoutes.SCOOTER) {
                    ScooterScreen(onBack = back)
                }
                composable(DolphyRoutes.USB_IR) {
                    UsbIrScreen(onBack = back)
                }
                composable(DolphyRoutes.CAST) {
                    CastScreen(onBack = back)
                }
                composable(DolphyRoutes.CHAT) {
                    ChatScreen(onBack = back)
                }
            }
        }
    }
}
