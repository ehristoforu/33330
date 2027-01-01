package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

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
        title = { Text(UiText.get(R.string.ui_servery_guardian), fontWeight = FontWeight.Medium) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            if (list.servers.isEmpty()) UiText.get(R.string.ui_spisok_ne_zagruzhen) else UiText.get(R.string.ui_serverov_a9854f, list.servers.size),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (list.updatedAt.isNotBlank()) {
                            Text(
                                UiText.get(R.string.ui_obnovlen, list.updatedAt.take(16).replace('T', ' ')),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                    }
                    AppSecondaryButton(
                        text = if (refreshing) UiText.get(R.string.ui_obnovlenie) else UiText.get(R.string.ui_obnovit),
                        onClick = onRefresh,
                        enabled = enabled && !refreshing,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ProtocolChip(UiText.get(R.string.ui_vse), country.isEmpty()) { onCountry("") }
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
                            label = UiText.get(R.string.ui_avto_luchshiy_server),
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
                                if (list.servers.isEmpty()) UiText.get(R.string.ui_nazhmite_obnovit_chtoby_zagruzit_spisok_serverov) else UiText.get(R.string.ui_v_etoy_strane_net_serverov),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(UiText.get(R.string.ui_zakryt)) } },
    )
}
