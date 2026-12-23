package dev.framecraft.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.MaterialTheme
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
import dev.framecraft.app.ui.components.HintText
import dev.framecraft.app.ui.components.ProtocolChip

@Composable
fun DnsAutoModeCard(
    auto: Boolean,
    onSelect: (Boolean) -> Unit,
) {
    AppSectionCard(
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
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
        HintText(
            if (auto) {
                "Автоподбор и переключение между ключами из публичных коллекторов."
            } else {
                "Ручной выбор DNS-профиля и списка резолверов."
            },
        )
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
    val profiles = remember(cache.keys) { DnsAutoKeys.profiles(cache.keys) }
    val age = ageLabel(cache.fetchedAtMs)
    AppSectionCard(
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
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
        val summary = if (profiles.isEmpty()) "" else " · ${DnsAutoKeys.protocolSummary(profiles)}"
        val skipped = if (cache.skippedLocked > 0) " · slipnet-enc: ${cache.skippedLocked}" else ""
        Text(
            if (cache.keys.isEmpty()) {
                "Ключи ещё не получены · загрузятся автоматически"
            } else {
                "${cache.keys.size} ключей$summary · ${DnsAutoKeys.sourceLabel(cache.source)} · $age$skipped"
            },
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
        )
        if (cache.skippedLocked > 0) {
            HintText(
                if (SlipnetCrypto.isConfigured()) {
                    "slipnet-enc: ${cache.skippedLocked} не удалось расшифровать или разобрать."
                } else {
                    "slipnet-enc: ${cache.skippedLocked} зашифрованы; ключ сборки CONFIG_ENCRYPTION_KEY не задан."
                },
            )
        }
        if (router.message.isNotBlank()) {
            val failed = router.phase == DnsRouter.Phase.FAILED
            val text = if (failed && router.lastError.isNotBlank()) "Ошибка: ${router.lastError}" else router.message
            Text(
                text,
                style = MaterialTheme.typography.labelSmall,
                color = if (failed) colors.error else colors.primary,
            )
        }
        HintText("Сам загружает stormdns, masterdns, slipnet, cottendns и другие ключи, пробует их по очереди и переключается при сбое.")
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
