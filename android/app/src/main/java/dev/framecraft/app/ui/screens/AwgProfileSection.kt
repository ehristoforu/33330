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
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.framecraft.app.connect.ParsedVpnConfig
import dev.framecraft.app.ui.components.AppSecondaryButton

@Composable
internal fun AwgProfileSection(
    profile: ParsedVpnConfig?,
    enabled: Boolean,
    onImport: () -> Unit,
    onClear: () -> Unit,
) {
    Text(UiText.get(R.string.ui_profil_warp_awg), style = MaterialTheme.typography.labelMedium)
    if (profile != null) {
        Text(
            UiText.get(R.string.ui_zagruzhen, profile.label, profile.endpoint),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 2,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            AppSecondaryButton(
                text = UiText.get(R.string.ui_zamenit),
                onClick = onImport,
                enabled = enabled,
                modifier = Modifier.weight(1f),
                height = 44.dp,
            )
            AppSecondaryButton(
                text = UiText.get(R.string.ui_sbrosit),
                onClick = onClear,
                enabled = enabled,
                modifier = Modifier.weight(1f),
                height = 44.dp,
            )
        }
    } else {
        Text(
            UiText.get(R.string.ui_klyuch_warp_sozdaetsya_avtomaticheski),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
        AppSecondaryButton(
            text = UiText.get(R.string.ui_import_konfiga_conf),
            onClick = onImport,
            enabled = enabled,
            modifier = Modifier.fillMaxWidth(),
            height = 44.dp,
        )
    }
}
