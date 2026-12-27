package dev.framecraft.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import dev.framecraft.app.ui.theme.AppShapes
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.carrier.NativeSchema
import dev.framecraft.app.data.Profile
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.components.BlurBehindWindow
import dev.framecraft.app.ui.components.dialogEnter
import dev.framecraft.app.ui.components.glassPanelColor
import dev.framecraft.app.ui.components.HintText
import org.json.JSONObject

private val nativeProtocolTitles = mapOf(
    "openflux" to "OpenFlux",
    "openfluxkey" to "OpenFlux Key",
    "olcrtc" to "olcRTC",
    "csqtt" to "CSQTT",
    "mrtt" to "MRTT",
    "qwdtt" to "qWDTT",
    "wdttplus" to "WDTT Plus",
    "freeturn" to "FreeTurn",
    "dnstt" to "DNSTT",
    "vaydns" to "VayDNS",
    "slipstream" to "Slipstream",
    "masterdns" to "MasterDNS",
    "stormdns" to "StormDNS",
    "cottendns" to "CottenDNS",
    "soar" to "Soar",
    "slipnet" to "SlipNet",
    "s3bypass" to "S3-профиль",
    "aivpn" to "AI-профиль",
    "sstp" to "SSTP",
    "tots" to "ToTS",
    "jorey" to "Jorey",
)

fun nativeProtocolTitle(protocol: String): String =
    nativeProtocolTitles[protocol.lowercase()] ?: NativeSchema.nativeTitle(protocol)

