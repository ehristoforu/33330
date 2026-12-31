package dev.framecraft.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.unit.dp
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.xray.RayConfig
import dev.framecraft.app.xray.RayTuning

@Composable
internal fun RayEngineCard(
    settings: AppSettings,
    enabled: Boolean,
    onSniff: (Boolean) -> Unit,
    onFakeDns: (Boolean) -> Unit,
    onMux: (String) -> Unit,
    onMuxCount: (Int) -> Unit,
    onAutoStrategy: (String) -> Unit,
    onAutoTiers: (String) -> Unit,
    onAutoBalance: (Boolean) -> Unit,
    onAutoBalanceMode: (String) -> Unit,
    onAutoMaxRtt: (Int) -> Unit,
    onConnectivityUrl: (String) -> Unit,
    onStallCheck: (Boolean) -> Unit,
    onKillSwitch: (Boolean) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val balancer = RayConfig.normalizeBalancer(settings.rayBalancer)
    val mux = RayTuning.normalizeMux(settings.rayMux)
    val strategy = RayTuning.normalizeAutoStrategy(settings.rayAutoStrategy)
    AppSectionCard(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Поток и движок", style = MaterialTheme.typography.titleSmall, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium)
        SwitchRow(
            title = "Sniffing (определение домена в потоке)",
            checked = settings.raySniff,
            enabled = enabled,
            onChange = onSniff,
        )
        SwitchRow(
            title = "FakeDNS (домены через псевдо-IP)",
            checked = settings.rayFakeDns,
            enabled = enabled,
            onChange = onFakeDns,
        )
        SwitchRow(
            title = "Kill-switch (блокировать трафик при обрыве VPN)",
            checked = settings.killSwitch,
            enabled = true,
            onChange = onKillSwitch,
        )
        OptionChips(
            title = "Mux (мультиплексирование)",
            options = listOf(
                RayTuning.MUX_OFF to "Выкл",
                RayTuning.MUX_SMUX to "smux",
                RayTuning.MUX_YAMUX to "yamux",
                RayTuning.MUX_H2MUX to "h2mux",
            ),
            selected = mux,
            enabled = enabled,
            onSelect = onMux,
        )
        if (mux != RayTuning.MUX_OFF) {
            OptionChips(
                title = "Соединений в пуле mux",
                options = listOf("4" to "4", "8" to "8", "16" to "16", "32" to "32"),
                selected = settings.rayMuxCount.toString(),
                enabled = enabled,
                onSelect = { value -> value.toIntOrNull()?.let(onMuxCount) },
            )
        }
        Text(
            "Mux применяется к VLESS, VMess, Trojan и Shadowsocks.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
        )

        if (balancer == RayConfig.BALANCER_AUTO) {
            OptionChips(
                title = "Стратегия автовыбора",
                options = listOf(
                    RayTuning.STRATEGY_LATENCY to "По задержке",
                    RayTuning.STRATEGY_PRIORITY to "По приоритету",
                ),
                selected = strategy,
                enabled = enabled,
                onSelect = onAutoStrategy,
            )
            if (strategy == RayTuning.STRATEGY_PRIORITY) {
                SaveField(
                    label = "Тиры приоритета (по строке, regex по имени узла)",
                    value = settings.rayAutoTiers,
                    enabled = enabled,
                    placeholder = "DE|Germany\nNL|Netherlands\nUS",
                    multiline = true,
                    onSave = onAutoTiers,
                )
            }
            OptionChips(
                title = "Максимальная задержка",
                options = listOf("0" to "Без лимита", "150" to "150 мс", "300" to "300 мс", "600" to "600 мс", "1000" to "1 с"),
                selected = settings.rayAutoMaxRttMs.toString(),
                enabled = enabled,
                onSelect = { value -> value.toIntOrNull()?.let(onAutoMaxRtt) },
            )
            SwitchRow(
                title = "Распределять соединения (balance)",
                checked = settings.rayAutoBalance,
                enabled = enabled,
                onChange = onAutoBalance,
            )
            if (settings.rayAutoBalance) {
                OptionChips(
                    title = "Режим распределения",
                    options = listOf(
                        RayTuning.BALANCE_ROTATE to "По кругу",
                        RayTuning.BALANCE_CONNECTION to "По соединению",
                    ),
                    selected = RayTuning.normalizeAutoBalanceMode(settings.rayAutoBalanceMode),
                    enabled = enabled,
                    onSelect = onAutoBalanceMode,
                )
            }
            SaveField(
                label = "Прямой URL проверки связи",
                value = settings.rayAutoConnectivityUrl,
                enabled = enabled,
                placeholder = "http://cp.cloudflare.com/generate_204",
                onSave = onConnectivityUrl,
            )
            SwitchRow(
                title = "Проверка зависания соединения (stall_check)",
                checked = settings.rayAutoStallCheck,
                enabled = enabled,
                onChange = onStallCheck,
            )
        }
    }
}
