package dev.unitt.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.unitt.app.AppViewModel
import dev.unitt.app.ui.components.NetModeSwitch
import dev.unitt.app.ui.components.ProtocolChip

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
    val transport = dev.unitt.app.tor.TorBridges.effectiveTransport(s.torTransport, s.torBridges)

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
            listOf("custom" to "Свои мосты", "webtunnel" to "Webtunnel").forEach { (k, l) ->
                ProtocolChip(l, transport == k, modifier = Modifier.weight(1f)) { vm.setTorTransport(k) }
            }
            ProtocolChip("Direct", transport == "direct", modifier = Modifier.weight(1f)) { vm.setTorTransport("direct") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            listOf("snowflake" to "Snowflake", "snowflake-amp" to "Snowflake AMP", "obfs4" to "obfs4", "meek" to "Meek")
                .forEach { (k, l) ->
                    ProtocolChip(l, transport == k, modifier = Modifier.weight(1f)) { vm.setTorTransport(k) }
                }
        }

        if (transport == "webtunnel" || transport == "custom") {
            val ctx = androidx.compose.ui.platform.LocalContext.current
            val scope = rememberCoroutineScope()
            var status by remember { mutableStateOf("") }
            var manual by remember { mutableStateOf(false) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = {
                        status = "Получаю…"
                        scope.launch {
                            val res = withContext(Dispatchers.IO) {
                                dev.unitt.app.tor.TorBridges.fetchWebtunnel()
                            }
                            res.onSuccess {
                                vm.setTorBridges(it)
                                vm.setTorTransport("webtunnel")
                                status = "Мост получен и включён"
                            }.onFailure { status = "Не вышло: ${it.message}" }
                        }
                    },
                    modifier = Modifier.weight(1f),
                ) { Text("Получить webtunnel") }
                Button(
                    onClick = {
                        runCatching {
                            ctx.startActivity(
                                android.content.Intent(
                                    android.content.Intent.ACTION_VIEW,
                                    android.net.Uri.parse(dev.unitt.app.tor.TorBridges.PAGE),
                                ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        }
                        manual = true
                        status = "Скопируйте строку webtunnel на сайте и вставьте ниже"
                    },
                    modifier = Modifier.weight(1f),
                ) { Text("Открыть сайт") }
            }
            if (manual) {
                Button(
                    onClick = {
                        val line = dev.unitt.app.tor.TorBridges.firstWebtunnel(s.torBridges)
                        when {
                            line.isNotBlank() -> {
                                vm.setTorBridges(line)
                                vm.setTorTransport("webtunnel")
                                status = "Мост webtunnel включён"
                            }
                            s.torBridges.isBlank() -> status = "Поле пустое: вставьте строку webtunnel ниже"
                            else -> {
                                vm.setTorTransport("custom")
                                status = "webtunnel не найден, мосты взяты как свои"
                            }
                        }
                        manual = false
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Выполнил — взять мост из поля") }
            }
            if (status.isNotBlank()) {
                Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        if (transport == "custom" || transport == "webtunnel" || s.torBridges.isNotBlank()) {
            OutlinedTextField(
                s.torBridges,
                { vm.setTorBridges(it) },
                label = { Text("Мосты, по одному в строке") },
                minLines = 3,
                modifier = Modifier.fillMaxWidth(),
            )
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
            "Snowflake по умолчанию. Для obfs4/meek пустые мосты берутся из встроенного списка. UDP, кроме DNS, Tor не переносит.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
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
    else -> "Snowflake"
}
