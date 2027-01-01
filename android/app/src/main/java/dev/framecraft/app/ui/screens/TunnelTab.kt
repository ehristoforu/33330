package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.carrier.NativeCarrierRegistry
import dev.framecraft.app.carrier.NativeSchema
import dev.framecraft.app.data.Profile
import dev.framecraft.app.data.compatibleWithMode
import dev.framecraft.app.ui.components.AppPrimaryButton
import dev.framecraft.app.ui.components.AppScreenHeader
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.components.ConnectionHeroCard
import dev.framecraft.app.ui.components.ProtocolChip
import dev.framecraft.app.ui.components.connectionStatus
import dev.framecraft.app.ui.components.rememberConnectCooldown
import kotlinx.coroutines.delay
import org.json.JSONObject
import kotlin.math.roundToInt

@Composable
fun TunnelTab(
    vm: AppViewModel,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onAddLink: () -> Unit,
    onEditProfile: (Profile) -> Unit,
    onOpenProfiles: () -> Unit,
    onVkLogin: () -> Unit,
    onMaxLogin: () -> Unit,
) {
    val cfg by vm.cfg.collectAsStateWithLifecycle()
    val core by vm.core.collectAsStateWithLifecycle()
    val vpnProfiles = cfg.profiles.filter { it.compatibleWithMode("tunnel") }
    val active = vpnProfiles.firstOrNull { it.id == cfg.activeId } ?: vpnProfiles.firstOrNull()
    val effective = active?.let { vm.effectiveProfile(it) }
    val nativeProtocol = active != null && NativeCarrierRegistry.isNativeProtocol(active.protocol)
    val nativeCfg = if (active != null && nativeProtocol) NativeSchema.initialConfig(active) else null
    val nativeTeams = nativeCfg?.let { NativeSchema.isTeams(it) } == true
    val effectiveActive = if (active != null) effective ?: active else null
    val vkAuthorized = cfg.settings.vkAccountToken.isNotBlank() ||
        effectiveActive?.vkAccessToken?.isNotBlank() == true ||
        nativeCfg?.optString("vk_access_token").orEmpty().isNotBlank()
    val maxAuthorized = cfg.settings.maxAccountToken.isNotBlank() ||
        effectiveActive?.maxToken?.isNotBlank() == true ||
        nativeCfg?.optString("max_token").orEmpty().isNotBlank()

    var profileMenu by remember { mutableStateOf(false) }
    var connectCancelArmed by remember { mutableStateOf(false) }

    val tunnelRunning = core.connected
    val tunnelConnecting = core.running && !core.connected
    val cooldown = rememberConnectCooldown()

    LaunchedEffect(tunnelConnecting, tunnelRunning) {
        connectCancelArmed = false
        if (tunnelConnecting) {
            delay(2500)
            if (vm.core.value.running && !vm.core.value.connected) {
                connectCancelArmed = true
            }
        }
    }

    val buttonColor by animateColorAsState(
        targetValue = when {
            tunnelRunning -> MaterialTheme.colorScheme.error
            tunnelConnecting && connectCancelArmed -> MaterialTheme.colorScheme.error
            else -> MaterialTheme.colorScheme.primary
        },
        animationSpec = tween(320),
        label = "connect_btn_color",
    )

    val secretsMissing = effectiveActive == null || if (nativeProtocol) {
        val protocol = NativeSchema.protocolKey(effectiveActive)
        val cfg = nativeCfg ?: JSONObject()
        when {
            protocol in setOf("openflux", "openfluxkey", "olcrtc", "s3bypass", "aivpn", "sstp") ->
                effectiveActive.carrierConfig.isBlank()
            NativeCarrierRegistry.isDnsProtocol(effectiveActive.protocol) ->
                effectiveActive.carrierConfig.isBlank()
            protocol in setOf("qwdtt", "csqtt", "wdttplus") -> {
                val hasToken = effectiveActive.vkAccessToken.isNotBlank() || cfg.optString("vk_access_token").isNotBlank()
                val hasHashes = NativeSchema.hashesFrom(cfg).isNotEmpty() || effectiveActive.invite.isNotBlank()
                effectiveActive.server.host.isBlank() || effectiveActive.server.password.isBlank() ||
                    (!nativeTeams && (if (protocol == "qwdtt") !hasToken else (!hasToken && !hasHashes)))
            }
            protocol == "mrtt" -> effectiveActive.server.host.isBlank() || effectiveActive.server.password.isBlank()
            protocol == "freeturn" -> {
                val direct = cfg.optString("provider", "vk") == "direct"
                val hasLinks = cfg.optString("links").ifBlank { effectiveActive.invite }.isNotBlank()
                effectiveActive.server.host.isBlank() ||
                    (!direct && !nativeTeams && !hasLinks)
            }
            protocol == "tots" -> {
                val config = cfg.optJSONObject("config")
                config == null ||
                    config.optString("peer").isBlank() ||
                    config.optInt("webrtc_port", 0) !in 1..65535 ||
                    config.optInt("turn_port", 0) !in 1..65535 ||
                    config.optString("password").length < 8 ||
                    runCatching { java.util.UUID.fromString(config.optString("device_id").trim()) }.isFailure ||
                    config.optJSONObject("provider_data")?.has(config.optString("provider", "vk").trim().lowercase()) != true
            }
            protocol == "jorey" -> {
                val config = cfg.optJSONObject("config")
                config == null ||
                    config.optString("wss").isBlank() ||
                    config.optString("https").isBlank() ||
                    config.optString("tlsName").isBlank() ||
                    config.optString("seed").isBlank() ||
                    !config.optString("caPem").contains("BEGIN CERTIFICATE") ||
                    !config.optString("psk").trim().matches(Regex("[0-9a-fA-F]{64}"))
            }
            else -> effectiveActive.server.host.isBlank() || effectiveActive.server.password.isBlank()
        }
    } else effectiveActive.server.host.isBlank() || effectiveActive.server.password.isBlank()

    val colors = MaterialTheme.colorScheme
    val (stateLabel, stateTone) = connectionStatus(core)
    val runningOrCancel = tunnelRunning || (tunnelConnecting && connectCancelArmed)
    val heroTitle = when {
        active == null -> "Turn"
        nativeProtocol -> nativeProtocolTitle(active.protocol)
        else -> "TURN · ${active.carrier.ifBlank { "turn" }}"
    }
    val heroSubtitle = when {
        active == null -> UiText.get(R.string.ui_importiruyte_ssylku_ili_sozdayte_profil)
        nativeProtocol -> {
            val summary = nativeProfileSummary(active).take(3).joinToString(" · ") { "${it.first}: ${it.second}" }
            summary.ifBlank { active.name.ifBlank { active.server.host.ifBlank { UiText.get(R.string.ui_bez_imeni) } } }
        }
        else -> "${active.server.host.ifBlank { UiText.get(R.string.ui_server_ne_zadan) }} · ${providerLabel(active.provider)}"
    }
    val headerSubtitle = when {
        active == null -> UiText.get(R.string.ui_net_aktivnogo_profilya)
        nativeProtocol -> "${nativeProtocolTitle(active.protocol)} · ${active.name.ifBlank { active.server.host.ifBlank { UiText.get(R.string.ui_bez_imeni) } }}"
        else -> "${active.name.ifBlank { active.server.host.ifBlank { UiText.get(R.string.ui_bez_imeni) } }} · ${active.carrier.ifBlank { "turn" }}"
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
            title = "Turn",
            subtitle = headerSubtitle,
        )

        ConnectionHeroCard(
            title = heroTitle,
            subtitle = heroSubtitle,
            statusLabel = stateLabel,
            statusTone = stateTone,
            secondaryLabel = if (active != null) UiText.get(R.string.ui_parametry) else UiText.get(R.string.ui_import),
            secondaryIcon = Icons.Filled.Key,
            secondaryToneError = active != null && secretsMissing,
            onSecondary = { if (active != null) onEditProfile(active) else onAddLink() },
            primaryLabel = when {
                tunnelConnecting && !connectCancelArmed -> UiText.get(R.string.ui_podklyuchenie)
                tunnelConnecting -> UiText.get(R.string.ui_otmena)
                tunnelRunning -> UiText.get(R.string.ui_ostanovit)
                cooldown > 0 -> UiText.get(R.string.ui_podozhdite_s, cooldown)
                else -> UiText.get(R.string.ui_zapustit)
            },
            primaryEnabled = (active != null && !secretsMissing && !tunnelConnecting && cooldown == 0) || runningOrCancel,
            primaryIcon = if (runningOrCancel) Icons.Filled.Stop else Icons.Filled.PowerSettingsNew,
            primaryContainerColor = buttonColor,
            primaryContentColor = if (runningOrCancel) colors.onError else colors.onPrimary,
            onPrimary = {
                when {
                    tunnelRunning || (tunnelConnecting && connectCancelArmed) -> onDisconnect()
                    tunnelConnecting -> Unit
                    else -> onConnect()
                }
            },
        ) {
            if (vpnProfiles.isNotEmpty() && active != null) {
                Box(modifier = Modifier.fillMaxWidth()) {
                    AppSecondaryButton(
                        text = UiText.get(R.string.ui_profil_2ff390, active.name.ifBlank { active.server.host.ifBlank { UiText.get(R.string.ui_bez_imeni) } }),
                        onClick = { profileMenu = true },
                        icon = Icons.Filled.PlayArrow,
                        height = 44.dp,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    DropdownMenu(expanded = profileMenu, onDismissRequest = { profileMenu = false }) {
                        vpnProfiles.forEach { p ->
                            val sel = p.id == active.id
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = p.name.ifBlank { p.server.host },
                                        fontWeight = if (sel) FontWeight.Medium else FontWeight.Normal,
                                        color = if (sel) colors.primary else colors.onSurface,
                                    )
                                },
                                onClick = {
                                    profileMenu = false
                                    vm.setActive(p.id)
                                },
                            )
                        }
                    }
                }
            }
        }

        ProbeCard(vm = vm)

        if (active != null && active.carrier == "turn" && cfg.settings.netMode != "tor" &&
            !NativeCarrierRegistry.isNativeProtocol(active.protocol)
        ) {
            var showProviders by remember { mutableStateOf(false) }
            var workers by remember(active.id) { mutableStateOf(active.workers.toFloat()) }
            AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        UiText.get(R.string.ui_parametry_turn),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f),
                    )
                    Box {
                        AppSecondaryButton(
                            text = providerLabel(active.provider),
                            onClick = { showProviders = true },
                            height = 44.dp,
                            modifier = Modifier.width(136.dp),
                        )
                        DropdownMenu(expanded = showProviders, onDismissRequest = { showProviders = false }) {
                            listOf("vk", "vk-teams").forEach { prov ->
                                DropdownMenuItem(
                                    text = { Text(providerLabel(prov)) },
                                    onClick = {
                                        showProviders = false
                                        if (prov != active.provider) {
                                            vm.saveProfile(
                                                active.copy(provider = prov, authMode = modeForProvider(prov)),
                                            )
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
                Text(UiText.get(R.string.ui_potoki_d828e6, workers.toInt()), style = MaterialTheme.typography.bodyMedium)
                Slider(
                    value = workers,
                    onValueChange = { workers = it },
                    valueRange = 1f..32f,
                    steps = 30,
                    onValueChangeFinished = {
                        val n = workers.toInt().coerceIn(1, 32)
                        if (n != active.workers) vm.saveProfile(active.copy(workers = n))
                    },
                )
            }
        }

        if (active != null && effectiveActive != null && nativeProtocol) {
            val protocol = NativeSchema.protocolKey(effectiveActive)
            val nativeConfig = nativeCfg ?: JSONObject()
            val provider = if (protocol == "mrtt") {
                nativeConfig.optString("provider", "vk").let { if (it == "max" || it == "teams") it else "vk" }
            } else {
                nativeConfig.optString("provider", "vk").let { if (protocol == "freeturn" && it == "direct") "direct" else "vk" }
            }
            fun saveNativeCfg(mutator: (JSONObject) -> Unit) {
                val copy = JSONObject(nativeConfig.toString())
                mutator(copy)
                val updated = NativeSchema.syncProfile(active, copy, active.name, active.mtu)
                vm.saveProfile(updated)
            }
            val workerValues = NativeSchema.workerValues(effectiveActive, nativeConfig)
            val showTeamsChoice = (protocol in setOf("qwdtt", "csqtt", "wdttplus") || (protocol == "freeturn" && provider != "direct"))
            AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    UiText.get(R.string.ui_parametry_c13d8e, nativeProtocolTitle(protocol)),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (showTeamsChoice || protocol == "mrtt") {
                    if (protocol == "mrtt") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            listOf("vk" to "VK", "max" to "MAX", "teams" to "VK Teams").forEach { (value, label) ->
                                ProtocolChip(
                                    label,
                                    selected = provider == value,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    if (provider != value) {
                                        saveNativeCfg {
                                            it.put("provider", value)
                                            it.put("prefer_teams", value == "teams")
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        Text(UiText.get(R.string.ui_vhod_4c3fdc), style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            ProtocolChip(
                                UiText.get(R.string.ui_akkaunt_vk),
                                selected = !nativeTeams,
                                modifier = Modifier.weight(1f),
                            ) {
                                if (nativeTeams) saveNativeCfg { it.put("prefer_teams", false) }
                            }
                            ProtocolChip(
                                "VK Teams",
                                selected = nativeTeams,
                                modifier = Modifier.weight(1f),
                            ) {
                                if (!nativeTeams) saveNativeCfg { it.put("prefer_teams", true) }
                            }
                        }
                    }
                }
                if (workerValues.isNotEmpty()) {
                    val initialIndex = NativeSchema.workerIndex(workerValues, nativeConfig.optInt("workers", active.workers))
                    var sliderIndex by remember(active.id, active.carrierConfig, active.workers, active.preferTeams, nativeConfig.toString()) {
                        mutableStateOf(initialIndex)
                    }
                    val safeIndex = sliderIndex.coerceIn(workerValues.indices)
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(UiText.get(R.string.ui_potoki_d828e6, workerValues[safeIndex]), style = MaterialTheme.typography.bodyMedium)
                        if (workerValues.size > 1) {
                            Slider(
                                value = safeIndex.toFloat(),
                                onValueChange = { raw -> sliderIndex = raw.roundToInt().coerceIn(workerValues.indices) },
                                valueRange = 0f..(workerValues.size - 1).toFloat(),
                                steps = (workerValues.size - 2).coerceAtLeast(0),
                                onValueChangeFinished = {
                                    val selected = workerValues[safeIndex]
                                    if (selected != nativeConfig.optInt("workers", active.workers)) {
                                        saveNativeCfg { it.put("workers", selected) }
                                    }
                                },
                            )
                        }
                    }
                }
                if (protocol in setOf("qwdtt", "csqtt", "wdttplus", "freeturn") && provider != "direct" && !nativeTeams) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        AppSecondaryButton(
                            text = if (vkAuthorized) UiText.get(R.string.ui_vk_obnovit) else UiText.get(R.string.ui_voyti_v_vk),
                            onClick = onVkLogin,
                            modifier = Modifier.weight(1f),
                        )
                        if (protocol != "qwdtt") {
                            AppSecondaryButton(
                                text = UiText.get(R.string.ui_sozdat_zvonok),
                                onClick = { vm.createVkCallForActive { } },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                } else if (protocol == "mrtt" && provider != "teams") {
                    AppSecondaryButton(
                        text = when {
                            provider == "max" -> if (maxAuthorized) UiText.get(R.string.ui_max_obnovit) else UiText.get(R.string.ui_voyti_v_max)
                            else -> if (vkAuthorized) UiText.get(R.string.ui_vk_obnovit) else UiText.get(R.string.ui_voyti_v_vk)
                        },
                        onClick = if (provider == "max") onMaxLogin else onVkLogin,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        if (active != null && NativeCarrierRegistry.isNativeProtocol(active.protocol)) {
            NativeDetailsCard(profile = active, onEdit = { onEditProfile(active) })
        }

        if (active != null && !NativeCarrierRegistry.isNativeProtocol(active.protocol) &&
            (active.provider == "vk" || active.provider == "max")
        ) {
            AppSectionCard(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    AppSecondaryButton(
                        text = if (active.provider == "vk") {
                            if (vkAuthorized) UiText.get(R.string.ui_vk_obnovit) else UiText.get(R.string.ui_voyti_v_vk)
                        } else {
                            if (maxAuthorized) UiText.get(R.string.ui_max_obnovit) else UiText.get(R.string.ui_voyti_v_max)
                        },
                        onClick = if (active.provider == "vk") onVkLogin else onMaxLogin,
                        modifier = Modifier.weight(1f),
                    )
                    if (active.provider == "vk") {
                        AppSecondaryButton(
                            text = UiText.get(R.string.ui_sozdat_zvonok),
                            onClick = { vm.createVkCallForActive { } },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}
