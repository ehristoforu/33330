package dev.framecraft.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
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
    onCopy: () -> Unit,
    onRestart: () -> Unit,
    onToggleStats: () -> Unit,
) {
    Text(
        link.ifBlank { "Ссылка создаётся…" },
        style = MaterialTheme.typography.labelSmall,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        AppPrimaryButton(
            text = "Ссылка",
            onClick = onCopy,
            enabled = link.isNotBlank(),
            modifier = Modifier.weight(1f),
        )
        AppSecondaryButton(
            text = "Перезапуск",
            onClick = onRestart,
            modifier = Modifier.weight(1f),
        )
        AppSecondaryButton(
            text = if (statsOpen) "Свернуть" else "Статистика",
            onClick = onToggleStats,
            modifier = Modifier.weight(1f),
        )
    }
}
