package dev.framecraft.app.ui.screens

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
    var carrierMenu by remember { mutableStateOf(false) }
    var providerMenu by remember { mutableStateOf(false) }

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
                    Text("Редактор профиля", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Filled.Close, contentDescription = "Закрыть")
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "${p.protocol} · ${p.method}" +
                        if (p.carrierConfig.isNotBlank()) " · конфиг ссылки" else "",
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
                    Text("Сервер", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.primary)
                    OutlinedTextField(p.name, { p = p.copy(name = it) }, label = { Text("Название") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(p.server.host, { p = p.copy(server = p.server.copy(host = it.trim())) }, label = { Text("IP / домен") }, singleLine = true, modifier = Modifier.weight(1f))
                        OutlinedTextField(
                            p.server.port.toString(),
                            { p = p.copy(server = p.server.copy(port = it.toIntOrNull() ?: 56000)) },
                            label = { Text("Порт") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.width(100.dp),
                        )
                    }
                    if (p.carrier == "turn" || p.carrier == "direct") {
                        OutlinedTextField(
                            p.server.rawPort.takeIf { it != 0 }?.toString().orEmpty(),
                            { p = p.copy(server = p.server.copy(rawPort = it.toIntOrNull() ?: 0)) },
                            label = { Text("Raw-порт пира (пусто = основной; qWDTT raw: 56003)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    OutlinedTextField(
                        p.server.password,
                        { p = p.copy(server = p.server.copy(password = it)) },
                        label = { Text("Пароль соединения") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    }

                    Text("Транспорт до сервера", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.primary)
                    Box {
                        OutlinedButton(onClick = { carrierMenu = true }, shape = AppShapes.lg, modifier = Modifier.fillMaxWidth()) {
                            Text(carrierLabel(p.carrier))
                        }
                        DropdownMenu(carrierMenu, { carrierMenu = false }) {
                            listOf("turn", "direct", "s3", "webrtc", "room-yadocs", "room-volga", "room-boards", "room-mailru", "room-cups", "room-avito", "telemost").forEach { c ->
                                DropdownMenuItem(text = { Text(carrierLabel(c)) }, onClick = {
                                    p = p.copy(
                                        carrier = c,
                                        mode = if (c == "turn" || c == "direct") p.mode else "raw",
                                    )
                                    carrierMenu = false
                                })
                            }
                        }
                    }
                    if (p.carrier == "turn" || p.carrier == "direct") {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            listOf("udp" to "UDP", "tcp" to "TCP", "tls" to "TLS").forEach { (k, label) ->
                                ProtocolChip(label, p.transport == k, modifier = Modifier.weight(1f)) { p = p.copy(transport = k) }
                            }
                        }
                    }

                    if (p.carrier != "tor") {
                    Text("Режим ядра", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.primary)
                    if (p.carrier == "turn" || p.carrier == "direct") {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            ProtocolChip("Сырой IP (raw)", p.mode == "raw", modifier = Modifier.weight(1f)) { p = p.copy(mode = "raw") }
                            ProtocolChip("WireGuard", p.mode == "wg", modifier = Modifier.weight(1f)) { p = p.copy(mode = "wg") }
                        }
                    } else {
                        Text(
                            "Для ${carrierLabel(p.carrier)} используется только сырой IP (raw).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    }

                    if (p.carrier == "turn") {
                        Text("Провайдер TURN", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.primary)
                        Box {
                            OutlinedButton(onClick = { providerMenu = true }, shape = AppShapes.lg, modifier = Modifier.fillMaxWidth()) {
                                Text(providerLabel(p.provider))
                            }
                            DropdownMenu(providerMenu, { providerMenu = false }) {
                                listOf("vk", "vk-anon", "vk-teams", "ok", "max", "jitsi", "manual").forEach { prov ->
                                    DropdownMenuItem(text = { Text(providerLabel(prov)) }, onClick = {
                                        p = p.copy(provider = prov, authMode = modeForProvider(prov))
                                        providerMenu = false
                                    })
                                }
                            }
                        }
                        if (p.provider == "vk") {
                            ProtocolChip("Аккаунт VK", true, modifier = Modifier.fillMaxWidth()) {
                                p = p.copy(authMode = "account")
                            }
                            OutlinedButton(onClick = onVkLogin, shape = AppShapes.md, modifier = Modifier.fillMaxWidth()) {
                                Text(if (p.vkAccessToken.isNotBlank() || globalVk) "VK токен сохранён (обновить)" else "Войти в VK")
                            }
                            OutlinedTextField(p.vkAccessToken, { p = p.copy(vkAccessToken = it) }, label = { Text("VK access_token (необяз. если вошли глобально)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        }
                        if (p.provider == "max") {
                            OutlinedButton(onClick = onMaxLogin, shape = AppShapes.md, modifier = Modifier.fillMaxWidth()) {
                                Text(if (p.maxToken.isNotBlank() || globalMax) "MAX токен сохранён (обновить)" else "Войти в MAX")
                            }
                            OutlinedTextField(p.maxToken, { p = p.copy(maxToken = it) }, label = { Text("MAX token (необяз. если вошли глобально)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        }
                        if (p.provider == "manual") {
                            OutlinedTextField(
                                value = p.turnUrls.joinToString(", "),
                                onValueChange = { txt -> p = p.copy(turnUrls = txt.split(",").map(String::trim).filter(String::isNotEmpty)) },
                                label = { Text("TURN URLs (turn:host:3478?transport=udp)") },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(p.turnUser, { p = p.copy(turnUser = it) }, label = { Text("TURN user") }, singleLine = true, modifier = Modifier.weight(1f))
                                OutlinedTextField(p.turnPass, { p = p.copy(turnPass = it) }, label = { Text("TURN pass") }, singleLine = true, modifier = Modifier.weight(1f))
                            }
                        } else if (p.provider == "jitsi") {
                            OutlinedTextField(p.jitsiRoom, { p = p.copy(jitsiRoom = it, invite = it) }, label = { Text("Jitsi host/room") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        } else if (p.provider == "vk-teams") {
                            Text(
                                "Гость регистрируется сам, ссылка и аккаунт не нужны.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            val invLabel = when (p.provider) {
                                "ok" -> "Ссылка OK / joincall"
                                "max" -> "MAX group ID"
                                else -> "Ссылка / хэш звонка (необяз. для VK аккаунта)"
                            }
                            OutlinedTextField(p.invite, { p = p.copy(invite = it) }, label = { Text(invLabel) }, minLines = 2, modifier = Modifier.fillMaxWidth())
                        }
                    }

                    if (p.carrier == "turn" || p.carrier == "direct") {
                        Text("Обфускация", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.primary)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            ProtocolChip("ChaCha20", p.obfs == "rtp-chacha", modifier = Modifier.weight(1f)) { p = p.copy(obfs = "rtp-chacha") }
                            ProtocolChip("Голос + видео", p.obfs == "rtp-unified", modifier = Modifier.weight(1f)) { p = p.copy(obfs = "rtp-unified") }
                            ProtocolChip("SRTP", p.obfs == "rtp-srtp", modifier = Modifier.weight(1f)) { p = p.copy(obfs = "rtp-srtp") }
                        }
                        var saltMenu by remember { mutableStateOf(false) }
                        val saltLabel = when (p.wrapSalt) {
                            "mrtt" -> "MRTT"; "csqtt" -> "CSQTT"; "framecraft" -> "FrameCraft (legacy)"; else -> "WDTT / qWDTT / TurnPlus"
                        }
                        Box {
                            OutlinedButton(onClick = { saltMenu = true }, shape = AppShapes.lg, modifier = Modifier.fillMaxWidth()) {
                                Text("Соль: $saltLabel")
                            }
                            DropdownMenu(saltMenu, { saltMenu = false }) {
                                listOf("" to "WDTT / qWDTT / TurnPlus", "mrtt" to "MRTT", "csqtt" to "CSQTT", "framecraft" to "FrameCraft (legacy)").forEach { (v, label) ->
                                    DropdownMenuItem(text = { Text(label) }, onClick = { p = p.copy(wrapSalt = v); saltMenu = false })
                                }
                            }
                        }
                    }

                    if (p.carrier == "s3") {
                        Text("S3 параметры", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.primary)
                        OutlinedTextField(p.s3.endpoint, { p = p.copy(s3 = p.s3.copy(endpoint = it.trim())) }, label = { Text("Endpoint (https://storage.yandexcloud.net)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(p.s3.region, { p = p.copy(s3 = p.s3.copy(region = it.trim())) }, label = { Text("Region") }, singleLine = true, modifier = Modifier.weight(1f))
                            OutlinedTextField(p.s3.bucket, { p = p.copy(s3 = p.s3.copy(bucket = it.trim())) }, label = { Text("Bucket") }, singleLine = true, modifier = Modifier.weight(1f))
                        }
                        OutlinedTextField(p.s3.prefix, { p = p.copy(s3 = p.s3.copy(prefix = it.trim())) }, label = { Text("Prefix") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(p.s3.accessKey, { p = p.copy(s3 = p.s3.copy(accessKey = it.trim())) }, label = { Text("Access Key") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(p.s3.secretKey, { p = p.copy(s3 = p.s3.copy(secretKey = it.trim())) }, label = { Text("Secret Key") }, visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth())
                    }

                    if (p.carrier.startsWith("room-") || p.carrier == "telemost") {
                        Text("Room / WebSocket канал", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.primary)
                        OutlinedTextField(p.room.url, { p = p.copy(room = p.room.copy(url = it.trim())) }, label = { Text("Room / WebSocket URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(p.room.token, { p = p.copy(room = p.room.copy(token = it.trim())) }, label = { Text("Room token") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            p.workers.toString(),
                            { p = p.copy(workers = it.toIntOrNull()?.coerceIn(1, 32) ?: 9) },
                            label = { Text("Воркеры") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            p.mtu.toString(),
                            { p = p.copy(mtu = it.toIntOrNull()?.coerceIn(576, 1500) ?: 1280) },
                            label = { Text("MTU") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    OutlinedTextField(
                        p.dns.joinToString(","),
                        { p = p.copy(dns = it.split(",").map(String::trim).filter(String::isNotEmpty)) },
                        label = { Text("DNS (через запятую)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = { vm.saveProfile(p); onDismiss() },
                        shape = AppShapes.md,
                        modifier = Modifier.weight(1f).height(44.dp),
                    ) { Text("Сохранить", fontWeight = FontWeight.SemiBold) }
                    Button(
                        onClick = { vm.saveProfile(p); vm.setActive(p.id); onDismiss() },
                        shape = AppShapes.md,
                        modifier = Modifier.weight(1f).height(44.dp),
                    ) { Text("Активировать", fontWeight = FontWeight.Medium) }
                }
            }
        }
    }
}


@Composable
private fun ManualProtocolChooser(
    onDismiss: () -> Unit,
    onPick: (String) -> Unit,
) {
    val nativeKeys = listOf(
        "qwdtt", "csqtt", "mrtt", "wdttplus", "freeturn", "olcrtc", "openflux", "openfluxkey",
        "s3bypass", "aivpn", "sstp", "jorey", "tots", "dnstt", "vaydns", "slipstream",
        "masterdns", "cottendns", "stormdns", "soar", "slipnet",
    )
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
                    Text("Протокол и режим", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Filled.Close, contentDescription = "Закрыть")
                    }
                }
                Text(
                    "Выберите протокол — дальше откроются его режимы и параметры",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 500.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ProtocolChip(
                        label = "TURN / каналы · raw и WireGuard",
                        selected = false,
                        modifier = Modifier.fillMaxWidth(),
                    ) { onPick("turn") }
                    (listOf("turn") + nativeKeys.map { "native:$it" }).drop(1).chunked(2).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            row.forEach { item ->
                                val key = item.removePrefix("native:")
                                ProtocolChip(
                                    label = nativeProtocolTitle(key),
                                    selected = false,
                                    modifier = Modifier.weight(1f),
                                ) { onPick(key) }
                            }
                            if (row.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}
