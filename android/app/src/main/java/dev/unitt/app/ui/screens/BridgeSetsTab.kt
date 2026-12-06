package dev.unitt.app.ui.screens

import android.app.Activity
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.unitt.app.AppViewModel
import dev.unitt.app.AuthActivity
import dev.unitt.app.data.BridgeSet
import dev.unitt.app.tor.TorBridges
import dev.unitt.app.ui.components.AppSectionCard
import dev.unitt.app.ui.rememberHaptics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun BridgeSetsTab(vm: AppViewModel) {
    val cfg by vm.cfg.collectAsStateWithLifecycle()
    val haptics = rememberHaptics(cfg.settings.hapticsEnabled)
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    var showPaste by remember { mutableStateOf(false) }
    var pasteText by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }

    fun add(lines: List<String>, source: String) {
        if (lines.isEmpty()) {
            status = "Нет строк мостов"
            return
        }
        val name = "Мосты " + (cfg.bridgeSets.size + 1)
        val set = BridgeSet(name = name, bridges = lines, source = source)
        vm.saveBridgeSet(set)
        haptics.confirm()
        status = "Добавлен набор «$name» (${lines.size})"
    }

    val browser = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val text = if (res.resultCode == Activity.RESULT_OK) {
            res.data?.getStringExtra("bridges").orEmpty()
        } else {
            ""
        }
        val lines = TorBridges.webtunnelLines(text).ifEmpty {
            text.lines().map { it.trim() }.filter { it.isNotBlank() }
        }
        if (lines.isEmpty()) {
            status = "На странице нет мостов"
        } else {
            add(lines, "imported")
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Button(
                onClick = { showPaste = true; pasteText = "" },
                modifier = Modifier.weight(1f),
            ) { Text("Вставить мосты") }
            OutlinedButton(
                onClick = {
                    haptics.tick()
                    val intent = Intent(ctx, AuthActivity::class.java).putExtra("mode", "bridges")
                    runCatching { browser.launch(intent) }
                },
                modifier = Modifier.weight(1f),
            ) { Text("Через браузер") }
        }

        if (cfg.bridgeSets.isEmpty()) {
            AppSectionCard {
                Text("Наборов нет", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    "Добавьте мосты вставкой или через страницу BridgeDB. Наборы используются режимом «Свои мосты».",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        cfg.bridgeSets.forEach { set ->
            AppSectionCard(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            (if (set.id == cfg.settings.torCustomBridgeSetId) "✓ " else "") + set.name,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            "${set.bridges.size} строк · ${sourceLabel(set.source)}" +
                                if (set.lastTestedAtMs > 0) " · живых ${set.lastAliveCount}" else "",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = {
                            haptics.tick()
                            vm.setTorCustomBridgeSet(set.id)
                            vm.setTorTransport("custom")
                            status = "Выбран «${set.name}»"
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text("Выбрать") }
                    OutlinedButton(
                        onClick = {
                            haptics.tick()
                            scope.launch {
                                val pings = withContext(Dispatchers.IO) { TorBridges.test(set.bridges) }
                                val alive = pings.count { it.ms != null }
                                vm.saveBridgeSet(
                                    set.copy(
                                        lastTestedAtMs = System.currentTimeMillis(),
                                        lastAliveCount = alive,
                                        updatedAtMs = System.currentTimeMillis(),
                                    ),
                                )
                                status = "${set.name}: отвечают $alive из ${set.bridges.size}"
                            }
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text("Проверить") }
                    OutlinedButton(
                        onClick = {
                            haptics.reject()
                            vm.deleteBridgeSet(set.id)
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text("Удалить") }
                }
            }
        }

        if (status.isNotBlank()) {
            Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

    if (showPaste) {
        AlertDialog(
            onDismissRequest = { showPaste = false },
            title = { Text("Набор мостов") },
            text = {
                OutlinedTextField(
                    pasteText,
                    { pasteText = it },
                    label = { Text("Строки мостов, по одной в строке") },
                    minLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val lines = pasteText.lines().map { it.trim() }.filter { it.isNotBlank() && !it.startsWith("#") }
                    add(lines, "manual")
                    showPaste = false
                }) { Text("Сохранить") }
            },
            dismissButton = { TextButton(onClick = { showPaste = false }) { Text("Отмена") } },
        )
    }
}

private fun sourceLabel(source: String): String = when (source) {
    "profile" -> "из профиля"
    "imported" -> "из браузера"
    "legacy" -> "старые"
    else -> "вручную"
}
