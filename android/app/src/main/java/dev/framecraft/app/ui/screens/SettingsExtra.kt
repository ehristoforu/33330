package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.font.FontWeight
import dev.framecraft.app.ui.components.AppPrimaryButton

@Composable
internal fun ResetSettingsDialog(onCancel: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(UiText.get(R.string.ui_sbrosit_nastroyki_f34d51), fontWeight = FontWeight.SemiBold) },
        text = {
            Text(
                UiText.get(R.string.ui_parametry_sbrosyatsya_profili_servery_i_akkaunty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        confirmButton = { AppPrimaryButton(text = UiText.get(R.string.ui_sbrosit), onClick = onConfirm) },
        dismissButton = { TextButton(onClick = onCancel) { Text(UiText.get(R.string.ui_otmena)) } },
    )
}
