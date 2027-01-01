package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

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
                Text(UiText.get(R.string.ui_versii), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                Text(
                    UiText.get(R.string.ui_ustanovlena, current),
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
                            if (checking) UiText.get(R.string.ui_zagruzka_spiska_versiy) else if (releases.isEmpty()) UiText.get(R.string.ui_ne_udalos_zagruzit_spisok_versiy) else UiText.get(R.string.ui_dostupnyh_versiy_net),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                } else {
                    if (newerCount == 0) {
                        Text(
                            UiText.get(R.string.ui_novyh_versiy_net),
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
                    text = UiText.get(R.string.ui_zakryt),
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
                    if (installed) add(UiText.get(R.string.ui_ustanovlena_17e07b))
                    if (latest) add(UiText.get(R.string.ui_noveyshaya))
                    if (selected) add(UiText.get(R.string.ui_vybrana_6b8235))
                    if (!installable && !installed) add(UiText.get(R.string.ui_staree_ustanovlennoy))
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
                    UiText.get(R.string.ui_vybrat),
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
    UpdatePhase.VERIFYING -> UiText.get(R.string.ui_proverka_sha_256)
    else -> buildString {
        append(UiText.get(R.string.ui_skachivanie, state.progress))
        append(" · ${formatBytes(state.downloaded)}")
        if (state.total > 0L) append(UiText.get(R.string.ui_iz_5b31dd, formatBytes(state.total)))
    }
}

internal fun formatReleaseNotes(raw: String): String =
    stripVerificationBlocks(raw.trim().replace("\r\n", "\n")).lines().map { line ->
        val t = line.trim()
        when {
            t.startsWith("- ") || t.startsWith("* ") -> "• " + t.drop(2).trim()
            t.startsWith("### ") -> t.removePrefix("### ").trim()
            t.startsWith("## ") -> t.removePrefix("## ").trim()
            t.startsWith("# ") -> t.removePrefix("# ").trim()
            else -> t
        }
    }.filter { it.isNotBlank() }.joinToString("\n")

private fun stripVerificationBlocks(text: String): String {
    val out = StringBuilder()
    var skipping = false
    text.lines().forEach { line ->
        val t = line.trim()
        when {
            t == "<!-- framecraft:verify:start -->" -> skipping = true
            t == "<!-- framecraft:verify:end -->" -> skipping = false
            !skipping -> out.appendLine(line)
        }
    }
    return out.toString().trim()
}
