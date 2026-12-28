package dev.framecraft.app.ui.screens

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
            "Режим DNS",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Medium,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ProtocolChip("Вручную", !auto, modifier = Modifier.weight(1f)) { onSelect(false) }
            ProtocolChip("Авто", auto, modifier = Modifier.weight(1f)) { onSelect(true) }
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
                "Авто-ключи",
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
                "Ключи ещё не получены"
            } else {
                "${cache.keys.size} ключей · $age"
            },
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
        )
        if (router.message.isNotBlank()) {
            val failed = router.phase == DnsRouter.Phase.FAILED
            val text = if (failed && router.lastError.isNotBlank()) "Ошибка: ${router.lastError}" else router.message
            Text(
                text,
                style = MaterialTheme.typography.labelSmall,
                color = if (failed) colors.error else colors.primary,
            )
        }
        AppPrimaryButton(
            text = if (cache.keys.isEmpty()) "Получить" else "Обновить",
            onClick = {
                busy = true
                status = "Загрузка DNS-ключей…"
                vm.refreshAutoDns(ctx) { ok ->
                    busy = false
                    status = if (ok) "" else "Не удалось получить ключи"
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
            "Свои репозитории",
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
                    Icon(Icons.Filled.Delete, contentDescription = "Удалить репозиторий", tint = colors.onSurfaceVariant)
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
                label = { Text("Ссылка на репозиторий ключей") },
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
                        status = "Репозиторий добавлен"
                    } else {
                        status = "Нужна ссылка http:// или https://"
                    }
                },
                enabled = repoInput.isNotBlank(),
            ) {
                Icon(Icons.Filled.Add, contentDescription = "Добавить репозиторий", tint = colors.primary)
            }
        }
    }
}

private fun ageLabel(ms: Long): String {
    if (ms <= 0) return "ещё не получали"
    val sec = (System.currentTimeMillis() - ms) / 1000
    return when {
        sec < 3600 -> "${sec / 60} мин назад"
        sec < 86_400 -> "${sec / 3600} ч назад"
        else -> "${sec / 86_400} дн назад"
    }
}
