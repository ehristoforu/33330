package dev.framecraft.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.components.AppSwitch
import dev.framecraft.app.ui.components.countryName
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ProbeCard(vm: AppViewModel, modifier: Modifier = Modifier) {
    val cfg by vm.cfg.collectAsStateWithLifecycle()
    val probe by vm.probes.collectAsStateWithLifecycle()
    val colors = MaterialTheme.colorScheme
    val running = probe.running
    LaunchedEffect(Unit) { vm.refreshProbeIp() }

    AppSectionCard(modifier = modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Проверка сети", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    when {
                        running -> "Идёт проверка…"
                        probe.error == "unsupported" -> "Не поддерживается в этом режиме"
                        probe.error.isNotBlank() -> probe.error
                        probe.hasResult -> "Готово"
                        else -> "Запустится после подключения"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (probe.error.isNotBlank() && !running) colors.error else colors.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            AppSecondaryButton(
                text = if (running) "Идёт…" else "Проверить",
                onClick = { vm.rerunProbes() },
                enabled = !running,
                height = 44.dp,
            )
        }

        if (probe.hasResult) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ProbeRow("Интернет", if (probe.internet == true) "Есть" else "Нет")
                ProbeRow("Задержка", probe.pingMs?.let { "$it мс" }.orEmpty())
                if (probe.exitIp.isNotBlank()) {
                    val place = if (probe.exitCountry.isNotBlank()) {
                        "${probe.exitCountry} · ${countryName(probe.exitCountry)}"
                    } else {
                        ""
                    }
                    ProbeRow("IP", listOf(probe.exitIp, place).filter { it.isNotBlank() }.joinToString(" · "))
                    if (probe.ipUpdatedAtMs > 0L) {
                        ProbeRow("IP обновлён", SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(probe.ipUpdatedAtMs)))
                    }
                }
                val speed = buildString {
                    probe.downMbps?.let { append("↓ %.1f Мбит/с".format(it)) }
                    probe.upMbps?.let {
                        if (isNotEmpty()) append("  ")
                        append("↑ %.1f Мбит/с".format(it))
                    }
                }
                ProbeRow("Скорость", speed)
                if (probe.bestTestServer.isNotBlank()) ProbeRow("Сервер", probe.bestTestServer)
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Автопроба", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                Text(
                    "IP, задержка и скорость обновляются автоматически",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
            AppSwitch(
                checked = cfg.settings.autoProbeAfterConnect,
                onCheckedChange = { v ->
                    vm.updateSettings { it.copy(autoProbeAfterConnect = v, probeEnabled = v || it.probeEnabled) }
                },
            )
        }
    }
}

@Composable
private fun ProbeRow(label: String, value: String) {
    if (value.isBlank()) return
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(0.32f),
        )
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.End,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(0.68f),
        )
    }
}
