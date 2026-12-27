package dev.framecraft.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.framecraft.app.connect.ParsedVpnConfig
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.components.HintText

@Composable
internal fun AwgProfileSection(
    profile: ParsedVpnConfig?,
    enabled: Boolean,
    onImport: () -> Unit,
    onClear: () -> Unit,
) {
    Text("Профиль WARP / AWG", style = MaterialTheme.typography.labelMedium)
    if (profile != null) {
        Text(
            "Загружен: ${profile.label} · ${profile.endpoint}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 2,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            AppSecondaryButton(
                text = "Заменить",
                onClick = onImport,
                enabled = enabled,
                modifier = Modifier.weight(1f),
                height = 44.dp,
            )
            AppSecondaryButton(
                text = "Сбросить",
                onClick = onClear,
                enabled = enabled,
                modifier = Modifier.weight(1f),
                height = 44.dp,
            )
        }
    } else {
        Text(
            "Ключ WARP создаётся автоматически",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
        AppSecondaryButton(
            text = "Импорт конфига .conf",
            onClick = onImport,
            enabled = enabled,
            modifier = Modifier.fillMaxWidth(),
            height = 44.dp,
        )
    }
    HintText("Поддерживаются WireGuard и AmneziaWG (.conf). Свой профиль заменяет автоматический ключ и точку входа.", maxLines = 2)
}
