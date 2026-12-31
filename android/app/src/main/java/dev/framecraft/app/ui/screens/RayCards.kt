package dev.framecraft.app.ui.screens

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
        SectionTitle("Режим")
        ChipRow(
            options = listOf(
                RayConfig.USER_AUTO to "Авто",
                RayConfig.USER_MANUAL to "Вручную",
            ),
            selected = userMode,
            enabled = enabled,
            onSelect = onUserMode,
        )
        SectionTitle("Защита")
        ChipRow(
            options = listOf(
                RayConfig.PROTECT_NONE to "Без",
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
                    RayConfig.WARP_AUTO to "Авто",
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
                title = "Ротация CDN",
                checked = settings.rayCdnRotate,
                enabled = enabled,
                onChange = onCdnRotate,
            )
        }
        SectionTitle("Балансировщик")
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
        refresh.busy -> "Обновление списков…"
        status.isNotBlank() -> status
        refresh.error.isNotBlank() -> refresh.error
        refresh.lastSuccessMs > 0 -> "Списки готовы"
        else -> "Списки не загружены"
    }
    val stateTone = if (refresh.error.isNotBlank() && status.isBlank()) colors.error else colors.onSurfaceVariant
    AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle("Встроенные списки")
        ChipRow(
            options = listOf(
                XrayCatalog.MODE_AUTO to "Авто",
                XrayCatalog.MODE_WIFI to "Wi-Fi",
                XrayCatalog.MODE_LTE to "LTE",
            ),
            selected = mode,
            enabled = enabled,
            onSelect = onMode,
        )
        SwitchRow(
            title = "Автообновление",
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
                text = "Профили · $nodes",
                onClick = onOpenProfiles,
                height = 40.dp,
                modifier = Modifier.weight(1f),
            )
            AppSecondaryButton(
                text = "Маршрутизация",
                onClick = onOpenRouting,
                icon = Icons.Filled.Tune,
                height = 40.dp,
                modifier = Modifier.weight(1f),
            )
        }
        Text(
            "Подписок: $subscriptions · ключей: $keys",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
