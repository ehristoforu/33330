package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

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
            title = UiText.get(R.string.ui_dvizhok),
            options = listOf(
                RayConfig.ENGINE_AUTO to UiText.get(R.string.ui_avto),
                XrayCatalog.ENGINE_XRAY to "Xray",
                XrayCatalog.ENGINE_SINGBOX to "sing-box",
            ),
            selected = engine,
            enabled = enabled,
            onSelect = onEngine,
        )
        SwitchRow(
            title = UiText.get(R.string.ui_sniffing_domen_iz_potoka),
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
                RayTuning.MUX_OFF to UiText.get(R.string.ui_vykl_d04c64),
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
                title = UiText.get(R.string.ui_soedineniy_v_pule_mux),
                options = listOf("4" to "4", "8" to "8", "16" to "16", "32" to "32"),
                selected = settings.rayMuxCount.toString(),
                enabled = enabled,
                onSelect = { value -> value.toIntOrNull()?.let(onMuxCount) },
            )
        }
        Text(
            UiText.get(R.string.ui_mux_primenyaetsya_k_vless_vmess_trojan_i_shadows),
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
            title = UiText.get(R.string.ui_strategiya_932dcb),
            options = listOf(
                RayTuning.STRATEGY_LATENCY to UiText.get(R.string.ui_po_zaderzhke),
                RayTuning.STRATEGY_PRIORITY to UiText.get(R.string.ui_po_prioritetu),
            ),
            selected = strategy,
            enabled = enabled,
            onSelect = onAutoStrategy,
        )
        if (strategy == RayTuning.STRATEGY_PRIORITY) {
            SaveField(
                label = UiText.get(R.string.ui_tiry_prioriteta_regex_po_imeni_uzla_po_stroke),
                value = settings.rayAutoTiers,
                enabled = enabled,
                placeholder = "DE|Germany\nNL|Netherlands\nUS",
                multiline = true,
                onSave = onAutoTiers,
            )
        }
        OptionChips(
            title = UiText.get(R.string.ui_derzhat_rabochih_uzlov),
            options = listOf("1" to "1", "3" to "3", "5" to "5", "8" to "8"),
            selected = settings.rayAutoExpected.toString(),
            enabled = enabled,
            onSelect = { value -> value.toIntOrNull()?.let(onAutoExpected) },
        )
        OptionChips(
            title = UiText.get(R.string.ui_dopusk_zaderzhki),
            options = listOf("100" to UiText.get(R.string.ui_100_ms), "300" to UiText.get(R.string.ui_300_ms), "600" to UiText.get(R.string.ui_600_ms), "1000" to UiText.get(R.string.ui_1_s)),
            selected = settings.rayAutoTolerance.toString(),
            enabled = enabled,
            onSelect = { value -> value.toIntOrNull()?.let(onAutoTolerance) },
        )
        OptionChips(
            title = UiText.get(R.string.ui_interval_proverki),
            options = listOf("30" to UiText.get(R.string.ui_30_s), "60" to UiText.get(R.string.ui_60_s), "120" to UiText.get(R.string.ui_2_min), "300" to UiText.get(R.string.ui_5_min)),
            selected = settings.rayAutoIntervalSec.toString(),
            enabled = enabled,
            onSelect = { value -> value.toIntOrNull()?.let(onAutoInterval) },
        )
        OptionChips(
            title = UiText.get(R.string.ui_maksimalnaya_zaderzhka),
            options = listOf("0" to UiText.get(R.string.ui_bez_limita), "150" to UiText.get(R.string.ui_150_ms), "300" to UiText.get(R.string.ui_300_ms), "600" to UiText.get(R.string.ui_600_ms), "1000" to UiText.get(R.string.ui_1_s)),
            selected = settings.rayAutoMaxRttMs.toString(),
            enabled = enabled,
            onSelect = { value -> value.toIntOrNull()?.let(onAutoMaxRtt) },
        )
        SwitchRow(
            title = UiText.get(R.string.ui_raspredelyat_soedineniya_balance),
            checked = settings.rayAutoBalance,
            enabled = enabled,
            onChange = onAutoBalance,
        )
        if (settings.rayAutoBalance) {
            OptionChips(
                title = UiText.get(R.string.ui_rezhim_raspredeleniya),
                options = listOf(
                    RayTuning.BALANCE_ROTATE to UiText.get(R.string.ui_po_krugu),
                    RayTuning.BALANCE_CONNECTION to UiText.get(R.string.ui_po_soedineniyu),
                ),
                selected = RayTuning.normalizeAutoBalanceMode(settings.rayAutoBalanceMode),
                enabled = enabled,
                onSelect = onAutoBalanceMode,
            )
        }
        SaveField(
            label = UiText.get(R.string.ui_url_proverki_svyazi),
            value = settings.rayAutoConnectivityUrl,
            enabled = enabled,
            placeholder = "http://cp.cloudflare.com/generate_204",
            onSave = onConnectivityUrl,
        )
        SwitchRow(
            title = UiText.get(R.string.ui_proverka_zavisaniya_stall_check),
            checked = settings.rayAutoStallCheck,
            enabled = enabled,
            onChange = onStallCheck,
        )
    }
}
