package dev.framecraft.app.ui.screens

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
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
import dev.framecraft.app.base.TgRemoteParser
import dev.framecraft.app.ui.components.AppPrimaryButton
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.components.HintText
import dev.framecraft.app.ui.components.Pill
import dev.framecraft.app.ui.rememberHaptics
import dev.framecraft.app.ui.theme.FrameCraftColors
import kotlin.math.min

@Composable
fun TgRemotePanel(vm: AppViewModel) {
    val cfg by vm.cfg.collectAsStateWithLifecycle()
    val state by vm.tgRemoteState.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val s = cfg.settings
    val cache = cfg.tgRemote
    val haptics = rememberHaptics(s.hapticsEnabled)
    var settingsExpanded by remember { mutableStateOf(false) }
    var visibleCount by rememberSaveable { mutableStateOf(PROXY_PAGE_SIZE) }
    val sorted = remember(cache.proxies, s.tgRemoteHideDead) {
        TgRemoteParser.sort(cache.proxies, s.tgRemoteHideDead)
    }
    LaunchedEffect(cache.fetchedAtMs, s.tgRemoteHideDead) {
        visibleCount = PROXY_PAGE_SIZE
    }
    val shown = sorted.take(visibleCount)
    val alive = cache.proxies.count { it.alive }
    val checked = cache.proxies.count { it.checked }
    val total = cache.proxies.size
    val errorLine = cache.lastError.ifBlank { state.error }
    LaunchedEffect(s.tgProxyMode, s.tgRemoteSourceUrl, s.tgRemoteExtraSources, s.tgRemoteAutoRefresh) {
        if (s.tgProxyMode == "remote" && s.tgRemoteAutoRefresh) vm.autoRefreshTgRemote(ctx)
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        "Удалённый список MTProto",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        when {
                            total == 0 -> "Список ещё не загружен"
                            else -> "Найдено $total · живых $alive · проверено $checked"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                val pillText = when {
                    state.busy -> if (state.stage == "fetch") "загрузка" else "проверка"
                    errorLine.isNotBlank() -> "ошибка"
                    total == 0 -> "пусто"
                    else -> "$alive живых"
                }
                val pillTone = when {
                    state.busy -> MaterialTheme.colorScheme.primary
                    errorLine.isNotBlank() -> MaterialTheme.colorScheme.error
                    alive > 0 -> FrameCraftColors.connected
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                }
                Pill(pillText, tone = pillTone)
            }
            if (state.busy) {
                if (state.stage == "check" && state.total > 0) {
                    LinearProgressIndicator(
                        progress = { (state.completed.toFloat() / state.total).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().height(4.dp),
                    )
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(4.dp))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        state.message,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f),
                    )
                    if (state.stage == "check" && state.total > 0) {
                        Text(
                            "${state.completed}/${state.total}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else if (state.message.isNotBlank()) {
                Text(
                    state.message,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (errorLine.isNotBlank()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (errorLine.isNotBlank() && !state.busy) {
                Text(
                    "Ошибка: $errorLine",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (state.busy) {
                AppSecondaryButton(
                    text = "Остановить",
                    onClick = {
                        haptics.tick()
                        vm.cancelTgRemote()
                    },
                    modifier = Modifier.fillMaxWidth(),
                    toneError = true,
                )
            } else {
                AppPrimaryButton(
                    text = "Обновить и проверить",
                    onClick = {
                        haptics.tick()
                        vm.refreshTgRemote(ctx, fetch = true, check = true)
                    },
                    icon = Icons.Filled.Refresh,
                    modifier = Modifier.fillMaxWidth(),
                )
                AppSecondaryButton(
                    text = "Проверить без загрузки",
                    onClick = {
                        haptics.tick()
                        vm.refreshTgRemote(ctx, fetch = false, check = true)
                    },
                    enabled = cache.proxies.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            HintText("Открытые источники проверяются вместе; если GitHub недоступен, используется зеркало. Прокси проверяются подключением к Telegram и сортируются по ping.")
        }
        AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "Источник",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
            )
            Text(
                cache.sourceUrl.ifBlank { s.tgRemoteSourceUrl },
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "Обновлено в сообщении: ${cache.updatedText.ifBlank { "—" }} · загружено ${TgRemoteParser.ageLabel(cache.fetchedAtMs)}" +
                    " · своих источников: ${TgRemoteParser.customSourceUrls(s.tgRemoteExtraSources).size}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                "Встроенные GitHub-источники (${TgRemoteParser.defaultExtraUrls().size})",
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TgRemoteParser.defaultExtraUrls().forEach { url ->
                Text(
                    url,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                AppSecondaryButton(
                    text = "Открыть источник",
                    onClick = {
                        haptics.tick()
                        openUrlOrCopy(ctx, cache.sourceUrl.ifBlank { s.tgRemoteSourceUrl })
                    },
                    height = 42.dp,
                    modifier = Modifier.weight(1f),
                )
                AppSecondaryButton(
                    text = "Копировать ссылку",
                    onClick = {
                        val url = cache.sourceUrl.ifBlank { s.tgRemoteSourceUrl }
                        copyToClipboard(ctx, "FrameCraft TG source", url)
                        haptics.confirm()
                        Toast.makeText(ctx, "Ссылка на источник скопирована", Toast.LENGTH_SHORT).show()
                    },
                    height = 42.dp,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "Прокси MTProto",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        when {
                            total == 0 -> "Пока пусто"
                            sorted.isEmpty() -> "Живых нет"
                            else -> "Показано ${shown.size} из ${sorted.size} · живые сверху"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (total > 0) {
                    Pill(
                        "$alive/$total",
                        tone = if (alive > 0) FrameCraftColors.connected else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            when {
                total == 0 -> HintText("Нажмите «Обновить и проверить», чтобы получить список из сообщения.")
                sorted.isEmpty() -> HintText("Живых прокси пока нет. Проверьте список позже или отключите скрытие мёртвых.")
                else -> {
                    shown.forEach { proxy ->
                        TgRemoteProxyRow(proxy = proxy, haptics = haptics)
                    }
                    if (sorted.size > visibleCount) {
                        AppSecondaryButton(
                            text = "Показать ещё ${min(PROXY_PAGE_SIZE, sorted.size - visibleCount)}",
                            onClick = {
                                haptics.tick()
                                visibleCount += PROXY_PAGE_SIZE
                            },
                            height = 40.dp,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    if (visibleCount > PROXY_PAGE_SIZE) {
                        AppSecondaryButton(
                            text = "Свернуть",
                            onClick = {
                                haptics.tick()
                                visibleCount = PROXY_PAGE_SIZE
                            },
                            height = 40.dp,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
        AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TgRemoteSettingsAccordion(
                s = s,
                expanded = settingsExpanded,
                onToggle = {
                    haptics.tick()
                    settingsExpanded = !settingsExpanded
                },
                onApply = { transform -> vm.updateSettings(transform) },
                onTick = { haptics.tick() },
            )
        }
    }
}
private const val PROXY_PAGE_SIZE = 12
