package dev.framecraft.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.ui.components.HintText
import dev.framecraft.app.ui.components.ProtocolChip

@Composable
internal fun TgRemoteSettingsAccordion(
    s: AppSettings,
    expanded: Boolean,
    onToggle: () -> Unit,
    onApply: ((AppSettings) -> AppSettings) -> Unit,
    onTick: () -> Unit,
) {
    var sourceText by remember(s.tgRemoteSourceUrl) { mutableStateOf(s.tgRemoteSourceUrl) }
    var extrasText by remember(s.tgRemoteExtraSources) { mutableStateOf(s.tgRemoteExtraSources) }
    TgAccordionHeader(
        title = "Настройки удалённого режима",
        summary = "таймаут ${s.tgRemoteTimeoutSec} с · потоков ${s.tgRemoteConcurrency} · " +
            if (s.tgRemoteAutoRefresh) "каждые ${s.tgRemoteIntervalMin} мин" else "автообновление выкл",
        expanded = expanded,
        onToggle = onToggle,
    )
    if (!expanded) return

    TgGroupLabel("Источник")
    OutlinedTextField(
        value = sourceText,
        onValueChange = { value ->
            sourceText = value
            val trimmed = value.trim()
            if (validSourceUrl(trimmed)) onApply { it.copy(tgRemoteSourceUrl = trimmed) }
        },
        label = { Text("Ссылка на сообщение Telegram") },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
    )
    HintText("Нужна ссылка вида https://t.me/… с публичным MTProto-списком. Служебные webproxy-ссылки не используются.")

    TgGroupLabel("Дополнительные источники")
    OutlinedTextField(
        value = extrasText,
        onValueChange = { value ->
            extrasText = value
            onApply { it.copy(tgRemoteExtraSources = value) }
        },
        label = { Text("Свои URL (по одному в строке)") },
        modifier = Modifier.fillMaxWidth(),
        minLines = 2,
        maxLines = 4,
    )
    HintText("Помимо сообщения всегда проверяются встроенные публичные списки MTProto. Недоступный источник быстро пропускается, список собирается из остальных.")

    TgGroupLabel("Автообновление")
    TgSwitchRow(
        title = "Автообновление",
        subtitle = "Периодически перечитывать сообщение и проверять прокси",
        checked = s.tgRemoteAutoRefresh,
    ) { value ->
        onTick()
        onApply { it.copy(tgRemoteAutoRefresh = value) }
    }
    Text("Интервал обновления", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
        listOf(15, 30, 60, 180).forEach { minutes ->
            ProtocolChip("$minutes мин", s.tgRemoteIntervalMin == minutes, modifier = Modifier.weight(1f)) {
                onTick()
                onApply { it.copy(tgRemoteIntervalMin = minutes) }
            }
        }
    }
    TgSwitchRow(
        title = "Проверять после обновления",
        subtitle = "Сразу запускать MTProto-проверку найденных прокси",
        checked = s.tgRemoteAutoCheck,
    ) { value ->
        onTick()
        onApply { it.copy(tgRemoteAutoCheck = value) }
    }

    TgGroupLabel("Проверка MTProto")
    Text("Таймаут на прокси", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
        listOf(3, 5, 8, 12).forEach { sec ->
            ProtocolChip("$sec с", s.tgRemoteTimeoutSec == sec, modifier = Modifier.weight(1f)) {
                onTick()
                onApply { it.copy(tgRemoteTimeoutSec = sec) }
            }
        }
    }
    Text("Одновременных проверок", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
        listOf(2, 4, 8, 12).forEach { n ->
            ProtocolChip("$n", s.tgRemoteConcurrency == n, modifier = Modifier.weight(1f)) {
                onTick()
                onApply { it.copy(tgRemoteConcurrency = n) }
            }
        }
    }
    TgSwitchRow(
        title = "Скрывать мёртвые",
        subtitle = "Показывать только живые и ещё не проверенные прокси",
        checked = s.tgRemoteHideDead,
    ) { value ->
        onTick()
        onApply { it.copy(tgRemoteHideDead = value) }
    }
    HintText("Проверка идёт реальным MTProto-обменом с Telegram, а не TCP-пингом. Используйте сервис с соблюдением законодательства.")
}

private fun validSourceUrl(url: String): Boolean =
    (url.startsWith("https://t.me/") || url.startsWith("https://telegram.me/")) &&
        url.length > "https://t.me/".length && url.none { it.isWhitespace() }
