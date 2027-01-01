package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import dev.framecraft.app.ui.theme.AppShapes
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.carrier.NativeCarrierRegistry
import dev.framecraft.app.BuildConfig
import dev.framecraft.app.data.Profile
import dev.framecraft.app.data.ProfileCompat
import dev.framecraft.app.data.compatibleWithMode
import dev.framecraft.app.ui.components.ProtocolChip
import dev.framecraft.app.ui.components.QrCodeDialog
import dev.framecraft.app.ui.components.BlurBehindWindow
import dev.framecraft.app.ui.components.dialogEnter
import dev.framecraft.app.ui.components.glassPanelColor
import dev.framecraft.app.ui.components.SegmentedModeSwitch
import dev.framecraft.app.ui.components.SwitchOption
import dev.framecraft.app.ui.theme.FrameCraftColors

@Composable
fun ProfileEditorDialog(
    vm: AppViewModel,
    initial: Profile,
    onDismiss: () -> Unit,
    onVkLogin: () -> Unit,
    onMaxLogin: () -> Unit,
) {
    if (initial.carrier == "tor") {
        TorProfileEditor(vm, initial, onDismiss)
        return
    }
    var chosen by remember(initial.id) { mutableStateOf(if (initial.protocol.isBlank()) null as Profile? else initial) }
    val picked = chosen
    if (picked == null) {
        ManualProtocolChooser(
            onDismiss = onDismiss,
            onPick = { protocol ->
                val base = Profile(
                    id = initial.id,
                    name = initial.name,
                    protocol = protocol,
                    carrier = if (protocol == "turn") "turn" else "turn",
                    provider = if (protocol == "turn") "vk" else "manual",
                    authMode = if (protocol == "turn") "account" else "guest",
                    mode = "raw",
                    method = "raw",
                )
                chosen = base
            },
        )
        return
    }
    if (NativeCarrierRegistry.isNativeProtocol(picked.protocol)) {
        NativeProfileEditorDialog(vm, picked, onDismiss)
        return
    }
    var p by remember(picked.id) { mutableStateOf(picked) }
    val cfg by vm.cfg.collectAsStateWithLifecycle()
    val globalVk = cfg.settings.vkAccountToken.isNotBlank()
    val globalMax = cfg.settings.maxAccountToken.isNotBlank()

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        BlurBehindWindow()
        Surface(
            modifier = Modifier
                .dialogEnter()
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .navigationBarsPadding(),
            shape = AppShapes.alert,
            color = glassPanelColor(MaterialTheme.colorScheme.surface),
            contentColor = MaterialTheme.colorScheme.onSurface,
            tonalElevation = 6.dp,
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(UiText.get(R.string.ui_redaktor_profilya), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Filled.Close, contentDescription = UiText.get(R.string.ui_zakryt))
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "${p.protocol} · ${p.method}" +
                        if (p.carrierConfig.isNotBlank()) UiText.get(R.string.ui_konfig_ssylki) else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth(),
                )

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 500.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (p.carrier != "tor") {
                        ProfileServerSection(p) { p = it }
                    }

                    ProfileTransportSection(p) { p = it }

                    if (p.carrier != "tor") {
                        ProfileModeSection(p) { p = it }
                    }

                    if (p.carrier == "turn") {
                        ProfileProviderSection(
                            p = p,
                            onChange = { p = it },
                            onVkLogin = onVkLogin,
                            onMaxLogin = onMaxLogin,
                            globalVk = globalVk,
                            globalMax = globalMax,
                        )
                    }

                    if (p.carrier == "turn" || p.carrier == "direct") {
                        ProfileObfuscationSection(p) { p = it }
                    }

                    if (p.carrier == "s3") {
                        ProfileS3Section(p) { p = it }
                    }

                    if (p.carrier.startsWith("room-") || p.carrier == "telemost") {
                        ProfileRoomSection(p) { p = it }
                    }

                    ProfileNetworkSection(p) { p = it }
                }

                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = { vm.saveProfile(p); onDismiss() },
                        shape = AppShapes.md,
                        modifier = Modifier.weight(1f).height(44.dp),
                    ) { Text(UiText.get(R.string.ui_sohranit), fontWeight = FontWeight.SemiBold) }
                    Button(
                        onClick = { vm.saveProfile(p); vm.setActive(p.id); onDismiss() },
                        shape = AppShapes.md,
                        modifier = Modifier.weight(1f).height(44.dp),
                    ) { Text(UiText.get(R.string.ui_aktivirovat), fontWeight = FontWeight.Medium) }
                }
            }
        }
    }
}
