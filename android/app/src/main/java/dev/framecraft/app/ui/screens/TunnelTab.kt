package dev.framecraft.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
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
import org.json.JSONObject
import dev.framecraft.app.tunnel.CoreController
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.components.HintText
import dev.framecraft.app.ui.components.LocalShowHints
import dev.framecraft.app.ui.components.ProtocolChip
import dev.framecraft.app.ui.components.SegmentedModeSwitch
import dev.framecraft.app.ui.components.SwitchOption
import dev.framecraft.app.ui.theme.FrameCraftColors
import kotlinx.coroutines.delay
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
    val diag by vm.diag.collectAsStateWithLifecycle()
    val vpnProfiles = cfg.profiles.filter { it.compatibleWithMode("tunnel") }
    val active = vpnProfiles.firstOrNull { it.id == cfg.activeId } ?: vpnProfiles.firstOrNull()
    val hints = LocalShowHints.current
    val effective = active?.let { vm.effectiveProfile(it) }
    val nativeProtocol = active != null && NativeCarrierRegistry.isNativeProtocol(active.protocol)
    val nativeCfg = if (active != null && nativeProtocol) NativeSchema.initialConfig(active) else null
    val nativeTeams = nativeCfg?.let { NativeSchema.isTeams(it) } == true
    val effectiveActive = if (active != null) effective ?: active else null

    var profileMenu by remember { mutableStateOf(false) }
    var showAdvanced by remember { mutableStateOf(false) }
    var creatingCall by remember { mutableStateOf(false) }
    var connectCancelArmed by remember { mutableStateOf(false) }

    val tunnelRunning = core.connected
    val tunnelConnecting = core.running && !core.connected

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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        AppSectionCard(
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (vpnProfiles.isNotEmpty() && active != null) {
                Box(modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = { profileMenu = true },
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.18f),
                            contentColor = MaterialTheme.colorScheme.primary,
                        ),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
                    ) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Профиль: ${active.name.ifBlank { active.server.host.ifBlank { "Без имени" } }}",
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    DropdownMenu(expanded = profileMenu, onDismissRequest = { profileMenu = false }) {
                        vpnProfiles.forEach { p ->
                            val sel = p.id == active.id
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = p.name.ifBlank { p.server.host },
                                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal,
                                        color = if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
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
            } else {
                Surface(
                    onClick = onOpenProfiles,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.22f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(Icons.Filled.FolderOpen, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Нет профилей", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                            Text(
                                "Импортируйте ссылку fctt:// или создайте профиль",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }

            if (active != null) {
                Text(
                    text = buildString {
                        if (nativeProtocol) {
                            append(nativeProtocolTitle(active.protocol))
                            if (hints) {
                                val summary = nativeProfileSummary(active).take(3)
                                if (summary.isNotEmpty()) {
                                    append(" · ")
                                    append(summary.joinToString(" · ") { "${it.first}: ${it.second}" })
                                }
                            }
                        } else {
                            append(active.server.host.ifBlank { "сервер не задан" })
                            if (hints) {
                                append(" · ключ: ").append(if (active.invite.isBlank()) "нет" else "задан")
                                append(" · пароль: ").append(if (active.server.password.isBlank()) "нет" else "задан")
                            }
                        }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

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
                            (!nativeTeams && !hasToken && !hasHashes)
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
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(
                    onClick = { if (active != null) onEditProfile(active) else onAddLink() },
                    modifier = Modifier.height(52.dp),
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = if (secretsMissing) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surface,
                        contentColor = if (secretsMissing) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface,
                    ),
                    border = BorderStroke(
                        1.dp,
                        if (secretsMissing) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                    ),
                ) {
                    Icon(Icons.Filled.Key, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (active != null) "Параметры" else "Импорт", fontWeight = FontWeight.SemiBold)
                }

                Button(
                    onClick = {
                        when {
                            tunnelRunning || (tunnelConnecting && connectCancelArmed) -> onDisconnect()
                            tunnelConnecting -> { /* grace window */ }
                            else -> onConnect()
                        }
                    },
                    enabled = (active != null && !secretsMissing && !tunnelConnecting) ||
                        tunnelRunning || (tunnelConnecting && connectCancelArmed),
                    modifier = Modifier.weight(1f).height(52.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = buttonColor,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                ) {
                    Icon(
                        imageVector = if (tunnelRunning || (tunnelConnecting && connectCancelArmed)) {
                            Icons.Filled.Stop
                        } else {
                            Icons.Filled.PowerSettingsNew
                        },
                        contentDescription = null,
                        modifier = Modifier.size(22.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = when {
                            tunnelConnecting && !connectCancelArmed -> "Подключение…"
                            tunnelConnecting -> "Отмена"
                            tunnelRunning -> "Остановить"
                            else -> "Подключить"
                        },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                }
            }
        }

        if (active != null && active.carrier == "turn" && cfg.settings.netMode != "tor" &&
            !NativeCarrierRegistry.isNativeProtocol(active.protocol)
        ) {
            var showProviders by remember { mutableStateOf(false) }
            var workers by remember(active.id) { mutableStateOf(active.workers.toFloat()) }
            AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Параметры TURN",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    Box {
                        OutlinedButton(
                            onClick = { showProviders = true },
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Text(providerLabel(active.provider), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        DropdownMenu(showProviders, { showProviders = false }) {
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
                Text("Потоки: ${workers.toInt()}", style = MaterialTheme.typography.bodyMedium)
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
                HintText("Провайдер и потоки применяются при следующем подключении.", maxLines = 2)
            }
        }

        if (active != null && effectiveActive != null && nativeProtocol) {
            val protocol = NativeSchema.protocolKey(effectiveActive)
            val cfg = nativeCfg ?: JSONObject()
            val provider = if (protocol == "mrtt") {
                cfg.optString("provider", "vk").let { if (it == "max" || it == "teams") it else "vk" }
            } else {
                cfg.optString("provider", "vk").let { if (protocol == "freeturn" && it == "direct") "direct" else "vk" }
            }
            fun saveNativeCfg(mutator: (JSONObject) -> Unit) {
                val copy = JSONObject(cfg.toString())
                mutator(copy)
                val updated = NativeSchema.syncProfile(active, copy, active.name, active.mtu)
                vm.saveProfile(updated)
            }
            val workerValues = NativeSchema.workerValues(effectiveActive, cfg)
            val showTeamsChoice = (protocol in setOf("qwdtt", "csqtt", "wdttplus") || (protocol == "freeturn" && provider != "direct"))
            AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (showTeamsChoice || protocol == "mrtt") {
                    Text(
                        "Параметры ${nativeProtocolTitle(protocol)}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.fillMaxWidth(),
                    )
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
                        Text("Вход", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            ProtocolChip(
                                "Аккаунт VK",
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
                } else {
                    Text(
                        "Параметры ${nativeProtocolTitle(protocol)}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (workerValues.isNotEmpty()) {
                    val initialIndex = NativeSchema.workerIndex(workerValues, cfg.optInt("workers", active.workers))
                    var sliderIndex by remember(active.id, active.carrierConfig, active.workers, active.preferTeams, cfg.toString()) {
                        mutableStateOf(initialIndex)
                    }
                    val safeIndex = sliderIndex.coerceIn(workerValues.indices)
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("Потоки: ${workerValues[safeIndex]}", style = MaterialTheme.typography.bodyMedium)
                        if (workerValues.size > 1) {
                            Slider(
                                value = safeIndex.toFloat(),
                                onValueChange = { raw -> sliderIndex = raw.roundToInt().coerceIn(workerValues.indices) },
                                valueRange = 0f..(workerValues.size - 1).toFloat(),
                                steps = (workerValues.size - 2).coerceAtLeast(0),
                                onValueChangeFinished = {
                                    val selected = workerValues[safeIndex]
                                    if (selected != cfg.optInt("workers", active.workers)) {
                                        saveNativeCfg { it.put("workers", selected) }
                                    }
                                },
                            )
                        }
                    }
                }
                if (protocol in setOf("qwdtt", "csqtt", "wdttplus", "freeturn") && provider != "direct" && !nativeTeams) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = onVkLogin,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f).height(44.dp),
                        ) { Text("Войти в VK", fontWeight = FontWeight.SemiBold) }
                        OutlinedButton(
                            onClick = { vm.createVkCallForActive { } },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f).height(44.dp),
                        ) { Text("Создать звонок", fontWeight = FontWeight.SemiBold) }
                    }
                } else if (protocol == "mrtt" && provider != "teams") {
                    OutlinedButton(
                        onClick = if (provider == "max") onMaxLogin else onVkLogin,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().height(44.dp),
                    ) { Text(if (provider == "max") "Войти в MAX" else "Войти в VK", fontWeight = FontWeight.SemiBold) }
                }
                HintText("Параметры применяются при следующем подключении.", maxLines = 2)
            }
        }

        if (active != null && NativeCarrierRegistry.isNativeProtocol(active.protocol)) {
            NativeDetailsCard(profile = active, onEdit = { onEditProfile(active) })
        }

        ProbeCard(vm = vm)
        if (active != null && !NativeCarrierRegistry.isNativeProtocol(active.protocol) &&
            (active.provider == "vk" || active.provider == "max")
        ) {
            AppSectionCard(
                contentPadding = PaddingValues(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = if (active.provider == "vk") onVkLogin else onMaxLogin,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f).height(46.dp),
                    ) { Text(if (active.provider == "vk") "Войти в VK" else "Войти в MAX", fontWeight = FontWeight.SemiBold) }
                    if (active.provider == "vk") {
                        OutlinedButton(
                            onClick = { vm.createVkCallForActive { } },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f).height(46.dp),
                        ) { Text("Создать звонок", fontWeight = FontWeight.SemiBold) }
                    }
                }
            }
        }
    }
}
