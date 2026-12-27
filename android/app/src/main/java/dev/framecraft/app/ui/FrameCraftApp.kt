package dev.framecraft.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.outlined.Cloud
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.CrashGuard
import dev.framecraft.app.base.TgProxy
import dev.framecraft.app.data.Profile
import dev.framecraft.app.ui.components.AppBackdrop
import dev.framecraft.app.ui.components.AppTopBar
import dev.framecraft.app.ui.components.NavItem
import dev.framecraft.app.ui.components.ProxyNavigationBar
import dev.framecraft.app.ui.components.NetModeSwitch
import dev.framecraft.app.ui.components.StatusStrip
import dev.framecraft.app.ui.components.TabTransition
import dev.framecraft.app.base.TgProxyBackground
import dev.framecraft.app.ui.screens.AddImportDialog
import dev.framecraft.app.ui.screens.BackgroundOnboardingDialog
import dev.framecraft.app.ui.screens.BaseTab
import dev.framecraft.app.ui.screens.DiagnosticsDialog
import dev.framecraft.app.ui.screens.DnsTab
import dev.framecraft.app.ui.screens.ExceptionsTab
import dev.framecraft.app.ui.screens.ExportProfileDialog
import dev.framecraft.app.ui.screens.LogsTab
import dev.framecraft.app.ui.screens.ProfileEditorDialog
import dev.framecraft.app.ui.rememberHaptics
import dev.framecraft.app.ui.screens.ProfilesTab
import dev.framecraft.app.ui.screens.ServersTab
import dev.framecraft.app.ui.screens.SettingsDialog
import dev.framecraft.app.ui.screens.TgProxyTab
import dev.framecraft.app.ui.screens.TorTab
import dev.framecraft.app.ui.screens.TunnelTab
import kotlin.math.abs

