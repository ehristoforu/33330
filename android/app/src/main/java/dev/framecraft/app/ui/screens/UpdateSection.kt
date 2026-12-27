package dev.framecraft.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.framecraft.app.ui.components.AppPrimaryButton
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.theme.AppShapes
import dev.framecraft.app.update.AppUpdate
import dev.framecraft.app.update.UpdateCenter
import dev.framecraft.app.update.UpdateDownloader
import dev.framecraft.app.update.UpdatePhase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@Composable
internal fun UpdateSection() {
    val ctx = LocalContext.current
    val download by UpdateDownloader.state.collectAsState()
    val releases by UpdateCenter.releases.collectAsState()
    val selected by UpdateCenter.selected.collectAsState()
    val checking by UpdateCenter.checking.collectAsState()
    val message by UpdateCenter.message.collectAsState()
    var showVersions by remember { mutableStateOf(false) }
    val current = remember {
        runCatching {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName.orEmpty()
        }.getOrDefault("")
    }
    val colors = MaterialTheme.colorScheme

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            runCatching { UpdateDownloader.restore(ctx) }
            runCatching { UpdateCenter.restore(ctx) }
        }
    }

    fun refresh() {
        UpdateCenter.refresh(ctx, current)
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            AppSecondaryButton(
                text = "Проверить",
                onClick = { refresh() },
                enabled = !checking && !download.active,
                modifier = Modifier.weight(1f),
            )
            AppSecondaryButton(
                text = if (releases.isEmpty()) "Версии" else "Версии (${releases.size})",
                onClick = {
                    showVersions = true
                    if (releases.isEmpty() && !checking) refresh()
                },
                enabled = !download.active,
                modifier = Modifier.weight(1f),
            )
        }

        val active = download.release ?: selected
        Text(
            if (active != null) {
                "Версия ${active.version}${if (AppUpdate.isNewerVersion(active.version, current)) " · доступно обновление" else ""}" +
                    if (active.prerelease) " · pre-release" else ""
            } else {
                "Установлено: $current"
            },
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            color = if (active != null) colors.onSurface else colors.onSurfaceVariant,
        )

        when (download.phase) {
            UpdatePhase.RUNNING, UpdatePhase.VERIFYING -> {
                LinearProgressIndicator(
                    progress = { download.progress / 100f },
                    modifier = Modifier.fillMaxWidth(),
                    color = colors.primary,
                    trackColor = colors.surfaceContainerHighest,
                )
                Text(downloadStatusText(download), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                AppPrimaryButton(
                    text = "Пауза",
                    onClick = { UpdateDownloader.pause() },
                    enabled = download.phase == UpdatePhase.RUNNING,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            UpdatePhase.PAUSED -> {
                if (download.total > 0L) {
                    LinearProgressIndicator(
                        progress = { download.progress / 100f },
                        modifier = Modifier.fillMaxWidth(),
                        color = colors.primary,
                        trackColor = colors.surfaceContainerHighest,
                    )
                }
                val status = download.error.ifBlank {
                    if (download.total > 0L) {
                        "Пауза · ${download.progress}% · ${formatBytes(download.downloaded)} из ${formatBytes(download.total)}"
                    } else {
                        "Пауза"
                    }
                }
                Text(status, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    AppPrimaryButton(
                        text = "Продолжить",
                        onClick = {
                            val release = download.release
                            if (release != null && release.apkUrl != active?.apkUrl) {
                                UpdateDownloader.start(ctx, release)
                            } else {
                                UpdateDownloader.resume(ctx)
                            }
                        },
                        modifier = Modifier.weight(1f),
                    )
                    AppSecondaryButton(
                        text = "Отменить",
                        onClick = { UpdateDownloader.cancel(ctx) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            UpdatePhase.READY -> {
                Text(
                    "Скачано · ${download.release?.version.orEmpty()} · ${formatBytes(download.downloaded)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    AppPrimaryButton(
                        text = "Установить",
                        onClick = {
                            val file = File(download.filePath)
                            if (!file.isFile) {
                                UpdateCenter.setMessage("Файл обновления не найден")
                                return@AppPrimaryButton
                            }
                            runCatching { AppUpdate.install(ctx, file) }
                                .onFailure { UpdateCenter.setMessage("Установка: ${it.message}") }
                        },
                        modifier = Modifier.weight(1f),
                    )
                    AppSecondaryButton(
                        text = "Удалить",
                        onClick = {
                            UpdateDownloader.cancel(ctx)
                            UpdateCenter.setMessage("")
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            else -> {
                AppPrimaryButton(
                    text = "Скачать и установить",
                    onClick = { active?.let { UpdateDownloader.start(ctx, it) } },
                    enabled = active != null && !download.active,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        if (message.isNotBlank()) {
            Text(message, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }

        val notesRelease = download.release ?: selected
        val notes = notesRelease?.notes?.trim().orEmpty()
        if (notes.isNotBlank() && notes != "null") {
            Surface(
                color = colors.surfaceContainerHighest.copy(alpha = 0.5f),
                contentColor = colors.onSurface,
                shape = AppShapes.md,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        "Что нового · ${notesRelease?.version.orEmpty()}",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        formatReleaseNotes(notes),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        lineHeight = 18.sp,
                    )
                }
            }
        }
    }

    if (showVersions) {
        UpdateVersionDialog(
            releases = releases,
            current = current,
            selectedVersion = selected?.version.orEmpty(),
            checking = checking,
            onSelect = {
                UpdateCenter.select(ctx, it)
                showVersions = false
            },
            onDismiss = { showVersions = false },
        )
    }
}
