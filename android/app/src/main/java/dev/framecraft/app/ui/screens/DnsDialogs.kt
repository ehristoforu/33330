package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.framecraft.app.data.DnsCatalog
import dev.framecraft.app.data.DnsResolverPreset
import java.util.UUID

@Composable
fun DnsResolverDialog(
    initial: DnsResolverPreset?,
    onDismiss: () -> Unit,
    onSave: (DnsResolverPreset) -> Unit,
) {
    var name by remember { mutableStateOf(initial?.name.orEmpty()) }
    var servers by remember { mutableStateOf(initial?.servers?.joinToString("\n").orEmpty()) }
    var error by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) UiText.get(R.string.ui_novyy_spisok_dns) else UiText.get(R.string.ui_izmenit_dns_rezolvery)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text(UiText.get(R.string.ui_nazvanie_preseta)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    servers,
                    { servers = it },
                    label = { Text(UiText.get(R.string.ui_ip_ili_ip_port_po_odnomu_v_stroke)) },
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    minLines = 5,
                    maxLines = 10,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val list = DnsCatalog.parseServers(servers)
                if (name.isBlank() || list.isEmpty()) {
                    error = UiText.get(R.string.ui_ukazhite_nazvanie_i_hotya_by_odin_server)
                    return@TextButton
                }
                onSave(DnsResolverPreset(initial?.id ?: UUID.randomUUID().toString(), name.trim(), list))
            }) { Text(UiText.get(R.string.ui_sohranit), fontWeight = FontWeight.Medium) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(UiText.get(R.string.ui_otmena)) } },
    )
}
