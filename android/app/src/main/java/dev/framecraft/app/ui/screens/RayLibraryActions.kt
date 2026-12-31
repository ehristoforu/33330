package dev.framecraft.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.ui.components.AppSecondaryButton

@Composable
internal fun RayMoreButton(
    vm: AppViewModel,
    onImportFile: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var showMenu by remember { mutableStateOf(false) }
    var exportText by remember { mutableStateOf<String?>(null) }

    fun importBuffer() {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val text = clipboard?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
        if (text.isBlank()) {
            Toast.makeText(context, "Буфер пуст", Toast.LENGTH_SHORT).show()
        } else {
            vm.importRayLibrary(text)
        }
    }

    AppSecondaryButton(
        text = "Ещё",
        onClick = { showMenu = true },
        height = 44.dp,
        modifier = modifier,
    )
    if (showMenu) {
        AlertDialog(
            onDismissRequest = { showMenu = false },
            title = { Text("Библиотека Ray", fontWeight = FontWeight.Medium) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { showMenu = false; onImportFile() }) { Text("Импорт из файла") }
                    TextButton(onClick = { showMenu = false; importBuffer() }) { Text("Импорт из буфера") }
                    TextButton(onClick = { showMenu = false; exportText = vm.exportRayLibrary() }) { Text("Экспорт") }
                }
            },
            confirmButton = {
                TextButton(onClick = { showMenu = false }) { Text("Закрыть") }
            },
        )
    }
    exportText?.let { payload ->
        AlertDialog(
            onDismissRequest = { exportText = null },
            title = { Text("Экспорт библиотеки Ray", fontWeight = FontWeight.Medium) },
            text = {
                SelectionContainer {
                    Text(
                        payload,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    clipboard?.setPrimaryClip(ClipData.newPlainText("FrameCraft Ray library", payload))
                    Toast.makeText(context, "Скопировано", Toast.LENGTH_SHORT).show()
                }) { Text("Копировать") }
            },
            dismissButton = { TextButton(onClick = { exportText = null }) { Text("Закрыть") } },
        )
    }
}
