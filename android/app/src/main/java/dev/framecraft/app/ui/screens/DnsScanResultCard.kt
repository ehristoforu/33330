package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.framecraft.app.data.Profile
import dev.framecraft.app.dns.DnsScanState
import dev.framecraft.app.ui.components.AppPrimaryButton
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.components.AppSectionCard

@Composable
internal fun DnsScanResultCard(
    scan: DnsScanState,
    selectedProfile: Profile?,
    onSave: () -> Unit,
    onApply: (List<String>) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    AppSectionCard(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    UiText.get(R.string.ui_rezultat_skanirovaniya),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                )
                val phaseLabel = when (scan.phase) {
                    "completed" -> UiText.get(R.string.ui_gotovo)
                    "failed" -> UiText.get(R.string.ui_oshibka)
                    "cancelled" -> UiText.get(R.string.ui_ostanovleno)
                    else -> UiText.get(R.string.ui_vypolnyaetsya)
                }
                val engineSuffix = if (scan.engine.isNotBlank()) " · ${scan.engine}" else ""
                Text(
                    phaseLabel + engineSuffix,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (scan.phase == "failed") colors.error else colors.onSurfaceVariant,
                )
            }
            Text(
                "${scan.completed.coerceAtMost(scan.total)}/${scan.total}",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSurfaceVariant,
            )
        }
        if (scan.total > 0) {
            LinearProgressIndicator(
                progress = { scan.fraction.coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(5.dp),
            )
        } else if (scan.running) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(5.dp))
        }
        Text(
            UiText.get(R.string.ui_rabochih_otkloneno, scan.valid, scan.rejected),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = if (scan.valid > 0) colors.primary else colors.onSurfaceVariant,
        )
        if (scan.message.isNotBlank()) {
            Text(
                scan.message,
                style = MaterialTheme.typography.bodySmall,
                color = if (scan.phase == "failed") colors.error else colors.onSurfaceVariant,
            )
        }
        if (scan.testingPaths.isNotEmpty() && scan.running) {
            Text(
                UiText.get(R.string.ui_proveryayutsya, scan.testingPaths.takeLast(4).joinToString(", ")),
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (scan.workingPaths.isNotEmpty()) {
            ResultList(UiText.get(R.string.ui_rabochie_puti), scan.workingPaths, colors.primary)
        }
        if (scan.validResolvers.isNotEmpty()) {
            ResultList(UiText.get(R.string.ui_rabochie_rezolvery_2e08d4), scan.validResolvers, colors.primary)
        }
        if (scan.rejectedResolvers.isNotEmpty()) {
            ResultList(UiText.get(R.string.ui_otklonennye), scan.rejectedResolvers.take(30), colors.error)
        }
        if (!scan.running && scan.validResolvers.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                AppSecondaryButton(
                    text = UiText.get(R.string.ui_sohranit_spisok),
                    onClick = onSave,
                    modifier = Modifier.weight(1f),
                )
                AppPrimaryButton(
                    text = if (selectedProfile == null) UiText.get(R.string.ui_vyberite_profil) else UiText.get(R.string.ui_primenit),
                    onClick = { onApply(scan.validResolvers) },
                    enabled = selectedProfile != null,
                    modifier = Modifier.weight(1f),
                )
            }
            val profileName = selectedProfile?.let { it.name.ifBlank { it.protocol } } ?: UiText.get(R.string.ui_ne_vybran)
        }
    }
}

@Composable
private fun ResultList(title: String, items: List<String>, tone: Color) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = MaterialTheme.typography.labelSmall, color = tone, fontWeight = FontWeight.SemiBold)
        Text(
            items.joinToString("\n"),
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 12,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
