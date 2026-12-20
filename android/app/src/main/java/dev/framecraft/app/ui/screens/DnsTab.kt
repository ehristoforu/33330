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
) {
    val ctx = LocalContext.current
    val cfg by vm.cfg.collectAsStateWithLifecycle()
    val core by vm.core.collectAsStateWithLifecycle()
    val router by vm.dnsRouter.collectAsStateWithLifecycle()
    val runtime by vm.dnsRuntime.collectAsStateWithLifecycle()
    val auto = cfg.settings.dnsAuto
    var tab by remember { mutableStateOf("connect") }
    var catalog by remember { mutableStateOf(DnsCatalog.load(ctx)) }
    var selectedProfileId by remember { mutableStateOf(DnsCatalog.selectedKeyId(ctx)) }
    var selectedResolverId by remember { mutableStateOf(DnsCatalog.selectedResolverId(ctx)) }
    var editResolver by remember { mutableStateOf<DnsResolverPreset?>(null) }
    var newResolver by remember { mutableStateOf(false) }

    val dnsProfiles = cfg.profiles.filter { it.compatibleWithMode("dns") }
    val selectedProfile = dnsProfiles.firstOrNull { it.id == selectedProfileId }
        ?: dnsProfiles.firstOrNull { it.id == cfg.activeId }
        ?: dnsProfiles.firstOrNull()
    val selectedResolver = catalog.resolvers.firstOrNull { it.id == selectedResolverId } ?: catalog.resolvers.firstOrNull()

    fun persist(next: DnsCatalogData) {
        catalog = next
        DnsCatalog.save(ctx, next)
    }

    fun chooseResolver(preset: DnsResolverPreset) {
        selectedResolverId = preset.id
        DnsCatalog.select(ctx, selectedProfile?.id.orEmpty(), preset.id)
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
            vm.notify("Выберите список DNS-резолверов")
            return
        }
        val prepared = profile.copy(dns = resolver.servers)
        DnsCatalog.select(ctx, profile.id, resolver.id)
        CoreController.log("[dns] профиль «${profile.name}» (${profile.protocol}), резолверов: ${resolver.servers.size}")
        vm.saveProfile(prepared)
        vm.setActive(prepared.id)
        vm.setNetMode("dns")
        onConnect()
    }

    val autoSubtitle = when {
        auto && cfg.autoDns.keys.isNotEmpty() -> {
            val skipped = if (cfg.autoDns.skippedLocked > 0) {
                if (SlipnetCrypto.isConfigured()) " · slipnet-enc: ${cfg.autoDns.skippedLocked}"
                else " · slipnet-enc пропущено: ${cfg.autoDns.skippedLocked}"
            } else ""
            "Авто · ${cfg.autoDns.keys.size} ключей$skipped"
        }
        auto -> "Авто · ключи загружаются при подключении"
        else -> selectedProfile?.let { profile ->
            "${profile.name.ifBlank { profile.protocol }} · ${selectedResolver?.name ?: "резолвер не выбран"}"
        } ?: "DNS-профиль не выбран"
    }
    val cooldown = rememberConnectCooldown()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        AppScreenHeader(
            title = "DNS",
            subtitle = when (tab) {
                "resolvers" -> "Списки DNS-резолверов"
                "subs" -> "Подписки DNS-профилей"
                "scan" -> "Проверка резолверов"
                else -> autoSubtitle
            },
        )
        SegmentedModeSwitch(
            options = listOf(
                SwitchOption("connect", "Туннель"),
                SwitchOption("resolvers", "Резолверы"),
                SwitchOption("subs", "Подписки"),
                SwitchOption("scan", "Сканер"),
            ),
            selected = tab,
            onSelect = { tab = it },
        )

        when (tab) {
            "resolvers" -> DnsResolverPanel(
                catalog = catalog,
                selectedResolverId = selectedResolver?.id.orEmpty(),
                selectedProfile = selectedProfile,
                onSelect = { preset -> chooseResolver(preset) },
                onAdd = { newResolver = true },
                onEdit = { editResolver = it },
                onDelete = { item ->
                    val next = catalog.copy(resolvers = catalog.resolvers.filterNot { it.id == item.id })
                    if (selectedResolver?.id == item.id) {
                        val fallback = next.resolvers.firstOrNull()
                        selectedResolverId = fallback?.id.orEmpty()
                        DnsCatalog.select(ctx, selectedProfile?.id.orEmpty(), fallback?.id.orEmpty())
                    }
                    persist(next)
                },
            )
            "subs" -> DnsSubscriptionsPanel(vm = vm)
            "scan" -> DnsScanPanel(
                vm = vm,
                cfg = cfg,
                catalog = catalog,
                selectedProfile = selectedProfile,
                selectedResolver = selectedResolver,
                onAddPreset = { preset ->
                    persist(catalog.copy(resolvers = catalog.resolvers + preset))
                    chooseResolver(preset)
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
                    onOpenResolvers = { tab = "resolvers" },
                )
            }
        }
    }

    val resolverDialog = editResolver
    if (newResolver || resolverDialog != null) {
        DnsResolverDialog(
            initial = resolverDialog,
            onDismiss = { newResolver = false; editResolver = null },
            onSave = { item ->
                val next = if (resolverDialog == null) catalog.resolvers + item
                else catalog.resolvers.map { if (it.id == item.id) item else it }
                persist(catalog.copy(resolvers = next))
                chooseResolver(item)
                newResolver = false
                editResolver = null
            },
        )
    }
}
