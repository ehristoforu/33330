package dev.framecraft.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.components.AppSecondaryButton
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
    onEngine: (String) -> Unit,
    onProtection: (String) -> Unit,
    onWarpTransport: (String) -> Unit,
    onBalancer: (String) -> Unit,
    onCdnRotate: (Boolean) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val userMode = RayConfig.normalizeUserMode(settings.rayUserMode)
    val protection = RayConfig.normalizeProtection(settings.rayProtection)
    val engine = RayConfig.normalizeEngine(settings.rayEngine)
    val warpTransport = RayConfig.normalizeWarpTransport(settings.rayWarpTransport)
    val balancer = RayConfig.normalizeBalancer(settings.rayBalancer)

    AppSectionCard(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionTitle("Режим Ray")
        ChipRow(
            options = listOf(
                RayConfig.USER_AUTO to "Авто",
                RayConfig.USER_MANUAL to "Вручную",
            ),
            selected = userMode,
            enabled = enabled,
            onSelect = onUserMode,
        )
        Text(
            if (userMode == RayConfig.USER_AUTO) {
                "Встроенные списки и ваши подписки, автоматический выбор узла."
            } else {
                "Только ваши подписки и ключи: выбор узла и пинг вручную."
            },
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
        )

        SectionTitle("Движок")
        ChipRow(
            options = listOf(
                RayConfig.ENGINE_AUTO to "Авто",
                XrayCatalog.ENGINE_XRAY to "Xray",
                XrayCatalog.ENGINE_SINGBOX to "sing-box",
            ),
            selected = engine,
            enabled = enabled,
            onSelect = onEngine,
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
            Text(
                "Трафик Ray проходит через WARP ${RayConfig.warpTransportLabel(warpTransport)}.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
        } else if (protection == RayConfig.PROTECT_CDN) {
            SwitchRow(
                title = "Ротация CDN",
                checked = settings.rayCdnRotate,
                enabled = enabled,
                onChange = onCdnRotate,
            )
            Text(
                "WS-узлы раскрываются по edge-адресам Cloudflare, балансер сам переключает рабочие.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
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
        Text(
            when (balancer) {
                RayConfig.BALANCER_URLTEST -> "Проверка задержки и автопереключение на лучший узел."
                RayConfig.BALANCER_MANUAL -> "Используется выбранный узел; смена — в профилях Ray."
                else -> "Автоподбор по задержке с пассивной памятью и повторами."
            },
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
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
    onYandexProxy: (Boolean) -> Unit,
    onAutoUpdate: (Boolean) -> Unit,
    onRefresh: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val mode = XrayCatalog.normalizeMode(settings.xrayMode)
    val stateText = when {
        refresh.busy -> "Обновление списков…"
        status.isNotBlank() -> status
        refresh.error.isNotBlank() -> refresh.error
        refresh.lastSuccessMs > 0 -> "Списки ключей готовы"
        else -> "Списки ключей ещё не загружены"
    }
    val stateTone = if (refresh.error.isNotBlank() && status.isBlank()) colors.error else colors.onSurfaceVariant
    AppSectionCard(verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
        if (mode != XrayCatalog.MODE_WIFI) {
            SwitchRow(
                title = "Yandex-канал для LTE",
                checked = settings.xrayYandexProxy,
                enabled = enabled,
                onChange = onYandexProxy,
            )
        }
        SwitchRow(
            title = "Автообновление",
            checked = settings.xrayAutoUpdate,
            enabled = true,
            onChange = onAutoUpdate,
        )
        Text(stateText, style = MaterialTheme.typography.labelSmall, color = stateTone)
        AppSecondaryButton(
            text = if (refresh.busy) "Обновление…" else "Обновить списки",
            onClick = onRefresh,
            enabled = !refresh.busy && enabled,
            icon = Icons.Filled.Refresh,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
internal fun RayProfilesSummaryCard(
    subscriptions: Int,
    keys: Int,
    nodes: Int,
    onOpen: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    AppSectionCard(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Профили Ray",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
        }
        Text(
            "Подписок: $subscriptions · ключей: $keys · узлов: $nodes",
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
        )
        AppSecondaryButton(
            text = "Открыть профили Ray",
            onClick = onOpen,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
internal fun RayRoutingCard(onOpenRouting: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    AppSectionCard(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Маршрутизация",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
        }
        Text(
            "Локальные сети и исключения идут напрямую, остальной трафик — через выбранный ключ.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
        )
        AppSecondaryButton(
            text = "Открыть исключения",
            onClick = onOpenRouting,
            icon = Icons.Filled.Tune,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
