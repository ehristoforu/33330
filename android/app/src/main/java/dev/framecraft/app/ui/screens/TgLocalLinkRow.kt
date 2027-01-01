package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.framecraft.app.ui.components.AppPrimaryButton
import dev.framecraft.app.ui.components.AppSecondaryButton

@Composable
internal fun TgLocalLinkRow(
    link: String,
    statsOpen: Boolean,
    onOpen: () -> Unit,
    onCopy: () -> Unit,
    onRestart: () -> Unit,
    onToggleStats: () -> Unit,
) {
    Text(
        link.ifBlank { UiText.get(R.string.ui_ssylka_sozdaetsya) },
        style = MaterialTheme.typography.labelSmall,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            AppPrimaryButton(
                text = UiText.get(R.string.ui_v_telegram),
                onClick = onOpen,
                enabled = link.isNotBlank(),
                icon = Icons.Filled.Send,
                modifier = Modifier.weight(1f),
            )
            AppSecondaryButton(
                text = UiText.get(R.string.ui_ssylka),
                onClick = onCopy,
                enabled = link.isNotBlank(),
                modifier = Modifier.weight(1f),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            AppSecondaryButton(
                text = UiText.get(R.string.ui_perezapusk),
                onClick = onRestart,
                modifier = Modifier.weight(1f),
            )
            AppSecondaryButton(
                text = if (statsOpen) UiText.get(R.string.ui_svernut) else UiText.get(R.string.ui_statistika),
                onClick = onToggleStats,
                modifier = Modifier.weight(1f),
            )
        }
    }
}
