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
                    "Транспорт: ${torTransportLabel(s.torTransport)} · выход: ${s.torExit.ifBlank { "мир (авто)" }}",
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
            listOf("snowflake" to "Snowflake", "obfs4" to "obfs4", "meek" to "Meek").forEach { (k, l) ->
                ProtocolChip(l, s.torTransport == k, modifier = Modifier.weight(1f)) { vm.setTorTransport(k) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            listOf("direct" to "Direct", "custom" to "Свои мосты").forEach { (k, l) ->
                ProtocolChip(l, s.torTransport == k, modifier = Modifier.weight(1f)) { vm.setTorTransport(k) }
            }
        }

        if (s.torTransport == "custom" || s.torBridges.isNotBlank()) {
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
            onClick = { if (core.connected) onDisconnect() else onConnect() },
            enabled = !core.running || core.connected,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                when {
                    core.connected -> "Отключить"
                    core.running -> "Подключение…"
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
    else -> "Snowflake"
}
