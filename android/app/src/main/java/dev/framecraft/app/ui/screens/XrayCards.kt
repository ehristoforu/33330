package dev.framecraft.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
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
import dev.framecraft.app.ui.components.HintText
import dev.framecraft.app.ui.components.ProtocolChip
import dev.framecraft.app.xray.XrayCatalog
import dev.framecraft.app.xray.XrayRefreshState

@Composable
internal fun XrayModeCard(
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
    val modes = listOf(
        XrayCatalog.MODE_AUTO to XrayCatalog.label(XrayCatalog.MODE_AUTO),
        XrayCatalog.MODE_WIFI to XrayCatalog.label(XrayCatalog.MODE_WIFI),
        XrayCatalog.MODE_LTE to XrayCatalog.label(XrayCatalog.MODE_LTE),
    )
    val description = when (XrayCatalog.normalizeMode(settings.xrayMode)) {
        XrayCatalog.MODE_WIFI -> "Подбор ключей для Wi-Fi сетей."
        XrayCatalog.MODE_LTE -> "Подбор ключей для мобильных сетей."
        else -> "Следит за сетью и сам выбирает набор ключей."
    }
    val stateText = when {
        refresh.busy -> "Обновление списков…"
        status.isNotBlank() -> status
        refresh.error.isNotBlank() -> refresh.error
        refresh.lastSuccessMs > 0 -> "Списки ключей готовы"
        else -> "Списки ключей ещё не загружены"
    }
    val stateTone = if (refresh.error.isNotBlank() && status.isBlank()) colors.error else colors.onSurfaceVariant

    AppSectionCard(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Режим", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            modes.forEach { (key, title) ->
                ProtocolChip(
                    label = title,
                    selected = XrayCatalog.normalizeMode(settings.xrayMode) == key,
                    enabled = enabled,
                    modifier = Modifier.weight(1f),
                    onClick = { onMode(key) },
                )
            }
        }
        Text(description, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)

        if (XrayCatalog.normalizeMode(settings.xrayMode) != XrayCatalog.MODE_WIFI) {
            SwitchRow(
                title = "Yandex-прокси для LTE",
                checked = settings.xrayYandexProxy,
                enabled = enabled,
                onChange = onYandexProxy,
            )
            HintText("Зарубежные списки загружаются через translated.turbopages.org; российские домены напрямую.")
        }

        SwitchRow(
            title = "Автообновление",
            checked = settings.xrayAutoUpdate,
            enabled = true,
            onChange = onAutoUpdate,
        )

        Text(stateText, style = MaterialTheme.typography.labelSmall, color = stateTone)

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            AppSecondaryButton(
                text = if (refresh.busy) "Обновление…" else "Обновить ключи",
                onClick = onRefresh,
                enabled = !refresh.busy && enabled,
                icon = Icons.Filled.Refresh,
                modifier = Modifier.weight(1f),
            )
        }
        HintText("Балансировщик сам проверяет ключи настоящими запросами и переключается при отвале.")
    }
}

@Composable
internal fun XrayRoutingCard(onOpenRouting: () -> Unit) {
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
