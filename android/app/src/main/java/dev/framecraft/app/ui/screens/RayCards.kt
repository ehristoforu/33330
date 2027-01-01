package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.components.ProtocolChip
import dev.framecraft.app.xray.RayConfig
import dev.framecraft.app.xray.XrayCatalog
import dev.framecraft.app.xray.XrayRefreshState

@Composable
private fun ChipRow(
    options: List<Pair<String, String>>,
    selected: String,
    enabled: Boolean,
    onSelect: (String) -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        options.forEach { (key, title) ->
            ProtocolChip(
                label = title,
                selected = selected == key,
                enabled = enabled,
                modifier = Modifier.weight(1f),
                onClick = { onSelect(key) },
            )
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
}

@Composable
internal fun RayControlCard(
    settings: AppSettings,
    enabled: Boolean,
    onUserMode: (String) -> Unit,
    onProtection: (String) -> Unit,
    onWarpTransport: (String) -> Unit,
    onBalancer: (String) -> Unit,
    onCdnRotate: (Boolean) -> Unit,
) {
    val userMode = RayConfig.normalizeUserMode(settings.rayUserMode)
    val protection = RayConfig.normalizeProtection(settings.rayProtection)
    val warpTransport = RayConfig.normalizeWarpTransport(settings.rayWarpTransport)
    val balancer = RayConfig.normalizeBalancer(settings.rayBalancer)

    AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle(UiText.get(R.string.ui_rezhim_7bff28))
        ChipRow(
            options = listOf(
                RayConfig.USER_AUTO to UiText.get(R.string.ui_avto),
                RayConfig.USER_MANUAL to UiText.get(R.string.ui_vruchnuyu),
            ),
            selected = userMode,
            enabled = enabled,
            onSelect = onUserMode,
        )
        SectionTitle(UiText.get(R.string.ui_zaschita))
        ChipRow(
            options = listOf(
                RayConfig.PROTECT_NONE to UiText.get(R.string.ui_bez),
                RayConfig.PROTECT_WARP to "WARP",
                RayConfig.PROTECT_CDN to "CDN CF",
            ),
            selected = protection,
            enabled = enabled,
            onSelect = onProtection,
        )
        if (protection == RayConfig.PROTECT_WARP) {
            ChipRow(
                options = listOf(
                    RayConfig.WARP_AUTO to UiText.get(R.string.ui_avto),
                    RayConfig.WARP_MASQUE to "MASQUE",
                    RayConfig.WARP_AWG to "AWG",
                ),
                selected = warpTransport,
                enabled = enabled,
                onSelect = onWarpTransport,
            )
        }
        if (protection == RayConfig.PROTECT_CDN) {
            SwitchRow(
                title = UiText.get(R.string.ui_rotatsiya_cdn),
                checked = settings.rayCdnRotate,
                enabled = enabled,
                onChange = onCdnRotate,
            )
        }
        SectionTitle(UiText.get(R.string.ui_balansirovschik))
        ChipRow(
            options = listOf(
                RayConfig.BALANCER_AUTO to RayConfig.balancerLabel(RayConfig.BALANCER_AUTO),
                RayConfig.BALANCER_URLTEST to RayConfig.balancerLabel(RayConfig.BALANCER_URLTEST),
                RayConfig.BALANCER_MANUAL to RayConfig.balancerLabel(RayConfig.BALANCER_MANUAL),
            ),
            selected = balancer,
            enabled = enabled,
            onSelect = onBalancer,
        )
    }
}

@Composable
internal fun RayAutoCard(
    settings: AppSettings,
    enabled: Boolean,
    refresh: XrayRefreshState,
    status: String,
    onMode: (String) -> Unit,
    onAutoUpdate: (Boolean) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val mode = XrayCatalog.normalizeMode(settings.xrayMode)
    val stateText = when {
        refresh.busy -> UiText.get(R.string.ui_obnovlenie_spiskov)
        status.isNotBlank() -> status
        refresh.error.isNotBlank() -> refresh.error
        refresh.lastSuccessMs > 0 -> UiText.get(R.string.ui_spiski_gotovy)
        else -> UiText.get(R.string.ui_spiski_ne_zagruzheny)
    }
    val stateTone = if (refresh.error.isNotBlank() && status.isBlank()) colors.error else colors.onSurfaceVariant
    AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle(UiText.get(R.string.ui_vstroennye_spiski))
        ChipRow(
            options = listOf(
                XrayCatalog.MODE_AUTO to UiText.get(R.string.ui_avto),
                XrayCatalog.MODE_WIFI to "Wi-Fi",
                XrayCatalog.MODE_LTE to "LTE",
            ),
            selected = mode,
            enabled = enabled,
            onSelect = onMode,
        )
        SwitchRow(
            title = UiText.get(R.string.ui_avtoobnovlenie),
            checked = settings.xrayAutoUpdate,
            enabled = true,
            onChange = onAutoUpdate,
        )
        Text(stateText, style = MaterialTheme.typography.labelSmall, color = stateTone)
    }
}

@Composable
internal fun RayLinksCard(
    subscriptions: Int,
    keys: Int,
    nodes: Int,
    onOpenProfiles: () -> Unit,
    onOpenRouting: () -> Unit,
) {
    AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            AppSecondaryButton(
                text = UiText.get(R.string.ui_profili_c85370, nodes),
                onClick = onOpenProfiles,
                height = 40.dp,
                modifier = Modifier.weight(1f),
            )
            AppSecondaryButton(
                text = UiText.get(R.string.ui_marshrutizatsiya),
                onClick = onOpenRouting,
                icon = Icons.Filled.Tune,
                height = 40.dp,
                modifier = Modifier.weight(1f),
            )
        }
        Text(
            UiText.get(R.string.ui_podpisok_klyuchey, subscriptions, keys),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
