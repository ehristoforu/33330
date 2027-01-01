package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.data.AppConfig
import dev.framecraft.app.data.SlipnetCrypto
import dev.framecraft.app.dns.DnsAutoKeys
import dev.framecraft.app.dns.DnsRouter
import dev.framecraft.app.ui.components.AppPrimaryButton
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.components.ProtocolChip

@Composable
fun DnsAutoModeCard(
    auto: Boolean,
    onSelect: (Boolean) -> Unit,
) {
    AppSectionCard(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            UiText.get(R.string.ui_rezhim_dns),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Medium,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ProtocolChip(UiText.get(R.string.ui_vruchnuyu), !auto, modifier = Modifier.weight(1f)) { onSelect(false) }
            ProtocolChip(UiText.get(R.string.ui_avto), auto, modifier = Modifier.weight(1f)) { onSelect(true) }
        }
    }
}

@Composable
fun DnsAutoCard(
    vm: AppViewModel,
    cfg: AppConfig,
    router: DnsRouter.State,
) {
    val ctx = LocalContext.current
    val cache = cfg.autoDns
    val colors = MaterialTheme.colorScheme
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var repoInput by remember { mutableStateOf("") }
    val profiles = remember(cache.keys) { DnsAutoKeys.profiles(cache.keys) }
    val repos = cfg.settings.dnsAutoRepos
    val age = ageLabel(cache.fetchedAtMs)
    AppSectionCard(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                UiText.get(R.string.ui_avto_klyuchi),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            Text(
                age,
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant,
            )
        }
        Text(
            if (cache.keys.isEmpty()) {
                UiText.get(R.string.ui_klyuchi_esche_ne_polucheny)
            } else {
                UiText.get(R.string.ui_klyuchey, cache.keys.size, age)
            },
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
        )
        if (router.message.isNotBlank()) {
            val failed = router.phase == DnsRouter.Phase.FAILED
            val text = if (failed && router.lastError.isNotBlank()) UiText.get(R.string.ui_oshibka_523167, router.lastError) else router.message
            Text(
                text,
                style = MaterialTheme.typography.labelSmall,
                color = if (failed) colors.error else colors.primary,
            )
        }
        AppPrimaryButton(
            text = if (cache.keys.isEmpty()) UiText.get(R.string.ui_poluchit) else UiText.get(R.string.ui_obnovit),
            onClick = {
                busy = true
                status = UiText.get(R.string.ui_zagruzka_dns_klyuchey)
                vm.refreshAutoDns(ctx) { ok ->
                    busy = false
                    status = if (ok) "" else UiText.get(R.string.ui_ne_udalos_poluchit_klyuchi)
                }
            },
            enabled = !busy,
            icon = Icons.Filled.Refresh,
            modifier = Modifier.fillMaxWidth(),
        )
        if (status.isNotBlank()) {
            Text(status, style = MaterialTheme.typography.labelSmall, color = colors.primary)
        }
        Text(
            UiText.get(R.string.ui_svoi_repozitorii),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.fillMaxWidth(),
        )
        repos.forEach { repo ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    repo,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 2,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = {
                    vm.updateSettings { st -> st.copy(dnsAutoRepos = st.dnsAutoRepos.filterNot { it == repo }) }
                }) {
                    Icon(Icons.Filled.Delete, contentDescription = UiText.get(R.string.ui_udalit_repozitoriy), tint = colors.onSurfaceVariant)
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = repoInput,
                onValueChange = { repoInput = it.trim() },
                label = { Text(UiText.get(R.string.ui_ssylka_na_repozitoriy_klyuchey)) },
                placeholder = { Text("https://…") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            IconButton(
                onClick = {
                    val url = repoInput.trim()
                    if ((url.startsWith("http://") || url.startsWith("https://")) && url.length <= 512) {
                        vm.updateSettings { st -> st.copy(dnsAutoRepos = (st.dnsAutoRepos + url).distinct()) }
                        repoInput = ""
                        status = UiText.get(R.string.ui_repozitoriy_dobavlen)
                    } else {
                        status = UiText.get(R.string.ui_nuzhna_ssylka_http_ili_https)
                    }
                },
                enabled = repoInput.isNotBlank(),
            ) {
                Icon(Icons.Filled.Add, contentDescription = UiText.get(R.string.ui_dobavit_repozitoriy), tint = colors.primary)
            }
        }
    }
}

private fun ageLabel(ms: Long): String {
    if (ms <= 0) return UiText.get(R.string.ui_esche_ne_poluchali)
    val sec = (System.currentTimeMillis() - ms) / 1000
    return when {
        sec < 3600 -> UiText.get(R.string.ui_min_nazad, sec / 60)
        sec < 86_400 -> UiText.get(R.string.ui_ch_nazad, sec / 3600)
        else -> UiText.get(R.string.ui_dn_nazad, sec / 86_400)
    }
}
