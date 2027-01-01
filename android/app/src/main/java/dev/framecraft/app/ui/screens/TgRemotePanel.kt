package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.base.TgRemoteParser
import dev.framecraft.app.ui.components.AppPrimaryButton
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.components.Pill
import dev.framecraft.app.ui.components.ProtocolChip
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
        AppSectionCard(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        UiText.get(R.string.ui_mtproto_iz_telegram),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        if (total == 0) UiText.get(R.string.ui_spisok_esche_ne_zagruzhen)
                        else UiText.get(R.string.ui_obnovleno_19df74, TgRemoteParser.ageLabel(cache.fetchedAtMs)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                val pillText = when {
                    state.busy -> if (state.stage == "fetch") UiText.get(R.string.ui_zagruzka_d07d5a) else UiText.get(R.string.ui_proverka_2f2dc2)
                    errorLine.isNotBlank() -> UiText.get(R.string.ui_oshibka_de6012)
                    total == 0 -> UiText.get(R.string.ui_pusto)
                    else -> UiText.get(R.string.ui_zhivyh, alive)
                }
                val pillTone = when {
                    state.busy -> MaterialTheme.colorScheme.primary
                    errorLine.isNotBlank() -> MaterialTheme.colorScheme.error
                    alive > 0 -> FrameCraftColors.connected
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                }
                Pill(pillText, tone = pillTone)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                RemoteStat(UiText.get(R.string.ui_naydeno), total.toString(), Modifier.weight(1f))
                RemoteStat(
                    UiText.get(R.string.ui_zhivyh_dcee65),
                    alive.toString(),
                    Modifier.weight(1f),
                    tone = if (alive > 0) FrameCraftColors.connected else MaterialTheme.colorScheme.onSurface,
                )
                RemoteStat(UiText.get(R.string.ui_provereno), "$checked/$total", Modifier.weight(1f))
            }

            if (state.busy) {
                if (state.stage == "check" && state.total > 0) {
                    val progress = (state.completed.toFloat() / state.total).coerceIn(0f, 1f)
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.fillMaxWidth().height(4.dp),
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            state.message,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            "${(progress * 100).toInt()}%",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(4.dp))
                    Text(
                        state.message,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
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
                    UiText.get(R.string.ui_oshibka_523167, errorLine),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (state.busy) {
                AppSecondaryButton(
                    text = UiText.get(R.string.ui_ostanovit),
                    onClick = {
                        haptics.tick()
                        vm.cancelTgRemote()
                    },
                    modifier = Modifier.fillMaxWidth(),
                    toneError = true,
                )
            } else {
                AppPrimaryButton(
                    text = UiText.get(R.string.ui_obnovit_i_proverit),
                    onClick = {
                        haptics.tick()
                        vm.refreshTgRemote(ctx, fetch = true, check = true)
                    },
                    icon = Icons.Filled.Refresh,
                    modifier = Modifier.fillMaxWidth(),
                )
                AppSecondaryButton(
                    text = UiText.get(R.string.ui_proverit_bez_zagruzki),
                    onClick = {
                        haptics.tick()
                        vm.refreshTgRemote(ctx, fetch = false, check = true)
                    },
                    enabled = cache.proxies.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        UiText.get(R.string.ui_mtproto_uzly),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        when {
                            total == 0 -> UiText.get(R.string.ui_poka_pusto)
                            sorted.isEmpty() -> UiText.get(R.string.ui_zhivyh_net)
                            else -> UiText.get(R.string.ui_pokazano_iz_zhivye_sverhu, shown.size, sorted.size)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (total > 0) {
                    Pill(
                        if (s.tgRemoteHideDead) UiText.get(R.string.ui_zhivyh, alive) else UiText.get(R.string.ui_vse_86d507, total),
                        tone = if (alive > 0) FrameCraftColors.connected else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (total > 0) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    ProtocolChip(UiText.get(R.string.ui_zhivye), s.tgRemoteHideDead, modifier = Modifier.weight(1f)) {
                        haptics.tick()
                        vm.updateSettings { it.copy(tgRemoteHideDead = true) }
                    }
                    ProtocolChip(UiText.get(R.string.ui_vse), !s.tgRemoteHideDead, modifier = Modifier.weight(1f)) {
                        haptics.tick()
                        vm.updateSettings { it.copy(tgRemoteHideDead = false) }
                    }
                }
            }
            shown.forEach { proxy ->
                TgRemoteProxyRow(proxy = proxy, haptics = haptics)
            }
            if (sorted.size > visibleCount) {
                AppSecondaryButton(
                    text = UiText.get(R.string.ui_pokazat_esche, min(PROXY_PAGE_SIZE, sorted.size - visibleCount)),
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
                    text = UiText.get(R.string.ui_svernut),
                    onClick = {
                        haptics.tick()
                        visibleCount = PROXY_PAGE_SIZE
                    },
                    height = 40.dp,
                    modifier = Modifier.fillMaxWidth(),
                )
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

@Composable
private fun RemoteStat(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    tone: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurface,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            value,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            color = tone,
            maxLines = 1,
        )
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private const val PROXY_PAGE_SIZE = 12
