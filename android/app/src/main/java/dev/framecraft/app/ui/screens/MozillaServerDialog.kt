package dev.framecraft.app.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.framecraft.app.connect.CountryLabels
import dev.framecraft.app.connect.MozillaServer
import dev.framecraft.app.connect.MozillaServerList
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.components.ProtocolChip
import java.util.Locale

@Composable
internal fun MozillaServerDialog(
    list: MozillaServerList,
    selectedAddr: String,
    selectedCountry: String,
    enabled: Boolean,
    refreshing: Boolean,
    onDismiss: () -> Unit,
    onRefresh: () -> Unit,
    onAuto: () -> Unit,
    onCountry: (String) -> Unit,
    onPick: (MozillaServer) -> Unit,
) {
    val country = selectedCountry.trim().uppercase()
    val servers = list.serversFor(country)
    val countries = list.countries.sortedBy { CountryLabels.name(it.code, it.name).lowercase(Locale.ROOT) }
    val visible = servers.groupBy { it.displayName }.map { (_, group) ->
        group.firstOrNull { it.addr == selectedAddr } ?: group.first()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Серверы Guardian", fontWeight = FontWeight.Medium) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            if (list.servers.isEmpty()) "Список не загружен" else "Серверов: ${list.servers.size}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (list.updatedAt.isNotBlank()) {
                            Text(
                                "Обновлён: ${list.updatedAt.take(16).replace('T', ' ')}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                    }
                    AppSecondaryButton(
                        text = if (refreshing) "Обновление…" else "Обновить",
                        onClick = onRefresh,
                        enabled = enabled && !refreshing,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ProtocolChip("Все", country.isEmpty()) { onCountry("") }
                    countries.forEach { item ->
                        val title = CountryLabels.label(item.code, item.name)
                        ProtocolChip("$title (${item.count})", country == item.code) {
                            onCountry(item.code)
                        }
                    }
                }
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    item {
                        ProtocolChip(
                            label = "Авто · лучший сервер",
                            selected = selectedAddr.isBlank() && country.isEmpty(),
                            enabled = enabled,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = onAuto,
                        )
                    }
                    items(visible, key = { it.addr }) { server ->
                        ProtocolChip(
                            label = server.displayName,
                            selected = selectedAddr == server.addr,
                            enabled = enabled,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { onPick(server) },
                        )
                    }
                    if (servers.isEmpty()) {
                        item {
                            Text(
                                if (list.servers.isEmpty()) "Нажмите «Обновить», чтобы загрузить список серверов." else "В этой стране нет серверов.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Закрыть") } },
    )
}
