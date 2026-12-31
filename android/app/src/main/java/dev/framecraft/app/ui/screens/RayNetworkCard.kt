package dev.framecraft.app.ui.screens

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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.components.AppSectionCard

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
            text = "Сохранить",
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
    AppSectionCard(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Фильтры узлов", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
        SaveField(
            label = "Оставить (имена, протоколы, адреса через запятую)",
            value = settings.rayFilterInclude,
            enabled = enabled,
            placeholder = "vless, de, node-",
            onSave = onInclude,
        )
        SaveField(
            label = "Исключить (через запятую)",
            value = settings.rayFilterExclude,
            enabled = enabled,
            placeholder = "ads, test",
            onSave = onExclude,
        )
        SaveField(
            label = "Протоколы (пусто — все)",
            value = settings.rayFilterProtocols,
            enabled = enabled,
            placeholder = "vless, trojan, shadowsocks",
            onSave = onProtocols,
        )
        SwitchRow(
            title = "Исключать узлы без проверки TLS",
            checked = settings.rayDropInsecure,
            enabled = enabled,
            onChange = onDropInsecure,
        )
        Text(
            "Фильтры применяются к пулу активного режима и подписок.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
        )

        Text("DNS и маршрутизация", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
        SaveField(
            label = "Удалённый DNS (udp://, tcp://, tls://, https://, local)",
            value = settings.rayRemoteDns,
            enabled = enabled,
            placeholder = "https://1.1.1.1/dns-query",
            onSave = onRemoteDns,
        )
        SaveField(
            label = "Правила: domain:, keyword:, ip:, geosite:, geoip:, ruleset:, block: (по строке)",
            value = settings.rayRouteRules,
            enabled = enabled,
            placeholder = "domain:example.com\ngeosite:category-ads-all\nip:10.0.0.0/8\nblock:ads.example.com",
            multiline = true,
            onSave = onRouteRules,
        )
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                "domain/ip/geosite/geoip/ruleset идут напрямую, block отклоняется, остальное — через прокси. Списки rule-set загружаются через прокси.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
        }
    }
}
