package dev.framecraft.app.ui
import dev.framecraft.app.R

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.VpnKey
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.CrashGuard
import dev.framecraft.app.data.Profile
import dev.framecraft.app.ui.components.AppBackdrop
import dev.framecraft.app.ui.components.AppTopBar
import dev.framecraft.app.ui.components.NavItem
import dev.framecraft.app.ui.components.ProxyNavigationBar
import dev.framecraft.app.ui.components.TabTransition
import dev.framecraft.app.base.TgProxyBackground
import dev.framecraft.app.ui.screens.AddImportDialog
import dev.framecraft.app.ui.screens.BackgroundOnboardingDialog
import dev.framecraft.app.ui.screens.DiagnosticsDialog
import dev.framecraft.app.ui.screens.ExportProfileDialog
import dev.framecraft.app.ui.screens.ProfileEditorDialog
import dev.framecraft.app.ui.screens.SettingsDialog

private val allNavItems = listOf(
    NavItem(0, UiText.get(R.string.ui_soedinenie), Icons.Outlined.VpnKey),
    NavItem(2, UiText.get(R.string.ui_profili), Icons.Outlined.Folder),
    NavItem(3, UiText.get(R.string.ui_marshrutizatsiya), Icons.Outlined.FilterList),
    NavItem(4, UiText.get(R.string.ui_logi), Icons.Outlined.Terminal),
)

