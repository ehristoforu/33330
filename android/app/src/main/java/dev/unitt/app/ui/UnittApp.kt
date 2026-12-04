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
import androidx.compose.material.icons.filled.FilterList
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
import androidx.compose.material3.Checkbox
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
import dev.unitt.app.data.SplitTunnel
import dev.unitt.app.data.UnittStore
import dev.unitt.app.tunnel.CoreState

@Composable
fun UnittApp(
    vm: AppViewModel,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onVkLogin: () -> Unit = {},
    onMaxLogin: () -> Unit = {},
) {
    val cfg by vm.cfg.collectAsStateWithLifecycle()
    val core by vm.core.collectAsStateWithLifecycle()
    val logs by vm.logs.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val snack = remember { SnackbarHostState() }
    var tab by remember { mutableStateOf(0) }
    var showLink by remember { mutableStateOf(false) }
    var editProfile by remember { mutableStateOf<Profile?>(null) }
    var editHost by remember { mutableStateOf<ManagedHost?>(null) }
    var showSettings by remember { mutableStateOf(false) }

    LaunchedEffect(message) {
        message?.let { snack.showSnackbar(it); vm.clearMessage() }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snack) },
        bottomBar = {
            NavigationBar {
                val items = listOf(
                    "Туннель" to Icons.Filled.Home,
                    "Серверы" to Icons.Filled.Cloud,
                    "Профили" to Icons.Filled.Folder,
                    "Обход" to Icons.Filled.FilterList,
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
                    onSettings = { showSettings = true },
                )
                1 -> ServersScreen(vm, onAdd = { editHost = ManagedHost() }, onEdit = { editHost = it })
                2 -> ProfilesScreen(
                    vm, onAdd = { showLink = true },
                    onEdit = { editProfile = it },
                )
                3 -> ExceptionsScreen(vm)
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
        ProfileDialog(
            vm, p,
            onDismiss = { editProfile = null },
            onVkLogin = {
                vm.saveProfile(p); vm.setActive(p.id); onVkLogin()
                editProfile = null
            },
            onMaxLogin = {
                vm.saveProfile(p); vm.setActive(p.id); onMaxLogin()
                editProfile = null
            },
        )
    }
    editHost?.let { h ->
        HostDialog(vm, h, onDismiss = { editHost = null })
    }
    if (showSettings) {
        Dialog(onDismissRequest = { showSettings = false }) {
            Surface(shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth().fillMaxHeight(0.95f)) {
                Column(Modifier.fillMaxSize()) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Настройки", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        TextButton(onClick = { showSettings = false }) { Text("Закрыть") }
                    }
                    SettingsScreen(vm, onVk = onVkLogin, onMax = onMaxLogin)
                }
            }
        }
    }
}

