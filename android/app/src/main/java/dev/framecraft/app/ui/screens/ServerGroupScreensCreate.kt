package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.People
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.data.ManagedHost
import dev.framecraft.app.deploy.DeployAdmin
import dev.framecraft.app.deploy.DeployBundle
import dev.framecraft.app.deploy.DeployKinds
import dev.framecraft.app.ui.components.AppBackHeader
import dev.framecraft.app.ui.components.AppPrimaryButton
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.theme.AppShapes

@Composable
internal fun ServerCreateScreen(
    vm: AppViewModel,
    onBack: () -> Unit,
    onCreated: (String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var host by remember { mutableStateOf("") }
    var sshPort by remember { mutableStateOf("22") }
    var sshUser by remember { mutableStateOf("root") }
    var sshPassword by remember { mutableStateOf("") }
    var sshKey by remember { mutableStateOf("") }
    var keyPassword by remember { mutableStateOf("") }
    var sudoPassword by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf(setOf<String>()) }
    val kinds = DeployKinds.all

    fun toggle(kind: String) {
        selected = if (kind in selected) selected - kind else selected + kind
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        AppBackHeader(title = UiText.get(R.string.ui_novyy_server), onBack = onBack)
        AppSectionCard(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(UiText.get(R.string.ui_vps_i_ssh), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
            Text(
                UiText.get(R.string.ui_dannye_podklyucheniya_obschie_dlya_vseh_protokol),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            GroupField(name, { name = it }, UiText.get(R.string.ui_nazvanie_servera))
            GroupField(host, { host = it.trim() }, UiText.get(R.string.ui_ip_domen_vps))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                GroupField(sshUser, { sshUser = it.trim() }, UiText.get(R.string.ui_ssh_polzovatel), Modifier.weight(1f))
                GroupField(sshPort, { v -> v.filter(Char::isDigit).let { sshPort = it } }, UiText.get(R.string.ui_ssh_port), Modifier.width(100.dp), number = true)
            }
            GroupField(sshPassword, { sshPassword = it }, UiText.get(R.string.ui_ssh_parol), password = true)
            GroupField(keyPassword, { keyPassword = it }, UiText.get(R.string.ui_parol_ssh_klyucha), password = true)
            GroupField(sshKey, { sshKey = it }, UiText.get(R.string.ui_ssh_privatnyy_klyuch_esli_bez_parolya), singleLine = false, minLines = 2)
            GroupField(sudoPassword, { sudoPassword = it }, UiText.get(R.string.ui_parol_sudo_esli_ne_root), password = true)
        }
        AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(UiText.get(R.string.ui_protokoly), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                StatusPill(UiText.get(R.string.ui_vybrano_0f7aaa, selected.size), selected.isNotEmpty())
            }
            Text(
                UiText.get(R.string.ui_kazhdyy_protokol_ustanavlivaetsya_otdelnoy_sluzh),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            for (info in kinds) {
                val checked = info.id in selected
                val error = if (checked) null else DeployBundle.kindsConflict(info.id, selected)
                val enabled = checked || error == null
                val border = if (checked) BorderStroke(1.dp, MaterialTheme.colorScheme.primary) else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                Surface(
                    shape = AppShapes.lg,
                    color = if (checked) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                    border = border,
                    modifier = Modifier.fillMaxWidth().clickable(enabled = enabled) { if (enabled) toggle(info.id) },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Checkbox(checked = checked, onCheckedChange = { if (enabled) toggle(info.id) }, enabled = enabled)
                        ProtocolBadge(info.badge, checked)
                        Column(Modifier.weight(1f)) {
                            Text(
                                info.title,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Medium,
                                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                error ?: info.subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
        AppPrimaryButton(
            text = if (selected.isEmpty()) UiText.get(R.string.ui_vyberite_protokoly) else UiText.get(R.string.ui_sozdat_server, selected.size),
            onClick = {
                val port = sshPort.toIntOrNull()?.takeIf { it in 1..65535 } ?: 22
                val ordered = kinds.map { it.id }.filter { it in selected }
                val id = vm.createServerGroup(
                    name = name,
                    host = host,
                    sshPort = port,
                    sshUser = sshUser,
                    sshPassword = sshPassword,
                    sshKey = sshKey,
                    keyPassword = keyPassword,
                    sudoPassword = sudoPassword,
                    kinds = ordered,
                )
                onCreated(id)
            },
            enabled = host.isNotBlank() && (sshPassword.isNotBlank() || sshKey.isNotBlank()) && selected.isNotEmpty(),
            icon = Icons.Filled.CloudUpload,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