@Composable
fun FrameCraftApp(
    vm: AppViewModel,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onVkLogin: () -> Unit = {},
    onMaxLogin: () -> Unit = {},
) {
    val cfg by vm.cfg.collectAsStateWithLifecycle()
    val core by vm.core.collectAsStateWithLifecycle()
    val unreadErrors by vm.unreadErrors.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val snack = remember { SnackbarHostState() }
    val context = LocalContext.current
    val density = LocalDensity.current

    val netMode = cfg.settings.netMode
    val activeNavItems = remember(netMode) {
        allNavItems.filter { netMode != "base" || it.id != 2 }
    }

    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var profilesSection by rememberSaveable { mutableStateOf("keys") }
    var tgOpen by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = tgOpen) { tgOpen = false }
    LaunchedEffect(activeNavItems) {
        if (activeNavItems.none { it.id == selectedTab }) selectedTab = 0
    }

    var showImport by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showDiagnostics by remember { mutableStateOf(false) }
    var showOnboarding by remember { mutableStateOf(false) }
    var editProfile by remember { mutableStateOf<Profile?>(null) }
    var exportProfile by remember { mutableStateOf<Profile?>(null) }

    LaunchedEffect(message) {
        message?.let {
            snack.showSnackbar(it)
            vm.clearMessage()
        }
    }

    LaunchedEffect(Unit) {
        showOnboarding = TgProxyBackground.shouldShowOnboarding(
            onboardingCompleted = TgProxyBackground.isOnboardingCompleted(context),
            notificationsGranted = TgProxyBackground.isNotificationPermissionGranted(context),
            batteryUnrestricted = TgProxyBackground.isBatteryExempt(context),
            autostartConfirmed = TgProxyBackground.isAutostartConfirmed(context),
        )
        vm.removeBuiltinDnsProfiles()
        CrashGuard.takePending(context)?.let {
            snack.showSnackbar(UiText.get(R.string.ui_prilozhenie_vosstanovleno_posle_sboya, it))
        }
    }

    val crash by CrashGuard.notice.collectAsStateWithLifecycle()
    LaunchedEffect(crash) {
        crash?.let {
            snack.showSnackbar(UiText.get(R.string.ui_oshibka_ustranena, it.message))
            CrashGuard.dismiss()
        }
    }

    LaunchedEffect(selectedTab) {
        if (selectedTab == 4) vm.clearUnreadErrors()
    }

    LaunchedEffect(activeNavItems, selectedTab) {
        if (activeNavItems.none { it.id == selectedTab }) {
            selectedTab = activeNavItems.firstOrNull()?.id ?: 0
        }
    }

    val safeBottomInset = with(density) { WindowInsets.safeDrawing.getBottom(density).toDp() }
    val navOverlayReserve = safeBottomInset + 92.dp

    fun handleConnect() {
        if (cfg.settings.autoSwitchToLogs) {
            selectedTab = 4
        }
        onConnect()
    }

    Box(modifier = Modifier.fillMaxSize()) {
        AppBackdrop(modifier = Modifier.matchParentSize())

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal),
            containerColor = Color.Transparent,
            topBar = {
                AppTopBar(
                    title = if (tgOpen) UiText.get(R.string.ui_tg_servis) else if (selectedTab == 0) {
                        "FrameCraft"
                    } else {
                        activeNavItems.firstOrNull { it.id == selectedTab }?.label ?: "FrameCraft"
                    },
                    showMark = !tgOpen && selectedTab == 0,
                    onOpenSettings = { showSettings = true },
                )
            },
            snackbarHost = {
                SnackbarHost(
                    hostState = snack,
                    modifier = Modifier.padding(bottom = navOverlayReserve),
                )
            },
        ) { padding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .consumeWindowInsets(padding),
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    FrameCraftStatusHeader(
                        vm = vm,
                        cfg = cfg,
                        core = core,
                        netMode = netMode,
                        tgOpen = tgOpen,
                        onTgOpenChange = { tgOpen = it },
                        onSwitchToTab = { tab ->
                            tgOpen = false
                            selectedTab = tab
                        },
                    )
                    TabTransition(
                        target = if (tgOpen) -1 else selectedTab,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(bottom = if (tgOpen) safeBottomInset + 24.dp else navOverlayReserve),
                    ) { tab ->
                        FrameCraftTabContent(
                            tab = tab,
                            vm = vm,
                            netMode = netMode,
                            profilesSection = profilesSection,
                            onProfilesSectionChange = { profilesSection = it },
                            onConnect = ::handleConnect,
                            onDisconnect = onDisconnect,
                            onShowImport = { showImport = true },
                            onEditProfile = { editProfile = it },
                            onExportProfile = { exportProfile = it },
                            onSelectTab = { selectedTab = it },
                            onVkLogin = onVkLogin,
                            onMaxLogin = onMaxLogin,
                            onShowDiagnostics = { showDiagnostics = it },
                        )
                    }
                }

                if (!tgOpen) {
                    ProxyNavigationBar(
                        navItems = activeNavItems,
                        selectedTab = selectedTab,
                        dragTargetIndex = -1,
                        dragProgress = 0f,
                        unreadErrors = unreadErrors,
                        tunnelRunning = core.connected,
                        onTabSelected = { visualIdx ->
                            val tabId = activeNavItems.getOrNull(visualIdx)?.id ?: return@ProxyNavigationBar
                            if (selectedTab != tabId) {
                                selectedTab = tabId
                            }
                        },
                        modifier = Modifier.align(Alignment.BottomCenter),
                    )
                }
            }
        }
    }

    if (showImport) {
        AddImportDialog(vm = vm, onDismiss = { showImport = false })
    }
    if (showSettings) {
        SettingsDialog(
            vm = vm,
            onVkLogin = onVkLogin,
            onMaxLogin = onMaxLogin,
            onDismiss = { showSettings = false },
        )
    }
    if (showDiagnostics) {
        DiagnosticsDialog(vm = vm, onDismiss = { showDiagnostics = false })
    }
    if (showOnboarding) {
        BackgroundOnboardingDialog(onDismiss = { showOnboarding = false })
    }
    editProfile?.let { p ->
        ProfileEditorDialog(
            vm = vm,
            initial = p,
            onDismiss = { editProfile = null },
            onVkLogin = {
                vm.saveProfile(p); vm.setActive(p.id); onVkLogin(); editProfile = null
            },
            onMaxLogin = {
                vm.saveProfile(p); vm.setActive(p.id); onMaxLogin(); editProfile = null
            },
        )
    }
    exportProfile?.let { p ->
        ExportProfileDialog(vm = vm, profile = p, onDismiss = { exportProfile = null })
    }
}
