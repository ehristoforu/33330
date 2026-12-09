package dev.framecraft.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.framecraft.app.update.AppUpdate
import dev.framecraft.app.update.ReleaseInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun UpdateSection() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf<ReleaseInfo?>(null) }
    var status by remember { mutableStateOf("") }
    var progress by remember { mutableIntStateOf(-1) }
    val current = remember {
        runCatching {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName.orEmpty()
        }.getOrDefault("")
    }

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        OutlinedButton(
            onClick = {
                busy = true
                status = "Проверяю GitHub…"
                scope.launch {
                    val res = withContext(Dispatchers.IO) { AppUpdate.fetchLatest() }
                    res.onSuccess { r ->
                        info = if (AppUpdate.isNewerVersion(r.version, current)) r else null
                        status = if (info == null) {
                            "Установлена последняя версия ($current)"
                        } else {
                            "Доступна ${r.version}"
                        }
                    }.onFailure { status = "Ошибка проверки: ${it.message}" }
                    busy = false
                }
            },
            enabled = !busy,
            modifier = Modifier.weight(1f),
        ) { Text("Проверить") }
        Button(
            onClick = {
                val r = info ?: return@Button
                busy = true
                progress = 0
                status = "Скачиваю ${r.version}…"
                scope.launch {
                    val res = withContext(Dispatchers.IO) {
                        AppUpdate.download(ctx, r) { p -> progress = p }
                    }
                    res.onSuccess { file ->
                        progress = 100
                        status = "Запускаю установку"
                        runCatching { withContext(Dispatchers.Main) { AppUpdate.install(ctx, file) } }
                            .onFailure { status = "Установка: ${it.message}" }
                    }.onFailure { status = "Скачивание: ${it.message}" }
                    busy = false
                }
            },
            enabled = !busy && info != null,
            modifier = Modifier.weight(1f),
        ) { Text("Скачать и установить") }
    }
    if (busy && progress in 0..99) {
        LinearProgressIndicator(
            progress = { progress / 100f },
            modifier = Modifier.fillMaxWidth(),
        )
    }
    if (status.isNotBlank()) {
        Text(
            status,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
    info?.notes?.trim()?.takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }?.let {
        Text(
            it,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
