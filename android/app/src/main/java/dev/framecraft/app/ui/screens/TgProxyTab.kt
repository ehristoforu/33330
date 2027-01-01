package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.base.TgProxy
import dev.framecraft.app.ui.components.AppScreenHeader
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.components.Pill
import dev.framecraft.app.ui.components.ProtocolChip
import dev.framecraft.app.ui.rememberHaptics
import dev.framecraft.app.ui.theme.FrameCraftColors

@Composable
fun TgProxyTab(vm: AppViewModel) {
    val cfg by vm.cfg.collectAsStateWithLifecycle()
    val status by TgProxy.status.collectAsStateWithLifecycle()
    val remoteState by vm.tgRemoteState.collectAsStateWithLifecycle()
    val s = cfg.settings
    val haptics = rememberHaptics(s.hapticsEnabled)
    val mode = if (s.tgProxyMode == "remote") "remote" else "local"
    val localRunning = s.tgProxyEnabled && (status.running || TgProxy.running)
    val localPort = if (status.port > 0) status.port else s.tgProxyPort
    val alive = cfg.tgRemote.proxies.count { it.alive }
    val pillText = when (mode) {
        "remote" -> when {
            remoteState.busy -> if (remoteState.stage == "fetch") UiText.get(R.string.ui_zagruzka_d07d5a) else UiText.get(R.string.ui_proverka_2f2dc2)
            cfg.tgRemote.proxies.isEmpty() -> UiText.get(R.string.ui_pusto)
            else -> UiText.get(R.string.ui_zhivyh, alive)
        }
        else -> when {
            localRunning -> UiText.get(R.string.ui_rabotaet)
            s.tgProxyEnabled && status.starting -> UiText.get(R.string.ui_zapusk_2607e7)
            s.tgProxyEnabled -> UiText.get(R.string.ui_ostanovlen_dea969)
            else -> UiText.get(R.string.ui_vyklyuchen_345843)
        }
    }
    val pillTone = when (mode) {
        "remote" -> when {
            remoteState.busy -> MaterialTheme.colorScheme.primary
            alive > 0 -> FrameCraftColors.connected
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        }
        else -> when {
            localRunning -> FrameCraftColors.connected
            s.tgProxyEnabled && status.starting -> MaterialTheme.colorScheme.primary
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        AppScreenHeader(
            showTitle = false,
            title = UiText.get(R.string.ui_telegram_servis),
            subtitle = when (mode) {
                "remote" -> UiText.get(R.string.ui_udalennyy_mtproto_spisok)
                else -> UiText.get(R.string.ui_lokalnyy_servis_127_0_0_1, localPort)
            },
            trailing = { Pill(pillText, tone = pillTone) },
        )

        AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                UiText.get(R.string.ui_rezhim_raboty),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ProtocolChip(UiText.get(R.string.ui_lokalnyy), mode == "local", modifier = Modifier.weight(1f)) {
                    if (mode != "local") {
                        haptics.tick()
                        vm.updateSettings { it.copy(tgProxyMode = "local") }
                    }
                }
                ProtocolChip(UiText.get(R.string.ui_udalennyy), mode == "remote", modifier = Modifier.weight(1f)) {
                    if (mode != "remote") {
                        haptics.tick()
                        vm.updateSettings { it.copy(tgProxyMode = "remote") }
                    }
                }
            }
        }

        if (mode == "remote") {
            TgRemotePanel(vm)
        } else {
            TgLocalPanel(vm)
        }

        Text(
            UiText.get(R.string.ui_telegram_servis_rabotaet_parallelno_s_soedinenie),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.Normal,
        )
    }
}
