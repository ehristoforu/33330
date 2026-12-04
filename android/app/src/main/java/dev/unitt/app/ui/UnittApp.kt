package dev.unitt.app.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import dev.unitt.app.AppViewModel
import dev.unitt.app.data.ManagedHost
import dev.unitt.app.data.Profile
import dev.unitt.app.data.UnittStore
import dev.unitt.app.tunnel.CoreState

@Composable
fun UnittApp(vm: AppViewModel, onConnect: () -> Unit, onDisconnect: () -> Unit) {
    val cfg by vm.cfg.collectAsStateWithLifecycle()
    val core by vm.core.collectAsStateWithLifecycle()
    val logs by vm.logs.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val snack = remember { SnackbarHostState() }
    var tab by remember { mutableStateOf(0) }
    var showLink by remember { mutableStateOf(false) }
    var editProfile by remember { mutableStateOf<Profile?>(null) }
    var editHost by remember { mutableStateOf<ManagedHost?>(null) }
    var showVk by remember { mutableStateOf(false) }
    var showMax by remember { mutableStateOf(false) }

    LaunchedEffect(message) {
        message?.let { snack.showSnackbar(it); vm.clearMessage() }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snack) },
        bottomBar = {
            NavigationBar {
                val items = listOf(
                    "Подключение" to Icons.Filled.Home,
                    "Серверы" to Icons.Filled.Cloud,
                    "Профили" to Icons.Filled.Folder,
                    "Настройки" to Icons.Filled.Settings,
                    "Логи" to Icons.Filled.Terminal,
                )
                items.forEachIndexed { i, (label, icon) ->
                    NavigationBarItem(
                        selected = tab == i,
                        onClick = { tab = i },
                        icon = { Icon(icon, label) },
                        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    )
                }
            }
        },
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad)) {
            when (tab) {
                0 -> HomeScreen(
                    vm = vm, core = core,
                    onConnect = onConnect, onDisconnect = onDisconnect,
                    onAdd = { showLink = true },
                    onEdit = { editProfile = it },
                )
                1 -> ServersScreen(vm, onAdd = { editHost = ManagedHost() }, onEdit = { editHost = it })
                2 -> ProfilesScreen(
                    vm, onAdd = { showLink = true },
                    onEdit = { editProfile = it },
                )
                3 -> SettingsScreen(vm, onVk = { showVk = true }, onMax = { showMax = true })
                else -> LogsScreen(logs)
            }
        }
    }

    if (showLink) {
        AddLinkDialog(
            onDismiss = { showLink = false },
            onAdd = { raw, pass ->
                if (vm.addFromLink(raw, pass)) showLink = false
            },
        )
    }
    editProfile?.let { p ->
        ProfileDialog(vm, p, onDismiss = { editProfile = null })
    }
    editHost?.let { h ->
        HostDialog(vm, h, onDismiss = { editHost = null })
    }
    if (showVk) VkLoginDialog(
        onDismiss = { showVk = false },
        onToken = { token ->
            vm.active()?.let { vm.saveProfile(it.copy(vkAccessToken = token, provider = "vk")) }
            showVk = false
        },
    )
    if (showMax) MaxLoginDialog(
        onDismiss = { showMax = false },
        onToken = { token ->
            vm.active()?.let { vm.saveProfile(it.copy(maxToken = token, provider = "max")) }
            showMax = false
        },
    )
}

