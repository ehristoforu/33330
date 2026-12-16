package dev.framecraft.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.components.CountryBadge
import dev.framecraft.app.ui.components.HintText
import dev.framecraft.app.ui.components.countryName

@Composable
fun ProbeCard(vm: AppViewModel, modifier: Modifier = Modifier) {
    val cfg by vm.cfg.collectAsStateWithLifecycle()
    val probe by vm.probes.collectAsStateWithLifecycle()
    val running = probe.running

    AppSectionCard(modifier = modifier) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Проверка", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    when {
                        running -> "Идёт проверка…"
                        probe.error == "unsupported" -> "Не поддерживается"
                        probe.error.isNotBlank() -> probe.error
                        probe.hasResult -> "Проверено"
                        else -> "После подключения"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (running) {
                CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
            } else {
                OutlinedButton(
                    onClick = { vm.rerunProbes() },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.height(44.dp),
                ) { Text("Проверить", fontWeight = FontWeight.SemiBold) }
            }
        }

        if (probe.hasResult) {
            ProbeRow("Интернет", if (probe.internet == true) "работает" else "нет")
            ProbeRow("Пинг", probe.pingMs?.let { "$it мс" }.orEmpty())
            if (probe.exitIp.isNotBlank()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ProbeLabel("Exit IP")
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f, fill = false)) {
                        Text(
                            probe.exitIp,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (probe.exitCountry.isNotBlank()) {
                            CountryBadge(probe.exitCountry, modifier = Modifier)
                            Text(
                                " " + countryName(probe.exitCountry),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            if (probe.downMbps != null || probe.upMbps != null) {
                ProbeRow(
                    "Скорость",
                    buildString {
                        probe.downMbps?.let { append("↓ %.1f Мбит/с".format(it)) }
                        probe.upMbps?.let { if (isNotEmpty()) append("  "); append("↑ %.1f Мбит/с".format(it)) }
                    },
                )
            }
            if (probe.bestTestServer.isNotBlank()) {
                ProbeRow("Лучший тест-сервер", probe.bestTestServer)
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Авто-тест",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Switch(
                checked = cfg.settings.autoProbeAfterConnect,
                onCheckedChange = { v -> vm.updateSettings { it.copy(autoProbeAfterConnect = v) } },
            )
        }
    }
}

@Composable
private fun ProbeRow(label: String, value: String) {
    if (value.isBlank()) return
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        ProbeLabel(label, Modifier.weight(1f))
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.End,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
    }
}

@Composable
private fun ProbeLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    )
}
