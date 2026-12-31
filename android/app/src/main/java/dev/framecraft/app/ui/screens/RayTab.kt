package dev.framecraft.app.ui.screens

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
    val modeLabel = if (manual) "Вручную" else XrayCatalog.label(s.xrayMode)
    val summary = "$modeLabel · ${RayConfig.protectionLabel(protection)}"

    LaunchedEffect(Unit) { vm.reloadRayLibrary() }
    LaunchedEffect(s.rayUserMode, s.xrayMode, s.rayBalancer, s.rayProtection, s.rayEngine) {
        vm.reloadRayLibrary()
    }

    fun refreshLists() {
        haptics.tick()
        vm.refreshRay(force = true) { ok ->
            scope.launch(Dispatchers.Main) {
                status = if (ok) "Ключи обновлены" else "Источники не отвечают"
                if (ok) haptics.confirm() else haptics.reject()
            }
        }
    }

    val heroSubtitle = when {
        running && balancer.total > 0 -> "$summary · узлы ${balancer.alive}/${balancer.total}"
        running -> "$summary · подбор ключей"
        refresh.busy -> "$summary · обновление"
        else -> summary
    }
    val errorLine = core.error.isNotBlank() && !running && status.isBlank()
    val autoSummary = "Стратегия: ${RayTuning.autoStrategyLabel(s.rayAutoStrategy)} · держать ${RayConfig.normalizeAutoExpected(s.rayAutoExpected)}"
    val engineSummary = "${RayConfig.engineLabel(s.rayEngine)} · mux ${RayTuning.muxLabel(s.rayMux)}"
    val filterCount = listOf(
        s.rayFilterInclude,
        s.rayFilterExclude,
        s.rayFilterProtocols,
        s.rayRouteRules,
    ).sumOf { value -> value.lines().count { it.isNotBlank() } }
    val filterSummary = if (filterCount == 0) "По умолчанию" else "Правил и фильтров: $filterCount"
    val subSummary = "HWID ${if (s.rayHwid) "вкл" else "выкл"} · свой UA ${if (s.rayUserAgent.isNotBlank()) "да" else "нет"}"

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
            secondaryLabel = if (refresh.busy) "Обновление…" else "Обновить",
            onSecondary = { refreshLists() },
            secondaryEnabled = !running && !refresh.busy,
            secondaryIcon = Icons.Filled.Refresh,
            primaryLabel = when {
                core.connected -> "Отключить"
                core.running -> "Отменить"
                cooldown > 0 -> "Подождите $cooldown с"
                else -> "Подключить Ray"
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
                title = "Балансер",
                summary = RayBalancerSummary(balancer),
                initiallyExpanded = true,
            ) {
                RayBalancerMembers(balancer)
            }
        }

        if (!manual && balancerMode == RayConfig.BALANCER_AUTO) {
            RayAccordionCard(title = "Автовыбор", summary = autoSummary) {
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

        RayAccordionCard(title = "Движок и транспорт", summary = engineSummary) {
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

        RayAccordionCard(title = "Фильтры и DNS", summary = filterSummary) {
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

        RayAccordionCard(title = "Подписки и HWID", summary = subSummary) {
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
