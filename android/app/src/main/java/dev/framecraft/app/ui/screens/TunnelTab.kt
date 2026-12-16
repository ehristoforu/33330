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
import dev.framecraft.app.data.Profile
import dev.framecraft.app.data.compatibleWithMode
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

            val nativeProtocol = active != null && NativeCarrierRegistry.isNativeProtocol(active.protocol)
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

            val secretsMissing = active == null || if (nativeProtocol) {
                when (active.protocol) {
                    "openflux", "openfluxkey", "olcrtc", "freeturn", "dnstt", "vaydns", "slipstream",
                        "masterdns", "cottendns", "soar", "s3bypass", "aivpn", "sstp" -> active.carrierConfig.isBlank()
                    else -> active.server.host.isBlank() || active.server.password.isBlank() ||
                        (active.protocol in setOf("csqtt", "qwdtt", "wdttplus") && active.invite.isBlank() && active.vkAccessToken.isBlank())
                }
            } else active.server.host.isBlank() || active.server.password.isBlank()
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