@Composable
private fun HomeScreen(
    vm: AppViewModel, core: CoreState,
    onConnect: () -> Unit, onDisconnect: () -> Unit,
    onAdd: () -> Unit, onEdit: (Profile) -> Unit,
    onSettings: () -> Unit,
) {
    val cfg by vm.cfg.collectAsStateWithLifecycle()
    val active = cfg.profiles.firstOrNull { it.id == cfg.activeId } ?: cfg.profiles.firstOrNull()
    Column(
        Modifier.fillMaxSize().padding(20.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("UNITT", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Black, modifier = Modifier.weight(1f))
            IconButton(onClick = onSettings) { Icon(Icons.Filled.Settings, "Настройки") }
        }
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
                    Text("${providerLabel(active.provider)} · ${carrierLabel(active.carrier)}", style = MaterialTheme.typography.bodySmall)
                    Text(
                        if (active.authMode == "account" && active.provider == "vk" && active.vkAccessToken.isBlank()) "аккаунт VK не подключён"
                        else if (active.authMode == "account" && active.provider == "max" && active.maxToken.isBlank()) "аккаунт MAX не подключён"
                        else "режим: ${active.authMode}",
                        style = MaterialTheme.typography.bodySmall,
                    )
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
private fun ExceptionsScreen(vm: AppViewModel) {
    val ctx = LocalContext.current
    val cfg by vm.cfg.collectAsStateWithLifecycle()
    val active = cfg.profiles.firstOrNull { it.id == cfg.activeId } ?: cfg.profiles.firstOrNull()
    val pm = ctx.packageManager
    val apps = remember {
        pm.getInstalledApplications(0)
            .filter { it.packageName != ctx.packageName }
            .map { it to pm.getApplicationLabel(it).toString() }
            .sortedBy { it.second.lowercase() }
    }
    var mode by remember(active?.id) { mutableStateOf(active?.split?.mode ?: "off") }
    var selected by remember(active?.id) { mutableStateOf(active?.split?.packages?.toSet() ?: emptySet()) }

    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text("Обход", style = MaterialTheme.typography.headlineSmall)
        Text("Какие приложения пускать мимо туннеля.", style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 8.dp)) {
            MethodChip("Весь трафик", mode == "off") { mode = "off" }
            MethodChip("Только выбранные", mode == "include") { mode = "include" }
            MethodChip("Исключить выбранные", mode == "exclude") { mode = "exclude" }
        }
        if (active == null) {
            Text("Сначала создайте профиль.")
        } else {
            LazyColumn(Modifier.weight(1f)) {
                items(apps, key = { it.first.packageName }) { (info, label) ->
                    Row(Modifier.fillMaxWidth().clickable {
                        selected = if (selected.contains(info.packageName)) selected - info.packageName else selected + info.packageName
                    }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = selected.contains(info.packageName),
                            onCheckedChange = {
                                selected = if (selected.contains(info.packageName)) selected - info.packageName else selected + info.packageName
                            },
                        )
                        Column {
                            Text(label, maxLines = 1)
                            Text(info.packageName, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                        }
                    }
                }
            }
            Button(
                onClick = {
                    vm.saveProfile(active.copy(split = SplitTunnel(mode, selected.toList(), active.split.cidrs)))
                    vm.notify("Настройки обхода сохранены")
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Сохранить обход") }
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
        val active = cfg.profiles.firstOrNull { it.id == cfg.activeId } ?: cfg.profiles.firstOrNull()
        val vkOk = active?.vkAccessToken?.isNotBlank() == true
        val maxOk = active?.maxToken?.isNotBlank() == true
        Text(
            if (active == null) "Нет активного профиля"
            else "VK: ${if (vkOk) "аккаунт подключён" else "не подключён"} · MAX: ${if (maxOk) "аккаунт подключён" else "не подключён"}",
            style = MaterialTheme.typography.bodySmall,
        )
        OutlinedButton(onClick = onVk, modifier = Modifier.fillMaxWidth()) { Text(if (vkOk) "VK: войти заново" else "Войти в VK") }
        OutlinedButton(onClick = onMax, modifier = Modifier.fillMaxWidth()) { Text(if (maxOk) "MAX: войти заново" else "Войти в MAX") }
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
        Text("Unitt ${dev.unitt.app.BuildConfig.VERSION_NAME} · GPL-3.0", style = MaterialTheme.typography.bodySmall)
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
private fun ProfileDialog(
    vm: AppViewModel,
    initial: Profile,
    onDismiss: () -> Unit,
    onVkLogin: () -> Unit,
    onMaxLogin: () -> Unit,
) {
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
                Section("Сервер")
                OutlinedTextField(p.name, { p = p.copy(name = it) }, label = { Text("Название") }, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(p.server.host, { p = p.copy(server = p.server.copy(host = it)) }, label = { Text("IP / домен") }, modifier = Modifier.weight(1f))
                    OutlinedTextField(p.server.port.toString(), { p = p.copy(server = p.server.copy(port = it.toIntOrNull() ?: 56000)) }, label = { Text("Порт") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.width(100.dp))
                }
                OutlinedTextField(p.server.password, { p = p.copy(server = p.server.copy(password = it)) }, label = { Text("Пароль соединения") }, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())

                Section("Транспорт")
                Box {
                    OutlinedButton(onClick = { carrierMenu = true }, modifier = Modifier.fillMaxWidth()) { Text(carrierLabel(p.carrier)) }
                    DropdownMenu(carrierMenu, { carrierMenu = false }) {
                        listOf("turn", "direct", "s3", "room-yadocs", "room-volga", "room-boards", "room-mailru", "room-cups", "room-avito", "telemost", "oneme").forEach {
                            DropdownMenuItem(text = { Text(carrierLabel(it)) }, onClick = { p = p.copy(carrier = it); carrierMenu = false })
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MethodChip("udp", p.transport == "udp") { p = p.copy(transport = "udp") }
                    MethodChip("tcp", p.transport == "tcp") { p = p.copy(transport = "tcp") }
                }

                Section("Как подключаться")
                Box {
                    OutlinedButton(onClick = { providerMenu = true }, modifier = Modifier.fillMaxWidth()) { Text("Сервис: ${providerLabel(p.provider)}") }
                    DropdownMenu(providerMenu, { providerMenu = false }) {
                        listOf("vk", "vk-anon", "ok", "max", "jitsi", "manual").forEach { prov ->
                            DropdownMenuItem(text = { Text(providerLabel(prov)) }, onClick = {
                                p = p.copy(provider = prov, authMode = modeFor(prov))
                                providerMenu = false
                            })
                        }
                    }
                }
                when (p.provider) {
                    "vk" -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MethodChip("Аккаунт VK", p.authMode == "account") { p = p.copy(authMode = "account", provider = "vk") }
                        MethodChip("Хэши / ссылки", p.authMode == "hashes") { p = p.copy(authMode = "hashes", provider = "vk") }
                    }
                    "vk-anon" -> Text("Режим: гостевые хэши VK. Отключён VK 02.12.2026, оставлен для старых ссылок.")
                    "ok" -> Text("Режим: OK-гостевые звонки, аккаунт не нужен.")
                    "max" -> Text("Режим: вход в аккаунт MAX. Нужен токен из «Настройки → Войти в MAX».")
                    "jitsi" -> Text("Режим: Jitsi-комната (XEP-0215 TURN, experimental).")
                }
                if (p.provider == "vk" && p.authMode == "account") {
                    val hasToken = p.vkAccessToken.isNotBlank()
                    OutlinedButton(onClick = onVkLogin, modifier = Modifier.fillMaxWidth()) {
                        Text(if (hasToken) "VK: токен уже сохранён (войти заново)" else "Войти в VK")
                    }
                }
                if (p.provider == "max") {
                    val hasToken = p.maxToken.isNotBlank()
                    OutlinedButton(onClick = onMaxLogin, modifier = Modifier.fillMaxWidth()) {
                        Text(if (hasToken) "MAX: токен уже сохранён (войти заново)" else "Войти в MAX")
                    }
                }
                if (p.provider == "vk" && p.authMode == "account") {
                    OutlinedTextField(p.vkAccessToken, { p = p.copy(vkAccessToken = it) }, label = { Text("VK access_token (если вход не открылся)") }, modifier = Modifier.fillMaxWidth())
                }
                if (p.provider == "max") {
                    OutlinedTextField(p.maxToken, { p = p.copy(maxToken = it) }, label = { Text("MAX token (если вход не открылся)") }, modifier = Modifier.fillMaxWidth())
                }
                if (p.authMode != "account" || p.provider == "ok" || p.provider == "vk-anon" || p.provider == "jitsi") {
                    val label = when (p.provider) {
                        "ok" -> "Ссылка OK / joincall"
                        "jitsi" -> "Jitsi host/room"
                        "max" -> "MAX group id"
                        else -> "Хэши VK (через запятую) или ссылки"
                    }
                    OutlinedTextField(p.invite, { p = p.copy(invite = it) }, label = { Text(label) }, modifier = Modifier.fillMaxWidth(), minLines = 2)
                }
                if (p.provider == "max") {
                    OutlinedTextField(p.invite, { p = p.copy(invite = it) }, label = { Text("MAX group id") }, modifier = Modifier.fillMaxWidth())
                }
                if (p.provider == "jitsi") {
                    OutlinedTextField(p.jitsiRoom, { p = p.copy(jitsiRoom = it) }, label = { Text("Jitsi room") }, modifier = Modifier.fillMaxWidth())
                }

                if (p.carrier == "turn" || p.carrier == "direct") {
                    Section("Обфускация")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MethodChip("RTP/ChaCha", p.obfs == "rtp-chacha") { p = p.copy(obfs = "rtp-chacha") }
                        MethodChip("SRTP", p.obfs == "rtp-srtp") { p = p.copy(obfs = "rtp-srtp") }
                    }
                }
                if (p.carrier == "s3" || p.carrier.startsWith("room-") || p.carrier == "telemost") {
                    Section("Данные канала")
                    OutlinedTextField(p.room.url, { p = p.copy(room = p.room.copy(url = it)) }, label = { Text("Room / WebSocket URL") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(p.room.token, { p = p.copy(room = p.room.copy(token = it)) }, label = { Text("Room token") }, modifier = Modifier.fillMaxWidth())
                }
                if (p.carrier == "s3") {
                    OutlinedTextField(p.s3.endpoint, { p = p.copy(s3 = p.s3.copy(endpoint = it)) }, label = { Text("S3 endpoint") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(p.s3.bucket, { p = p.copy(s3 = p.s3.copy(bucket = it)) }, label = { Text("Bucket") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(p.s3.accessKey, { p = p.copy(s3 = p.s3.copy(accessKey = it)) }, label = { Text("Access key") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(p.s3.secretKey, { p = p.copy(s3 = p.s3.copy(secretKey = it)) }, label = { Text("Secret key") }, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                }

                Section("Дополнительно")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(p.workers.toString(), { p = p.copy(workers = it.toIntOrNull() ?: 9) }, label = { Text("Воркеры") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                    OutlinedTextField(p.mtu.toString(), { p = p.copy(mtu = it.toIntOrNull() ?: 1280) }, label = { Text("MTU") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                }
                OutlinedTextField(p.dns.joinToString(","), { p = p.copy(dns = it.split(",").map(String::trim).filter(String::isNotEmpty)) }, label = { Text("DNS через запятую") }, modifier = Modifier.fillMaxWidth())
                if (p.carrier == "s3") {
                    OutlinedTextField(p.s3.region, { p = p.copy(s3 = p.s3.copy(region = it)) }, label = { Text("S3 region") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(p.s3.prefix, { p = p.copy(s3 = p.s3.copy(prefix = it)) }, label = { Text("S3 prefix") }, modifier = Modifier.fillMaxWidth())
                }

                TextButton(onClick = { vm.saveProfile(p); vm.setActive(p.id); onDismiss() }) { Text("Сохранить и сделать активным") }
            }
        },
        confirmButton = { TextButton(onClick = { vm.saveProfile(p); onDismiss() }) { Text("Сохранить") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

@Composable
private fun Section(text: String) {
    Text(text, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleSmall)
}

@Composable
private fun MethodChip(label: String, selected: Boolean, onClick: () -> Unit) {
    if (selected) Button(onClick = onClick) { Text(label) } else OutlinedButton(onClick = onClick) { Text(label) }
}

private fun modeFor(provider: String): String = when (provider) {
    "vk-anon" -> "hashes"
    "ok" -> "guest"
    "jitsi" -> "room"
    else -> "account"
}

private fun providerLabel(p: String): String = when (p) {
    "vk" -> "VK (аккаунт)"
    "vk-anon" -> "VK (хэши, legacy)"
    "ok" -> "OK (гость)"
    "max" -> "MAX (аккаунт)"
    "jitsi" -> "Jitsi (комната)"
    "manual" -> "Свой TURN"
    else -> p
}

private fun carrierLabel(c: String): String = when (c) {
    "turn" -> "TURN/WebRTC звонок"
    "direct" -> "Direct UDP/TCP"
    "s3" -> "S3 object storage"
    "room-yadocs" -> "Яндекс Документы"
    "room-volga" -> "Яндекс Волга"
    "oneme" -> "MAX WebRTC (oneme) — experimental"
    "room-boards" -> "Яндекс Доски"
    "room-mailru" -> "Mail.ru Документы"
    "room-cups" -> "Cups.online"
    "room-avito" -> "Avito"
    "telemost" -> "Яндекс Телемост (experimental)"
    else -> c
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
