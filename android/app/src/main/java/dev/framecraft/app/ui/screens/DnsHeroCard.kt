package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.framecraft.app.data.Profile
import dev.framecraft.app.dns.DnsRuntimeState
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.components.ConnectionHeroCard
import dev.framecraft.app.ui.theme.FrameCraftColors

@Composable
fun DnsHeroCard(
    coreTitle: String,
    subtitle: String,
    coreRunning: Boolean,
    coreConnected: Boolean,
    coreError: Boolean,
    routerMessage: String,
    routerError: Boolean,
    runtime: DnsRuntimeState,
    cooldown: Int,
    profiles: List<Profile> = emptyList(),
    selectedProfile: Profile? = null,
    onSelectProfile: (Profile) -> Unit = {},
    onOpenProfiles: () -> Unit,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var profileMenu by remember { mutableStateOf(false) }
    val statusLabel = when {
        coreConnected -> UiText.get(R.string.ui_podklyucheno)
        coreRunning -> UiText.get(R.string.ui_podklyuchenie)
        coreError -> UiText.get(R.string.ui_oshibka)
        else -> UiText.get(R.string.ui_otklyucheno)
    }
    val tone = when {
        coreConnected -> FrameCraftColors.connected
        coreRunning -> colors.primary
        coreError -> colors.error
        else -> colors.onSurfaceVariant
    }
    val message = when {
        routerError && routerMessage.isNotBlank() -> routerMessage
        coreRunning && runtime.hasProgress -> runtime.phaseLabel + if (runtime.valid > 0) UiText.get(R.string.ui_rabochih, runtime.valid) else ""
        else -> ""
    }
    ConnectionHeroCard(
        title = coreTitle,
        subtitle = subtitle,
        statusLabel = statusLabel,
        statusTone = tone,
        secondaryLabel = UiText.get(R.string.ui_profili),
        onSecondary = onOpenProfiles,
        secondaryIcon = Icons.Filled.FolderOpen,
        primaryLabel = when {
            coreRunning -> UiText.get(R.string.ui_otmena)
            cooldown > 0 -> UiText.get(R.string.ui_podozhdite_s, cooldown)
            else -> UiText.get(R.string.ui_zapustit)
        },
        onPrimary = { if (coreRunning) onDisconnect() else onConnect() },
        primaryEnabled = coreRunning || cooldown == 0,
        primaryIcon = if (coreRunning) Icons.Filled.Stop else Icons.Filled.PowerSettingsNew,
        primaryContainerColor = if (coreRunning) colors.error else colors.primary,
        primaryContentColor = if (coreRunning) colors.onError else colors.onPrimary,
    ) {
        if (profiles.isNotEmpty() && selectedProfile != null) {
            Box(modifier = Modifier.fillMaxWidth()) {
                AppSecondaryButton(
                    text = UiText.get(R.string.ui_profil_2ff390, selectedProfile.name.ifBlank { selectedProfile.server.host.ifBlank { selectedProfile.protocol } }),
                    onClick = { profileMenu = true },
                    icon = Icons.Filled.PlayArrow,
                    height = 44.dp,
                    modifier = Modifier.fillMaxWidth(),
                )
                DropdownMenu(expanded = profileMenu, onDismissRequest = { profileMenu = false }) {
                    profiles.forEach { p ->
                        val sel = p.id == selectedProfile.id
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = p.name.ifBlank { p.server.host.ifBlank { p.protocol } },
                                    fontWeight = if (sel) FontWeight.Medium else FontWeight.Normal,
                                    color = if (sel) colors.primary else colors.onSurface,
                                )
                            },
                            onClick = {
                                profileMenu = false
                                onSelectProfile(p)
                            },
                        )
                    }
                }
            }
        }
        if (coreRunning && runtime.hasProgress) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(runtime.phaseLabel, style = MaterialTheme.typography.labelSmall, color = colors.primary)
                if (runtime.percent > 0) {
                    Text("${runtime.percent}%", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                }
            }
            LinearProgressIndicator(
                progress = { (runtime.percent / 100f).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(4.dp),
            )
            if (runtime.total > 0) {
                Text(
                    UiText.get(R.string.ui_rezolvery_rabochih_otkloneno, runtime.completed, runtime.total, runtime.valid, runtime.rejected),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }
        if (runtime.hasTraffic) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DnsMetric(UiText.get(R.string.ui_skorost), runtime.speedText(), Modifier.weight(1.3f))
                DnsMetric(UiText.get(R.string.ui_trafik), runtime.trafficText(), Modifier.weight(1f))
                DnsMetric(UiText.get(R.string.ui_poteri), "%.1f%%".format(runtime.lossPercent), Modifier.weight(0.8f))
            }
            if (runtime.activeResolverCount > 0 || runtime.activeResolvers.isNotEmpty()) {
                Text(
                    buildString {
                        append(UiText.get(R.string.ui_aktivnyh_rezolverov))
                        append(if (runtime.activeResolverCount > 0) runtime.activeResolverCount else runtime.activeResolvers.size)
                        if (runtime.standbyResolvers.isNotEmpty()) append(UiText.get(R.string.ui_v_zapase, runtime.standbyResolvers.size))
                        if (runtime.transportSummary.isNotBlank()) append(" · ${runtime.transportSummary.lowercase()}")
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (message.isNotBlank()) {
            Text(
                message,
                style = MaterialTheme.typography.labelSmall,
                color = if (routerError) colors.error else colors.primary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun DnsMetric(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(1.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
