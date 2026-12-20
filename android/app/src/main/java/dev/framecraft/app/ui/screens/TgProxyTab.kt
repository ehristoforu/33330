package dev.framecraft.app.ui.screens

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
import dev.framecraft.app.ui.components.HintText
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
            remoteState.busy -> if (remoteState.stage == "fetch") "загрузка" else "проверка"
            cfg.tgRemote.proxies.isEmpty() -> "пусто"
            else -> "$alive живых"
        }
        else -> when {
            localRunning -> "работает"
            s.tgProxyEnabled && status.starting -> "запуск"
            s.tgProxyEnabled -> "остановлен"
            else -> "выключен"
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
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        AppScreenHeader(
            title = "Telegram-прокси",
            subtitle = when (mode) {
                "remote" -> "Удалённый MTProto-список"
                else -> "Локальный сервис · 127.0.0.1:$localPort"
            },
            trailing = { Pill(pillText, tone = pillTone) },
        )

        AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "Режим работы",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ProtocolChip("Локальный", mode == "local", modifier = Modifier.weight(1f)) {
                    if (mode != "local") {
                        haptics.tick()
                        vm.updateSettings { it.copy(tgProxyMode = "local") }
                    }
                }
                ProtocolChip("Удалённый", mode == "remote", modifier = Modifier.weight(1f)) {
                    if (mode != "remote") {
                        haptics.tick()
                        vm.updateSettings { it.copy(tgProxyMode = "remote") }
                    }
                }
            }
            HintText(
                if (mode == "remote") {
                    "Загружает открытое сообщение Telegram, проверяет MTProto-ссылки и предлагает добавить живые в Telegram. Используйте сервис с соблюдением законодательства."
                } else {
                    "Локальный прокси работает на 127.0.0.1 в отдельном фоновом сервисе и не зависит от выбранного режима сети."
                },
            )
        }

        if (mode == "remote") {
            TgRemotePanel(vm)
        } else {
            TgLocalPanel(vm)
        }

        Text(
            "Режим Telegram-прокси работает параллельно с активным соединением и не меняет выбранный режим сети.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.Normal,
        )
    }
}
