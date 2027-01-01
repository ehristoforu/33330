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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.framecraft.app.connect.CountryLabels
import dev.framecraft.app.connect.LanternCatalog
import dev.framecraft.app.connect.LanternServer
import dev.framecraft.app.connect.LanternSnapshot
import dev.framecraft.app.ui.components.ProtocolChip

@Composable
internal fun LanternServerDialog(
    snapshot: LanternSnapshot?,
    selectedTag: String,
    loading: Boolean,
    pinging: Boolean,
    error: String,
    onDismiss: () -> Unit,
    onPing: () -> Unit,
    onAuto: () -> Unit,
    onPick: (LanternServer) -> Unit,
) {
    var country by remember { mutableStateOf("") }
    val servers = snapshot?.servers.orEmpty()
    val countries = remember(servers) { snapshot?.countries().orEmpty() }
    val filtered = remember(servers, country) { snapshot?.serversFor(country).orEmpty() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(UiText.get(R.string.ui_servery_lantern), fontWeight = FontWeight.Medium) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ProtocolChip(UiText.get(R.string.ui_vse), country.isBlank()) { country = "" }
                    countries.forEach { code ->
                        ProtocolChip(CountryLabels.label(code), country == code) { country = code }
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        when {
                            loading && servers.isEmpty() -> UiText.get(R.string.ui_zagruzka_spiska)
                            pinging -> UiText.get(R.string.ui_proverka_zaderzhki)
                            servers.isEmpty() -> UiText.get(R.string.ui_spisok_serverov_poka_nedostupen)
                            else -> UiText.get(R.string.ui_serverov_a9854f, filtered.size)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                        maxLines = 2,
                    )
                    TextButton(onClick = onPing, enabled = !loading && !pinging) {
                        Text(if (pinging) UiText.get(R.string.ui_proverka) else UiText.get(R.string.ui_zaderzhka))
                    }
                }
                if (error.isNotBlank()) {
                    Text(
                        error,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 3,
                    )
                }
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    item {
                        ProtocolChip(
                            UiText.get(R.string.ui_avto_luchshiy_server),
                            selectedTag.isBlank(),
                            modifier = Modifier.fillMaxWidth(),
                            onClick = onAuto,
                        )
                    }
                    items(filtered, key = { it.tag }) { server ->
                        val place = CountryLabels.label(server.countryCode).ifBlank { server.country }
                        val city = server.city.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
                        val ping = if (server.probed && server.pingMs > 0) UiText.get(R.string.ui_ms_d6d74a, server.pingMs) else ""
                        ProtocolChip(
                            "$place$city$ping",
                            selectedTag == server.tag,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { onPick(server) },
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(UiText.get(R.string.ui_zakryt)) } },
    )
}
