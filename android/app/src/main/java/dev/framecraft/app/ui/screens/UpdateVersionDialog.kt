package dev.framecraft.app.ui.screens

import dev.framecraft.app.ui.components.tactileClick

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import dev.framecraft.app.ui.components.BlurBehindWindow
import dev.framecraft.app.ui.components.dialogEnter
import dev.framecraft.app.ui.components.glassPanelColor
import dev.framecraft.app.ui.components.AppSecondaryButton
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
    Dialog(onDismissRequest = onDismiss) {
        BlurBehindWindow()
        Surface(
            shape = AppShapes.alert,
            color = glassPanelColor(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentColor = MaterialTheme.colorScheme.onSurface,
            tonalElevation = 0.dp,
            modifier = Modifier.dialogEnter().fillMaxWidth().padding(horizontal = 16.dp),
        ) {
            Column(Modifier.padding(16.dp)) {
                Text("Выбор версии", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(8.dp))
                if (releases.isEmpty()) {
                    Text(
                        if (checking) "Загрузка списка релизов…" else "Список пуст. Нажмите «Проверить».",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                        items(releases, key = { it.version }) { release ->
                            VersionRow(
                                release = release,
                                current = current,
                                selected = selectedVersion == release.version,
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
private fun VersionRow(release: ReleaseInfo, current: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().tactileClick(onClick = onClick).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(Modifier.weight(1f)) {
            val tags = buildList {
                if (release.version == current) add("установлена")
                if (AppUpdate.isNewerVersion(release.version, current)) add("новее")
                if (release.prerelease) add("pre-release")
                if (selected) add("выбрана")
            }
            Text(release.version, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            val date = release.publishedAt.take(10)
            val details = listOfNotNull(date.takeIf { it.length == 10 }, tags.joinToString(" · ").takeIf { it.isNotBlank() })
                .joinToString(" · ")
            if (details.isNotBlank()) {
                Text(
                    details,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (selected) Text("✓", color = MaterialTheme.colorScheme.primary)
    }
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
