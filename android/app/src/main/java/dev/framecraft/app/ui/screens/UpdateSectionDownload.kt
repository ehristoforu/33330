package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText
import android.content.Context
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.framecraft.app.BuildConfig
import dev.framecraft.app.ui.components.AppPrimaryButton
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.components.Pill
import dev.framecraft.app.ui.theme.AppShapes
import dev.framecraft.app.ui.theme.FrameCraftColors
import dev.framecraft.app.update.AppUpdate
import dev.framecraft.app.update.UpdateCenter
import dev.framecraft.app.update.UpdateDownloadState
import dev.framecraft.app.update.UpdateDownloader
import dev.framecraft.app.update.UpdatePhase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun DownloadControls(
    ctx: Context,
    state: UpdateDownloadState,
    onMessage: (String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    when (state.phase) {
        UpdatePhase.RUNNING, UpdatePhase.VERIFYING -> {
            LinearProgressIndicator(
                progress = { if (state.phase == UpdatePhase.VERIFYING) 1f else state.progress / 100f },
                modifier = Modifier.fillMaxWidth(),
                color = colors.primary,
                trackColor = colors.surfaceContainerHighest,
            )
            Text(
                downloadStatusText(state),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                AppPrimaryButton(
                    text = UiText.get(R.string.ui_pauza),
                    onClick = { UpdateDownloader.pause() },
                    enabled = state.phase == UpdatePhase.RUNNING,
                    modifier = Modifier.weight(1f),
                )
                AppSecondaryButton(
                    text = UiText.get(R.string.ui_otmenit),
                    onClick = { UpdateDownloader.cancel(ctx) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
        UpdatePhase.PAUSED -> {
            if (state.total > 0L) {
                LinearProgressIndicator(
                    progress = { state.progress / 100f },
                    modifier = Modifier.fillMaxWidth(),
                    color = colors.primary,
                    trackColor = colors.surfaceContainerHighest,
                )
            }
            val status = state.error.ifBlank {
                if (state.total > 0L) {
                    UiText.get(R.string.ui_pauza_iz, state.progress, formatBytes(state.downloaded), formatBytes(state.total))
                } else {
                    UiText.get(R.string.ui_pauza)
                }
            }
            Text(
                status,
                style = MaterialTheme.typography.bodySmall,
                color = if (state.error.isNotBlank()) colors.error else colors.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                AppPrimaryButton(
                    text = UiText.get(R.string.ui_prodolzhit),
                    onClick = { UpdateDownloader.resume(ctx) },
                    modifier = Modifier.weight(1f),
                )
                AppSecondaryButton(
                    text = UiText.get(R.string.ui_otmenit),
                    onClick = { UpdateDownloader.cancel(ctx) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
        UpdatePhase.READY -> {
            Text(
                UiText.get(R.string.ui_skachano, state.release?.version.orEmpty(), formatBytes(state.downloaded)),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                AppPrimaryButton(
                    text = UiText.get(R.string.ui_ustanovit),
                    onClick = {
                        val file = File(state.filePath)
                        if (!file.isFile) {
                            onMessage(UiText.get(R.string.ui_fayl_obnovleniya_ne_nayden))
                            return@AppPrimaryButton
                        }
                        runCatching { AppUpdate.install(ctx, file) }
                            .onFailure { onMessage(UiText.get(R.string.ui_ustanovka, it.message)) }
                    },
                    modifier = Modifier.weight(1f),
                )
                AppSecondaryButton(
                    text = UiText.get(R.string.ui_udalit),
                    onClick = { UpdateDownloader.cancel(ctx) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
        UpdatePhase.FAILED -> {
            Text(
                state.error.ifBlank { UiText.get(R.string.ui_zagruzka_ne_udalas) },
                style = MaterialTheme.typography.bodySmall,
                color = colors.error,
            )
            AppSecondaryButton(
                text = UiText.get(R.string.ui_otmenit),
                onClick = { UpdateDownloader.cancel(ctx) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        else -> Unit
    }
}
