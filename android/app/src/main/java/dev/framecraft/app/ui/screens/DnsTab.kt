package dev.framecraft.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.data.DnsCatalog
import dev.framecraft.app.data.DnsCatalogData
import dev.framecraft.app.data.DnsResolverPreset
import dev.framecraft.app.data.SlipnetCrypto
import dev.framecraft.app.data.compatibleWithMode
import dev.framecraft.app.tunnel.CoreController
import dev.framecraft.app.ui.components.AppScreenHeader
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.components.ConnectionHeroCard
import dev.framecraft.app.ui.components.HintText
import dev.framecraft.app.ui.components.ProtocolChip
import dev.framecraft.app.ui.components.connectionStatus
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
    val auto = cfg.settings.dnsAuto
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

    val colors = MaterialTheme.colorScheme
    val (stateLabel, stateTone) = connectionStatus(core)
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
            subtitle = "DNS-ключи и списки резолверов",
        )

        val autoSubtitle = when {
            auto && cfg.autoDns.keys.isNotEmpty() -> {
                val skipped = if (cfg.autoDns.skippedLocked > 0) {
                    if (SlipnetCrypto.isConfigured()) " · slipnet-enc: ${cfg.autoDns.skippedLocked}"
                    else " · slipnet-enc пропущено: ${cfg.autoDns.skippedLocked}"
                } else ""
                "Авто · ${cfg.autoDns.keys.size} ключей$skipped"
            }
            auto -> "Авто · ключи загрузятся при подключении"
            else -> selectedProfile?.let { profile ->
                "${profile.name.ifBlank { profile.protocol }} · ${selectedResolver?.name ?: "резолвер не выбран"}"
            } ?: "DNS-профиль не выбран"
        }
        ConnectionHeroCard(
            title = "DNS",
            subtitle = autoSubtitle,
            statusLabel = stateLabel,
            statusTone = stateTone,
            secondaryLabel = "Профили",
            secondaryIcon = Icons.Filled.FolderOpen,
            onSecondary = onOpenProfiles,
            primaryLabel = when {
                core.running -> "Отмена"
                cooldown > 0 -> "Подождите $cooldown с"
                else -> "Подключить"
            },
            primaryEnabled = core.running || cooldown == 0,
            primaryIcon = if (core.running) Icons.Filled.Stop else Icons.Filled.PowerSettingsNew,
            primaryContainerColor = if (core.running) colors.error else colors.primary,
            primaryContentColor = if (core.running) colors.onError else colors.onPrimary,
            onPrimary = { if (core.running) onDisconnect() else connectDns() },
        )

        ProbeCard(vm = vm)

        DnsAutoModeCard(auto = auto) { enabled ->
            vm.setDnsAuto(enabled)
        }

        if (auto) {
            DnsAutoCard(vm = vm, cfg = cfg, router = router)
        } else {
            AppSectionCard(
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    "DNS-профиль",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                if (dnsProfiles.isEmpty()) {
                    HintText("Импортируйте DNS-ключ во вкладке «Профили».")
                } else {
                    dnsProfiles.forEach { profile ->
                        val on = selectedProfile?.id == profile.id
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            ProtocolChip(
                                profile.name.ifBlank { profile.server.host },
                                on,
                                modifier = Modifier.fillMaxWidth(),
                            ) { selectedProfileId = profile.id }
                            Text(
                                "${profile.protocol} · ${profile.server.host}",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            AppSectionCard(
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "DNS-резолверы",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = { newResolver = true }) {
                        Icon(Icons.Filled.Add, contentDescription = "Добавить резолверы", tint = colors.primary)
                    }
                }
                catalog.resolvers.forEach { item ->
                    val on = selectedResolver?.id == item.id
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            ProtocolChip(item.name, on, modifier = Modifier.fillMaxWidth()) {
                                selectedResolverId = item.id
                                DnsCatalog.select(ctx, selectedProfile?.id.orEmpty(), item.id)
                            }
                            Text(
                                "${item.servers.size} серверов · ${item.servers.take(2).joinToString(", ")}",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        IconButton(onClick = { editResolver = item }) {
                            Icon(Icons.Filled.Edit, contentDescription = "Изменить")
                        }
                        IconButton(onClick = {
                            val next = catalog.copy(resolvers = catalog.resolvers.filterNot { it.id == item.id })
                            if (selectedResolverId == item.id) selectedResolverId = next.resolvers.firstOrNull()?.id.orEmpty()
                            persist(next)
                        }) {
                            Icon(Icons.Filled.Delete, contentDescription = "Удалить")
                        }
                    }
                }
            }
        }
    }

    val resolverDialog = editResolver
    if (newResolver || resolverDialog != null) {
        DnsResolverDialog(
            initial = resolverDialog,
            onDismiss = { newResolver = false; editResolver = null },
            onSave = { item ->
                val next = if (resolverDialog == null) catalog.resolvers + item else catalog.resolvers.map { if (it.id == item.id) item else it }
                persist(catalog.copy(resolvers = next))
                selectedResolverId = item.id
                newResolver = false
                editResolver = null
            },
        )
    }
}
