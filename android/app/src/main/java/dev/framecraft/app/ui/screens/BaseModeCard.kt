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
fun BaseModeCard(
    vm: AppViewModel,
    settings: AppSettings,
    running: Boolean,
    status: String,
    onStatus: (String) -> Unit,
    onEnrollWarp: () -> Unit,
    onPrepareMasque: () -> Unit,
    onRunTest: () -> Unit,
) {
    val ctx = LocalContext.current
    val mode = BaseModeCatalog.normalize(settings.baseMode)
    var expanded by remember { mutableStateOf(false) }
    var warpReady by remember { mutableStateOf(false) }
    var warpAddress by remember { mutableStateOf("") }
    var scannedCount by remember { mutableStateOf(0) }
    var scannedBest by remember { mutableStateOf("") }
    var masqueIdentity by remember { mutableStateOf<String?>(null) }
    var awgProfile by remember { mutableStateOf<ParsedVpnConfig?>(null) }
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    LaunchedEffect(mode, status) {
        val identity = ModeSecrets.loadWarpIdentity(ctx)
        warpReady = identity?.isValid() == true
        warpAddress = identity?.addressV4.orEmpty()
        val stored = WarpEndpoints.load(ctx)
        scannedCount = stored.size
        scannedBest = stored.firstOrNull().orEmpty()
        masqueIdentity = ModeSecrets.loadMasqueIdentity(ctx)
        awgProfile = ModeSecrets.loadAwgConfig(ctx)
    }
    LaunchedEffect(mode) { expanded = false }
    val importAwg = rememberAwgImportAction(ctx, scope) { msg ->
        onStatus(msg)
        awgProfile = ModeSecrets.loadAwgConfig(ctx)
    }
    fun save(mutator: (AppSettings) -> AppSettings) {
        val next = mutator(settings)
        vm.updateSettings(mutator)
        if (!settings.warpBackgroundScan && next.warpBackgroundScan) WarpBackgroundScan.maybeStart(ctx, next)
    }
    fun select(key: String) {
        if (mode == key) return
        val opt = BaseModeCatalog.option(key)
        save { it.copy(baseMode = key) }
        onStatus(UiText.get(R.string.ui_rezhim, opt.label))
    }

    AppSectionCard(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                UiText.get(R.string.ui_rezhim_7bff28),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Text(
                BaseModeCatalog.label(mode),
                style = MaterialTheme.typography.labelMedium,
                color = colors.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val rows = listOf(
                listOf(BaseModeCatalog.BASE, BaseModeCatalog.AUTO, BaseModeCatalog.HYBRID),
                listOf(BaseModeCatalog.AUTOWARP, BaseModeCatalog.MASQUE, BaseModeCatalog.AETHER),
            )
            rows.forEach { row ->
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { key ->
                        ProtocolChip(
                            label = BaseModeCatalog.label(key),
                            selected = mode == key,
                            enabled = !running,
                            modifier = Modifier.weight(1f),
                        ) { select(key) }
                    }
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf(
                    BaseModeCatalog.PROTON,
                    BaseModeCatalog.MOZILLA,
                    BaseModeCatalog.PSIPHON,
                    BaseModeCatalog.LANTERN,
                ).forEach { key ->
                    ProtocolChip(
                        label = BaseModeCatalog.label(key),
                        selected = mode == key,
                        enabled = !running,
                        dense = true,
                        modifier = Modifier.weight(1f),
                    ) { select(key) }
                }
            }
        }

        Text(
            BaseModeCatalog.option(mode).description,
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )

        when (mode) {
            BaseModeCatalog.AUTOWARP -> {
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
            BaseModeCatalog.AETHER -> AetherModeSection(settings = settings)
            BaseModeCatalog.PROTON -> ProtonModeSection(
                vm = vm,
                settings = settings,
                running = running,
                onStatus = onStatus,
            )
            BaseModeCatalog.MOZILLA -> MozillaModeSection(
                vm = vm,
                settings = settings,
                running = running,
                onStatus = onStatus,
            )
            BaseModeCatalog.PSIPHON -> PsiphonModeSection(
                vm = vm,
                settings = settings,
                running = running,
                onStatus = onStatus,
            )
            BaseModeCatalog.LANTERN -> LanternModeSection(
                vm = vm,
                settings = settings,
                running = running,
                onStatus = onStatus,
            )
            BaseModeCatalog.MASQUE -> {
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
            BaseModeCatalog.HYBRID -> {
                Text(
                    UiText.get(R.string.ui_warp_v_fone_servisy, if (settings.hybridWarpSplit) UiText.get(R.string.ui_vkl) else UiText.get(R.string.ui_vykl)) +
                        "YouTube: ${if (settings.hybridYoutubeWarp) UiText.get(R.string.ui_vkl) else UiText.get(R.string.ui_vykl)} · " +
                        UiText.get(R.string.ui_rezerv, if (settings.hybridWarpFallback) UiText.get(R.string.ui_vkl) else UiText.get(R.string.ui_vykl)),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 2,
                )
            }
            BaseModeCatalog.AUTO -> {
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
            BaseModeCatalog.BASE -> {
                Text(
                    UiText.get(R.string.ui_dvizhok_base_strategii_dns_i_avtopodbor),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 2,
                )
            }
        }

        AppSecondaryButton(
            text = if (expanded) UiText.get(R.string.ui_svernut_nastroyki) else UiText.get(R.string.ui_nastroyki),
            onClick = { expanded = !expanded },
            enabled = !running,
            modifier = Modifier.fillMaxWidth(),
        )
        ExpandableSection(visible = expanded) {
            if (mode == BaseModeCatalog.PROTON) {
                ProtonModeSettings(vm = vm, settings = settings, enabled = !running)
            } else if (mode == BaseModeCatalog.MOZILLA) {
                MozillaModeSettings(vm = vm, settings = settings, enabled = !running)
            } else if (mode == BaseModeCatalog.PSIPHON) {
                PsiphonModeSettings(vm = vm, settings = settings, enabled = !running)
            } else if (mode == BaseModeCatalog.LANTERN) {
                LanternModeSettings(vm = vm, settings = settings, enabled = !running)
            } else {
                ModeAdvancedSettings(
                    mode = mode,
                    settings = settings,
                    enabled = !running,
                    onSave = { save(it) },
                    awgProfile = awgProfile,
                    onImportAwg = importAwg,
                    onClearAwg = {
                        ModeSecrets.clearAwgConfig(ctx)
                        awgProfile = null
                        onStatus(UiText.get(R.string.ui_awg_profil_sbroshen))
                    },
                )
            }
        }
        if (status.isNotBlank()) {
            Text(status, style = MaterialTheme.typography.labelSmall, color = colors.primary, maxLines = 2)
        }
    }
}
