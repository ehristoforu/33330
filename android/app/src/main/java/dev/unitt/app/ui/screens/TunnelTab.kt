package dev.unitt.app.ui.screens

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
import androidx.compose.material.icons.rounded.NetworkCheck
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
import dev.unitt.app.AppViewModel
import dev.unitt.app.data.Profile
import dev.unitt.app.tunnel.CoreController
import dev.unitt.app.ui.components.AppSectionCard
import dev.unitt.app.ui.components.NetModeSwitch
import dev.unitt.app.ui.components.ProtocolChip
import dev.unitt.app.ui.components.SegmentedModeSwitch
import dev.unitt.app.ui.components.SwitchOption
import dev.unitt.app.ui.theme.UnittColors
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
    onOpenDiagnostics: () -> Unit,
    onOpenSettings: () -> Unit,
    onVkLogin: () -> Unit,
    onMaxLogin: () -> Unit,
) {
    val cfg by vm.cfg.collectAsStateWithLifecycle()
    val core by vm.core.collectAsStateWithLifecycle()
    val diag by vm.diag.collectAsStateWithLifecycle()
    val active = cfg.profiles.firstOrNull { it.id == cfg.activeId } ?: cfg.profiles.firstOrNull()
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

    val diagTint = when {
        diag.running -> MaterialTheme.colorScheme.primary
        diag.ok == false -> MaterialTheme.colorScheme.error
        diag.ok == true -> UnittColors.connected
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        NetModeSwitch(cfg.settings.netMode, enabled = !core.running) { vm.setNetMode(it) }
        // ═══ Top Header (qWDTT-style) ═══
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "UnifiedTT",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.primary,
                )
                if (core.connected) {
                    UptimeBadge(core.connectedSinceMs)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onOpenDiagnostics) {
                    Icon(Icons.Rounded.NetworkCheck, contentDescription = "Диагностика", tint = diagTint)
                }
                IconButton(onClick = onOpenSettings) {
                    Icon(Icons.Filled.Settings, contentDescription = "Настройки", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

        // ═══ Card 1: Profile + Quick Mode + Connect ═══
        AppSectionCard(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (cfg.profiles.isNotEmpty() && active != null) {
                Box(modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = { profileMenu = true },
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        shape = RoundedCornerShape(16.dp),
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
                        cfg.profiles.forEach { p ->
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
                                "Импортируйте ссылку unitt:// или создайте профиль",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }

            // ═══ Всё для подключения — на главной, без редактора профиля ═══
            if (active != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = active.server.host,
                        onValueChange = { vm.saveProfile(active.copy(server = active.server.copy(host = it.trim()))) },
                        label = { Text("Сервер") },
                        singleLine = true,
                        enabled = !core.running,
                        modifier = Modifier.weight(1.4f),
                    )
                    OutlinedTextField(
                        value = active.server.password,
                        onValueChange = { vm.saveProfile(active.copy(server = active.server.copy(password = it))) },
                        label = { Text("Пароль") },
                        singleLine = true,
                        enabled = !core.running,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            if (active != null) {
                // ═══ Ключ: аккаунт VK или VK Teams (гость) — как на главной qWDTT ═══
                if (active.provider == "vk" || active.provider == "vk-teams") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ProtocolChip("VK аккаунт", active.provider == "vk", modifier = Modifier.weight(1f)) {
                            if (!core.running) vm.saveProfile(active.copy(provider = "vk", authMode = "account"))
                        }
                        ProtocolChip("VK Teams", active.provider == "vk-teams", modifier = Modifier.weight(1f)) {
                            if (!core.running) vm.saveProfile(active.copy(provider = "vk-teams", authMode = "guest"))
                        }
                    }
                }
                // Ключ определяет доступные каналы: у TURN-кредов (VK Teams,
                // свой TURN) нет смысла показывать WebRTC/S3/room.
                val turnOnly = active.provider == "vk-teams" || active.provider == "manual"
                val quickCarriers = buildList {
                    add(SwitchOption("turn", "TURN"))
                    if (!turnOnly) {
                        add(SwitchOption("direct", "Direct"))
                        add(SwitchOption("webrtc", "WebRTC"))
                        val s3Ready = active.s3.endpoint.isNotBlank() && active.s3.bucket.isNotBlank()
                        if (active.carrier != "turn" && active.carrier != "direct" && active.carrier != "webrtc") {
                            add(SwitchOption(active.carrier, carrierLabel(active.carrier)))
                        } else if (s3Ready) {
                            add(SwitchOption("s3", "S3"))
                        }
                    }
                }
                SegmentedModeSwitch(
                    options = quickCarriers,
                    selected = active.carrier,
                    enabled = !core.running,
                    onSelect = { c ->
                        // WG совместим только с TURN/direct; для S3/WebRTC/Tor — raw.
                        val rawOnly = c != "turn" && c != "direct"
                        vm.saveProfile(active.copy(carrier = c, mode = if (rawOnly) "raw" else active.mode))
                    },
                )
                if (active.carrier == "turn" || active.carrier == "direct") {
                    Spacer(modifier = Modifier.height(4.dp))
                    SegmentedModeSwitch(
                        options = listOf(SwitchOption("raw", "Сырой IP"), SwitchOption("wg", "WireGuard")),
                        selected = active.mode.ifBlank { "raw" },
                        enabled = !core.running,
                        onSelect = { m -> vm.saveProfile(active.copy(mode = m)) },
                    )
                }
                // ═══ Крутилка мощности, как на главной qWDTT ═══
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Мощность",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        "${active.workers.coerceIn(1, 32)}",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Slider(
                    value = active.workers.coerceIn(1, 32).toFloat(),
                    onValueChange = { raw ->
                        val w = raw.roundToInt().coerceIn(1, 32)
                        if (w != active.workers) vm.saveProfile(active.copy(workers = w))
                    },
                    valueRange = 1f..32f,
                    steps = 30,
                    enabled = !core.running,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            val secretsMissing = active == null || active.server.host.isBlank() || active.server.password.isBlank()
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(
                    onClick = { if (active != null) onEditProfile(active) else onAddLink() },
                    modifier = Modifier.height(56.dp),
                    shape = RoundedCornerShape(18.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp),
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
                    enabled = (active != null && active.server.host.isNotBlank() && !tunnelConnecting) ||
                        tunnelRunning || (tunnelConnecting && connectCancelArmed),
                    modifier = Modifier.weight(1f).height(56.dp),
                    shape = RoundedCornerShape(18.dp),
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

            if (core.connected) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = UnittColors.connected.copy(alpha = 0.14f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "Подключено · IP ${core.ip} · DNS ${core.dns} · MTU ${core.mtu}",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = UnittColors.connected,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            } else if (core.error.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = core.error,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }
        }

        // ═══ Card 2: Provider / Auth Quick Controls ═══
        if (active != null && effective != null) {
            AppSectionCard(
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Провайдер и канал",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = "${providerLabel(active.provider)} · ${carrierLabel(active.carrier)} · ${active.server.host.ifBlank { "сервер не задан" }}:${CoreController.peerPort(active)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    OutlinedButton(
                        onClick = { onEditProfile(active) },
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text("Изменить", style = MaterialTheme.typography.labelMedium)
                    }
                }

                when (active.provider) {
                    "vk" -> {
                        val hasToken = effective.vkAccessToken.isNotBlank()
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (hasToken) UnittColors.connected.copy(alpha = 0.16f) else MaterialTheme.colorScheme.errorContainer,
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(
                                    text = if (hasToken) "VK аккаунт подключён" else "Нужен вход в VK",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (hasToken) UnittColors.connected else MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                )
                            }
                            OutlinedButton(onClick = onVkLogin, shape = RoundedCornerShape(12.dp)) {
                                Text(if (hasToken) "Перевойти" else "Войти в VK")
                            }
                        }
                        if (active.authMode == "hashes") {
                            Text(
                                "Выбран legacy-режим анонимных хэшей (отключён VK 02.12.2026).",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedTextField(
                                value = active.invite,
                                onValueChange = { vm.saveProfile(active.copy(invite = it)) },
                                label = { Text("Ссылка/хэш VK (необяз. — создастся сам)") },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.weight(1f),
                            )
                            Button(
                                enabled = hasToken && !creatingCall,
                                onClick = {
                                    creatingCall = true
                                    vm.createVkCallForActive { creatingCall = false }
                                },
                                shape = RoundedCornerShape(14.dp),
                            ) {
                                if (creatingCall) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                                } else {
                                    Icon(Icons.Filled.Add, contentDescription = "Создать звонок VK")
                                }
                            }
                        }
                    }
                    "vk-anon" -> {
                        Text(
                            "Анонимный режим VK отключён сервисом 02.12.2026. Переключите профиль на «VK (аккаунт)» или «OK (гость)».",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { vm.saveProfile(active.copy(provider = "vk", authMode = "account")) },
                                shape = RoundedCornerShape(12.dp),
                            ) { Text("На VK аккаунт") }
                            OutlinedButton(
                                onClick = { vm.saveProfile(active.copy(provider = "ok", authMode = "guest")) },
                                shape = RoundedCornerShape(12.dp),
                            ) { Text("На OK гость") }
                        }
                    }
                    "ok" -> {
                        OutlinedTextField(
                            value = active.invite,
                            onValueChange = { vm.saveProfile(active.copy(invite = it)) },
                            label = { Text("Ссылка OK / joincall (гость без аккаунта)") },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    "max" -> {
                        val hasToken = effective.maxToken.isNotBlank()
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (hasToken) UnittColors.connected.copy(alpha = 0.16f) else MaterialTheme.colorScheme.errorContainer,
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(
                                    text = if (hasToken) "MAX аккаунт подключён" else "Нужен вход в MAX",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (hasToken) UnittColors.connected else MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                )
                            }
                            OutlinedButton(onClick = onMaxLogin, shape = RoundedCornerShape(12.dp)) {
                                Text(if (hasToken) "Перевойти" else "Войти в MAX")
                            }
                        }
                        OutlinedTextField(
                            value = active.invite,
                            onValueChange = { vm.saveProfile(active.copy(invite = it)) },
                            label = { Text("MAX group ID") },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    "jitsi" -> {
                        OutlinedTextField(
                            value = active.jitsiRoom.ifBlank { active.invite },
                            onValueChange = { vm.saveProfile(active.copy(jitsiRoom = it, invite = it)) },
                            label = { Text("Jitsi host/room (например meet.jit.si/myroom)") },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    "manual" -> {
                        Text(
                            text = "Свой TURN: ${active.turnUrls.joinToString(", ").ifBlank { active.invite.ifBlank { "не задан" } }}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            // ═══ Card 3: Collapsible Fine-Tuning (qWDTT-style) ═══
            AppSectionCard(
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showAdvanced = !showAdvanced },
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text("Тонкие настройки", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Text(
                            if (active.carrier == "webrtc") "WebRTC DataChannel · MTU ${active.mtu}"
                            else "Транспорт ${active.transport.uppercase()} · ${active.obfs} · MTU ${active.mtu}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Icon(
                        imageVector = if (showAdvanced) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                        contentDescription = null,
                    )
                }

                AnimatedVisibility(
                    visible = showAdvanced,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut(),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (active.carrier == "turn" || active.carrier == "direct") {
                        Text("Транспорт до relay / сервера", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            listOf("udp" to "UDP", "tcp" to "TCP", "tls" to "TLS").forEach { (k, label) ->
                                ProtocolChip(
                                    label = label,
                                    selected = active.transport == k,
                                    enabled = !core.running,
                                    modifier = Modifier.weight(1f),
                                ) { vm.saveProfile(active.copy(transport = k)) }
                            }
                        }

                        Text("Обфускация", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            listOf("rtp-chacha" to "RTP / ChaCha20", "rtp-srtp" to "SRTP (AES-CTR)").forEach { (k, label) ->
                                ProtocolChip(
                                    label = label,
                                    selected = active.obfs == k,
                                    enabled = !core.running,
                                    modifier = Modifier.weight(1f),
                                ) { vm.saveProfile(active.copy(obfs = k)) }
                            }
                        }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedButton(
                                onClick = onAddLink,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f),
                            ) { Text("Импорт ссылки") }
                            OutlinedButton(
                                onClick = onOpenDiagnostics,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f),
                            ) { Text("Диагностика") }
                        }
                    }
                }
            }
        }
    }
}
