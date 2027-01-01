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
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.ui.components.ProtocolChip

@Composable
internal fun TgSettingsAccordion(
    s: AppSettings,
    displayPort: Int,
    expanded: Boolean,
    onToggle: () -> Unit,
    onApply: ((AppSettings) -> AppSettings) -> Unit,
    onTick: () -> Unit,
    onRotateSecret: () -> Unit = {},
) {
    var portText by remember(s.tgProxyPort) { mutableStateOf(s.tgProxyPort.toString()) }
    var workersText by remember(s.tgProxyWorkers) { mutableStateOf(s.tgProxyWorkers) }
    var domainText by remember(s.tgProxyCfDomain) { mutableStateOf(s.tgProxyCfDomain) }
    var dohUrl by remember(s.tgProxyDohUrl) { mutableStateOf(s.tgProxyDohUrl) }

    TgAccordionHeader(
        title = UiText.get(R.string.ui_nastroyki),
        summary = "${if (s.tgProxyLan) "0.0.0.0" else "127.0.0.1"}:$displayPort · " +
            "${if (s.tgProxyHttp80) "HTTP 80" else if (s.tgProxyTls) "TLS" else UiText.get(R.string.ui_pryamoy)} · " +
            "${if (s.tgProxyCf) "CF" else UiText.get(R.string.ui_napryamuyu)} · ${s.tgProxyFingerprint}",
        expanded = expanded,
        onToggle = onToggle,
    )
    if (!expanded) return

    TgGroupLabel(UiText.get(R.string.ui_set))
    TgSwitchRow(UiText.get(R.string.ui_podklyuchenie_iz_lokalnoy_seti), UiText.get(R.string.ui_slushat_0_0_0_0_dostup_s_drugih_ustroystv), s.tgProxyLan) { v ->
        onApply { it.copy(tgProxyLan = v) }
    }
    TgSwitchRow(UiText.get(R.string.ui_http_80_transport), UiText.get(R.string.ui_osnovnoy_kanal_cherez_port_80_stabilnee_dlya_med), s.tgProxyHttp80) { v ->
        onApply { it.copy(tgProxyHttp80 = v) }
    }
    TgSwitchRow(UiText.get(R.string.ui_tls_obertka), UiText.get(R.string.ui_zaschischennoe_soedinenie_vmesto_http_80), s.tgProxyTls) { v ->
        onApply { it.copy(tgProxyTls = v) }
    }
    TgSwitchRow(UiText.get(R.string.ui_rezerv_http_80), UiText.get(R.string.ui_dopolnitelnyy_http_kanal_pri_sboe_tls), s.tgProxyPort80) { v ->
        onApply { it.copy(tgProxyPort80 = v) }
    }
    TgSwitchRow("Cloudflare / Flowseal Anycast", UiText.get(R.string.ui_vkl_oblachnyy_marshrut_ili_anycast_vykl_pryamoe), s.tgProxyCf) { v ->
        onApply { it.copy(tgProxyCf = v) }
    }
    OutlinedTextField(
        value = workersText,
        onValueChange = { v ->
            workersText = v
            onApply { it.copy(tgProxyWorkers = v) }
        },
        label = { Text(UiText.get(R.string.ui_svoi_worker_domeny_cherez_zapyatuyu)) },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
    )
    OutlinedTextField(
        value = domainText,
        onValueChange = { v ->
            domainText = v
            onApply { it.copy(tgProxyCfDomain = v) }
        },
        label = { Text(UiText.get(R.string.ui_svoy_domen_cloudflare)) },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
    )
    OutlinedTextField(
        value = portText,
        onValueChange = { value ->
            val digits = value.filter { it.isDigit() }.take(5)
            portText = digits
            val port = digits.toIntOrNull() ?: return@OutlinedTextField
            if (port in 1024..65535) onApply { it.copy(tgProxyPort = port) }
        },
        label = { Text(UiText.get(R.string.ui_port_1024_65535)) },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
    )
    Text(
        UiText.get(R.string.ui_dns_cherez_doh),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    listOf(
        "auto" to UiText.get(R.string.ui_avto),
        "system" to UiText.get(R.string.ui_sistemnyy),
        "cloudflare" to "Cloudflare",
        "google" to "Google",
    ).chunked(2).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            row.forEach { (id, label) ->
                ProtocolChip(label, s.tgProxyDohMode == id, modifier = Modifier.weight(1f)) {
                    onTick()
                    onApply { it.copy(tgProxyDohMode = id) }
                }
            }
        }
    }
    listOf(
        "adguard" to "AdGuard",
        "quad9" to "Quad9",
        "yandex" to "Yandex",
        "comss" to "Comss",
    ).chunked(2).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            row.forEach { (id, label) ->
                ProtocolChip(label, s.tgProxyDohMode == id, modifier = Modifier.weight(1f)) {
                    onTick()
                    onApply { it.copy(tgProxyDohMode = id) }
                }
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        ProtocolChip(UiText.get(R.string.ui_svoy_doh), s.tgProxyDohMode == "custom", modifier = Modifier.weight(1f)) {
            onTick()
            onApply { it.copy(tgProxyDohMode = "custom") }
        }
    }
    if (s.tgProxyDohMode == "custom") {
        OutlinedTextField(
            value = dohUrl,
            onValueChange = { v ->
                dohUrl = v
                onApply { it.copy(tgProxyDohUrl = v.take(512)) }
            },
            label = { Text(UiText.get(R.string.ui_url_doh_servera)) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
    }

    TgSettingsEngineSection(s = s, onApply = onApply, onTick = onTick, onRotateSecret = onRotateSecret)
}
