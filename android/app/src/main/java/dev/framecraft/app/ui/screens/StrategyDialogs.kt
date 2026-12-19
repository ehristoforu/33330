package dev.framecraft.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.framecraft.app.base.BaseDiagnostics
import dev.framecraft.app.base.BaseEngine
import dev.framecraft.app.base.BaseProbe
import dev.framecraft.app.base.BaseStrategies
import dev.framecraft.app.base.BaseStrategy
import dev.framecraft.app.base.BaseStrategyBuilder
import dev.framecraft.app.base.BaseToml
import dev.framecraft.app.ui.components.HintText
import dev.framecraft.app.ui.components.ProtocolChip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    engineBusy: Boolean = false,
    probeHost: String = "www.google.com",
    existingCount: Int = 0,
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
    var showTemplates by remember { mutableStateOf(false) }
    var showHelp by remember { mutableStateOf(false) }
    var testRunning by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    val validation = remember(args) { BaseStrategyBuilder.validate(args) }
    val argTokens = remember(args) { BaseStrategies.splitArgs(args) }

    fun candidate(): BaseStrategy? {
        if (!validation.ok) {
            error = validation.errors.firstOrNull() ?: "Проверьте аргументы"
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
        return BaseStrategy(
            id = resolvedId,
            name = resolvedName,
            description = description.trim(),
            tags = tags.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() },
            protocol = protocol,
            sni = sni.trim(),
            weight = weight.toIntOrNull() ?: 0,
            args = argTokens,
            enabled = enabled,
        )
    }

    fun build(): String? = candidate()?.let { BaseStrategies.formatToml(it) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Своя стратегия") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    ProtocolChip("Конструктор", mode == "constructor", modifier = Modifier.weight(1f)) { mode = "constructor" }
                    ProtocolChip("Вставить TOML", mode == "paste", modifier = Modifier.weight(1f)) { mode = "paste" }
                }
                if (mode == "constructor") {
                    Text(
                        "Сохранено: $existingCount/${BaseStrategies.MAX_USER_STRATEGIES}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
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
                        { args = it; error = ""; testResult = "" },
                        label = { Text("Аргументы") },
                        placeholder = { Text("-s1+h -d3+s --udp-ttl 0") },
                        modifier = Modifier.fillMaxWidth(),
                        maxLines = 4,
                    )
                    if (validation.errors.isNotEmpty()) {
                        Text(
                            validation.errors.joinToString("\n"),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    if (validation.warnings.isNotEmpty()) {
                        Text(
                            validation.warnings.joinToString("\n"),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(onClick = { showTemplates = !showTemplates }, modifier = Modifier.weight(1f)) {
                            Text("Шаблоны (${BaseStrategyBuilder.templates.size})")
                        }
                        OutlinedButton(onClick = { showHelp = !showHelp }, modifier = Modifier.weight(1f)) {
                            Text("Справка")
                        }
                    }
                    if (showTemplates) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            BaseStrategyBuilder.templates.forEach { template ->
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            args = template.args
                                            if (name.isBlank()) name = template.name
                                            if (description.isBlank()) description = template.description
                                            error = ""
                                            testResult = ""
                                            showTemplates = false
                                        }
                                        .padding(vertical = 5.dp),
                                ) {
                                    Text(
                                        template.name,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    HintText(template.description, maxLines = 2)
                                }
                            }
                        }
                    }
                    if (showHelp) {
                        Text(
                            "Split: -s -d -o -q -r\n" +
                                "Fake: -f -t -Q -O -l -n -S -Y\n" +
                                "TLS: --tls-pad --tlsrec --fake-tls-mod --autottl\n" +
                                "QUIC/UDP: --drop-quic --quic-upgrade --quic-rand -a --udp-ttl\n" +
                                "Окно: --rcvbuf 16384:262144 --mss 1200\n" +
                                "Фильтры: -K -H -V -A -L -T -W",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    BaseStrategyBuilder.groups.forEach { group ->
                        Text(
                            group.title,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                        group.chips.chunked(2).forEach { row ->
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                row.forEach { chip ->
                                    val chipTokens = remember(chip.value) { BaseStrategies.splitArgs(chip.value) }
                                    ProtocolChip(
                                        chip.label,
                                        argTokens.containsAll(chipTokens) && chipTokens.isNotEmpty(),
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        args = BaseStrategyBuilder.appendChip(args, chip.value)
                                        error = ""
                                        testResult = ""
                                    }
                                }
                                if (row.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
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
                    OutlinedButton(
                        onClick = {
                            val candidate = candidate() ?: return@OutlinedButton
                            testRunning = true
                            testResult = "Проверка 24 КБ + PQ-TLS…"
                            val host = probeHost.ifBlank { "www.youtube.com" }
                            scope.launch {
                                val res = withContext(Dispatchers.IO) {
                                    BaseEngine.evaluateStrategy(ctx, candidate, host, 4500)
                                }
                                testRunning = false
                                testResult = when {
                                    res.ok && res.pqOk ->
                                        "OK · ${res.downloadedBytes} Б · PQ OK · ${res.ms} мс"
                                    res.ok && res.errorKind.isNotBlank() ->
                                        "OK · ${res.downloadedBytes} Б · PQ ${BaseDiagnostics.errorLabel(res.errorKind)} · ${res.ms} мс"
                                    res.ok -> "OK · ${res.downloadedBytes} Б · ${res.ms} мс"
                                    res.errorKind.isNotBlank() ->
                                        "FAIL · ${BaseDiagnostics.errorLabel(res.errorKind)} · ${res.ms} мс"
                                    else -> "FAIL · ${res.ms} мс"
                                }
                            }
                        },
                        enabled = validation.ok && !testRunning && !engineBusy,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(if (testRunning) "Проверка…" else "Проверить стратегию")
                    }
                    if (engineBusy) {
                        Text(
                            "Тест недоступен во время активного подключения",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (testResult.isNotBlank()) {
                        Text(
                            testResult,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (testResult.startsWith("OK")) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                        )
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
