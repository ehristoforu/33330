package dev.framecraft.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.framecraft.app.base.TgProxyBackground
import dev.framecraft.app.ui.components.AppPrimaryButton
import dev.framecraft.app.ui.components.AppSecondaryButton

@Composable
fun BackgroundAccessBanner(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    if (!TgProxyBackground.isRestricted(ctx)) return
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            "Система ограничивает фоновую работу — сервис может остановиться после сворачивания.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            AppPrimaryButton(
                text = "Разрешить фон",
                onClick = { TgProxyBackground.requestBackgroundAccess(ctx) },
                modifier = Modifier.weight(1f),
            )
            AppSecondaryButton(
                text = "Автозапуск",
                onClick = { TgProxyBackground.openAutostartSettings(ctx) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
fun BackgroundAccessSection(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val exempt = TgProxyBackground.isBatteryExempt(ctx)
    val restricted = !exempt
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Фоновая работа", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium, color = colors.primary)
        Text(
            if (restricted) "Ограничена системой (${TgProxyBackground.currentOem().label}): разрешите автозапуск и работу в фоне, чтобы сервис не останавливался."
            else "Ограничений батареи нет (${TgProxyBackground.currentOem().label}). Дополнительно можно включить автозапуск в прошивке.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            AppPrimaryButton(
                text = "Разрешить фон",
                onClick = { TgProxyBackground.requestBackgroundAccess(ctx) },
                modifier = Modifier.weight(1f),
            )
            AppSecondaryButton(
                text = "Автозапуск в прошивке",
                onClick = { TgProxyBackground.openAutostartSettings(ctx) },
                modifier = Modifier.weight(1f),
            )
        }
        if (!TgProxyBackground.isNotificationPermissionGranted(ctx)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                AppSecondaryButton(
                    text = "Разрешить уведомления",
                    onClick = { TgProxyBackground.openNotificationSettings(ctx) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
fun BackgroundOnboardingDialog(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val notifications = TgProxyBackground.isNotificationPermissionGranted(ctx)
    val exempt = TgProxyBackground.isBatteryExempt(ctx)
    val autostart = TgProxyBackground.isAutostartConfirmed(ctx)
    AlertDialog(
        onDismissRequest = {
            TgProxyBackground.markOnboardingCompleted(ctx)
            onDismiss()
        },
        title = { Text("Фоновая работа сервиса", fontWeight = FontWeight.Medium) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Чтобы Telegram-прокси и соединение стабильно работали в фоне, разрешите уведомления, работу без ограничений батареи и автозапуск.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                AppSecondaryButton(
                    text = if (notifications) "Уведомления разрешены" else "Разрешить уведомления",
                    onClick = {
                        TgProxyBackground.openNotificationSettings(ctx)
                        TgProxyBackground.markOnboardingCompleted(ctx)
                        onDismiss()
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                AppSecondaryButton(
                    text = if (exempt) "Батарея без ограничений" else "Снять ограничения батареи",
                    onClick = {
                        TgProxyBackground.requestBackgroundAccess(ctx)
                        TgProxyBackground.markOnboardingCompleted(ctx)
                        onDismiss()
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                AppSecondaryButton(
                    text = if (autostart) "Автозапуск отмечен" else "Настроить автозапуск",
                    onClick = {
                        TgProxyBackground.openAutostartSettings(ctx)
                        TgProxyBackground.markAutostartConfirmed(ctx)
                        TgProxyBackground.markOnboardingCompleted(ctx)
                        onDismiss()
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                TgProxyBackground.markOnboardingCompleted(ctx)
                onDismiss()
            }) { Text("Позже") }
        },
    )
}
