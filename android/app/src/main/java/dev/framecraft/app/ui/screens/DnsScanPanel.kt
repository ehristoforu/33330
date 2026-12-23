package dev.framecraft.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.data.AppConfig
import dev.framecraft.app.data.DnsCatalog
import dev.framecraft.app.data.DnsCatalogData
import dev.framecraft.app.data.DnsResolverPreset
import dev.framecraft.app.data.Profile
import dev.framecraft.app.data.compatibleWithMode
import dev.framecraft.app.dns.DnsScanState
import dev.framecraft.app.ui.components.AppPrimaryButton
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.components.HintText
import dev.framecraft.app.ui.components.ProtocolChip
import java.util.UUID

@Composable
fun DnsScanPanel(
    vm: AppViewModel,
    cfg: AppConfig,
    catalog: DnsCatalogData,
    selectedProfile: Profile?,
    selectedResolver: DnsResolverPreset?,
    onAddPreset: (DnsResolverPreset) -> Unit,
) {
    val ctx = LocalContext.current
    val scan by vm.dnsScan.collectAsStateWithLifecycle()
    val colors = MaterialTheme.colorScheme
    val engineProfiles = remember(cfg.profiles, selectedProfile) {
        cfg.profiles.filter {
            it.protocol in setOf("cottendns", "stormdns") && it.compatibleWithMode("dns")
        }
    }
    var scanProfileId by remember { mutableStateOf("") }
    val initialResolvers = remember(selectedResolver?.id, selectedProfile?.id, cfg.profiles.size) {
        selectedResolver?.servers?.takeIf { it.isNotEmpty() }
            ?: selectedProfile?.let { profileResolvers(it) }.orEmpty()
    }
    var resolversText by remember(initialResolvers) {
        mutableStateOf(initialResolvers.joinToString("\n"))
    }
    var saveOpen by remember { mutableStateOf(false) }
    val scanProfile = engineProfiles.firstOrNull { it.id == scanProfileId }
    val manualServers = remember(resolversText) { DnsCatalog.parseServers(resolversText) }
    val canStart = manualServers.isNotEmpty() && !scan.running

    AppSectionCard(
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            "Сканер резолверов",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Medium,
        )
        HintText("Проверяет, какие DNS-резолверы реально работают с выбранным движком. Для CottenDNS и StormDNS используется родной сканер путей, для остальных — UDP-запрос.")
        Text(
            "Движок проверки (по умолчанию быстрый UDP)",
            style = MaterialTheme.typography.labelSmall,
            color = colors.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            ProtocolChip("UDP", scanProfile == null, modifier = Modifier.weight(1f)) { scanProfileId = "" }
            engineProfiles.take(2).forEach { profile ->
                ProtocolChip(
                    profile.name.ifBlank { profile.protocol },
                    scanProfile?.id == profile.id,
                    modifier = Modifier.weight(1f),
                ) { scanProfileId = profile.id }
            }
        }
        if (engineProfiles.isEmpty()) {
            HintText("CottenDNS/StormDNS профили не найдены: используется быстрая UDP-проверка. Для движкового сканирования импортируйте cottendns:// или stormdns:// профиль.")
        }
        OutlinedTextField(
            value = resolversText,
            onValueChange = { resolversText = it },
            label = { Text("Резолверы (IP или IP:порт, по одному в строке)") },
            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            minLines = 4,
            maxLines = 8,
            modifier = Modifier.fillMaxWidth(),
            enabled = !scan.running,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "К проверке: ${manualServers.size}",
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            selectedResolver?.let { preset ->
                Text(
                    "из «${preset.name}»",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            AppPrimaryButton(
                text = if (scan.running) "Проверка…" else "Начать скан",
                onClick = {
                    vm.startDnsScan(ctx, scanProfile, manualServers)
                },
                enabled = canStart,
                icon = Icons.Filled.PlayArrow,
                modifier = Modifier.weight(1f),
            )
            if (scan.running) {
                AppSecondaryButton(
                    text = "Остановить",
                    onClick = { vm.cancelDnsScan() },
                    icon = Icons.Filled.Stop,
                    toneError = true,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }

    if (scan.phase != "idle" || scan.running) {
        DnsScanResultCard(
            scan = scan,
            selectedProfile = selectedProfile,
            onSave = { saveOpen = true },
            onApply = { servers ->
                val profile = selectedProfile
                if (profile != null) {
                    vm.saveProfile(profile.copy(dns = servers))
                    vm.notify("Резолверы применены к «${profile.name.ifBlank { profile.protocol }}»")
                }
            },
        )
    }

    if (saveOpen) {
        var name by remember { mutableStateOf("Рабочие резолверы ${manualServers.size}") }
        AlertDialog(
            onDismissRequest = { saveOpen = false },
            title = { Text("Сохранить как список резолверов") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("Название") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        "Будет сохранено ${scan.validResolvers.size} рабочих резолверов.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = name.isNotBlank() && scan.validResolvers.isNotEmpty(),
                    onClick = {
                        val preset = DnsResolverPreset(
                            id = UUID.randomUUID().toString(),
                            name = name.trim().take(48),
                            servers = scan.validResolvers,
                        )
                        onAddPreset(preset)
                        vm.notify("Список «${preset.name}» сохранён")
                        saveOpen = false
                    },
                ) { Text("Сохранить", fontWeight = FontWeight.Medium) }
            },
            dismissButton = { TextButton(onClick = { saveOpen = false }) { Text("Отмена") } },
        )
    }
}

private fun profileResolvers(profile: Profile): List<String> {
    val fromConfig = runCatching {
        val arr = org.json.JSONObject(profile.carrierConfig).optJSONArray("resolvers")
        if (arr != null) (0 until arr.length()).map { arr.optString(it).trim() }.filter { it.isNotEmpty() } else emptyList()
    }.getOrDefault(emptyList())
    return fromConfig.ifEmpty { profile.dns }.distinct()
}
