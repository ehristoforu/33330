package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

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
        title = { Text(UiText.get(R.string.ui_udalit_profil)) },
        text = { Text(p.name.ifBlank { p.server.host.ifBlank { UiText.get(R.string.ui_most_5ad295) } }) },
        confirmButton = {
            TextButton(onClick = {
                vm.deleteProfile(p.id)
                onDismiss()
            }) { Text(UiText.get(R.string.ui_udalit)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(UiText.get(R.string.ui_otmena)) } },
    )
}

@Composable
internal fun BridgeGroupDeleteDialog(vm: AppViewModel, group: String?, onDismiss: () -> Unit) {
    val name = group ?: return
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(UiText.get(R.string.ui_udalit_gruppu_ce40cf, name)) },
        text = { Text(UiText.get(R.string.ui_budut_udaleny_vse_profili_mosty_etoy_gruppy)) },
        confirmButton = {
            TextButton(onClick = {
                vm.removeBridgeGroup(name)
                onDismiss()
            }) { Text(UiText.get(R.string.ui_udalit)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(UiText.get(R.string.ui_otmena)) } },
    )
}

@Composable
internal fun BridgeGroupRenameDialog(vm: AppViewModel, group: String?, onDismiss: () -> Unit) {
    val current = group ?: return
    var name by remember(current) { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(UiText.get(R.string.ui_pereimenovat_gruppu)) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                label = { Text(UiText.get(R.string.ui_nazvanie)) },
            )
        },
        confirmButton = {
            TextButton(onClick = {
                vm.renameBridgeGroup(current, name)
                onDismiss()
            }) { Text(UiText.get(R.string.ui_sohranit)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(UiText.get(R.string.ui_otmena)) } },
    )
}

@Composable
internal fun BridgeGroupCreateDialog(vm: AppViewModel, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var bridges by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(UiText.get(R.string.ui_novaya_gruppa_mostov)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    label = { Text(UiText.get(R.string.ui_nazvanie_gruppy)) },
                )
                OutlinedTextField(
                    value = bridges,
                    onValueChange = { bridges = it },
                    minLines = 5,
                    label = { Text(UiText.get(R.string.ui_mosty_po_odnomu_v_stroke)) },
                    modifier = Modifier.height(170.dp),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                vm.addBridgeGroup(name, bridges.lines())
                onDismiss()
            }) { Text(UiText.get(R.string.ui_dobavit)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(UiText.get(R.string.ui_otmena)) } },
    )
}