private val allNavItems = listOf(
    NavItem(0, "Соединение", Icons.Outlined.VpnKey),
    NavItem(1, "Серверы", Icons.Outlined.Cloud),
    NavItem(2, "Профили", Icons.Outlined.Folder),
    NavItem(3, "Маршрутизация", Icons.Outlined.FilterList),
    NavItem(4, "Логи", Icons.Outlined.Terminal),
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
    val torRouter by vm.torRouter.collectAsStateWithLifecycle()
    val torProgress by vm.torProgress.collectAsStateWithLifecycle()
    val telemetry by vm.telemetry.collectAsStateWithLifecycle()
    val probe by vm.probes.collectAsStateWithLifecycle()
    val unreadErrors by vm.unreadErrors.collectAsStateWithLifecycle()
    val tgStatus by TgProxy.status.collectAsStateWithLifecycle()
    val tgRemoteState by vm.tgRemoteState.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val snack = remember { SnackbarHostState() }
    val context = LocalContext.current
    val density = LocalDensity.current
    val haptics = rememberHaptics(cfg.settings.hapticsEnabled)

    val isAdmin = cfg.settings.interfaceRole != "user"
    val isBase = cfg.settings.netMode == "base"
    val isDns = cfg.settings.netMode == "dns"
    val netMode = cfg.settings.netMode
    val activeNavItems = remember(isAdmin, netMode) {
        val modeHidden = when (netMode) {
            "base" -> setOf(1, 2)
            "tor", "dns" -> setOf(1)
            else -> emptySet()
        }
        allNavItems.filter { (isAdmin || it.id != 1) && it.id !in modeHidden }
    }

    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var profilesSection by rememberSaveable { mutableStateOf("keys") }
    var tgOpen by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = tgOpen) { tgOpen = false }
    LaunchedEffect(activeNavItems) {
        if (activeNavItems.none { it.id == selectedTab }) selectedTab = 0
    }
    var dragTargetIndex by remember { mutableIntStateOf(-1) }
    var dragProgress by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    val settledDrag by animateFloatAsState(
        targetValue = if (dragging) dragOffset else 0f,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = 420f),
        label = "tab_drag_offset",
    )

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
            snack.showSnackbar("Приложение восстановлено после сбоя: $it")
        }
    }

    val crash by CrashGuard.notice.collectAsStateWithLifecycle()
    LaunchedEffect(crash) {
        crash?.let {
            snack.showSnackbar("Ошибка устранена: ${it.message}")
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
    val navOverlayReserve = safeBottomInset + 96.dp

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
                    title = if (tgOpen) "TG-прокси" else {
                        activeNavItems.firstOrNull { it.id == selectedTab }?.label ?: "Соединение"
                    },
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
                    .consumeWindowInsets(padding)
                    .then(
                        if (tgOpen) Modifier else Modifier.pointerInput(selectedTab, activeNavItems) {
                            var totalDrag = 0f
                            detectHorizontalDragGestures(
                                onDragStart = {
                                    totalDrag = 0f
                                    dragTargetIndex = -1
                                    dragProgress = 0f
                                    dragging = true
                                    dragOffset = 0f
                                },
                                onDragCancel = {
                                    dragTargetIndex = -1
                                    dragProgress = 0f
                                    dragging = false
                                    dragOffset = 0f
                                },
                                onDragEnd = {
                                    if (dragTargetIndex in activeNavItems.indices && dragProgress >= 0.45f) {
                                        selectedTab = activeNavItems[dragTargetIndex].id
                                    }
                                    dragTargetIndex = -1
                                    dragProgress = 0f
                                    dragging = false
                                    dragOffset = 0f
                                },
                            ) { change, dragAmount ->
                                change.consume()
                                totalDrag += dragAmount
                                dragOffset = totalDrag
                                if (abs(totalDrag) < 16f) {
                                    dragTargetIndex = -1
                                    dragProgress = 0f
                                    return@detectHorizontalDragGestures
                                }
                                val currentIdx = activeNavItems.indexOfFirst { it.id == selectedTab }
                                val candidate = if (totalDrag < 0f) currentIdx + 1 else currentIdx - 1
                                if (candidate !in activeNavItems.indices) {
                                    dragTargetIndex = -1
                                    dragProgress = 0f
                                    return@detectHorizontalDragGestures
                                }
                                dragTargetIndex = candidate
                                dragProgress = (abs(totalDrag) / 180f).coerceIn(0f, 1f)
                            }
                        },
                    ),
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    if (!tgOpen && selectedTab == 0) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp)
                                .padding(bottom = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            NetModeSwitch(
                                mode = netMode,
                                enabled = !(core.running || core.connected),
                                tgOpen = tgOpen,
                                tgRunning = cfg.settings.tgProxyEnabled && (tgStatus.running || TgProxy.running),
                                tgBusy = tgRemoteState.busy,
                                onChange = { mode ->
                                    if (mode != cfg.settings.netMode) {
                                        haptics.tick()
                                        vm.setNetMode(mode)
                                    }
                                    if (tgOpen) {
                                        tgOpen = false
                                        selectedTab = 0
                                    }
                                },
                                onTgClick = {
                                    haptics.tick()
                                    tgOpen = !tgOpen
                                },
                            )
                            StatusStrip(
                                core = core,
                                netMode = netMode,
                                baseMode = cfg.settings.baseMode,
                                tor = torRouter,
                                torProgress = torProgress,
                                speedBps = telemetry.downBps.toFloat(),
                                upSpeedBps = telemetry.upBps.toFloat(),
                                probe = probe,
                                onOpenLogs = {
                                    tgOpen = false
                                    selectedTab = 4
                                },
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                    ) {
                TabTransition(
                    target = if (tgOpen) -1 else selectedTab,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val active = dragTargetIndex >= 0
                            val limit = size.width * 0.2f
                            translationX = (settledDrag * 0.28f * (if (active) 1f else 0.3f)).coerceIn(-limit, limit)
                            val scale = 1f - 0.035f * dragProgress
                            scaleX = scale
                            scaleY = scale
                        }
                        .padding(bottom = if (tgOpen) safeBottomInset + 24.dp else navOverlayReserve),
                ) { tab ->
                    androidx.compose.material3.Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = Color.Transparent,
                        contentColor = androidx.compose.material3.MaterialTheme.colorScheme.onBackground,
                    ) {
                    when (tab) {
                        -1 -> TgProxyTab(vm = vm)
                        0 -> if (isBase) {
                            BaseTab(
                                vm = vm,
                                onConnect = ::handleConnect,
                                onDisconnect = onDisconnect,
                            )
                        } else if (isDns) {
                            DnsTab(
                                vm = vm,
                                onConnect = ::handleConnect,
                                onDisconnect = onDisconnect,
                                onOpenProfiles = { profilesSection = "keys"; selectedTab = 2 },
                                onOpenResolvers = { profilesSection = "resolvers"; selectedTab = 2 },
                            )
                        } else if (cfg.settings.netMode == "tor") {
                            TorTab(
                                vm = vm,
                                onConnect = ::handleConnect,
                                onDisconnect = onDisconnect,
                                onOpenGroups = { selectedTab = 2 },
                            )
                        } else {
                            TunnelTab(
                                vm = vm,
                                onConnect = ::handleConnect,
                                onDisconnect = onDisconnect,
                                onAddLink = { showImport = true },
                                onEditProfile = { editProfile = it },
                                onOpenProfiles = { selectedTab = 2 },
                                onVkLogin = onVkLogin,
                                onMaxLogin = onMaxLogin,
                            )
                        }
                        1 -> ServersTab(vm = vm)
                        2 -> ProfilesTab(
                            vm = vm,
                            onAddLink = { showImport = true },
                            onCreateNew = { editProfile = Profile(name = "Новый профиль") },
                            onEdit = { editProfile = it },
                            onExport = { exportProfile = it },
                            onApplied = { selectedTab = 0 },
                            section = profilesSection,
                            onSectionChange = { profilesSection = it },
                        )
                        3 -> ExceptionsTab(vm = vm)
                        else -> LogsTab(vm = vm, onOpenDiagnostics = { showDiagnostics = true })
                    }
                    }
                }
                    }
                }

                if (!tgOpen) {
                    ProxyNavigationBar(
                        navItems = activeNavItems,
                        selectedTab = selectedTab,
                        dragTargetIndex = dragTargetIndex,
                        dragProgress = dragProgress,
                        unreadErrors = unreadErrors,
                        tunnelRunning = core.connected,
                        onTabSelected = { visualIdx ->
                            val tabId = activeNavItems.getOrNull(visualIdx)?.id ?: return@ProxyNavigationBar
                            if (selectedTab != tabId) {
                                haptics.tick()
                                selectedTab = tabId
                            }
                            dragTargetIndex = -1
                            dragProgress = 0f
                        },
                        modifier = Modifier.align(Alignment.BottomCenter),
                        onHaptic = { haptics.tick() },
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
