package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mirrly.tgproxy.service.masque.MasqueNativeEngine
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.connect.BaseModeCatalog
import dev.framecraft.app.connect.ModeSecrets
import dev.framecraft.app.connect.ParsedVpnConfig
import dev.framecraft.app.connect.WarpEndpoints
import dev.framecraft.app.connect.WarpBackgroundScan
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.ui.components.AppPrimaryButton
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.components.ExpandableSection
import dev.framecraft.app.ui.components.ProtocolChip

@Composable
internal fun BaseModeAutoWarpDetails(
    settings: AppSettings,
    running: Boolean,
    warpReady: Boolean,
    warpAddress: String,
    scannedCount: Int,
    scannedBest: String,
    awgProfile: ParsedVpnConfig?,
    onEnrollWarp: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val profile = awgProfile
    Text(
        when {
            profile != null -> UiText.get(R.string.ui_profil, profile.label, profile.endpoint)
            warpReady -> UiText.get(R.string.ui_klyuch_warp_gotov, warpAddress)
            else -> UiText.get(R.string.ui_klyuch_warp_sozdaetsya_pri_podklyuchenii)
        },
        style = MaterialTheme.typography.labelSmall,
        color = if (profile != null || warpReady) colors.primary else colors.onSurfaceVariant,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
    AppPrimaryButton(
        text = if (warpReady) UiText.get(R.string.ui_obnovit_klyuch_warp) else UiText.get(R.string.ui_poluchit_klyuch_warp),
        onClick = onEnrollWarp,
        enabled = !running,
        modifier = Modifier.fillMaxWidth(),
    )
    val scanLine = when {
        scannedCount > 0 && scannedBest.isNotBlank() -> UiText.get(R.string.ui_luchshaya_tochka, scannedBest)
        settings.warpBackgroundScan -> UiText.get(R.string.ui_fonovyy_podbor_tochek_vklyuchen)
        else -> UiText.get(R.string.ui_tochki_warp_standartnye)
    }
    Text(
        scanLine,
        style = MaterialTheme.typography.labelSmall,
        color = if (scannedCount > 0) colors.primary else colors.onSurfaceVariant,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
internal fun BaseModeMasqueDetails(
    running: Boolean,
    masqueIdentity: String?,
    onPrepareMasque: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val libOk = remember { runCatching { MasqueNativeEngine.ensureLoaded() }.getOrDefault(false) }
    val ready = !masqueIdentity.isNullOrBlank()
    Text(
        UiText.get(R.string.ui_masque_profil, if (libOk) UiText.get(R.string.ui_gotov) else UiText.get(R.string.ui_ne_rabotaet), if (ready) UiText.get(R.string.ui_gotov) else UiText.get(R.string.ui_sozdaetsya_pri_podklyuchenii)),
        style = MaterialTheme.typography.labelSmall,
        color = if (libOk) colors.primary else colors.error,
        maxLines = 2,
    )
    AppPrimaryButton(
        text = if (ready) UiText.get(R.string.ui_profil_gotov) else UiText.get(R.string.ui_podgotovit_profil),
        onClick = onPrepareMasque,
        enabled = !running && libOk,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
internal fun BaseModeHybridDetails(settings: AppSettings) {
    val colors = MaterialTheme.colorScheme
    Text(
        UiText.get(R.string.ui_warp_v_fone_servisy, if (settings.hybridWarpSplit) UiText.get(R.string.ui_vkl) else UiText.get(R.string.ui_vykl)) +
            "YouTube: ${if (settings.hybridYoutubeWarp) UiText.get(R.string.ui_vkl) else UiText.get(R.string.ui_vykl)} · " +
            UiText.get(R.string.ui_rezerv, if (settings.hybridWarpFallback) UiText.get(R.string.ui_vkl) else UiText.get(R.string.ui_vykl)),
        style = MaterialTheme.typography.labelSmall,
        color = colors.onSurfaceVariant,
        maxLines = 2,
    )
}

@Composable
internal fun BaseModeAutoDetails(
    settings: AppSettings,
    running: Boolean,
    onRunTest: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val last = settings.modeAutoResult.takeIf { it.isNotBlank() }
    Text(
        if (last != null) UiText.get(R.string.ui_proshlyy_vybor, BaseModeCatalog.label(last)) else UiText.get(R.string.ui_rezhim_vybiraetsya_po_proverke_kanalov),
        style = MaterialTheme.typography.labelSmall,
        color = colors.onSurfaceVariant,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
    val reason = settings.modeAutoReason.takeIf { it.isNotBlank() }
    if (reason != null) {
        Text(
            reason,
            style = MaterialTheme.typography.labelSmall,
            color = colors.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
    AppPrimaryButton(
        text = UiText.get(R.string.ui_proverit_i_vybrat),
        onClick = onRunTest,
        enabled = !running,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
internal fun BaseModeBaseDetails() {
    Text(
        UiText.get(R.string.ui_dvizhok_base_strategii_dns_i_avtopodbor),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 2,
    )
}
