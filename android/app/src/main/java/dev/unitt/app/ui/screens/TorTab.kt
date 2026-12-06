package dev.unitt.app.ui.screens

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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.unitt.app.AppViewModel
import dev.unitt.app.AuthActivity
import dev.unitt.app.tor.TorBridges
import dev.unitt.app.ui.components.NetModeSwitch
import dev.unitt.app.ui.components.ProtocolChip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun TorTab(
    vm: AppViewModel,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
) {
    val cfg by vm.cfg.collectAsStateWithLifecycle()
    val core by vm.core.collectAsStateWithLifecycle()
    val progress by vm.torProgress.collectAsStateWithLifecycle()
    val s = cfg.settings
    val transport = dev.unitt.app.tor.TorTransport.normalize(s.torTransport, s.torBridges.isNotBlank()).id

    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var showInput by remember { mutableStateOf(false) }
    var input by remember { mutableStateOf("") }

    val browser = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val text = if (res.resultCode == Activity.RESULT_OK) {
            res.data?.getStringExtra("bridges").orEmpty()
        } else {
            ""
        }
        val lines = TorBridges.webtunnelLines(text).ifEmpty { text.lines().map { it.trim() }.filter { it.isNotBlank() } }
        input = lines.joinToString("\n")
        showInput = true
    }

    fun saveBridges(text: String, nextTransport: String) {
        val clean = text.lines().map { it.trim() }.filter { it.isNotBlank() && !it.startsWith("#") }
        if (clean.isEmpty()) {
            status = "Нет строк мостов"
            return
        }
        vm.setTorBridges(clean.joinToString("\n"))
        vm.setTorTransport(nextTransport)
        status = "Сохранено мостов: ${clean.size}"
    }

    fun checkBridges() {
        val lines = s.torBridges.lines().map { it.trim() }
            .filter { it.isNotBlank() && !it.startsWith("#") }
        if (lines.isEmpty()) {
            status = "Нет мостов для проверки"
            return
        }
        busy = true
        status = "Проверяю ${lines.size} мостов…"
        scope.launch {
            val pings = withContext(Dispatchers.IO) { TorBridges.test(lines) }
            val alive = pings.filter { it.ms != null }
            status = if (alive.isEmpty()) {
                "Ни один мост не отвечает (${pings.size})"
            } else {
                alive.joinToString(" · ") { "${it.detail} ${it.ms} мс" }
            }
            busy = false
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            "Tor",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground,
        )
        NetModeSwitch(s.netMode, enabled = !core.running) { vm.setNetMode(it) }

        Surface(shape = MaterialTheme.shapes.large) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    when {
                        core.connected -> "Подключено"
                        core.running -> "Подключение…"
                        core.error.isNotBlank() -> "Ошибка: ${core.error}"
                        else -> "Не подключено"
                    },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    "Транспорт: ${torTransportLabel(transport)} · выход: ${s.torExit.ifBlank { "мир (авто)" }}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (core.running && !core.connected && progress >= 0) {
                    androidx.compose.material3.LinearProgressIndicator(
                        progress = { progress / 100f },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                    )
                    Text(
                        "Bootstrap Tor: $progress%",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        Text(
            "Транспорт",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            listOf("auto" to "Авто", "custom" to "Свои мосты").forEach { (k, l) ->
                ProtocolChip(l, transport == k, modifier = Modifier.weight(1f)) { vm.setTorTransport(k) }
            }
            ProtocolChip("Direct", transport == "direct", modifier = Modifier.weight(1f)) { vm.setTorTransport("direct") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            listOf(
                "snowflake" to "Snowflake",
                "snowflake-amp" to "Snowflake AMP",
                "obfs4" to "obfs4",
                "meek" to "Meek",
            ).forEach { (k, l) ->
                ProtocolChip(l, transport == k, modifier = Modifier.weight(1f)) { vm.setTorTransport(k) }
            }
        }

        if (transport == "auto" || transport == "custom") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = {
                        busy = true
                        status = "Ищу мосты: Moat, затем сайт…"
                        scope.launch {
                            val res = withContext(Dispatchers.IO) {
                                TorBridges.fetchAuto(ctx, s.torAutoCount, s.torAutoTestBeforeUse)
                            }
                            res.onSuccess { it ->
                                vm.saveAutoBridges(
                                    dev.unitt.app.data.AutoBridgeCache(
                                        bridges = it.bridges,
                                        fetchedAtMs = System.currentTimeMillis(),
                                        source = it.source,
                                        lastAliveCount = it.bridges.size,
                                    ),
                                )
                                vm.setTorTransport("auto")
                                status = "Авто: получено и проверено ${it.bridges.size} мостов"
                            }.onFailure { status = "Авто не вышло: ${it.message}" }
                            busy = false
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                ) { Text("Получить авто") }
                Button(
                    onClick = {
                        val intent = Intent(ctx, AuthActivity::class.java).putExtra("mode", "bridges")
                        runCatching { browser.launch(intent) }
                    },
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                ) { Text("Получить самому") }
            }
        }

        if (transport == "auto" || transport == "custom" || s.torBridges.isNotBlank()) {
            OutlinedTextField(
                s.torBridges,
                { vm.setTorBridges(it) },
                label = { Text("Мосты, по одному в строке") },
                minLines = 3,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = { checkBridges() },
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                ) { Text("Проверить мосты") }
                Button(
                    onClick = {
                        scope.launch {
                            busy = true
                            val res = withContext(Dispatchers.IO) {
                                TorBridges.fetchAuto(ctx, s.torAutoCount, s.torAutoTestBeforeUse)
                            }
                            res.onSuccess { it ->
                                vm.saveAutoBridges(
                                    dev.unitt.app.data.AutoBridgeCache(
                                        bridges = it.bridges,
                                        fetchedAtMs = System.currentTimeMillis(),
                                        source = it.source,
                                        lastAliveCount = it.bridges.size,
                                    ),
                                )
                                vm.setTorTransport("auto")
                                status = "Авто: ${it.bridges.size} рабочих мостов"
                            }.onFailure { status = "Авто не вышло: ${it.message}" }
                            busy = false
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                ) { Text("Заменить на авто") }
            }
        }

        val imported = cfg.profiles.mapNotNull { p ->
            p.torBridges.trim().takeIf { it.isNotBlank() }?.let { p.name.ifBlank { p.server.host } to it }
        }
        if (transport == "custom" && imported.isNotEmpty()) {
            Text(
                "Мосты из профилей",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground,
            )
            imported.forEach { (name, bridges) ->
                Button(
                    onClick = { vm.setTorBridges(bridges); status = "Взяты мосты профиля «$name»" },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(name) }
            }
        }

        if (status.isNotBlank()) {
            Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        OutlinedTextField(
            s.torExit,
            { vm.setTorExit(it) },
            label = { Text("Выходная страна (пусто = мир/авто, напр. de)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        Button(
            onClick = { if (core.running || core.connected) onDisconnect() else onConnect() },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                when {
                    core.connected -> "Отключить"
                    core.running -> "Отменить"
                    else -> "Подключить Tor"
                },
            )
        }

        Text(
            "Авто берёт мосты у Moat, как Orbot, и оставляет только отвечающие. Snowflake без мостов — встроенный список. UDP, кроме DNS, Tor не переносит.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    if (showInput) {
        AlertDialog(
            onDismissRequest = { showInput = false },
            title = { Text("Мосты") },
            text = {
                OutlinedTextField(
                    input,
                    { input = it },
                    label = { Text("Вставьте строки мостов") },
                    minLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    saveBridges(input, "custom")
                    showInput = false
                }) { Text("Сохранить") }
            },
            dismissButton = {
                TextButton(onClick = { showInput = false }) { Text("Отмена") }
            },
        )
    }
}

private fun torTransportLabel(t: String): String = when (t) {
    "obfs4" -> "obfs4"
    "meek" -> "Meek"
    "direct" -> "Direct (без мостов)"
    "custom" -> "Свои мосты"
    "webtunnel" -> "Webtunnel"
    "snowflake-amp" -> "Snowflake AMP"
    "auto" -> "Авто"
    else -> "Snowflake"
}
