package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.ui.components.AppSecondaryButton

@Composable
internal fun SaveField(
    label: String,
    value: String,
    enabled: Boolean,
    placeholder: String = "",
    multiline: Boolean = false,
    onSave: (String) -> Unit,
) {
    var text by remember(value) { mutableStateOf(value) }
    OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        label = { Text(label) },
        placeholder = { if (placeholder.isNotBlank()) Text(placeholder) },
        singleLine = !multiline,
        minLines = if (multiline) 3 else 1,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(),
    )
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AppSecondaryButton(
            text = UiText.get(R.string.ui_sohranit),
            onClick = { onSave(text) },
            enabled = enabled && text != value,
            height = 36.dp,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
internal fun RayNetworkCard(
    settings: AppSettings,
    enabled: Boolean,
    onInclude: (String) -> Unit,
    onExclude: (String) -> Unit,
    onProtocols: (String) -> Unit,
    onDropInsecure: (Boolean) -> Unit,
    onRemoteDns: (String) -> Unit,
    onRouteRules: (String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(UiText.get(R.string.ui_filtry_uzlov), style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
        SaveField(
            label = UiText.get(R.string.ui_ostavit_imena_protokoly_adresa_cherez_zapyatuyu),
            value = settings.rayFilterInclude,
            enabled = enabled,
            placeholder = "vless, de, node-",
            onSave = onInclude,
        )
        SaveField(
            label = UiText.get(R.string.ui_isklyuchit_cherez_zapyatuyu),
            value = settings.rayFilterExclude,
            enabled = enabled,
            placeholder = "ads, test",
            onSave = onExclude,
        )
        SaveField(
            label = UiText.get(R.string.ui_protokoly_pusto_vse),
            value = settings.rayFilterProtocols,
            enabled = enabled,
            placeholder = "vless, trojan, shadowsocks",
            onSave = onProtocols,
        )
        SwitchRow(
            title = UiText.get(R.string.ui_isklyuchat_uzly_bez_proverki_tls),
            checked = settings.rayDropInsecure,
            enabled = enabled,
            onChange = onDropInsecure,
        )
        Text(UiText.get(R.string.ui_dns_i_marshrutizatsiya), style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
        SaveField(
            label = UiText.get(R.string.ui_udalennyy_dns_udp_tcp_tls_https_local),
            value = settings.rayRemoteDns,
            enabled = enabled,
            placeholder = "https://1.1.1.1/dns-query",
            onSave = onRemoteDns,
        )
        SaveField(
            label = UiText.get(R.string.ui_pravila_domain_keyword_ip_geosite_geoip_ruleset),
            value = settings.rayRouteRules,
            enabled = enabled,
            placeholder = "domain:example.com\ngeosite:category-ads-all\nip:10.0.0.0/8\nblock:ads.example.com",
            multiline = true,
            onSave = onRouteRules,
        )
        Text(
            UiText.get(R.string.ui_domain_ip_geosite_geoip_ruleset_napryamuyu_block),
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
        )
    }
}
