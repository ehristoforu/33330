package dev.framecraft.app.ui.screens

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
        title = { Text("Сбросить настройки?", fontWeight = FontWeight.SemiBold) },
        text = {
            Text(
                "Параметры вернутся к значениям по умолчанию. Профили, серверы и аккаунты сохранятся.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        confirmButton = { AppPrimaryButton(text = "Сбросить", onClick = onConfirm) },
        dismissButton = { TextButton(onClick = onCancel) { Text("Отмена") } },
    )
}
