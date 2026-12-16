package dev.framecraft.app.ui.screens

import android.app.Activity
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.data.compatibleWithMode
import dev.framecraft.app.AuthActivity
import dev.framecraft.app.data.AutoBridgeCache
import dev.framecraft.app.tor.TorBridges
import dev.framecraft.app.tor.TorTransport
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.components.HintText
import dev.framecraft.app.ui.components.LocalShowHints
import dev.framecraft.app.ui.components.ProtocolChip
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
    val hints = LocalShowHints.current

    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var showAutoSettings by remember { mutableStateOf(false) }
    var showExitPicker by remember { mutableStateOf(false) }
    var showMasking by remember { mutableStateOf(false) }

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
        val srcLabel = TorBridges.AUTO_SOURCES.firstOrNull { it.first == s.torAutoSource }?.second ?: "Moat"
        status = "Ищу мосты: $srcLabel…"
        haptics.tick()
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                TorBridges.fetchAuto(ctx, s.torAutoCount, s.torAutoTestBeforeUse, s.torAutoSource)
            }
            res.onSuccess {
                saveAuto(it)
                status = "Авто: ${it.bridges.size} мостов (${it.source})"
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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            "Tor",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
        )
        Text(
            "Транспорт",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground,
        )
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

        if (transport == TorTransport.AUTO) {
            AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Авто", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    if (auto.bridges.isEmpty()) {
                        "Мосты ещё не получены · источник: ${TorBridges.AUTO_SOURCES.firstOrNull { it.first == s.torAutoSource }?.second ?: "Moat"}"
                    } else {
                        val src = when (auto.source) {
                            TorBridges.SRC_IGARECK, TorBridges.SRC_SCRIPTZTEAM, TorBridges.SRC_REPO -> "РЕПО"
                            "webview" -> "браузер"
                            "page" -> "сайт"
                            else -> "Moat"
                        }
                        "${auto.bridges.size} мостов · $src · $autoAge"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = { fetchAuto() },
                        enabled = !busy,
                        modifier = Modifier.weight(1f).height(48.dp),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text(if (auto.bridges.isEmpty()) "Получить" else "Обновить", fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = {
                            haptics.tick()
                            val intent = Intent(ctx, AuthActivity::class.java).putExtra("mode", "bridges")
                            runCatching { browser.launch(intent) }
                        },
                        enabled = !busy,
                        modifier = Modifier.weight(1f).height(48.dp),
                        shape = RoundedCornerShape(12.dp),
                    ) { Text("Браузер", fontWeight = FontWeight.SemiBold) }
                }
                OutlinedButton(
                    onClick = { showAutoSettings = !showAutoSettings },
                    modifier = Modifier.fillMaxWidth().height(46.dp),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text(if (showAutoSettings) "Скрыть настройки" else "Настройки авто", fontWeight = FontWeight.SemiBold)
                }
                if (showAutoSettings) {
                    AutoSettings(vm)
                }
            }
        }

        if (transport == TorTransport.CUSTOM) {
            AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Свои мосты", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    if (activeGroup.isNotBlank()) "Группа: $activeGroup" else "Группа не выбрана",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (bridgeGroups.isEmpty()) {
                    HintText("Своих мостов нет. Добавьте группу во вкладке «Профили».")
                } else {
                    bridgeGroups.forEach { (group, list) ->
                        OutlinedButton(
                            onClick = {
                                haptics.tick()
                                list.firstOrNull()?.let { p -> vm.setActive(p.id) }
                                vm.setTorTransport("custom")
                            },
                            modifier = Modifier.fillMaxWidth().height(46.dp),
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Text((if (group == activeGroup) "✓ " else "") + "$group · ${list.size}", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
                OutlinedButton(
                    onClick = onOpenGroups,
                    modifier = Modifier.fillMaxWidth().height(46.dp),
                    shape = RoundedCornerShape(12.dp),
                ) { Text("Группы мостов", fontWeight = FontWeight.SemiBold) }
            }
        }

        if (transport.hasBuiltinBridges || transport == TorTransport.DIRECT) {
            HintText(
                when (transport) {
                    TorTransport.SNOWFLAKE -> "Встроенные snowflake-мосты, обновляются автоматически."
                    TorTransport.SNOWFLAKE_AMP -> "Snowflake через AMP-кэш и fronts www.google.com."
                    TorTransport.OBFS4 -> "Встроенные obfs4-мосты."
                    TorTransport.MEEK -> "Встроенный meek_lite-мост."
                    else -> "Direct: Tor подключается без мостов."
                },
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }

        if (status.isNotBlank()) {
            Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        OutlinedButton(
            onClick = { showExitPicker = true },
            modifier = Modifier.fillMaxWidth().height(48.dp),
            shape = RoundedCornerShape(12.dp),
        ) {
            Text(
                "Выходная страна: ${exitCountryLabel(s.torExit)}",
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
        }
        if (showExitPicker) {
            ExitCountryDialog(
                current = s.torExit,
                onDismiss = { showExitPicker = false },
                onPick = { vm.setTorExit(it) },
            )
        }

        ProbeCard(vm = vm)

        Button(
            onClick = {
                haptics.confirm()
                if (core.running || core.connected) onDisconnect() else onConnect()
            },
            modifier = Modifier.fillMaxWidth().height(54.dp),
            shape = RoundedCornerShape(16.dp),
        ) {
            Text(
                text = when {
                    core.connected -> "Отключить"
                    core.running -> "Отменить"
                    else -> "Подключить Tor"
                },
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
            )
        }

        AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showMasking = !showMasking },
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        (if (showMasking) "▾ " else "▸ ") + "Маскировка Tor",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        if (s.torMasking) "Padding, IAT-мусор и строгие порты" else "Выключена",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = s.torMasking,
                    onCheckedChange = { v ->
                        haptics.tick()
                        vm.updateSettings { it.copy(torMasking = v) }
                    },
                )
            }
            if (showMasking) {
                HintText("Padding добавляет случайный трафик против анализа; IAT обфусцирует тайминги obfs4.")
                TorSwitchRow(
                    title = "Padding соединений",
                    subtitle = "ConnectionPadding 1",
                    checked = s.torPadding,
                    enabled = s.torMasking,
                    onChange = { v -> vm.updateSettings { it.copy(torPadding = v) } },
                )
                TorSwitchRow(
                    title = "Экономить padding",
                    subtitle = "ReducedConnectionPadding: меньше трафика",
                    checked = s.torReducedPadding,
                    enabled = s.torMasking,
                    onChange = { v -> vm.updateSettings { it.copy(torReducedPadding = v) } },
                )
                TorSwitchRow(
                    title = "Только порты 80/443",
                    subtitle = "FascistFirewall: строгие порты для сетей с блокировками",
                    checked = s.torFirewallPorts,
                    enabled = s.torMasking,
                    onChange = { v -> vm.updateSettings { it.copy(torFirewallPorts = v) } },
                )
                TorSwitchRow(
                    title = "obfs4 IAT-мусор",
                    subtitle = "iat-mode=2: случайные задержки и вставки",
                    checked = s.torIatJunk,
                    enabled = s.torMasking,
                    onChange = { v -> vm.updateSettings { it.copy(torIatJunk = v) } },
                )
            }
        }

        HintText("Авто берёт мосты у Moat или из РЕПО и оставляет только отвечающие.")
    }
}

