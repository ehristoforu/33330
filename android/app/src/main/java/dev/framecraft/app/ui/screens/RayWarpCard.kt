package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.framecraft.app.connect.ModeSecrets
import dev.framecraft.app.connect.WarpBackgroundScan
import dev.framecraft.app.connect.WarpEndpoints
import dev.framecraft.app.connect.WarpEngine
import dev.framecraft.app.connect.WarpScanResult
import dev.framecraft.app.connect.WarpScanner
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.ui.components.AppSecondaryButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun RayWarpOptions(
    settings: AppSettings,
    enabled: Boolean,
    onBackgroundScan: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    var scanning by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    val stored = remember(scanning) { WarpEndpoints.load(context) }

    fun scanNow() {
        if (scanning) return
        scanning = true
        status = UiText.get(R.string.ui_proverka_tochek_warp)
        scope.launch {
            val result: Result<List<WarpScanResult>> = withContext(Dispatchers.IO) {
                try {
                    val identity = ModeSecrets.loadWarpIdentity(context)?.takeIf { it.isValid() }
                        ?: WarpEngine.enroll(context).getOrThrow().also { ModeSecrets.saveWarpIdentity(context, it) }
                    WarpScanner.scan(context, identity)
                } catch (t: Throwable) {
                    Result.failure(t)
                }
            }
            scanning = false
            status = result.fold(
                onSuccess = { list ->
                    val best = list.firstOrNull()
                    if (best != null) UiText.get(R.string.ui_naydeno_luchshe_ms, list.size, best.endpoint, best.avgRttMs) else UiText.get(R.string.ui_rabochie_tochki_ne_naydeny)
                },
                onFailure = { error -> UiText.get(R.string.ui_oshibka_523167, error.message ?: UiText.get(R.string.ui_skanirovanie_ne_udalos)) },
            )
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(UiText.get(R.string.ui_tochki_warp), style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
        SwitchRow(
            title = UiText.get(R.string.ui_fonovyy_podbor_tochek),
            checked = settings.warpBackgroundScan,
            enabled = enabled,
            onChange = { value ->
                onBackgroundScan(value)
                if (value) WarpBackgroundScan.maybeStart(context, settings.copy(warpBackgroundScan = true))
            },
        )
        Text(
            if (stored.isNotEmpty()) UiText.get(R.string.ui_sohraneno_tochek_pervaya, stored.size, stored.first()) else UiText.get(R.string.ui_sohranennyh_tochek_net_ispolzuyutsya_standartnye),
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
        )
        if (status.isNotBlank()) {
            Text(status, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
        }
        AppSecondaryButton(
            text = if (scanning) UiText.get(R.string.ui_proverka) else UiText.get(R.string.ui_proverit),
            onClick = { scanNow() },
            enabled = !scanning,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
