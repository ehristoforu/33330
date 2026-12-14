package dev.framecraft.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.framecraft.app.base.BaseStrategies
import dev.framecraft.app.base.BaseStrategy
import dev.framecraft.app.base.BaseToml
import dev.framecraft.app.ui.components.ProtocolChip

@Composable
fun StrategyPickerDialog(
    strategies: List<BaseStrategy>,
    selectedId: String,
    onPick: (BaseStrategy) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(strategies, query) {
        val q = query.trim().lowercase()
        strategies.filter { s ->
            q.isEmpty() ||
                s.label.lowercase().contains(q) ||
                s.id.lowercase().contains(q) ||
                s.description.lowercase().contains(q) ||
                s.tags.any { it.lowercase().contains(q) }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Стратегии (${filtered.size})") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Поиск по названию, тегам, описанию") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    items(filtered, key = { it.id }) { st ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onPick(st) }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = st.id == selectedId, onClick = { onPick(st) })
                            Column(Modifier.weight(1f)) {
                                Text(
                                    st.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val meta = buildList {
                                    if (st.tags.isNotEmpty()) add(st.tags.joinToString(" · "))
                                    if (st.weight != 0) add("w=${st.weight}")
                                }.joinToString(" · ")
                                if (meta.isNotBlank()) {
                                    Text(
                                        meta,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Закрыть") } },
    )
}

@Composable
fun StrategyCreateDialog(
    onDismiss: () -> Unit,
    onCreate: (String) -> Boolean,
    onPickFile: () -> Unit,
) {
    var mode by remember { mutableStateOf("constructor") }
    var tomlText by remember { mutableStateOf("") }
    var id by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var tags by remember { mutableStateOf("") }
    var protocol by remember { mutableStateOf("tls") }
    var sni by remember { mutableStateOf("") }
    var args by remember { mutableStateOf("") }
    var weight by remember { mutableStateOf("0") }
    var enabled by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf("") }

    fun build(): String? {
        val cmd = BaseStrategies.splitArgs(args)
        if (cmd.isEmpty()) {
            error = "Укажите аргументы команды"
            return null
        }
        val resolvedName = name.trim().ifBlank { id.trim() }
        val resolvedId = id.trim().ifBlank {
            resolvedName.lowercase().replace(Regex("[^a-z0-9а-яё]+"), "-").trim('-')
        }
        if (resolvedId.isBlank()) {
            error = "Укажите id или название"
            return null
        }
        return BaseStrategies.formatToml(
            BaseStrategy(
                id = resolvedId,
                name = resolvedName,
                description = description.trim(),
                tags = tags.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() },
                protocol = protocol,
                sni = sni.trim(),
                weight = weight.toIntOrNull() ?: 0,
                args = cmd,
                enabled = enabled,
            ),
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Своя стратегия") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    ProtocolChip("Конструктор", mode == "constructor", modifier = Modifier.weight(1f)) { mode = "constructor" }
                    ProtocolChip("Вставить TOML", mode == "paste", modifier = Modifier.weight(1f)) { mode = "paste" }
                }
                if (mode == "constructor") {
                    OutlinedTextField(id, { id = it }, label = { Text("id") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(name, { name = it }, label = { Text("Название") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(description, { description = it }, label = { Text("Описание") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(tags, { tags = it }, label = { Text("Теги (через запятую)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        listOf("tls", "quic", "any").forEach { p ->
                            ProtocolChip(p, protocol == p, modifier = Modifier.weight(1f)) { protocol = p }
                        }
                    }
                    OutlinedTextField(sni, { sni = it }, label = { Text("SNI (необязательно)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(
                        args,
                        { args = it },
                        label = { Text("Аргументы") },
                        placeholder = { Text("-s1+h -d3+s --udp-ttl 0") },
                        modifier = Modifier.fillMaxWidth(),
                        maxLines = 3,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            weight,
                            { weight = it.filter { c -> c.isDigit() || c == '-' } },
                            label = { Text("Вес") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        Checkbox(checked = enabled, onCheckedChange = { enabled = it })
                        Text("Вкл", style = MaterialTheme.typography.bodySmall)
                    }
                } else {
                    OutlinedTextField(
                        tomlText,
                        { tomlText = it },
                        label = { Text("TOML с [[strategy]]") },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 140.dp),
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        maxLines = 8,
                    )
                    OutlinedButton(onClick = onPickFile, modifier = Modifier.fillMaxWidth()) { Text("Выбрать .toml файл") }
                }
                if (error.isNotBlank()) {
                    Text(error, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val text = if (mode == "paste") {
                    val entries = BaseToml.parse(tomlText)["strategy"] as? List<*>
                    if (entries.isNullOrEmpty()) {
                        error = "В тексте нет [[strategy]] с id"
                        null
                    } else tomlText
                } else build()
                if (text != null) {
                    if (onCreate(text)) onDismiss() else error = "Не удалось сохранить стратегию"
                }
            }) { Text("Сохранить") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}
