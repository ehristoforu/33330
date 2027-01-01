package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.framecraft.app.data.DnsSubscriptions

@Composable
fun DnsSubscriptionDialog(
    onDismiss: () -> Unit,
    onImport: (String, Boolean, (Boolean) -> Unit) -> Unit,
) {
    var url by remember { mutableStateOf("") }
    var allowHttp by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(UiText.get(R.string.ui_novaya_dns_podpiska), fontWeight = FontWeight.Medium) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = url,
                    onValueChange = { value -> url = value; error = "" },
                    label = { Text(UiText.get(R.string.ui_https_ssylka_na_podpisku)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = allowHttp, onCheckedChange = { allowHttp = it; error = "" })
                    Text(
                        UiText.get(R.string.ui_razreshit_http_bez_shifrovaniya),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                }
                if (url.trim().startsWith("http://", ignoreCase = true) || allowHttp) {
                    Text(
                        if (allowHttp) UiText.get(R.string.ui_http_podpiska_peredaetsya_otkryto_ispolzuyte_dov)
                        else UiText.get(R.string.ui_http_ne_shifruetsya_podtverdite_ispolzovanie_htt),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Text(
                    UiText.get(R.string.ui_ssylki_ili_base64_1_128_dns_profiley_do_1_mib_ht),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (error.isNotBlank()) {
                    Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy && url.isNotBlank(),
                onClick = {
                    val raw = url.trim()
                    val validation = runCatching { DnsSubscriptions.canonicalUrl(raw, allowHttp) }
                    validation.onFailure { err ->
                        error = err.message ?: UiText.get(R.string.ui_nekorrektnyy_adres_podpiski)
                        return@TextButton
                    }
                    busy = true
                    error = ""
                    onImport(validation.getOrThrow(), allowHttp) { ok ->
                        busy = false
                        if (ok) onDismiss() else error = UiText.get(R.string.ui_ne_udalos_zagruzit_podpisku_proverte_adres_forma)
                    }
                },
            ) {
                if (busy) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                } else {
                    Text(UiText.get(R.string.ui_dobavit), fontWeight = FontWeight.Medium)
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text(UiText.get(R.string.ui_otmena)) } },
    )
}
