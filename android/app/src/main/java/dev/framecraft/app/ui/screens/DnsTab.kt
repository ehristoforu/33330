package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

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
                if (SlipnetCrypto.isConfigured()) UiText.get(R.string.ui_slipnet_enc_ne_rasshifrovano, cache.skippedLocked)
                else UiText.get(R.string.ui_slipnet_enc_propuscheno_net_klyucha, cache.skippedLocked)
            } else ""
            CoreController.log(UiText.get(R.string.ui_dns_avto_rezhim_klyuchey, cache.keys.size, skipped))
            vm.setNetMode("dns")
            onConnect()
            return
        }
        val profile = selectedProfile
        val resolver = selectedResolver
        if (profile == null) {
            vm.notify(UiText.get(R.string.ui_dobavte_dns_klyuch_vo_vkladke_profili))
            return
        }
        if (resolver == null || resolver.servers.isEmpty()) {
            vm.notify(UiText.get(R.string.ui_vyberite_preset_rezolverov_v_profilyah))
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
        CoreController.log(UiText.get(R.string.ui_dns_profil_rezolverov, profile.name, profile.protocol, resolver.servers.size))
        vm.saveProfile(prepared)
        vm.setActive(prepared.id)
        vm.setNetMode("dns")
        onConnect()
    }

    val autoSubtitle = when {
        auto && cfg.autoDns.keys.isNotEmpty() -> {
            UiText.get(R.string.ui_avto_klyuchey, cfg.autoDns.keys.size)
        }
        auto -> UiText.get(R.string.ui_avto_klyuchi_zagruzhayutsya)
        else -> selectedProfile?.let { profile ->
            "${profile.name.ifBlank { profile.protocol }} · ${selectedResolver?.name ?: UiText.get(R.string.ui_rezolver_ne_vybran)}"
        } ?: UiText.get(R.string.ui_dns_profil_ne_vybran)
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
            subtitle = if (tab == "scan") UiText.get(R.string.ui_proverka_rezolverov) else autoSubtitle,
        )
        SegmentedModeSwitch(
            options = listOf(
                SwitchOption("connect", UiText.get(R.string.ui_soedinenie)),
                SwitchOption("scan", UiText.get(R.string.ui_skaner)),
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
                    coreTitle = UiText.get(R.string.ui_dns_soedinenie_6900bf),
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
                        CoreController.log(UiText.get(R.string.ui_speed_dns_soedinenie, mode))
                    },
                )
            }
        }
    }
}
