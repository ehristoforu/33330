package dev.framecraft.app.ui.screens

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
        status = "Ищу мосты…"
        haptics.tick()
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                TorBridges.fetchAuto(ctx, customRepos = s.torAutoRepos)
            }
            res.onSuccess {
                saveAuto(it)
                status = "Авто: ${it.bridges.size} мостов (${TorBridges.sourceLabel(it.source)})"
                haptics.confirm()
            }.onFailure {
                status = "Авто не вышло: ${it.message}"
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
            status = "На странице не нашлось известных мостов"
            return@rememberLauncherForActivityResult
        }
        saveAuto(TorBridges.AutoFetch(lines, "webview"))
        status = "Через браузер: сохранено ${lines.size} мостов"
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
            sec < 3600 -> "${sec / 60} мин назад"
            sec < 86_400 -> "${sec / 3600} ч назад"
            else -> "${sec / 86_400} дн назад"
        }
    } else {
        "ещё не получали"
    }
    val bridgeProfiles = cfg.profiles.filter { it.compatibleWithMode("tor") && it.torBridgeGroup.isNotBlank() }
    val bridgeGroups = bridgeProfiles.groupBy { it.torBridgeGroup }.toSortedMap()
    val activeGroup = cfg.profiles.firstOrNull { it.id == cfg.activeId && it.compatibleWithMode("tor") && it.torBridgeGroup.isNotBlank() }?.torBridgeGroup.orEmpty()
    val colors = MaterialTheme.colorScheme
    val (stateLabel, stateTone) = connectionStatus(core)
    val running = core.running || core.connected
    val cooldown = rememberConnectCooldown()
    val transportSummary = when (transport) {
        TorTransport.AUTO -> if (auto.bridges.isEmpty()) "Авто · подбирает сам" else "Авто · ${auto.bridges.size} мостов"
        TorTransport.CUSTOM -> "Свои мосты · ${activeGroup.ifBlank { "группа не выбрана" }}"
        else -> "Транспорт ${TorTransport.label(transport)}"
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
            subtitle = "Транспорт ${TorTransport.label(transport)} · ${exitCountryLabel(s.torExit)}",
        )

        ConnectionHeroCard(
            title = "Tor",
            subtitle = "$transportSummary · выход ${exitCountryLabel(s.torExit)}",
            statusLabel = stateLabel,
            statusTone = stateTone,
            secondaryLabel = "Выход: ${exitCountryLabel(s.torExit)}",
            onSecondary = {
                haptics.tick()
                showExitPicker = true
            },
            primaryLabel = when {
                core.connected -> "Отключить"
                core.running -> "Отменить"
                cooldown > 0 -> "Подождите $cooldown с"
                else -> "Запустить"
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
            Text("Транспорт", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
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
                        "Авто-мосты",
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
                        "Мосты ещё не получены · загрузятся автоматически"
                    } else {
                        "${auto.bridges.size} мостов · ${TorBridges.sourceLabel(auto.source)} · $autoAge"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    AppPrimaryButton(
                        text = if (auto.bridges.isEmpty()) "Получить" else "Обновить",
                        onClick = { fetchAuto() },
                        enabled = !busy,
                        icon = Icons.Filled.Refresh,
                        modifier = Modifier.weight(1f),
                    )
                    AppSecondaryButton(
                        text = "Браузер",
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
                    "Свои репозитории",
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
                            Icon(Icons.Filled.Delete, contentDescription = "Удалить репозиторий", tint = colors.onSurfaceVariant)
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
                        label = { Text("Ссылка на репозиторий мостов") },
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
                                status = "Нужна ссылка http:// или https://"
                            }
                        },
                        enabled = repoInput.isNotBlank(),
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = "Добавить репозиторий", tint = colors.primary)
                    }
                }
            }
        }

        if (transport == TorTransport.CUSTOM) {
            AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Свои мосты", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                Text(
                    if (activeGroup.isNotBlank()) "Группа: $activeGroup" else "Группа не выбрана",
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
                    text = "Группы мостов",
                    onClick = onOpenGroups,
                    icon = Icons.Filled.FolderOpen,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Параметры Tor", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                    Text(
                        if (s.torMasking) "Padding, IAT-мусор и строгие порты" else "Выключена",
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
                    title = "Добавочный трафик",
                    subtitle = "Выравнивает размеры пакетов",
                    checked = s.torPadding,
                    onChange = { v -> vm.updateSettings { it.copy(torPadding = v) } },
                )
                TorSwitchRow(
                    title = "Экономить трафик",
                    subtitle = "Меньше служебных пакетов",
                    checked = s.torReducedPadding,
                    onChange = { v -> vm.updateSettings { it.copy(torReducedPadding = v) } },
                )
                TorSwitchRow(
                    title = "Только порты 80/443",
                    subtitle = "Разрешить только 80 и 443",
                    checked = s.torFirewallPorts,
                    onChange = { v -> vm.updateSettings { it.copy(torFirewallPorts = v) } },
                )
                TorSwitchRow(
                    title = "Случайные задержки",
                    subtitle = "Меняет интервалы обмена obfs4",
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
