package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import dev.framecraft.app.ui.components.ProtocolChip
import dev.framecraft.app.xray.RayConfig
import dev.framecraft.app.xray.RaySubscription

@Composable
internal fun RaySubscriptionDialog(
    onDismiss: () -> Unit,
    onAdd: (url: String, name: String, group: String) -> Unit,
) {
    var url by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var group by remember { mutableStateOf(RayConfig.GROUP_AUTO) }
    val groups = listOf(
        RayConfig.GROUP_AUTO to UiText.get(R.string.ui_avto),
        RayConfig.GROUP_WIFI to "Wi-Fi",
        RayConfig.GROUP_LTE to "LTE",
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(UiText.get(R.string.ui_novaya_podpiska), fontWeight = FontWeight.Medium) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text(UiText.get(R.string.ui_url_podpiski_https)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(UiText.get(R.string.ui_nazvanie_neobyazatelno)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(UiText.get(R.string.ui_gruppa_99d990), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    groups.forEach { (key, title) ->
                        ProtocolChip(
                            label = title,
                            selected = group == key,
                            modifier = Modifier.weight(1f),
                            onClick = { group = key },
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = url.isNotBlank(),
                onClick = {
                    onAdd(url, name, group)
                    onDismiss()
                },
            ) { Text(UiText.get(R.string.ui_dobavit)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(UiText.get(R.string.ui_otmena)) } },
    )
}

@Composable
internal fun RayKeyDialog(
    onDismiss: () -> Unit,
    onAdd: (raw: String) -> Unit,
) {
    var raw by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(UiText.get(R.string.ui_novyy_klyuch), fontWeight = FontWeight.Medium) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = raw,
                    onValueChange = { raw = it },
                    label = { Text(UiText.get(R.string.ui_vless_vmess_trojan_ss_hy2_i_dr)) },
                    minLines = 4,
                    maxLines = 8,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    UiText.get(R.string.ui_mozhno_vstavit_neskolko_ssylok_ili_json_podpisku),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            Button(
                enabled = raw.isNotBlank(),
                onClick = {
                    onAdd(raw)
                    onDismiss()
                },
            ) { Text(UiText.get(R.string.ui_dobavit)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(UiText.get(R.string.ui_otmena)) } },
    )
}

@Composable
internal fun RaySubscriptionEditDialog(
    sub: RaySubscription,
    onDismiss: () -> Unit,
    onSave: (name: String, group: String, intervalHours: Int) -> Unit,
) {
    var name by remember(sub.id) { mutableStateOf(sub.name) }
    var group by remember(sub.id) { mutableStateOf(RayConfig.normalizeSubscriptionGroup(sub.group)) }
    var interval by remember(sub.id) { mutableStateOf(sub.intervalHours.toString()) }
    val groups = listOf(
        RayConfig.GROUP_AUTO to UiText.get(R.string.ui_avto),
        RayConfig.GROUP_WIFI to "Wi-Fi",
        RayConfig.GROUP_LTE to "LTE",
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(UiText.get(R.string.ui_nastroyki_podpiski), fontWeight = FontWeight.Medium) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(UiText.get(R.string.ui_nazvanie)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = interval,
                    onValueChange = { interval = it.filter { ch -> ch.isDigit() }.take(3) },
                    label = { Text(UiText.get(R.string.ui_interval_obnovleniya_ch_1_168)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(UiText.get(R.string.ui_gruppa_99d990), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    groups.forEach { (key, title) ->
                        ProtocolChip(
                            label = title,
                            selected = group == key,
                            modifier = Modifier.weight(1f),
                            onClick = { group = key },
                        )
                    }
                }
                Text(
                    "URL: ${sub.url}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val hours = interval.toIntOrNull()?.coerceIn(1, 168) ?: sub.intervalHours
                    onSave(name, group, hours)
                    onDismiss()
                },
            ) { Text(UiText.get(R.string.ui_sohranit)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(UiText.get(R.string.ui_otmena)) } },
    )
}
