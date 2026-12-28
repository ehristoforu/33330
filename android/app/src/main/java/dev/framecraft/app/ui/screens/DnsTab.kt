package dev.framecraft.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.data.DnsCatalog
import dev.framecraft.app.data.DnsCatalogData
import dev.framecraft.app.data.DnsResolverPreset
import dev.framecraft.app.data.SlipnetCrypto
import dev.framecraft.app.data.compatibleWithMode
import dev.framecraft.app.dns.DnsRouter
import dev.framecraft.app.tunnel.CoreController
import dev.framecraft.app.ui.components.AppScreenHeader
import dev.framecraft.app.ui.components.SegmentedModeSwitch
import dev.framecraft.app.ui.components.SwitchOption
import dev.framecraft.app.ui.components.rememberConnectCooldown

@Composable
fun DnsTab(
    vm: AppViewModel,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onOpenProfiles: () -> Unit,
    onOpenResolvers: () -> Unit = onOpenProfiles,
) {
    val ctx = LocalContext.current
    val cfg by vm.cfg.collectAsStateWithLifecycle()
    val core by vm.core.collectAsStateWithLifecycle()
    val router by vm.dnsRouter.collectAsStateWithLifecycle()
    val runtime by vm.dnsRuntime.collectAsStateWithLifecycle()
    val auto = cfg.settings.dnsAuto
    var tab by remember { mutableStateOf("connect") }
    val dnsProfiles = cfg.profiles.filter { it.compatibleWithMode("dns") }
    var catalog by remember(cfg.profiles, cfg.activeId) { mutableStateOf(DnsCatalog.load(ctx)) }
    var selectedProfileId by remember(cfg.profiles, cfg.activeId) { mutableStateOf(DnsCatalog.selectedKeyId(ctx)) }
    val selectedProfile = dnsProfiles.firstOrNull { it.id == selectedProfileId }
        ?: dnsProfiles.firstOrNull { it.id == cfg.activeId }
        ?: dnsProfiles.firstOrNull()
    val selectedResolverId = DnsCatalog.selectedResolverId(ctx)
    val selectedResolver = catalog.resolvers.firstOrNull { it.id == selectedResolverId }
        ?: catalog.resolvers.firstOrNull()

    fun persist(next: DnsCatalogData) {
        catalog = next
        DnsCatalog.save(ctx, next)
    }

    fun connectDns() {
        if (auto) {
            val cache = cfg.autoDns
            val skipped = if (cache.skippedLocked > 0) {
                if (SlipnetCrypto.isConfigured()) " · slipnet-enc не расшифровано: ${cache.skippedLocked}"
                else " · slipnet-enc пропущено (нет ключа): ${cache.skippedLocked}"
            } else ""
            CoreController.log("[dns] авто-режим: ключей ${cache.keys.size}$skipped")
            vm.setNetMode("dns")
            onConnect()
            return
        }
        val profile = selectedProfile
        val resolver = selectedResolver
        if (profile == null) {
            vm.notify("Добавьте DNS-ключ во вкладке «Профили»")
            return
        }
        if (resolver == null || resolver.servers.isEmpty()) {
            vm.notify("Выберите пресет резолверов в профилях")
            return
        }
        val updatedCfg = runCatching {
            org.json.JSONObject(profile.carrierConfig).put(
                "resolvers",
                org.json.JSONArray(resolver.servers),
            ).toString()
        }.getOrDefault(profile.carrierConfig)
        val prepared = profile.copy(dns = resolver.servers, carrierConfig = updatedCfg)
        DnsCatalog.select(ctx, profile.id, resolver.id)
        CoreController.log("[dns] профиль «${profile.name}» (${profile.protocol}), резолверов: ${resolver.servers.size}")
        vm.saveProfile(prepared)
        vm.setActive(prepared.id)
        vm.setNetMode("dns")
        onConnect()
    }

    val autoSubtitle = when {
        auto && cfg.autoDns.keys.isNotEmpty() -> {
            "Авто · ${cfg.autoDns.keys.size} ключей"
        }
        auto -> "Авто · ключи загружаются"
        else -> selectedProfile?.let { profile ->
            "${profile.name.ifBlank { profile.protocol }} · ${selectedResolver?.name ?: "резолвер не выбран"}"
        } ?: "DNS-профиль не выбран"
    }
    val cooldown = rememberConnectCooldown()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        AppScreenHeader(
            showTitle = false,
            title = "DNS",
            subtitle = if (tab == "scan") "Проверка резолверов" else autoSubtitle,
        )
        SegmentedModeSwitch(
            options = listOf(
                SwitchOption("connect", "Туннель"),
                SwitchOption("scan", "Сканер"),
            ),
            selected = tab,
            onSelect = { tab = it },
        )

        when (tab) {
            "scan" -> DnsScanPanel(
                vm = vm,
                cfg = cfg,
                catalog = catalog,
                selectedProfile = selectedProfile,
                selectedResolver = selectedResolver,
                onAddPreset = { preset ->
                    persist(catalog.copy(resolvers = catalog.resolvers + preset))
                    DnsCatalog.upsertAndSelect(ctx, selectedProfile?.id.orEmpty(), preset.name, preset.servers)
                },
            )
            else -> {
                DnsHeroCard(
                    coreTitle = "DNS-туннель",
                    subtitle = autoSubtitle,
                    coreRunning = core.running,
                    coreConnected = core.connected,
                    coreError = core.error.isNotBlank() || router.phase == DnsRouter.Phase.FAILED,
                    routerMessage = if (router.phase == DnsRouter.Phase.FAILED && router.lastError.isNotBlank()) router.lastError else router.message,
                    routerError = router.phase == DnsRouter.Phase.FAILED,
                    runtime = runtime,
                    cooldown = cooldown,
                    profiles = if (auto) emptyList() else dnsProfiles,
                    selectedProfile = selectedProfile,
                    onSelectProfile = { profile ->
                        selectedProfileId = profile.id
                        vm.setActive(profile.id)
                        DnsCatalog.select(ctx, profile.id, selectedResolver?.id.orEmpty())
                    },
                    onOpenProfiles = onOpenProfiles,
                    onConnect = { connectDns() },
                    onDisconnect = onDisconnect,
                )
                DnsMainPanel(
                    vm = vm,
                    cfg = cfg,
                    router = router,
                    profiles = dnsProfiles,
                    selectedProfile = selectedProfile,
                    resolver = selectedResolver,
                    onSelectProfile = { profile ->
                        selectedProfileId = profile.id
                        DnsCatalog.select(ctx, profile.id, selectedResolver?.id.orEmpty())
                    },
                    onOpenProfiles = onOpenProfiles,
                    onOpenResolvers = onOpenResolvers,
                    speedMode = cfg.settings.dnsSpeedMode,
                    onSpeedMode = { mode ->
                        vm.updateSettings { it.copy(dnsSpeedMode = mode) }
                        CoreController.log("[speed] DNS-туннель: $mode")
                    },
                )
            }
        }
    }
}