fun nativeProfileSummary(profile: Profile): List<Pair<String, String>> {
    val cfg = NativeSchema.initialConfig(profile)
    val protocol = NativeSchema.protocolKey(profile)
    val rows = mutableListOf<Pair<String, String>>()
    fun add(label: String, value: String) {
        if (value.isNotBlank()) rows.add(label to value)
    }
    fun secret(label: String, key: String) {
        if (NativeSchema.getPath(cfg, key)?.toString().orEmpty().isNotBlank()) add(label, "сохранён")
    }
    fun workerCount(): String = cfg.optInt("workers", profile.workers).toString()
    fun teamAuth(withLinks: Boolean = false): String = when {
        NativeSchema.isTeams(cfg) -> "VK Teams (без аккаунта)"
        protocol == "freeturn" && cfg.optString("provider", "vk") == "direct" -> "Напрямую"
        protocol == "qwdtt" -> if (cfg.optString("vk_access_token").isNotBlank()) "Аккаунт VK (токен)" else "Аккаунт VK (нужен вход)"
        cfg.optString("vk_access_token").isNotBlank() -> "Аккаунт VK (токен)"
        NativeSchema.hashesFrom(cfg).isNotEmpty() -> "Аккаунт VK (хэшей: ${NativeSchema.hashesFrom(cfg).size})"
        withLinks && cfg.optString("links").isNotBlank() -> "Аккаунт VK (ссылок: ${cfg.optString("links").split('\n', ',').count { it.isNotBlank() }})"
        else -> "Аккаунт VK"
    }
    when (protocol) {
        "qwdtt" -> {
            add("Вход", teamAuth())
            add("Режим", cfg.optString("mode", "wg").uppercase())
            add("Потоки", workerCount())
            add("Транспорт TURN", if (cfg.optString("turn_transport", "tcp") == "udp") "UDP" else "TCP")
            add("Обфускация", if (cfg.optString("obfs", "audio") == "video") "Видео" else "Аудио")
            add("Сервер", profile.server.host)
        }
        "csqtt" -> {
            add("Вход", teamAuth())
            add("Версия", cfg.optString("csqtt_version", "2.5.0"))
            add("Потоки", workerCount())
            add("Транспорт TURN", if (cfg.optString("turn_transport", "udp") == "udp") "UDP" else "TCP/TLS")
            add("SRTP", cfg.optString("srtp_mode", "auto"))
            add("Сервер", profile.server.host)
        }
        "wdttplus" -> {
            add("Вход", teamAuth())
            add("Движок", if (cfg.optBoolean("legacy") && cfg.optString("engine", "qwdtt") == "qwdtt") "qWDTT ${cfg.optString("mode", "wg").uppercase()}" else "TARVIS")
            add("Потоки", workerCount())
            add("Транспорт", if (cfg.optBoolean("tcp_only")) "TCP/TLS и MASQUE" else "UDP и TCP")
            add("Отпечаток", cfg.optString("fingerprint", "firefox"))
            add("Сервер", profile.server.host)
        }
        "mrtt" -> {
            val provider = cfg.optString("provider", profile.provider)
            add("Вход", when (provider) {
                "teams" -> "VK Teams (без аккаунта)"
                "max" -> "Аккаунт MAX"
                else -> "Аккаунт VK"
            })
            add("Аккаунт сервера", if (cfg.optBoolean("use_server", true)) "да" else "нет")
            add("Потоки", workerCount())
            add("Транспорт TURN", cfg.optString("turn_transport", "udp").uppercase())
            add("SRTP", cfg.optString("srtp_mode", "auto"))
            add("Сервер", profile.server.host)
        }
        "freeturn" -> {
            val provider = cfg.optString("provider", "vk")
            add("Провайдер", if (provider == "direct") "Напрямую к серверу" else "Через TURN звонка VK")
            if (provider != "direct") add("Вход", teamAuth(withLinks = true))
            add("Потоки", cfg.optInt("threads", 12).toString())
            add("Режим", cfg.optString("tunnel_mode", "udp").uppercase())
            add("Обфускация", cfg.optString("obf_profile", "none"))
            add("Сервер", profile.server.host)
        }
        "openfluxkey" -> {
            val transport = cfg.optString("transport").ifBlank { "yandex" }
            add("Транспорт", transport)
            if (transport == "max") {
                secret("MAX токен", "max_token")
                val uid = cfg.optString("max_uid", "0")
                if (uid != "0") add("MAX UID", uid)
            } else {
                val docs = cfg.optJSONArray("doc_urls")
                val docUrl = cfg.optString("doc_url").ifBlank { docs?.optString(0).orEmpty() }
                add("Документ", docUrl)
                if (docs != null && docs.length() > 1) add("Документов", docs.length().toString())
            }
            add("Control URL", cfg.optString("control_url"))
            secret("Key token", "key_token")
            add("E2E шифрование", if (cfg.optBoolean("e2e_encryption")) "включено" else "выключено")
            add("MTU", profile.mtu.toString())
        }
        "openflux" -> {
            val transports = cfg.optJSONArray("transports")
            if (transports != null && transports.length() > 0) {
                val types = (0 until transports.length()).mapNotNull { transports.optJSONObject(it)?.optString("type")?.takeIf { t -> t.isNotBlank() } }
                add("Транспорты", types.joinToString(", "))
            }
            add("Negotiate", if (cfg.optBoolean("negotiate")) "да" else "нет")
            secret("Secret", "secret")
            add("MTU", profile.mtu.toString())
        }
        "olcrtc" -> {
            add("Провайдер", cfg.optString("provider").ifBlank { profile.provider })
            add("Транспорт", cfg.optString("transport").ifBlank { "datachannel" })
            add("Комната", cfg.optString("room").ifBlank { profile.room.url })
            secret("Ключ", "key")
            add("DNS", cfg.optString("dns"))
        }
        "dnstt", "vaydns", "slipstream", "masterdns", "stormdns", "cottendns", "soar", "slipnet" -> {
            add("Тип", cfg.optString("type").ifBlank { profile.protocol })
            add("Домен", cfg.optString("domain"))
            if (cfg.optString("pubkey").isNotBlank()) add("Публичный ключ", "сохранён")
            if (cfg.optString("mkey").isNotBlank()) add("Ключ шифрования", "сохранён")
            val backend = cfg.optJSONObject("backend")?.optString("type").orEmpty()
            if (backend.isNotBlank()) add("Серверный доступ", backend)
            val resolvers = cfg.optJSONArray("resolvers")
            if (resolvers != null && resolvers.length() > 0) add("Резолверов", resolvers.length().toString())
            add("DNS", profile.dns.joinToString(", "))
            if (protocol == "cottendns") {
                val cotten = cfg.optJSONObject("cotten")
                if (cotten != null) {
                    add("Пресет", cotten.optString("configPreset", "default"))
                    val tunnel = cotten.optString("tunnelMode", "legacy")
                    add("Туннель", if (tunnel == "cottenmax") "CottenMax" else "Классический")
                    add("Транспорт", cotten.optString("transportMode", "preset"))
                    val max = cotten.optJSONObject("cottenMaxOptions")
                    if (tunnel == "cottenmax" && max != null) {
                        add("Профиль трафика", max.optString("trafficProfile", "full"))
                        if (max.optBoolean("fecDownloadEnabled")) {
                            add("FEC", "${max.optInt("fecDataShards", 4)}/${max.optInt("fecParityShards", 1)}")
                        }
                        if (max.optBoolean("discoveryEnabled")) add("Автопоиск", "включён")
                    }
                }
            }
            if (protocol == "stormdns") {
                val opts = cfg.optJSONObject("options")
                if (opts != null) {
                    val strategy = opts.optString("RESOLVER_BALANCING_STRATEGY")
                    if (strategy.isNotBlank()) add("Выбор резолверов", strategy)
                }
            }
        }
        "sstp" -> {
            add("Сервер", cfg.optString("server").ifBlank { profile.server.host })
            add("Порт", cfg.optString("server_port", "443"))
            add("Пользователь", cfg.optString("username"))
            if (cfg.optString("sni").isNotBlank()) add("SNI", cfg.optString("sni"))
            add("Небезопасный TLS", if (cfg.optBoolean("allow_insecure")) "да" else "нет")
        }
        "s3bypass" -> {
            val storage = cfg.optJSONObject("storage") ?: JSONObject()
            add("Endpoint", storage.optString("endpoint"))
            add("Region", storage.optString("region"))
            add("Bucket", storage.optString("bucket"))
            add("Prefix", storage.optString("prefix"))
            if (storage.optString("accessKey").isNotBlank()) add("Access key", "сохранён")
            if (storage.optString("secretKey").isNotBlank()) add("Secret key", "сохранён")
        }
        "aivpn" -> {
            add("Ключ", if (cfg.optString("key").isNotBlank()) "сохранён" else "")
            add("Маска", cfg.optString("mask", "auto"))
            if (cfg.optBoolean("polymorphic")) add("Полиморфная маска", "да")
            add("Сервер", profile.server.host)
        }
        "tots" -> {
            val config = cfg.optJSONObject("config") ?: JSONObject()
            add("Сервер", config.optString("peer").ifBlank { profile.server.host })
            add("Провайдер", config.optString("provider", "vk"))
            val data = config.optJSONObject("provider_data")
            if (data != null) add("Провайдеров", data.length().toString())
            add("Потоки", cfg.optInt("workers", profile.workers).toString())
            if (cfg.optBoolean("relay_only")) add("Режим", "relay-only")
            secret("Пароль", "config.password")
            add("MTU", profile.mtu.toString())
        }
        "jorey" -> {
            val config = cfg.optJSONObject("config") ?: JSONObject()
            add("WSS", config.optString("wss"))
            add("HTTPS", config.optString("https"))
            add("TLS", config.optString("tlsName"))
            add("Сид", config.optString("seed"))
            secret("PSK", "config.psk")
            secret("CA", "config.caPem")
        }
        else -> add("Сервер", profile.server.host)
    }
    if (rows.isEmpty()) add("Конфигурация", if (profile.carrierConfig.isNotBlank()) "сохранена" else "не задана")
    return rows
}

