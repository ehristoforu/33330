package dev.framecraft.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.xray.RayConfig
import dev.framecraft.app.xray.RayTuning
import dev.framecraft.app.xray.XrayCatalog

@Composable
internal fun RayEngineOptions(
    settings: AppSettings,
    enabled: Boolean,
    onEngine: (String) -> Unit,
    onSniff: (Boolean) -> Unit,
    onFakeDns: (Boolean) -> Unit,
    onMux: (String) -> Unit,
    onMuxCount: (Int) -> Unit,
    onKillSwitch: (Boolean) -> Unit,
) {
    val engine = RayConfig.normalizeEngine(settings.rayEngine)
    val mux = RayTuning.normalizeMux(settings.rayMux)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OptionChips(
            title = "Движок",
            options = listOf(
                RayConfig.ENGINE_AUTO to "Авто",
                XrayCatalog.ENGINE_XRAY to "Xray",
                XrayCatalog.ENGINE_SINGBOX to "sing-box",
            ),
            selected = engine,
            enabled = enabled,
            onSelect = onEngine,
        )
        SwitchRow(
            title = "Sniffing (домен из потока)",
            checked = settings.raySniff,
            enabled = enabled,
            onChange = onSniff,
        )
        SwitchRow(
            title = "FakeDNS",
            checked = settings.rayFakeDns,
            enabled = enabled,
            onChange = onFakeDns,
        )
        SwitchRow(
            title = "Kill-switch",
            checked = settings.killSwitch,
            enabled = true,
            onChange = onKillSwitch,
        )
        OptionChips(
            title = "Mux",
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
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
internal fun RayAutoTuningOptions(
    settings: AppSettings,
    enabled: Boolean,
    onAutoStrategy: (String) -> Unit,
    onAutoTiers: (String) -> Unit,
    onAutoBalance: (Boolean) -> Unit,
    onAutoBalanceMode: (String) -> Unit,
    onAutoMaxRtt: (Int) -> Unit,
    onConnectivityUrl: (String) -> Unit,
    onStallCheck: (Boolean) -> Unit,
    onAutoExpected: (Int) -> Unit,
    onAutoTolerance: (Int) -> Unit,
    onAutoInterval: (Int) -> Unit,
) {
    val strategy = RayTuning.normalizeAutoStrategy(settings.rayAutoStrategy)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OptionChips(
            title = "Стратегия",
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
                label = "Тиры приоритета (regex по имени узла, по строке)",
                value = settings.rayAutoTiers,
                enabled = enabled,
                placeholder = "DE|Germany\nNL|Netherlands\nUS",
                multiline = true,
                onSave = onAutoTiers,
            )
        }
        OptionChips(
            title = "Держать рабочих узлов",
            options = listOf("1" to "1", "3" to "3", "5" to "5", "8" to "8"),
            selected = settings.rayAutoExpected.toString(),
            enabled = enabled,
            onSelect = { value -> value.toIntOrNull()?.let(onAutoExpected) },
        )
        OptionChips(
            title = "Допуск задержки",
            options = listOf("100" to "100 мс", "300" to "300 мс", "600" to "600 мс", "1000" to "1 с"),
            selected = settings.rayAutoTolerance.toString(),
            enabled = enabled,
            onSelect = { value -> value.toIntOrNull()?.let(onAutoTolerance) },
        )
        OptionChips(
            title = "Интервал проверки",
            options = listOf("30" to "30 с", "60" to "60 с", "120" to "2 мин", "300" to "5 мин"),
            selected = settings.rayAutoIntervalSec.toString(),
            enabled = enabled,
            onSelect = { value -> value.toIntOrNull()?.let(onAutoInterval) },
        )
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
            label = "URL проверки связи",
            value = settings.rayAutoConnectivityUrl,
            enabled = enabled,
            placeholder = "http://cp.cloudflare.com/generate_204",
            onSave = onConnectivityUrl,
        )
        SwitchRow(
            title = "Проверка зависания (stall_check)",
            checked = settings.rayAutoStallCheck,
            enabled = enabled,
            onChange = onStallCheck,
        )
    }
}
