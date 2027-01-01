package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.base.BaseEngine
import dev.framecraft.app.base.BaseSmartPicker
import dev.framecraft.app.base.BaseStrategies
import dev.framecraft.app.base.BaseStrategy
import dev.framecraft.app.base.autopilot.AutopilotAnalyzer
import dev.framecraft.app.base.autopilot.AutopilotController
import dev.framecraft.app.ui.components.AppPrimaryButton
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.components.AppSectionCard
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun AutopilotPanel(
    enabled: Boolean,
    onRescan: () -> Unit,
    onMessage: (String) -> Unit,
) {
    val ctx = LocalContext.current
    val state by AutopilotController.state.collectAsStateWithLifecycle()
    val diagnosis = when (state.diagnosis) {
        "regional_whitelist" -> UiText.get(R.string.ui_lokalnye_resursy_rabotayut)
        "all_blocked" -> UiText.get(R.string.ui_net_rabochih_kanalov)
        "clean" -> UiText.get(R.string.ui_chistaya_set)
        "sni_blackhole" -> UiText.get(R.string.ui_net_otveta_po_sni)
        "sni_rst" -> UiText.get(R.string.ui_soedinenie_sbrasyvaetsya_pri_zapuske)
        "zero_eof" -> UiText.get(R.string.ui_pustoy_otvet_pri_zapuske)
        "tls_alert" -> UiText.get(R.string.ui_oshibka_tls_pri_soedinenii)
        "http_redirect" -> UiText.get(R.string.ui_pereadresatsiya_http_zaprosa)
        "16kb_shaper" -> UiText.get(R.string.ui_snizhenie_skorosti_posle_16_kb)
        "hard_block" -> UiText.get(R.string.ui_svyaz_huzhe_obychnoy)
        "offline" -> UiText.get(R.string.ui_net_seti)
        "probing" -> UiText.get(R.string.ui_proverka)
        else -> UiText.get(R.string.ui_ozhidanie_proverki)
    }
    AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                UiText.get(R.string.ui_avto),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            Text(
                if (state.state == "probing") UiText.get(R.string.ui_proverka_2f2dc2) else UiText.get(R.string.ui_gotov),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Text(diagnosis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (state.tspuProfile.isNotBlank()) {
            Text(
                UiText.get(R.string.ui_profil_seti, AutopilotAnalyzer.profileLabel(state.tspuProfile)),
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (state.genomeGeneration > 0) {
            Text(
                UiText.get(R.string.ui_variant_avtopodbora, state.genomeGeneration) + (if (state.genomeNote.isNotBlank()) " · ${state.genomeNote}" else ""),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        if (state.warpHint) {
            Text(
                UiText.get(R.string.ui_kanal_nestabilen_poprobuyte_drugoy_transport_ili),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        if (state.networkKey != "default") {
            Text(
                UiText.get(R.string.ui_set_operator_v_keshe, state.networkKey, state.ispAsn, state.cachedTriplets),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (state.synthesizedArgs.isNotBlank()) {
            Text(
                state.synthesizedArgs,
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 5,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppPrimaryButton(
                text = UiText.get(R.string.ui_proverit),
                onClick = onRescan,
                enabled = enabled && state.state != "probing",
                modifier = Modifier.weight(1f),
            )
            AppSecondaryButton(
                text = UiText.get(R.string.ui_kopirovat),
                onClick = {
                    val text = state.synthesizedArgs.ifBlank { state.tspuProfile }
                    if (text.isNotBlank()) {
                        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("auto", text))
                        onMessage(UiText.get(R.string.ui_skopirovano))
                    }
                },
                enabled = state.synthesizedArgs.isNotBlank(),
                modifier = Modifier.weight(1f),
            )
        }
        AppSecondaryButton(
            text = UiText.get(R.string.ui_sbrosit_kesh_avto),
            onClick = {
                AutopilotController.clearCache(ctx)
                onMessage(UiText.get(R.string.ui_kesh_avto_ochischen))
            },
            enabled = state.cachedTriplets > 0 || state.synthesizedArgs.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
fun BaseAutopilotCard(
    vm: AppViewModel,
    running: Boolean,
    host: String,
    wifi: Boolean,
    onStrategies: (List<BaseStrategy>) -> Unit,
    onStatus: (String) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val mainHandler = Handler(Looper.getMainLooper())
    val postStatus: (String) -> Unit = { line -> mainHandler.post { onStatus(line) } }
    AutopilotPanel(
        enabled = !running,
        onRescan = {
            if (!running) {
                onStatus(UiText.get(R.string.ui_avto_skanirovanie))
                scope.launch {
                    val picked = withContext(Dispatchers.IO) {
                        runCatching {
                            BaseEngine.pickStrategy(ctx, host) { line -> postStatus(line) }
                        }.getOrNull()
                    }
                    if (!picked.isNullOrBlank()) {
                        val loaded = BaseStrategies.load(ctx).distinctBy { it.id }
                        onStrategies(loaded)
                        val chosen = loaded.firstOrNull { it.id == picked }
                        if (chosen != null) {
                            vm.updateSettings { x ->
                                BaseSmartPicker.withStrategy(x, wifi, chosen.id).copy(baseStrategy = chosen.id, baseAuto = false)
                            }
                            onStatus(UiText.get(R.string.ui_avto_vybral, chosen.label))
                        }
                    } else {
                        onStatus(UiText.get(R.string.ui_avto_podhodyaschaya_strategiya_ne_naydena))
                    }
                }
            }
        },
        onMessage = onStatus,
    )
}
