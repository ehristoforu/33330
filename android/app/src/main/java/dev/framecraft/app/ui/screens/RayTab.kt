package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.ui.components.AppScreenHeader
import dev.framecraft.app.ui.components.ConnectionHeroCard
import dev.framecraft.app.ui.components.connectionStatus
import dev.framecraft.app.ui.components.rememberConnectCooldown
import dev.framecraft.app.ui.rememberHaptics
import dev.framecraft.app.xray.RayConfig
import dev.framecraft.app.xray.RayMonitor
import dev.framecraft.app.xray.RayTuning
import dev.framecraft.app.xray.XrayCatalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@Composable
fun RayTab(
    vm: AppViewModel,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onOpenRouting: () -> Unit,
    onOpenProfiles: () -> Unit,
) {
    val cfg by vm.cfg.collectAsStateWithLifecycle()
    val core by vm.core.collectAsStateWithLifecycle()
    val refresh by vm.xrayRefresh.collectAsStateWithLifecycle()
    val library by vm.rayLibrary.collectAsStateWithLifecycle()
    val nodes by vm.rayNodes.collectAsStateWithLifecycle()
    val balancer by RayMonitor.state.collectAsStateWithLifecycle()
    val s = cfg.settings
    val haptics = rememberHaptics(s.hapticsEnabled)
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("") }
    val colors = MaterialTheme.colorScheme
    val (stateLabel, stateTone) = connectionStatus(core)
    val running = core.running || core.connected
    val cooldown = rememberConnectCooldown()
    val userMode = RayConfig.normalizeUserMode(s.rayUserMode)
    val manual = userMode == RayConfig.USER_MANUAL
    val balancerMode = RayConfig.normalizeBalancer(s.rayBalancer)
    val protection = RayConfig.normalizeProtection(s.rayProtection)
    val modeLabel = if (manual) UiText.get(R.string.ui_vruchnuyu) else XrayCatalog.label(s.xrayMode)
    val summary = "$modeLabel · ${RayConfig.protectionLabel(protection)}"

    LaunchedEffect(Unit) { vm.reloadRayLibrary() }
    LaunchedEffect(s.rayUserMode, s.xrayMode, s.rayBalancer, s.rayProtection, s.rayEngine) {
        vm.reloadRayLibrary()
    }

    fun refreshLists() {
        haptics.tick()
        vm.refreshRay(force = true) { ok ->
            scope.launch(Dispatchers.Main) {
                status = if (ok) UiText.get(R.string.ui_klyuchi_obnovleny) else UiText.get(R.string.ui_istochniki_ne_otvechayut)
                if (ok) haptics.confirm() else haptics.reject()
            }
        }
    }

    val heroSubtitle = when {
        running && balancer.total > 0 -> UiText.get(R.string.ui_uzly_702deb, summary, balancer.alive, balancer.total)
        running -> UiText.get(R.string.ui_podbor_klyuchey, summary)
        refresh.busy -> UiText.get(R.string.ui_obnovlenie_cc6e83, summary)
        else -> summary
    }
    val errorLine = core.error.isNotBlank() && !running && status.isBlank()
    val autoSummary = UiText.get(R.string.ui_strategiya_derzhat, RayTuning.autoStrategyLabel(s.rayAutoStrategy), RayConfig.normalizeAutoExpected(s.rayAutoExpected))
    val engineSummary = "${RayConfig.engineLabel(s.rayEngine)} · mux ${RayTuning.muxLabel(s.rayMux)}"
    val filterCount = listOf(
        s.rayFilterInclude,
        s.rayFilterExclude,
        s.rayFilterProtocols,
        s.rayRouteRules,
    ).sumOf { value -> value.lines().count { it.isNotBlank() } }
    val filterSummary = if (filterCount == 0) UiText.get(R.string.ui_po_umolchaniyu) else UiText.get(R.string.ui_pravil_i_filtrov, filterCount)
    val subSummary = UiText.get(R.string.ui_hwid_svoy_ua, if (s.rayHwid) UiText.get(R.string.ui_vkl) else UiText.get(R.string.ui_vykl), if (s.rayUserAgent.isNotBlank()) UiText.get(R.string.ui_da) else UiText.get(R.string.ui_net))

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        AppScreenHeader(title = "Ray", subtitle = summary, showTitle = false)

        ConnectionHeroCard(
            title = "Ray",
            subtitle = heroSubtitle,
            statusLabel = stateLabel,
            statusTone = stateTone,
            secondaryLabel = if (refresh.busy) UiText.get(R.string.ui_obnovlenie) else UiText.get(R.string.ui_obnovit),
            onSecondary = { refreshLists() },
            secondaryEnabled = !running && !refresh.busy,
            secondaryIcon = Icons.Filled.Refresh,
            primaryLabel = when {
                core.connected -> UiText.get(R.string.ui_otklyuchit)
                core.running -> UiText.get(R.string.ui_otmenit)
                cooldown > 0 -> UiText.get(R.string.ui_podozhdite_s, cooldown)
                else -> UiText.get(R.string.ui_podklyuchit_ray)
            },
            primaryEnabled = running || cooldown == 0,
            primaryIcon = if (running) Icons.Filled.Stop else Icons.Filled.PowerSettingsNew,
            primaryContainerColor = if (running) colors.error else colors.primary,
            primaryContentColor = if (running) colors.onError else colors.onPrimary,
            onPrimary = {
                haptics.confirm()
                if (running) onDisconnect() else onConnect()
            },
        ) {
            if (errorLine) {
                Text(
                    core.error.take(120),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.error,
                )
            }
        }

        RayControlCard(
            settings = s,
            enabled = !running,
            onUserMode = { mode -> haptics.tick(); status = ""; vm.setRayUserMode(mode) },
            onProtection = { value -> haptics.tick(); status = ""; vm.setRayProtection(value) },
            onWarpTransport = { transport -> haptics.tick(); status = ""; vm.setRayWarpTransport(transport) },
            onBalancer = { value -> haptics.tick(); status = ""; vm.setRayBalancer(value) },
            onCdnRotate = { enabledCdn -> haptics.tick(); vm.setRayCdnRotate(enabledCdn) },
        )

        if (!manual) {
            RayAutoCard(
                settings = s,
                enabled = !running,
                refresh = refresh,
                status = status,
                onMode = { mode -> haptics.tick(); status = ""; vm.setXrayMode(mode) },
                onAutoUpdate = { enabledAuto -> haptics.tick(); vm.setXrayAutoUpdate(enabledAuto) },
            )
        }

        RayLinksCard(
            subscriptions = library.subscriptions.size,
            keys = library.keys.size,
            nodes = nodes.size,
            onOpenProfiles = onOpenProfiles,
            onOpenRouting = onOpenRouting,
        )

        if (running) {
            RayAccordionCard(
                title = UiText.get(R.string.ui_balanser),
                summary = RayBalancerSummary(balancer),
                initiallyExpanded = true,
            ) {
                RayBalancerMembers(balancer)
            }
        }

        if (!manual && balancerMode == RayConfig.BALANCER_AUTO) {
            RayAccordionCard(title = UiText.get(R.string.ui_avtovybor), summary = autoSummary) {
                RayAutoTuningOptions(
                    settings = s,
                    enabled = !running,
                    onAutoStrategy = { haptics.tick(); vm.setRayAutoStrategy(it) },
                    onAutoTiers = { haptics.tick(); vm.setRayAutoTiers(it) },
                    onAutoBalance = { haptics.tick(); vm.setRayAutoBalance(it) },
                    onAutoBalanceMode = { haptics.tick(); vm.setRayAutoBalanceMode(it) },
                    onAutoMaxRtt = { haptics.tick(); vm.setRayAutoMaxRttMs(it) },
                    onConnectivityUrl = { haptics.tick(); vm.setRayAutoConnectivityUrl(it) },
                    onStallCheck = { haptics.tick(); vm.setRayAutoStallCheck(it) },
                    onAutoExpected = { haptics.tick(); vm.setRayAutoExpected(it) },
                    onAutoTolerance = { haptics.tick(); vm.setRayAutoTolerance(it) },
                    onAutoInterval = { haptics.tick(); vm.setRayAutoInterval(it) },
                )
            }
        }

        RayAccordionCard(title = UiText.get(R.string.ui_dvizhok_i_transport), summary = engineSummary) {
            RayEngineOptions(
                settings = s,
                enabled = !running,
                onEngine = { engine -> haptics.tick(); vm.setRayEngine(engine) },
                onSniff = { haptics.tick(); vm.setRaySniff(it) },
                onFakeDns = { haptics.tick(); vm.setRayFakeDns(it) },
                onMux = { haptics.tick(); vm.setRayMux(it) },
                onMuxCount = { haptics.tick(); vm.setRayMuxCount(it) },
                onKillSwitch = { haptics.tick(); vm.updateSettings { cur -> cur.copy(killSwitch = it) } },
            )
            RayTransportOptions(
                settings = s,
                enabled = !running,
                onTlsFragment = { haptics.tick(); vm.setRayTlsFragment(it) },
                onBlockQuic = { haptics.tick(); vm.setRayBlockQuic(it) },
            )
            if (protection == RayConfig.PROTECT_WARP) {
                RayWarpOptions(
                    settings = s,
                    enabled = !running,
                    onBackgroundScan = { haptics.tick(); vm.updateSettings { cur -> cur.copy(warpBackgroundScan = it) } },
                )
            }
        }

        RayAccordionCard(title = UiText.get(R.string.ui_filtry_i_dns), summary = filterSummary) {
            RayNetworkCard(
                settings = s,
                enabled = !running,
                onInclude = { haptics.tick(); vm.setRayFilterInclude(it) },
                onExclude = { haptics.tick(); vm.setRayFilterExclude(it) },
                onProtocols = { haptics.tick(); vm.setRayFilterProtocols(it) },
                onDropInsecure = { haptics.tick(); vm.setRayDropInsecure(it) },
                onRemoteDns = { haptics.tick(); vm.setRayRemoteDns(it) },
                onRouteRules = { haptics.tick(); vm.setRayRouteRules(it) },
            )
        }

        RayAccordionCard(title = UiText.get(R.string.ui_podpiski_i_hwid), summary = subSummary) {
            RaySubscriptionOptions(
                settings = s,
                enabled = !running,
                showCdnEdges = protection == RayConfig.PROTECT_CDN,
                onCdnEdges = { haptics.tick(); vm.setRayCdnEdges(it) },
                onUserAgent = { haptics.tick(); vm.setRayUserAgent(it) },
                onHwid = { haptics.tick(); vm.setRayHwid(it) },
                onHwidId = { haptics.tick(); vm.setRayHwidId(it) },
                onNewHwid = { haptics.tick(); vm.regenerateRayHwid() },
            )
        }

        ProbeCard(vm = vm)
    }
}
