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
internal fun UpdatesSettingsCategory() {
    val ctx = LocalContext.current
    val current = BuildConfig.VERSION_NAME
    val download by UpdateDownloader.state.collectAsStateWithLifecycle()
    val releases by UpdateCenter.releases.collectAsStateWithLifecycle()
    val selected by UpdateCenter.selected.collectAsStateWithLifecycle()
    val checking by UpdateCenter.checking.collectAsStateWithLifecycle()
    val error by UpdateCenter.error.collectAsStateWithLifecycle()
    val lastCheckedAt by UpdateCenter.lastCheckedAt.collectAsStateWithLifecycle()
    var showVersions by remember { mutableStateOf(false) }
    var actionMessage by remember { mutableStateOf("") }
    val colors = MaterialTheme.colorScheme
    val timeFormat = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            runCatching { UpdateDownloader.restore(ctx) }
            val restored = UpdateDownloader.state.value.release
            if (restored != null && !AppUpdate.isNewerVersion(restored.version, current)) {
                runCatching { UpdateDownloader.cancel(ctx) }
            }
            runCatching { UpdateCenter.restore(ctx, current) }
        }
        UpdateCenter.ensureFresh(ctx, current)
        while (isActive) {
            delay(180_000L)
            UpdateCenter.refresh(ctx, current)
        }
    }

    val latest = remember(releases) { releases.firstOrNull { !it.prerelease } ?: releases.firstOrNull() }
    val target = selected ?: latest
    val hasUpdate = target != null && AppUpdate.isNewerVersion(target.version, current)
    val matches = target != null && download.release?.apkUrl == target.apkUrl
    val dl = if (matches) download else UpdateDownloadState()

    Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
        SettingsCard(UiText.get(R.string.ui_obnovleniya)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        UiText.get(R.string.ui_ustanovlena_versiya),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                    Text(
                        current,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                when {
                    checking && releases.isEmpty() -> Pill(UiText.get(R.string.ui_proverka_25baf6), tone = colors.onSurfaceVariant)
                    hasUpdate && target != null -> Pill(UiText.get(R.string.ui_novoe, target.version))
                    latest != null || releases.isNotEmpty() -> Pill(UiText.get(R.string.ui_aktualno), tone = FrameCraftColors.connected)
                }
            }

            if (hasUpdate && target != null) {
                SettingDivider()
                Surface(
                    color = colors.surfaceContainerHighest.copy(alpha = 0.45f),
                    contentColor = colors.onSurface,
                    shape = AppShapes.md,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                UiText.get(R.string.ui_est_obnovlenie),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                            if (target.prerelease) Pill("pre-release")
                        }
                        Text(
                            UiText.get(R.string.ui_versiya_7fae6b, target.version),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        val date = releaseDateLabel(target.publishedAt)
                        if (date.isNotBlank()) {
                            Text(
                                UiText.get(R.string.ui_opublikovana, date),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant,
                            )
                        }
                    }
                }
                if (dl.phase == UpdatePhase.IDLE || dl.phase == UpdatePhase.FAILED) {
                    AppPrimaryButton(
                        text = UiText.get(R.string.ui_skachat_i_ustanovit),
                        onClick = {
                            actionMessage = ""
                            UpdateDownloader.start(ctx, target)
                        },
                        enabled = !download.active,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            } else if (!checking && releases.isNotEmpty()) {
                SettingDivider()
                Text(
                    UiText.get(R.string.ui_ustanovlena_poslednyaya_versiya),
                    style = MaterialTheme.typography.bodyMedium,
                )
            } else if (!checking && releases.isEmpty() && error.isBlank()) {
                SettingDivider()
                Text(
                    UiText.get(R.string.ui_nazhmite_proverit_dlya_poiska_obnovleniy),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }

            if (checking) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    color = colors.primary,
                    trackColor = colors.surfaceContainerHighest,
                )
            }
            when {
                error.isNotBlank() -> Text(
                    UiText.get(R.string.ui_oshibka_proverki, error),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.error,
                )
                !checking && lastCheckedAt > 0L -> Text(
                    UiText.get(R.string.ui_provereno_v, timeFormat.format(Date(lastCheckedAt))),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
            if (actionMessage.isNotBlank()) {
                Text(
                    actionMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.error,
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                AppSecondaryButton(
                    text = if (checking) UiText.get(R.string.ui_proverka) else UiText.get(R.string.ui_proverit),
                    onClick = {
                        actionMessage = ""
                        UpdateCenter.refresh(ctx, current)
                    },
                    enabled = !checking,
                    modifier = Modifier.weight(1f),
                )
                AppSecondaryButton(
                    text = if (releases.isEmpty()) UiText.get(R.string.ui_versii) else UiText.get(R.string.ui_versii_f13799, releases.size),
                    onClick = {
                        showVersions = true
                        if (releases.isEmpty() && !checking) UpdateCenter.refresh(ctx, current)
                    },
                    enabled = !checking || releases.isNotEmpty(),
                    modifier = Modifier.weight(1f),
                )
            }
        }

        if (dl.phase != UpdatePhase.IDLE) {
            SettingsCard(UiText.get(R.string.ui_zagruzka_2cadf4)) {
                DownloadControls(
                    ctx = ctx,
                    state = dl,
                    onMessage = { actionMessage = it },
                )
            }
        }

        val notesRelease = if (matches && dl.phase == UpdatePhase.READY) dl.release else target
        val notes = notesRelease?.notes?.trim().orEmpty()
        if (notes.isNotBlank() && notes != "null") {
            SettingsCard(UiText.get(R.string.ui_chto_novogo, notesRelease?.version.orEmpty())) {
                Text(
                    formatReleaseNotes(notes),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    lineHeight = 18.sp,
                )
            }
        }
    }

    if (showVersions) {
        UpdateVersionDialog(
            releases = releases,
            current = current,
            selectedVersion = target?.version.orEmpty(),
            checking = checking,
            onSelect = {
                actionMessage = ""
                UpdateCenter.select(ctx, it)
                showVersions = false
            },
            onDismiss = { showVersions = false },
        )
    }
}

@Composable
private fun DownloadControls(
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
