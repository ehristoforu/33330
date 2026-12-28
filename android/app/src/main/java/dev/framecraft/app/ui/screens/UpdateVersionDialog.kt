package dev.framecraft.app.ui.screens

import dev.framecraft.app.ui.components.tactileClick

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.components.BlurBehindWindow
import dev.framecraft.app.ui.components.Pill
import dev.framecraft.app.ui.components.dialogEnter
import dev.framecraft.app.ui.components.glassPanelColor
import dev.framecraft.app.ui.theme.AppShapes
import dev.framecraft.app.update.AppUpdate
import dev.framecraft.app.update.ReleaseInfo
import dev.framecraft.app.update.UpdateDownloadState
import dev.framecraft.app.update.UpdatePhase

@Composable
internal fun UpdateVersionDialog(
    releases: List<ReleaseInfo>,
    current: String,
    selectedVersion: String,
    checking: Boolean,
    onSelect: (ReleaseInfo) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val visible = remember(releases, current) {
        releases.filter { AppUpdate.compareVersions(it.version, current) >= 0 }
    }
    val newerCount = remember(visible, current) {
        visible.count { AppUpdate.isNewerVersion(it.version, current) }
    }
    Dialog(onDismissRequest = onDismiss) {
        BlurBehindWindow()
        Surface(
            shape = AppShapes.alert,
            color = glassPanelColor(colors.surfaceContainerHigh),
            contentColor = colors.onSurface,
            tonalElevation = 0.dp,
            modifier = Modifier.dialogEnter().fillMaxWidth().padding(horizontal = 16.dp),
        ) {
            Column(Modifier.padding(16.dp)) {
                Text("Версии", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                Text(
                    "Установлена $current",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                if (visible.isEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxWidth().height(120.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            if (checking) "Загрузка списка версий…" else if (releases.isEmpty()) "Не удалось загрузить список версий" else "Доступных версий нет",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                } else {
                    if (newerCount == 0) {
                        Text(
                            "Новых версий нет",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(8.dp))
                    }
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        items(visible, key = { it.version }) { release ->
                            VersionRow(
                                release = release,
                                current = current,
                                selected = selectedVersion == release.version,
                                installable = AppUpdate.isNewerVersion(release.version, current),
                                latest = release.version == visible.firstOrNull()?.version,
                                onClick = { onSelect(release) },
                            )
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                AppSecondaryButton(
                    text = "Закрыть",
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun VersionRow(
    release: ReleaseInfo,
    current: String,
    selected: Boolean,
    installable: Boolean,
    latest: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val installed = release.version == current
    val dimmed = !installable && !installed
    Surface(
        shape = AppShapes.md,
        color = if (selected) colors.primary.copy(alpha = 0.14f) else colors.surfaceContainerHighest.copy(alpha = 0.45f),
        contentColor = colors.onSurface,
        tonalElevation = 0.dp,
        modifier = Modifier
            .fillMaxWidth()
            .tactileClick(enabled = installable) { onClick() },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        "v${release.version}",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = if (dimmed) colors.onSurfaceVariant else colors.onSurface,
                    )
                    if (release.prerelease) Pill("pre-release")
                }
                val badges = buildList {
                    if (installed) add("установлена")
                    if (latest) add("новейшая")
                    if (selected) add("выбрана")
                    if (!installable && !installed) add("старее установленной")
                }
                val date = releaseDateLabel(release.publishedAt)
                val details = listOfNotNull(
                    date.takeIf { it.isNotBlank() },
                    badges.joinToString(" · ").takeIf { it.isNotBlank() },
                ).joinToString(" · ")
                if (details.isNotBlank()) {
                    Text(
                        details,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (selected) {
                Text("✓", color = colors.primary)
            } else if (installable) {
                Text(
                    "Выбрать",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.primary,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }
    }
}

internal fun releaseDateLabel(raw: String): String {
    val date = raw.take(10)
    if (date.length != 10) return ""
    val parts = date.split('-')
    if (parts.size != 3) return date
    return "${parts[2]}.${parts[1]}.${parts[0]}"
}

internal fun downloadStatusText(state: UpdateDownloadState): String = when (state.phase) {
    UpdatePhase.VERIFYING -> "Проверка SHA-256…"
    else -> buildString {
        append("Скачивание ${state.progress}%")
        append(" · ${formatBytes(state.downloaded)}")
        if (state.total > 0L) append(" из ${formatBytes(state.total)}")
    }
}

internal fun formatReleaseNotes(raw: String): String =
    raw.trim().replace("\r\n", "\n").lines().map { line ->
        val t = line.trim()
        when {
            t.startsWith("- ") || t.startsWith("* ") -> "• " + t.drop(2).trim()
            t.startsWith("### ") -> t.removePrefix("### ").trim()
            t.startsWith("## ") -> t.removePrefix("## ").trim()
            t.startsWith("# ") -> t.removePrefix("# ").trim()
            else -> t
        }
    }.filter { it.isNotBlank() }.joinToString("\n")
