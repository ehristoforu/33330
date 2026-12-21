package dev.framecraft.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.framecraft.app.base.BaseStrategy
import dev.framecraft.app.base.NetworkTestReport
import dev.framecraft.app.base.NetworkTestRunner
import dev.framecraft.app.ui.components.AppSectionCard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun NetworkTestSheet(
    visible: Boolean,
    strategy: BaseStrategy?,
    onDismiss: () -> Unit,
) {
    if (!visible) return
    val ctx = LocalContext.current
    var nonce by remember { mutableIntStateOf(0) }
    var running by remember { mutableStateOf(true) }
    var report by remember { mutableStateOf<NetworkTestReport?>(null) }

    LaunchedEffect(visible, nonce) {
        running = true
        report = null
        report = runCatching {
            withContext(Dispatchers.IO) { NetworkTestRunner.run(ctx, strategy) }
        }.getOrNull()
        running = false
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Тест сети") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                if (running) {
                    Text("Проверка каналов…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                val current = report
                if (current != null) {
                    AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        current.channels.forEach { channel ->
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(channel.title, style = MaterialTheme.typography.titleSmall)
                                    Text(channel.detail, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Text(
                                    if (channel.ok) "${channel.rttMs} мс" else "FAIL",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (channel.ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                    }
                    val verdict = when (current.recommendation) {
                        "base" -> "Базовый канал работает. Можно подключаться."
                        "whitelist" -> "Базовый канал не отвечает, но прямые ресурсы доступны. Возможно, сеть временно ограничена."
                        else -> "Нет доступных каналов. Проверьте подключение к сети."
                    }
                    Text(verdict, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
                } else if (!running) {
                    Text("Тест не выполнен", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { nonce++ }, enabled = !running) { Text("Повторить") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Закрыть") }
        },
    )
}