@Composable
private fun AutoSettings(vm: AppViewModel) {
    val cfg by vm.cfg.collectAsStateWithLifecycle()
    val s = cfg.settings
    val haptics = rememberHaptics(s.hapticsEnabled)

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Источник мостов", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            TorBridges.AUTO_SOURCES.forEach { (id, label) ->
                ProtocolChip(label, s.torAutoSource == id, modifier = Modifier.weight(1f)) {
                    haptics.tick()
                    vm.setAutoSettings(source = id)
                }
            }
        }
        Text("Сколько брать", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            listOf(2, 4, 6, 8).forEach { n ->
                ProtocolChip("$n", s.torAutoCount == n, modifier = Modifier.weight(1f)) {
                    haptics.tick()
                    vm.setAutoSettings(count = n)
                }
            }
        }
        Text("Обновлять кэш", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            listOf(24 to "24 ч", 48 to "48 ч", 96 to "4 дн").forEach { (h, label) ->
                ProtocolChip(label, s.torAutoTtlHours == h, modifier = Modifier.weight(1f)) {
                    haptics.tick()
                    vm.setAutoSettings(ttlHours = h)
                }
            }
        }
        Text("Таймаут застоя", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            listOf(20, 30, 45).forEach { sec ->
                ProtocolChip("$sec с", s.torAutoStallSeconds == sec, modifier = Modifier.weight(1f)) {
                    haptics.tick()
                    vm.setAutoSettings(stallSeconds = sec)
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                Text("Проверять мосты перед сохранением", style = MaterialTheme.typography.bodyMedium)
                HintText("Только отвечающие попадут в авто-кэш")
            }
            Switch(checked = s.torAutoTestBeforeUse, onCheckedChange = { vm.setAutoSettings(testBeforeUse = it) })
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(
                onClick = {
                    haptics.reject()
                    vm.clearAutoBridges()
                },
                modifier = Modifier.weight(1f).height(46.dp),
                shape = RoundedCornerShape(12.dp),
            ) { Text("Сбросить кэш", fontWeight = FontWeight.SemiBold) }
            OutlinedButton(
                onClick = {
                    vm.setAutoSettings(explicitFailover = !s.torExplicitFailover)
                },
                modifier = Modifier.weight(1f).height(46.dp),
                shape = RoundedCornerShape(12.dp),
            ) { Text(if (s.torExplicitFailover) "Фейловер: вкл" else "Фейловер: выкл", fontWeight = FontWeight.SemiBold) }
        }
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
            HintText(subtitle, maxLines = 2)
        }
        Switch(checked = checked, enabled = enabled, onCheckedChange = onChange)
    }
}
