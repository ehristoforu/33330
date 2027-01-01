package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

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
            Toast.makeText(context, UiText.get(R.string.ui_bufer_pust), Toast.LENGTH_SHORT).show()
        } else {
            vm.importRayLibrary(text)
        }
    }

    AppSecondaryButton(
        text = UiText.get(R.string.ui_esche),
        onClick = { showMenu = true },
        height = 44.dp,
        modifier = modifier,
    )
    if (showMenu) {
        AlertDialog(
            onDismissRequest = { showMenu = false },
            title = { Text(UiText.get(R.string.ui_biblioteka_ray), fontWeight = FontWeight.Medium) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { showMenu = false; onImportFile() }) { Text(UiText.get(R.string.ui_import_iz_fayla)) }
                    TextButton(onClick = { showMenu = false; importBuffer() }) { Text(UiText.get(R.string.ui_import_iz_bufera)) }
                    TextButton(onClick = { showMenu = false; exportText = vm.exportRayLibrary() }) { Text(UiText.get(R.string.ui_eksport)) }
                }
            },
            confirmButton = {
                TextButton(onClick = { showMenu = false }) { Text(UiText.get(R.string.ui_zakryt)) }
            },
        )
    }
    exportText?.let { payload ->
        AlertDialog(
            onDismissRequest = { exportText = null },
            title = { Text(UiText.get(R.string.ui_eksport_biblioteki_ray), fontWeight = FontWeight.Medium) },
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
                    Toast.makeText(context, UiText.get(R.string.ui_skopirovano), Toast.LENGTH_SHORT).show()
                }) { Text(UiText.get(R.string.ui_kopirovat)) }
            },
            dismissButton = { TextButton(onClick = { exportText = null }) { Text(UiText.get(R.string.ui_zakryt)) } },
        )
    }
}
