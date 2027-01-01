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
internal fun ProfileServerSection(p: Profile, onChange: (Profile) -> Unit) {
    Text(UiText.get(R.string.ui_server), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.primary)
    OutlinedTextField(p.name, { onChange(p.copy(name = it)) }, label = { Text(UiText.get(R.string.ui_nazvanie)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(p.server.host, { onChange(p.copy(server = p.server.copy(host = it.trim()))) }, label = { Text(UiText.get(R.string.ui_ip_domen)) }, singleLine = true, modifier = Modifier.weight(1f))
        OutlinedTextField(
            p.server.port.toString(),
            { onChange(p.copy(server = p.server.copy(port = it.toIntOrNull() ?: 56000))) },
            label = { Text(UiText.get(R.string.ui_port)) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            singleLine = true,
            modifier = Modifier.width(100.dp),
        )
    }
    if (p.carrier == "turn" || p.carrier == "direct") {
        OutlinedTextField(
            p.server.rawPort.takeIf { it != 0 }?.toString().orEmpty(),
            { onChange(p.copy(server = p.server.copy(rawPort = it.toIntOrNull() ?: 0))) },
            label = { Text(UiText.get(R.string.ui_raw_port_pira_pusto_osnovnoy_qwdtt_56003)) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
    }
    OutlinedTextField(
        p.server.password,
        { onChange(p.copy(server = p.server.copy(password = it))) },
        label = { Text(UiText.get(R.string.ui_parol_soedineniya)) },
        visualTransformation = PasswordVisualTransformation(),
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
internal fun ProfileTransportSection(p: Profile, onChange: (Profile) -> Unit) {
    var carrierMenu by remember { mutableStateOf(false) }
    Text(UiText.get(R.string.ui_transport_do_servera), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.primary)
    Box {
        OutlinedButton(onClick = { carrierMenu = true }, shape = AppShapes.lg, modifier = Modifier.fillMaxWidth()) {
            Text(carrierLabel(p.carrier))
        }
        DropdownMenu(carrierMenu, { carrierMenu = false }) {
            listOf("turn", "direct", "s3", "webrtc", "room-yadocs", "room-volga", "room-boards", "room-mailru", "room-cups", "room-avito", "telemost").forEach { c ->
                DropdownMenuItem(text = { Text(carrierLabel(c)) }, onClick = {
                    onChange(
                        p.copy(
                            carrier = c,
                            mode = if (c == "turn" || c == "direct") p.mode else "raw",
                        ),
                    )
                    carrierMenu = false
                })
            }
        }
    }
    if (p.carrier == "turn" || p.carrier == "direct") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            listOf("udp" to "UDP", "tcp" to "TCP", "tls" to "TLS").forEach { (k, label) ->
                ProtocolChip(label, p.transport == k, modifier = Modifier.weight(1f)) { onChange(p.copy(transport = k)) }
            }
        }
    }
}

@Composable
internal fun ProfileModeSection(p: Profile, onChange: (Profile) -> Unit) {
    Text(UiText.get(R.string.ui_rezhim_yadra), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.primary)
    if (p.carrier == "turn" || p.carrier == "direct") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            ProtocolChip(UiText.get(R.string.ui_syroy_ip_raw), p.mode == "raw", modifier = Modifier.weight(1f)) { onChange(p.copy(mode = "raw")) }
            ProtocolChip("WireGuard", p.mode == "wg", modifier = Modifier.weight(1f)) { onChange(p.copy(mode = "wg")) }
        }
    } else {
        Text(
            UiText.get(R.string.ui_ispolzuetsya_tolko_raw_ip, carrierLabel(p.carrier)),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
internal fun ProfileProviderSection(
    p: Profile,
    onChange: (Profile) -> Unit,
    onVkLogin: () -> Unit,
    onMaxLogin: () -> Unit,
    globalVk: Boolean,
    globalMax: Boolean,
) {
    var providerMenu by remember { mutableStateOf(false) }
    Text(UiText.get(R.string.ui_provayder_turn), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.primary)
    Box {
        OutlinedButton(onClick = { providerMenu = true }, shape = AppShapes.lg, modifier = Modifier.fillMaxWidth()) {
            Text(providerLabel(p.provider))
        }
        DropdownMenu(providerMenu, { providerMenu = false }) {
            listOf("vk", "vk-anon", "vk-teams", "ok", "max", "jitsi", "manual").forEach { prov ->
                DropdownMenuItem(text = { Text(providerLabel(prov)) }, onClick = {
                    onChange(p.copy(provider = prov, authMode = modeForProvider(prov)))
                    providerMenu = false
                })
            }
        }
    }
    if (p.provider == "vk") {
        ProtocolChip(UiText.get(R.string.ui_akkaunt_vk), true, modifier = Modifier.fillMaxWidth()) {
            onChange(p.copy(authMode = "account"))
        }
        OutlinedButton(onClick = onVkLogin, shape = AppShapes.md, modifier = Modifier.fillMaxWidth()) {
            Text(if (p.vkAccessToken.isNotBlank() || globalVk) UiText.get(R.string.ui_vk_token_sohranen_obnovit) else UiText.get(R.string.ui_voyti_v_vk))
        }
        OutlinedTextField(p.vkAccessToken, { onChange(p.copy(vkAccessToken = it)) }, label = { Text(UiText.get(R.string.ui_vk_access_token_neobyazatelno_pri_obschem_vhode)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
    }
    if (p.provider == "max") {
        OutlinedButton(onClick = onMaxLogin, shape = AppShapes.md, modifier = Modifier.fillMaxWidth()) {
            Text(if (p.maxToken.isNotBlank() || globalMax) UiText.get(R.string.ui_max_token_sohranen_obnovit) else UiText.get(R.string.ui_voyti_v_max))
        }
        OutlinedTextField(p.maxToken, { onChange(p.copy(maxToken = it)) }, label = { Text(UiText.get(R.string.ui_max_token_neobyazatelno_pri_obschem_vhode)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
    }
    if (p.provider == "manual") {
        OutlinedTextField(
            value = p.turnUrls.joinToString(", "),
            onValueChange = { txt -> onChange(p.copy(turnUrls = txt.split(",").map(String::trim).filter(String::isNotEmpty))) },
            label = { Text("TURN URLs (turn:host:3478?transport=udp)") },
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(p.turnUser, { onChange(p.copy(turnUser = it)) }, label = { Text("TURN user") }, singleLine = true, modifier = Modifier.weight(1f))
            OutlinedTextField(p.turnPass, { onChange(p.copy(turnPass = it)) }, label = { Text("TURN pass") }, singleLine = true, modifier = Modifier.weight(1f))
        }
    } else if (p.provider == "jitsi") {
        OutlinedTextField(p.jitsiRoom, { onChange(p.copy(jitsiRoom = it, invite = it)) }, label = { Text("Jitsi host/room") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    } else if (p.provider == "vk-teams") {
        Text(
            UiText.get(R.string.ui_gost_registriruetsya_bez_ssylki_i_akkaunta),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    } else {
        val invLabel = when (p.provider) {
            "ok" -> UiText.get(R.string.ui_ssylka_ok_joincall)
            "max" -> "MAX group ID"
            else -> UiText.get(R.string.ui_ssylka_ili_hesh_zvonka_neobyazatelno_dlya_vk)
        }
        OutlinedTextField(p.invite, { onChange(p.copy(invite = it)) }, label = { Text(invLabel) }, minLines = 2, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
internal fun ProfileObfuscationSection(p: Profile, onChange: (Profile) -> Unit) {
    var saltMenu by remember { mutableStateOf(false) }
    Text(UiText.get(R.string.ui_obfuskatsiya), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.primary)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        ProtocolChip("ChaCha20", p.obfs == "rtp-chacha", modifier = Modifier.weight(1f)) { onChange(p.copy(obfs = "rtp-chacha")) }
        ProtocolChip(UiText.get(R.string.ui_golos_video), p.obfs == "rtp-unified", modifier = Modifier.weight(1f)) { onChange(p.copy(obfs = "rtp-unified")) }
        ProtocolChip("SRTP", p.obfs == "rtp-srtp", modifier = Modifier.weight(1f)) { onChange(p.copy(obfs = "rtp-srtp")) }
    }
    val saltLabel = when (p.wrapSalt) {
        "mrtt" -> "MRTT"; "csqtt" -> "CSQTT"; "framecraft" -> "FrameCraft (legacy)"; else -> "WDTT / qWDTT / TurnPlus"
    }
    Box {
        OutlinedButton(onClick = { saltMenu = true }, shape = AppShapes.lg, modifier = Modifier.fillMaxWidth()) {
            Text(UiText.get(R.string.ui_sol, saltLabel))
        }
        DropdownMenu(saltMenu, { saltMenu = false }) {
            listOf("" to "WDTT / qWDTT / TurnPlus", "mrtt" to "MRTT", "csqtt" to "CSQTT", "framecraft" to "FrameCraft (legacy)").forEach { (v, label) ->
                DropdownMenuItem(text = { Text(label) }, onClick = { onChange(p.copy(wrapSalt = v)); saltMenu = false })
            }
        }
    }
}