@Composable
private fun HomeScreen(
    vm: AppViewModel, core: CoreState,
    onConnect: () -> Unit, onDisconnect: () -> Unit,
    onAdd: () -> Unit, onEdit: (Profile) -> Unit,
) {
    val cfg by vm.cfg.collectAsStateWithLifecycle()
    val active = cfg.profiles.firstOrNull { it.id == cfg.activeId } ?: cfg.profiles.firstOrNull()
    Column(
        Modifier.fillMaxSize().padding(20.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("UNITT", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Black)
        Text("UnifiedTT · один клиент на все протоколы", style = MaterialTheme.typography.bodyMedium)

        Card(
            colors = CardDefaults.cardColors(
                containerColor = if (core.connected) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.surfaceVariant,
            ),
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val fg = if (core.connected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                Text(
                    when {
                        core.error.isNotBlank() -> "Ошибка"
                        core.connected -> "Подключено"
                        core.running -> "Подключение…"
                        else -> "Отключено"
                    },
                    color = fg, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                )
                if (core.connected) {
                    Text("IP ${core.ip} · DNS ${core.dns} · MTU ${core.mtu}", color = fg)
                } else if (core.error.isNotBlank()) {
                    Text(core.error, color = fg, maxLines = 3, overflow = TextOverflow.Ellipsis)
                } else {
                    Text("Выберите профиль и нажмите «Подключить».", color = fg)
                }
                Spacer(Modifier.height(4.dp))
                if (core.running || core.connected) {
                    Button(
                        onClick = onDisconnect,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError,
                        ),
                    ) { Icon(Icons.Filled.Stop, null); Spacer(Modifier.width(6.dp)); Text("Отключить") }
                } else {
                    Button(onClick = onConnect) {
                        Icon(Icons.Filled.PlayArrow, null); Spacer(Modifier.width(6.dp)); Text("Подключить")
                    }
                }
            }
        }

        Text("Профиль", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        if (active == null) {
            OutlinedButton(onClick = onAdd, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Filled.Add, null); Spacer(Modifier.width(6.dp)); Text("Добавить ссылку unitt://")
            }
        } else {
            Card(Modifier.fillMaxWidth().clickable { onEdit(active) }) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(active.name.ifBlank { "Без имени" }, style = MaterialTheme.typography.titleMedium)
                    Text("${active.provider} · ${active.carrier} · ${active.obfs}", style = MaterialTheme.typography.bodySmall)
                    Text(
                        if (active.server.host.isBlank()) "сервер не задан"
                        else "${active.server.host}:${active.server.port}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onAdd) { Text("Импорт") }
                OutlinedButton(onClick = { onEdit(active) }) { Text("Изменить") }
            }
        }

        HorizontalDivider()
        Text("Провайдеры", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(
            "VK (вход в аккаунт), OK, MAX, Jitsi, Телемост, документы/доски, S3, direct.",
            style = MaterialTheme.typography.bodySmall,
        )
        Text(
            "VK анонимные звонки отключены сервисом 02.12.2026 — используется вход в аккаунт. " +
                "OK-гостевые звонки работают без аккаунта.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun ProfilesScreen(vm: AppViewModel, onAdd: () -> Unit, onEdit: (Profile) -> Unit) {
    val cfg by vm.cfg.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Профили", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
            IconButton(onClick = onAdd) { Icon(Icons.Filled.Add, "Добавить") }
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(cfg.profiles, key = { it.id }) { p ->
                Card(Modifier.fillMaxWidth().clickable { onEdit(p) }) {
                    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(p.name.ifBlank { "Профиль" }, fontWeight = FontWeight.SemiBold)
                            Text("${p.provider} · ${p.carrier}", style = MaterialTheme.typography.bodySmall)
                            Text(
                                if (p.server.host.isBlank()) "без сервера" else "${p.server.host}:${p.server.port}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        if (cfg.activeId == p.id) Text("активен", style = MaterialTheme.typography.labelSmall)
                        IconButton(onClick = { vm.deleteProfile(p.id) }) {
                            Icon(Icons.Filled.Delete, "Удалить")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ServersScreen(vm: AppViewModel, onAdd: () -> Unit, onEdit: (ManagedHost) -> Unit) {
    val cfg by vm.cfg.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Серверы", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
            IconButton(onClick = onAdd) { Icon(Icons.Filled.Add, "Добавить сервер") }
        }
        if (cfg.managedHosts.isEmpty()) {
            Text("Добавьте VPS: приложение загрузит unitt-server и настроит NAT.")
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(cfg.managedHosts, key = { it.id }) { h ->
                Card(Modifier.fillMaxWidth().clickable { onEdit(h) }) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(h.name.ifBlank { h.host }, fontWeight = FontWeight.SemiBold)
                        Text("${h.sshUser}@${h.host}:${h.sshPort}", style = MaterialTheme.typography.bodySmall)
                        Text(
                            "DTLS ${h.dtlsPort} · raw ${h.rawPort}" +
                                if (h.version.isNotBlank()) " · v${h.version}" else "",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsScreen(vm: AppViewModel, onVk: () -> Unit, onMax: () -> Unit) {
    val cfg by vm.cfg.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Настройки", style = MaterialTheme.typography.headlineSmall)
        Text("Тема", fontWeight = FontWeight.SemiBold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("system" to "Система", "light" to "Светлая", "dark" to "Тёмная").forEach { (k, v) ->
                val sel = cfg.settings.theme == k
                if (sel) Button(onClick = { vm.setTheme(k) }) { Text(v) }
                else OutlinedButton(onClick = { vm.setTheme(k) }) { Text(v) }
            }
        }
        HorizontalDivider()
        Text("Аккаунты", fontWeight = FontWeight.SemiBold)
        OutlinedButton(onClick = onVk, modifier = Modifier.fillMaxWidth()) { Text("Войти в VK") }
        OutlinedButton(onClick = onMax, modifier = Modifier.fillMaxWidth()) { Text("Войти в MAX") }
        Text("Токены хранятся в unitt.json, зашифрованы Android Keystore.", style = MaterialTheme.typography.bodySmall)
        HorizontalDivider()
        Text("Логи", fontWeight = FontWeight.SemiBold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("info", "debug").forEach { l ->
                if (cfg.settings.logLevel == l) Button(onClick = { vm.setLogLevel(l) }) { Text(l) }
                else OutlinedButton(onClick = { vm.setLogLevel(l) }) { Text(l) }
            }
        }
        HorizontalDivider()
        Text("О проекте", fontWeight = FontWeight.SemiBold)
        Text("Unitt 0.1.0 · GPL-3.0", style = MaterialTheme.typography.bodySmall)
        Text("Один сервер поддерживает все транспорты: TURN, direct, S3, room-каналы, raw TUN.", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun LogsScreen(logs: List<String>) {
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(logs.size) {
        if (logs.isNotEmpty()) listState.animateScrollToItem(logs.size - 1)
    }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().background(Color.Black).padding(10.dp),
    ) {
        items(logs) { line ->
            Text(line, color = Color(0xFFB9F6CA), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun AddLinkDialog(onDismiss: () -> Unit, onAdd: (String, String) -> Unit) {
    var raw by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Импорт ссылки") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = raw, onValueChange = { raw = it },
                    label = { Text("unitt:// / qwdtt:// / wdtt:// / freeturn:// …") },
                    minLines = 3, modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = pass, onValueChange = { pass = it },
                    label = { Text("Пароль ссылки (если зашифрована)") },
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = { TextButton(onClick = { onAdd(raw, pass) }) { Text("Добавить") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

@Composable
private fun ProfileDialog(vm: AppViewModel, initial: Profile, onDismiss: () -> Unit) {
    var p by remember { mutableStateOf(initial) }
    var providerMenu by remember { mutableStateOf(false) }
    var carrierMenu by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Профиль") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(p.name, { p = p.copy(name = it) }, label = { Text("Название") }, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(p.server.host, { p = p.copy(server = p.server.copy(host = it)) }, label = { Text("Хост") }, modifier = Modifier.weight(1f))
                    OutlinedTextField(p.server.port.toString(), { p = p.copy(server = p.server.copy(port = it.toIntOrNull() ?: 56000)) }, label = { Text("Порт") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.width(100.dp))
                }
                OutlinedTextField(p.server.password, { p = p.copy(server = p.server.copy(password = it)) }, label = { Text("Пароль соединения") }, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                Box {
                    OutlinedButton(onClick = { providerMenu = true }, modifier = Modifier.fillMaxWidth()) { Text("Провайдер: ${p.provider}") }
                    DropdownMenu(providerMenu, { providerMenu = false }) {
                        listOf("vk", "vk-anon", "ok", "max", "jitsi", "manual").forEach {
                            DropdownMenuItem(text = { Text(it) }, onClick = { p = p.copy(provider = it); providerMenu = false })
                        }
                    }
                }
                Box {
                    OutlinedButton(onClick = { carrierMenu = true }, modifier = Modifier.fillMaxWidth()) { Text("Транспорт: ${p.carrier}") }
                    DropdownMenu(carrierMenu, { carrierMenu = false }) {
                        listOf("turn", "direct", "s3", "room-yadocs", "room-boards", "room-mailru", "room-cups", "room-avito", "telemost").forEach {
                            DropdownMenuItem(text = { Text(it) }, onClick = { p = p.copy(carrier = it); carrierMenu = false })
                        }
                    }
                }
                OutlinedTextField(p.invite, { p = p.copy(invite = it) }, label = { Text("Invite / хеш / MAX group") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(p.jitsiRoom, { p = p.copy(jitsiRoom = it) }, label = { Text("Jitsi host/room") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(p.room.url, { p = p.copy(room = p.room.copy(url = it)) }, label = { Text("Room URL (docs/boards/telemost)") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(p.room.token, { p = p.copy(room = p.room.copy(token = it)) }, label = { Text("Room token") }, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(p.s3.endpoint, { p = p.copy(s3 = p.s3.copy(endpoint = it)) }, label = { Text("S3 endpoint") }, modifier = Modifier.weight(1f))
                    OutlinedTextField(p.s3.bucket, { p = p.copy(s3 = p.s3.copy(bucket = it)) }, label = { Text("bucket") }, modifier = Modifier.weight(1f))
                }
                OutlinedTextField(p.s3.accessKey, { p = p.copy(s3 = p.s3.copy(accessKey = it)) }, label = { Text("S3 access key") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(p.s3.secretKey, { p = p.copy(s3 = p.s3.copy(secretKey = it)) }, label = { Text("S3 secret key") }, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("rtp-chacha", "rtp-srtp").forEach { m ->
                        if (p.obfs == m) Button(onClick = {}) { Text(m) } else OutlinedButton(onClick = { p = p.copy(obfs = m) }) { Text(m) }
                    }
                }
                TextButton(onClick = { vm.saveProfile(p); vm.setActive(p.id); onDismiss() }) { Text("Сделать активным") }
            }
        },
        confirmButton = { TextButton(onClick = { vm.saveProfile(p); onDismiss() }) { Text("Сохранить") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

@Composable
private fun HostDialog(vm: AppViewModel, initial: ManagedHost, onDismiss: () -> Unit) {
    var h by remember { mutableStateOf(initial) }
    var sshPass by remember { mutableStateOf(initial.sshPassword) }
    var connPass by remember { mutableStateOf(initial.password.ifBlank { UnittStore.generatePassword() }) }
    val deployLog by vm.deployLog.collectAsStateWithLifecycle()
    var busy by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial.host.isBlank()) "Новый сервер" else "Сервер") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(h.name, { h = h.copy(name = it) }, label = { Text("Название") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(h.host, { h = h.copy(host = it) }, label = { Text("IP / домен") }, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(h.sshUser, { h = h.copy(sshUser = it) }, label = { Text("SSH логин") }, modifier = Modifier.weight(1f))
                    OutlinedTextField(h.sshPort.toString(), { h = h.copy(sshPort = it.toIntOrNull() ?: 22) }, label = { Text("SSH порт") }, modifier = Modifier.width(100.dp))
                }
                OutlinedTextField(sshPass, { sshPass = it; h = h.copy(sshPassword = it) }, label = { Text("SSH пароль") }, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(h.sshKey, { h = h.copy(sshKey = it) }, label = { Text("SSH ключ (необязательно)") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(connPass, { connPass = it; h = h.copy(password = it) }, label = { Text("Пароль соединения") }, modifier = Modifier.fillMaxWidth())
                if (deployLog.isNotBlank()) {
                    Text(deployLog.takeLast(2000), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !busy && h.host.isNotBlank() && connPass.isNotBlank(),
                onClick = {
                    busy = true
                    vm.saveHost(h.copy(password = connPass))
                    vm.deploy(h.copy(password = connPass), sshPass) { busy = false }
                },
            ) { Text(if (busy) "Установка…" else "Развернуть") }
        },
        dismissButton = {
            Row {
                if (initial.host.isNotBlank()) {
                    TextButton(onClick = { vm.deleteHost(initial.id); onDismiss() }) { Text("Удалить") }
                }
                TextButton(onClick = onDismiss) { Text("Закрыть") }
            }
        },
    )
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun VkLoginDialog(onDismiss: () -> Unit, onToken: (String) -> Unit) {
    var attempt by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf("") }
    var web by remember { mutableStateOf<WebView?>(null) }
    val ctx = LocalContext.current
    val ua = remember(attempt) {
        if (attempt == 0) cleanWebViewUA(ctx)
        else "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    }
    val url = "https://oauth.vk.com/authorize?client_id=6287487&display=mobile" +
        "&redirect_uri=https%3A%2F%2Foauth.vk.com%2Fblank.html&response_type=token" +
        "&scope=messages&state=unitt&v=5.199"

    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth().fillMaxHeight(0.92f)) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Вход в VK", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    TextButton(onClick = { attempt++; error = "" }) { Text("Другой UA") }
                    TextButton(onClick = onDismiss) { Text("Закрыть") }
                }
                if (error.isNotBlank()) {
                    Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 12.dp))
                }
                AndroidView(
                    modifier = Modifier.fillMaxSize().weight(1f),
                    factory = { c ->
                        WebView(c).apply {
                            configureAuthWebView(this, ua, thirdParty = true)
                            webChromeClient = WebChromeClient()
                            webViewClient = object : WebViewClient() {
                                override fun onPageStarted(view: WebView, u: String?, favicon: Bitmap?) {
                                    tokenFrom(u.orEmpty())?.let { onToken(it); return }
                                }
                                override fun onPageFinished(view: WebView, u: String?) {
                                    tokenFrom(u.orEmpty())?.let { onToken(it); return }
                                    view.evaluateJavascript("(function(){try{return location.href}catch(e){return ''}})()") { r ->
                                        tokenFrom(r.trim().trim('"'))?.let(onToken)
                                    }
                                }
                                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                    val u = request.url.toString()
                                    tokenFrom(u)?.let { onToken(it); return true }
                                    return false
                                }
                                override fun doUpdateVisitedHistory(view: WebView, u: String?, isReload: Boolean) {
                                    tokenFrom(u.orEmpty())?.let(onToken)
                                }
                                override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, e: SslError) {
                                    val host = runCatching { Uri.parse(e.url).host.orEmpty() }.getOrDefault("")
                                    if (host.endsWith("vk.com") || host.endsWith("vk.ru") || host.endsWith("okcdn.ru")) handler.proceed() else handler.cancel()
                                }
                                override fun onReceivedError(view: WebView, request: WebResourceRequest, e: WebResourceError) {
                                    if (request.isForMainFrame) error = "Не удалось загрузить VK. Нажмите «Другой UA»."
                                }
                            }
                            web = this
                            loadUrl(url, authHeaders(ua))
                        }
                    },
                )
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun MaxLoginDialog(onDismiss: () -> Unit, onToken: (String) -> Unit) {
    var error by remember { mutableStateOf("") }
    var web by remember { mutableStateOf<WebView?>(null) }
    val ctx = LocalContext.current
    val ua = remember { cleanWebViewUA(ctx) }
    var done by remember { mutableStateOf(false) }
    val js = "(function(){try{var r=localStorage.getItem('__oneme_auth');" +
        "if(!r)return '';var o=JSON.parse(r);return (o&&o.token)||''}catch(e){return ''}})()"

    DisposableEffect(Unit) {
        onDispose { web?.stopLoading() }
    }
    LaunchedEffect(web) {
        val w = web ?: return@LaunchedEffect
        while (isActive && !done) {
            delay(1200)
            w.evaluateJavascript(js) { result ->
                val token = result.trim().trim('"')
                if (token.length > 20 && !done) {
                    done = true
                    onToken(token)
                }
            }
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth().fillMaxHeight(0.92f)) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Вход в MAX", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    TextButton(onClick = { web?.loadUrl("https://web.max.ru/", authHeaders(ua)); error = "" }) { Text("Повторить") }
                    TextButton(onClick = onDismiss) { Text("Закрыть") }
                }
                if (error.isNotBlank()) {
                    Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 12.dp))
                }
                AndroidView(
                    modifier = Modifier.fillMaxSize().weight(1f),
                    factory = { c ->
                        WebView(c).apply {
                            configureAuthWebView(this, ua, thirdParty = false)
                            webChromeClient = WebChromeClient()
                            webViewClient = object : WebViewClient() {
                                override fun onPageFinished(view: WebView, u: String?) {
                                    view.evaluateJavascript(js) { result ->
                                        val token = result.trim().trim('"')
                                        if (token.length > 20) onToken(token)
                                    }
                                }
                                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                    val h = request.url.host.orEmpty()
                                    return !(h.endsWith("max.ru") || h.endsWith("oneme.ru") || h.endsWith("okcdn.ru"))
                                }
                                override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, e: SslError) {
                                    val host = runCatching { Uri.parse(e.url).host.orEmpty() }.getOrDefault("")
                                    if (host.endsWith("max.ru") || host.endsWith("oneme.ru") || host.endsWith("okcdn.ru")) handler.proceed() else handler.cancel()
                                }
                                override fun onReceivedError(view: WebView, request: WebResourceRequest, e: WebResourceError) {
                                    if (request.isForMainFrame) error = "Не удалось загрузить MAX. Нажмите «Повторить»."
                                }
                            }
                            web = this
                            loadUrl("https://web.max.ru/", authHeaders(ua))
                        }
                    },
                )
            }
        }
    }
}

private fun cleanWebViewUA(ctx: android.content.Context): String {
    val ua = WebSettings.getDefaultUserAgent(ctx)
    return ua
        .replace("; wv", "")
        .replace(Regex("Version/\\d+\\.\\d+ "), "")
        .trim()
}

@SuppressLint("SetJavaScriptEnabled")
private fun configureAuthWebView(w: WebView, ua: String, thirdParty: Boolean) {
    w.settings.apply {
        javaScriptEnabled = true
        domStorageEnabled = true
        databaseEnabled = true
        javaScriptCanOpenWindowsAutomatically = true
        setSupportMultipleWindows(true)
        loadWithOverviewMode = true
        useWideViewPort = true
        blockNetworkLoads = false
        cacheMode = WebSettings.LOAD_DEFAULT
        mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        mediaPlaybackRequiresUserGesture = false
        userAgentString = ua
    }
    CookieManager.getInstance().setAcceptCookie(true)
    CookieManager.getInstance().setAcceptThirdPartyCookies(w, thirdParty)
    CookieManager.getInstance().flush()
}

private fun authHeaders(ua: String): Map<String, String> = mapOf(
    "User-Agent" to ua,
    "Accept-Language" to "ru-RU,ru;q=0.9,en;q=0.8",
    "Referer" to "https://vk.com/",
)

private fun tokenFrom(url: String): String? {
    if (!url.contains("access_token=")) return null
    val part = when {
        url.contains('#') -> url.substringAfter('#')
        url.contains('?') -> url.substringAfter('?')
        else -> url
    }
    return part.split('&')
        .firstOrNull { it.startsWith("access_token=") }
        ?.substringAfter('=')
        ?.takeIf { it.isNotBlank() }
}