@Composable
fun NativeDetailsCard(profile: Profile, onEdit: () -> Unit) {
    val rows = remember(profile.carrierConfig, profile.mtu, profile.server.host, profile.dns, profile.protocol, profile.preferTeams, profile.workers) {
        nativeProfileSummary(profile)
    }
    AppSectionCard(
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    nativeProtocolTitle(profile.protocol),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    "Параметры профиля",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            OutlinedButton(
                onClick = onEdit,
                shape = AppShapes.sm,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                modifier = Modifier.height(38.dp),
            ) { Text("Изменить", fontWeight = FontWeight.SemiBold) }
        }
        rows.forEach { (label, value) ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Text(
                    label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.width(104.dp),
                )
                Text(
                    value,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
fun NativeProfileEditorDialog(
    vm: AppViewModel,
    initial: Profile,
    onDismiss: () -> Unit,
) {
    var name by remember(initial.id) { mutableStateOf(initial.name) }
    var mtuText by remember(initial.id) { mutableStateOf(initial.mtu.toString()) }
    var cfg by remember(initial.id) { mutableStateOf(NativeSchema.initialConfig(initial)) }

    fun builtProfile(): Profile {
        val mtu = mtuText.toIntOrNull()?.coerceIn(576, 1500) ?: initial.mtu
        return NativeSchema.syncProfile(initial, cfg, name, mtu)
    }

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
            Column(modifier = Modifier.padding(20.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "Редактор профиля",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            nativeProtocolTitle(initial.protocol),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Filled.Close, contentDescription = "Закрыть")
                    }
                }
                Spacer(Modifier.height(10.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 520.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        name,
                        { name = it },
                        label = { Text("Название профиля") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    NativeSchemaFields(
                        profile = initial,
                        cfg = cfg,
                        includeName = false,
                        onCfgChange = { cfg = it },
                    )
                    OutlinedTextField(
                        mtuText,
                        { raw -> mtuText = raw.filter { it.isDigit() } },
                        label = { Text("MTU") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    HintText("Параметры из ссылки сохранены. Изменения применятся после переподключения.")
                }
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = { vm.saveProfile(builtProfile()); onDismiss() },
                        shape = AppShapes.lg,
                        modifier = Modifier.weight(1f).height(44.dp),
                    ) { Text("Сохранить", fontWeight = FontWeight.SemiBold) }
                    Button(
                        onClick = {
                            val updated = builtProfile()
                            vm.saveProfile(updated)
                            vm.setActive(updated.id)
                            onDismiss()
                        },
                        shape = AppShapes.lg,
                        modifier = Modifier.weight(1f).height(44.dp),
                    ) { Text("Активировать", fontWeight = FontWeight.Medium) }
                }
            }
        }
    }
}
