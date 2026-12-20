package dev.framecraft.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.data.Profile

@Composable
internal fun ProfileDeleteDialog(vm: AppViewModel, pending: Profile?, onDismiss: () -> Unit) {
    val p = pending ?: return
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Удалить профиль?") },
        text = { Text(p.name.ifBlank { p.server.host.ifBlank { "Мост" } }) },
        confirmButton = {
            TextButton(onClick = {
                vm.deleteProfile(p.id)
                onDismiss()
            }) { Text("Удалить") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

@Composable
internal fun BridgeGroupDeleteDialog(vm: AppViewModel, group: String?, onDismiss: () -> Unit) {
    val name = group ?: return
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Удалить группу «$name»?") },
        text = { Text("Будут удалены все профили-мосты этой группы.") },
        confirmButton = {
            TextButton(onClick = {
                vm.removeBridgeGroup(name)
                onDismiss()
            }) { Text("Удалить") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

@Composable
internal fun BridgeGroupRenameDialog(vm: AppViewModel, group: String?, onDismiss: () -> Unit) {
    val current = group ?: return
    var name by remember(current) { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Переименовать группу") },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                label = { Text("Название") },
            )
        },
        confirmButton = {
            TextButton(onClick = {
                vm.renameBridgeGroup(current, name)
                onDismiss()
            }) { Text("Сохранить") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

@Composable
internal fun BridgeGroupCreateDialog(vm: AppViewModel, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var bridges by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Новая группа мостов") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    label = { Text("Название группы") },
                )
                OutlinedTextField(
                    value = bridges,
                    onValueChange = { bridges = it },
                    minLines = 5,
                    label = { Text("Мосты, по одному в строке") },
                    modifier = Modifier.height(170.dp),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                vm.addBridgeGroup(name, bridges.lines())
                onDismiss()
            }) { Text("Добавить") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}
