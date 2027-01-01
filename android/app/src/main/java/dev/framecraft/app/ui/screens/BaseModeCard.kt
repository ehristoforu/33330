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
            BaseModeCatalog.AUTOWARP -> BaseModeAutoWarpDetails(
                settings = settings,
                running = running,
                warpReady = warpReady,
                warpAddress = warpAddress,
                scannedCount = scannedCount,
                scannedBest = scannedBest,
                awgProfile = awgProfile,
                onEnrollWarp = onEnrollWarp,
            )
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
            BaseModeCatalog.MASQUE -> BaseModeMasqueDetails(
                running = running,
                masqueIdentity = masqueIdentity,
                onPrepareMasque = onPrepareMasque,
            )
            BaseModeCatalog.HYBRID -> BaseModeHybridDetails(settings = settings)
            BaseModeCatalog.AUTO -> BaseModeAutoDetails(
                settings = settings,
                running = running,
                onRunTest = onRunTest,
            )
            BaseModeCatalog.BASE -> BaseModeBaseDetails()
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
