package dev.framecraft.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.ui.components.HintText
import dev.framecraft.app.ui.components.ProtocolChip
import dev.framecraft.app.ui.theme.FrameCraftPalette

private val paletteStyles = listOf(
    "vivid" to "Яркий",
    "tinted" to "Тонированный",
    "soft" to "Мягкий",
    "monochrome" to "Монохром",
)

@Composable
internal fun SettingsAppearanceExtra(vm: AppViewModel, s: AppSettings) {
    SettingSwitchRow(
        title = "Подсказки в интерфейсе",
        subtitle = "Показывать пояснения к параметрам",
        checked = s.showHints,
        onCheckedChange = { v -> vm.updateSettings { it.copy(showHints = v) } },
    )
    Text("Цвет акцента", style = MaterialTheme.typography.labelMedium)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FrameCraftPalette.presets.forEach { value ->
            val selected = FrameCraftPalette.normalizeColor(s.themeColor) == value
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .clickable { vm.updateSettings { it.copy(themeColor = value) } },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .border(
                            width = 2.dp,
                            color = if (selected) MaterialTheme.colorScheme.onSurface else Color.Transparent,
                            shape = CircleShape,
                        )
                        .padding(4.dp)
                        .clip(CircleShape)
                        .background(Color(value)),
                )
            }
        }
    }
    Text("Стиль палитры", style = MaterialTheme.typography.labelMedium)
    val activeStyle = FrameCraftPalette.normalizeStyle(s.themeStyle)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        paletteStyles.chunked(2).forEach { row ->
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { (key, label) ->
                    ProtocolChip(label, activeStyle == key, modifier = Modifier.weight(1f)) {
                        vm.updateSettings { it.copy(themeStyle = key) }
                    }
                }
            }
        }
    }
    SettingSwitchRow(
        title = "Чисто чёрный режим",
        subtitle = "Только для тёмной темы",
        checked = s.pureBlack,
        onCheckedChange = { v -> vm.updateSettings { it.copy(pureBlack = v) } },
    )
}

@Composable
internal fun SettingsNetworkExtra(vm: AppViewModel, s: AppSettings) {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
    SettingsSection("Соединение")
    SettingSwitchRow(
        title = "Этапы подключения",
        subtitle = "Показывать прогресс проверки и запуска",
        checked = s.connectionPipelineEnabled,
        onCheckedChange = { v -> vm.updateSettings { it.copy(connectionPipelineEnabled = v) } },
    )
    Text("Keepalive, секунд", style = MaterialTheme.typography.labelMedium)
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(0, 10, 30, 60).forEach { sec ->
            ProtocolChip(
                label = if (sec == 0) "Выкл" else sec.toString(),
                selected = s.keepAliveSeconds == sec,
                modifier = Modifier.weight(1f),
            ) { vm.updateSettings { it.copy(keepAliveSeconds = sec) } }
        }
    }
    Text("Ограничение повторов, секунд", style = MaterialTheme.typography.labelMedium)
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(15, 30, 60, 120).forEach { sec ->
            ProtocolChip(
                label = sec.toString(),
                selected = s.reconnectMaxBackoffSeconds == sec,
                modifier = Modifier.weight(1f),
            ) { vm.updateSettings { it.copy(reconnectMaxBackoffSeconds = sec) } }
        }
    }
    HintText("Применяется к новым подключениям.")
}

@Composable
internal fun ResetSettingsDialog(onCancel: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Сбросить настройки?", fontWeight = FontWeight.Medium) },
        text = { Text("Все параметры приложения вернутся к значениям по умолчанию. Профили, серверы и входы в аккаунты сохранятся.") },
        confirmButton = { Button(onClick = onConfirm) { Text("Сбросить") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Отмена") } },
    )
}
