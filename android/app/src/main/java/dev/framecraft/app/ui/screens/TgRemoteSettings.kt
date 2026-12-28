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
import dev.framecraft.app.base.TgRemoteParser
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.ui.components.ProtocolChip

@Composable
internal fun TgRemoteSettingsAccordion(
    s: AppSettings,
    expanded: Boolean,
    onToggle: () -> Unit,
    onApply: ((AppSettings) -> AppSettings) -> Unit,
    onTick: () -> Unit,
) {
    var extrasText by remember(s.tgRemoteExtraSources) { mutableStateOf(s.tgRemoteExtraSources) }
    TgAccordionHeader(
        title = "Настройки удалённого режима",
        summary = "таймаут ${s.tgRemoteTimeoutSec} с · потоков ${s.tgRemoteConcurrency} · " +
            if (s.tgRemoteAutoRefresh) "каждые ${s.tgRemoteIntervalMin} мин" else "автообновление выкл",
        expanded = expanded,
        onToggle = onToggle,
    )
    if (!expanded) return

    TgGroupLabel("Дополнительные источники")
    Text(
        "Ссылки на сообщения или файлы со списками MTProto-узлов. По одному адресу в строке, необязательно.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    OutlinedTextField(
        value = extrasText,
        onValueChange = { value ->
            extrasText = value
            onApply { it.copy(tgRemoteExtraSources = value) }
        },
        placeholder = { Text("https://t.me/…") },
        modifier = Modifier.fillMaxWidth(),
        minLines = 3,
        maxLines = 6,
    )
    if (extrasText.isNotEmpty()) {
        Text(
            "Добавлено адресов: ${TgRemoteParser.customSourceUrls(extrasText).size}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    TgGroupLabel("Автообновление")
    TgSwitchRow(
        title = "Автообновление",
        subtitle = "Периодически перечитывать сообщение и проверять узлы",
        checked = s.tgRemoteAutoRefresh,
    ) { value ->
        onTick()
        onApply { it.copy(tgRemoteAutoRefresh = value) }
    }
    Text("Интервал обновления", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        listOf(15, 30, 60, 180).forEach { minutes ->
            ProtocolChip("$minutes мин", s.tgRemoteIntervalMin == minutes, modifier = Modifier.weight(1f)) {
                onTick()
                onApply { it.copy(tgRemoteIntervalMin = minutes) }
            }
        }
    }
    TgSwitchRow(
        title = "Проверять после обновления",
        subtitle = "Сразу запускать MTProto-проверку найденных узлов",
        checked = s.tgRemoteAutoCheck,
    ) { value ->
        onTick()
        onApply { it.copy(tgRemoteAutoCheck = value) }
    }

    TgGroupLabel("Проверка MTProto")
    Text("Таймаут проверки", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        listOf(3, 5, 8, 12).forEach { sec ->
            ProtocolChip("$sec с", s.tgRemoteTimeoutSec == sec, modifier = Modifier.weight(1f)) {
                onTick()
                onApply { it.copy(tgRemoteTimeoutSec = sec) }
            }
        }
    }
    Text("Одновременных проверок", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        listOf(8, 16, 32, 50).forEach { n ->
            ProtocolChip("$n", s.tgRemoteConcurrency == n, modifier = Modifier.weight(1f)) {
                onTick()
                onApply { it.copy(tgRemoteConcurrency = n) }
            }
        }
    }
    TgSwitchRow(
        title = "Убирать нерабочие",
        subtitle = "Показывать только живые и ещё не проверенные узлы",
        checked = s.tgRemoteHideDead,
    ) { value ->
        onTick()
        onApply { it.copy(tgRemoteHideDead = value) }
    }
}
