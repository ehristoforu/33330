package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.app.Activity
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.framecraft.app.ui.components.AppSwitch
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.AuthActivity
import dev.framecraft.app.data.AutoBridgeCache
import dev.framecraft.app.data.compatibleWithMode
import dev.framecraft.app.tor.TorBridges
import dev.framecraft.app.tor.TorTransport
import dev.framecraft.app.ui.components.AppPrimaryButton
import dev.framecraft.app.ui.components.AppScreenHeader
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.components.ConnectionHeroCard
import dev.framecraft.app.ui.components.ProtocolChip
import dev.framecraft.app.ui.components.connectionStatus
import dev.framecraft.app.ui.components.rememberConnectCooldown
import dev.framecraft.app.ui.rememberHaptics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun TorTab(
    vm: AppViewModel,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onOpenGroups: () -> Unit,
) {
    val cfg by vm.cfg.collectAsStateWithLifecycle()
    val core by vm.core.collectAsStateWithLifecycle()
    val s = cfg.settings
    val transport = TorTransport.normalize(s.torTransport, cfg.profiles.any { it.torBridgeGroup.isNotBlank() })
    val haptics = rememberHaptics(s.hapticsEnabled)

    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var showExitPicker by remember { mutableStateOf(false) }
    var repoInput by remember { mutableStateOf("") }

    fun saveAuto(fetched: TorBridges.AutoFetch) {
        vm.saveAutoBridges(
            AutoBridgeCache(
                bridges = fetched.bridges,
                fetchedAtMs = System.currentTimeMillis(),
                source = fetched.source,
                lastTestedAtMs = System.currentTimeMillis(),
                lastAliveCount = fetched.bridges.size,
            ),
        )
        vm.setTorTransport("auto")
    }

    fun fetchAuto() {
        busy = true
        status = UiText.get(R.string.ui_ischu_mosty)
        haptics.tick()
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                TorBridges.fetchAuto(ctx, customRepos = s.torAutoRepos)
            }
            res.onSuccess {
                saveAuto(it)
                status = UiText.get(R.string.ui_avto_mostov, it.bridges.size, TorBridges.sourceLabel(it.source))
                haptics.confirm()
            }.onFailure {
                status = UiText.get(R.string.ui_avto_ne_vyshlo, it.message)
                haptics.reject()
            }
            busy = false
        }
    }

    val browser = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val text = if (res.resultCode == Activity.RESULT_OK) {
            res.data?.getStringExtra("bridges").orEmpty()
        } else {
            ""
        }
        val lines = TorBridges.bridgeLines(text)
        if (lines.isEmpty()) {
            status = UiText.get(R.string.ui_na_stranitse_ne_nashlos_izvestnyh_mostov)
            return@rememberLauncherForActivityResult
        }
        saveAuto(TorBridges.AutoFetch(lines, "webview"))
        status = UiText.get(R.string.ui_cherez_brauzer_sohraneno_mostov, lines.size)
        haptics.confirm()
    }

    fun choose(t: TorTransport) {
        haptics.tick()
        vm.setTorTransport(t.id)
    }

    val auto = cfg.autoBridges
    val autoAge = if (auto.fetchedAtMs > 0) {
        val sec = (System.currentTimeMillis() - auto.fetchedAtMs) / 1000
        when {
            sec < 3600 -> UiText.get(R.string.ui_min_nazad, sec / 60)
            sec < 86_400 -> UiText.get(R.string.ui_ch_nazad, sec / 3600)
            else -> UiText.get(R.string.ui_dn_nazad, sec / 86_400)
        }
    } else {
        UiText.get(R.string.ui_esche_ne_poluchali)
    }
    val bridgeProfiles = cfg.profiles.filter { it.compatibleWithMode("tor") && it.torBridgeGroup.isNotBlank() }
    val bridgeGroups = bridgeProfiles.groupBy { it.torBridgeGroup }.toSortedMap()
    val activeGroup = cfg.profiles.firstOrNull { it.id == cfg.activeId && it.compatibleWithMode("tor") && it.torBridgeGroup.isNotBlank() }?.torBridgeGroup.orEmpty()
    val colors = MaterialTheme.colorScheme
    val (stateLabel, stateTone) = connectionStatus(core)
    val running = core.running || core.connected
    val cooldown = rememberConnectCooldown()
    val transportSummary = when (transport) {
        TorTransport.AUTO -> if (auto.bridges.isEmpty()) UiText.get(R.string.ui_avto_podbiraet_sam) else UiText.get(R.string.ui_avto_mostov_b6ad06, auto.bridges.size)
        TorTransport.CUSTOM -> UiText.get(R.string.ui_svoi_mosty, activeGroup.ifBlank { UiText.get(R.string.ui_gruppa_ne_vybrana) })
        else -> UiText.get(R.string.ui_transport_d0ba8a, TorTransport.label(transport))
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        AppScreenHeader(
            showTitle = false,
            title = "Tor",
            subtitle = UiText.get(R.string.ui_transport_ef1dd3, TorTransport.label(transport), exitCountryLabel(s.torExit)),
        )

        ConnectionHeroCard(
            title = "Tor",
            subtitle = UiText.get(R.string.ui_vyhod_1fadb0, transportSummary, exitCountryLabel(s.torExit)),
            statusLabel = stateLabel,
            statusTone = stateTone,
            secondaryLabel = UiText.get(R.string.ui_vyhod_14207b, exitCountryLabel(s.torExit)),
            onSecondary = {
                haptics.tick()
                showExitPicker = true
            },
            primaryLabel = when {
                core.connected -> UiText.get(R.string.ui_otklyuchit)
                core.running -> UiText.get(R.string.ui_otmenit)
                cooldown > 0 -> UiText.get(R.string.ui_podozhdite_s, cooldown)
                else -> UiText.get(R.string.ui_zapustit)
            },
            primaryEnabled = running || cooldown == 0,
            primaryIcon = if (running) Icons.Filled.Stop else Icons.Filled.PowerSettingsNew,
            primaryContainerColor = if (running) colors.error else colors.primary,
            primaryContentColor = if (running) colors.onError else colors.onPrimary,
            onPrimary = {
                haptics.confirm()
                if (running) onDisconnect() else onConnect()
            },
        )

        ProbeCard(vm = vm)

        AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(UiText.get(R.string.ui_transport), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                listOf(TorTransport.AUTO, TorTransport.CUSTOM).forEach { t ->
                    ProtocolChip(
                        TorTransport.label(t),
                        transport == t,
                        modifier = Modifier.weight(1f),
                    ) { choose(t) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                listOf(TorTransport.SNOWFLAKE_AMP, TorTransport.SNOWFLAKE, TorTransport.OBFS4, TorTransport.MEEK)
                    .forEach { t ->
                        ProtocolChip(
                            TorTransport.label(t),
                            transport == t,
                            modifier = Modifier.weight(1f),
                        ) { choose(t) }
                    }
            }
            Row(modifier = Modifier.fillMaxWidth()) {
                ProtocolChip("Direct", transport == TorTransport.DIRECT, modifier = Modifier.weight(1f)) {
                    choose(TorTransport.DIRECT)
                }
            }
        }

        if (transport == TorTransport.AUTO) {
            AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        UiText.get(R.string.ui_avto_mosty),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        "$autoAge",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                    )
                }
                Text(
                    if (auto.bridges.isEmpty()) {
                        UiText.get(R.string.ui_mosty_esche_ne_polucheny_zagruzyatsya_avtomatich)
                    } else {
                        UiText.get(R.string.ui_mostov, auto.bridges.size, TorBridges.sourceLabel(auto.source), autoAge)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    AppPrimaryButton(
                        text = if (auto.bridges.isEmpty()) UiText.get(R.string.ui_poluchit) else UiText.get(R.string.ui_obnovit),
                        onClick = { fetchAuto() },
                        enabled = !busy,
                        icon = Icons.Filled.Refresh,
                        modifier = Modifier.weight(1f),
                    )
                    AppSecondaryButton(
                        text = UiText.get(R.string.ui_brauzer),
                        onClick = {
                            haptics.tick()
                            val intent = Intent(ctx, AuthActivity::class.java).putExtra("mode", "bridges")
                            runCatching { browser.launch(intent) }
                        },
                        enabled = !busy,
                        icon = Icons.Filled.Search,
                        modifier = Modifier.weight(1f),
                    )
                }
                if (status.isNotBlank()) {
                    Text(status, style = MaterialTheme.typography.labelSmall, color = colors.primary)
                }
                Text(
                    UiText.get(R.string.ui_svoi_repozitorii),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                s.torAutoRepos.forEach { repo ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            repo,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                            maxLines = 2,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = {
                            haptics.tick()
                            vm.updateSettings { st -> st.copy(torAutoRepos = st.torAutoRepos.filterNot { it == repo }) }
                        }) {
                            Icon(Icons.Filled.Delete, contentDescription = UiText.get(R.string.ui_udalit_repozitoriy), tint = colors.onSurfaceVariant)
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = repoInput,
                        onValueChange = { repoInput = it.trim() },
                        label = { Text(UiText.get(R.string.ui_ssylka_na_repozitoriy_mostov)) },
                        placeholder = { Text("https://…") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(
                        onClick = {
                            val url = repoInput.trim()
                            if ((url.startsWith("http://") || url.startsWith("https://")) && url.length <= 512) {
                                haptics.confirm()
                                vm.updateSettings { st ->
                                    st.copy(torAutoRepos = (st.torAutoRepos + url).distinct())
                                }
                                repoInput = ""
                            } else {
                                haptics.reject()
                                status = UiText.get(R.string.ui_nuzhna_ssylka_http_ili_https)
                            }
                        },
                        enabled = repoInput.isNotBlank(),
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = UiText.get(R.string.ui_dobavit_repozitoriy), tint = colors.primary)
                    }
                }
            }
        }

        if (transport == TorTransport.CUSTOM) {
            AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(UiText.get(R.string.ui_svoi_mosty_a3008c), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                Text(
                    if (activeGroup.isNotBlank()) UiText.get(R.string.ui_gruppa, activeGroup) else UiText.get(R.string.ui_gruppa_ne_vybrana_43c3ae),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
                bridgeGroups.forEach { (group, list) ->
                    ProtocolChip(
                        label = "$group · ${list.size}",
                        selected = group == activeGroup,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        haptics.tick()
                        list.firstOrNull()?.let { p -> vm.setActive(p.id) }
                        vm.setTorTransport("custom")
                    }
                }
                AppSecondaryButton(
                    text = UiText.get(R.string.ui_gruppy_mostov),
                    onClick = onOpenGroups,
                    icon = Icons.Filled.FolderOpen,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(UiText.get(R.string.ui_parametry_tor), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                    Text(
                        if (s.torMasking) UiText.get(R.string.ui_padding_iat_musor_i_strogie_porty) else UiText.get(R.string.ui_vyklyuchena),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
                AppSwitch(
                    checked = s.torMasking,
                    onCheckedChange = { v ->
                        haptics.tick()
                        vm.updateSettings { it.copy(torMasking = v) }
                    },
                )
            }
            if (s.torMasking) {
                TorSwitchRow(
                    title = UiText.get(R.string.ui_dobavochnyy_trafik),
                    subtitle = UiText.get(R.string.ui_vyravnivaet_razmery_paketov),
                    checked = s.torPadding,
                    onChange = { v -> vm.updateSettings { it.copy(torPadding = v) } },
                )
                TorSwitchRow(
                    title = UiText.get(R.string.ui_ekonomit_trafik),
                    subtitle = UiText.get(R.string.ui_menshe_sluzhebnyh_paketov),
                    checked = s.torReducedPadding,
                    onChange = { v -> vm.updateSettings { it.copy(torReducedPadding = v) } },
                )
                TorSwitchRow(
                    title = UiText.get(R.string.ui_tolko_porty_80_443),
                    subtitle = UiText.get(R.string.ui_razreshit_tolko_80_i_443),
                    checked = s.torFirewallPorts,
                    onChange = { v -> vm.updateSettings { it.copy(torFirewallPorts = v) } },
                )
                TorSwitchRow(
                    title = UiText.get(R.string.ui_sluchaynye_zaderzhki),
                    subtitle = UiText.get(R.string.ui_menyaet_intervaly_obmena_obfs4),
                    checked = s.torIatJunk,
                    onChange = { v -> vm.updateSettings { it.copy(torIatJunk = v) } },
                )
            }
        }
    }

    if (showExitPicker) {
        ExitCountryDialog(
            current = s.torExit,
            onDismiss = { showExitPicker = false },
            onPick = { vm.setTorExit(it) },
        )
    }
}

@Composable
private fun TorSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
        }
        AppSwitch(checked = checked, enabled = enabled, onCheckedChange = onChange)
    }
}
