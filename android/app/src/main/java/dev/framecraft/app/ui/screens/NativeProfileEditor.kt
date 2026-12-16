package dev.framecraft.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.carrier.NativeCarrierRegistry
import dev.framecraft.app.data.Profile
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.components.HintText
import dev.framecraft.app.ui.components.ProtocolChip
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI

private val openFluxTransports = listOf(
    "yandex", "volga", "max", "boards", "mailru", "mts", "telemost", "cupsonline", "avito", "yandex_multistream",
)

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
    "s3bypass" to "S3 Bypass",
    "aivpn" to "AIVPN",
    "sstp" to "SSTP",
)

fun nativeProtocolTitle(protocol: String): String =
    nativeProtocolTitles[protocol.lowercase()] ?: protocol.uppercase()

private fun parseCfg(profile: Profile): JSONObject =
    profile.carrierConfig.takeIf { it.isNotBlank() }
        ?.let { runCatching { JSONObject(it) }.getOrNull() }
        ?: JSONObject()

fun nativeProfileSummary(profile: Profile): List<Pair<String, String>> {
    val cfg = parseCfg(profile)
    val rows = mutableListOf<Pair<String, String>>()
    fun add(label: String, value: String) {
        if (value.isNotBlank()) rows.add(label to value)
    }
    fun secret(label: String, key: String) {
        if (cfg.optString(key).isNotBlank()) add(label, "сохранён")
    }
    when (profile.protocol.lowercase()) {
        "openfluxkey" -> {
            val transport = cfg.optString("transport").ifBlank { "yandex" }
            add("Транспорт", transport)
            if (transport == "max") {
                secret("MAX токен", "max_token")
                if (cfg.optLong("max_uid") != 0L) add("MAX UID", cfg.optLong("max_uid").toString())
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
                add("Транспорты", (0 until transports.length()).joinToString(", ") { transports.optString(it) })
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
            secret("Публичный ключ", "server_public_key")
            if (cfg.optString("pubkey").isNotBlank()) add("Публичный ключ", "сохранён")
            val auth = cfg.optString("authoritative")
            if (auth.isNotBlank()) add("Authoritative", auth)
            val resolvers = cfg.optJSONArray("resolvers")
            if (resolvers != null && resolvers.length() > 0) add("Резолверов", resolvers.length().toString())
            add("DNS", profile.dns.joinToString(", "))
        }
        "sstp" -> {
            add("Сервер", cfg.optString("server").ifBlank { profile.server.host })
            add("Пользователь", cfg.optString("username"))
        }
        "s3bypass" -> {
            add("Endpoint", cfg.optString("endpoint"))
            add("Region", cfg.optString("region"))
            add("Bucket", cfg.optString("bucket"))
            add("Prefix", cfg.optString("prefix"))
            secret("Access key", "access_key")
            secret("Secret key", "secret_key")
        }
        "aivpn" -> {
            add("Сервер", cfg.optString("server").ifBlank { profile.server.host })
            secret("Ключ", "key")
        }
        else -> {
            add("Сервер", profile.server.host)
            if (profile.carrierConfig.isNotBlank()) add("Конфигурация", "сохранена")
        }
    }
    if (rows.isEmpty()) add("Конфигурация", if (profile.carrierConfig.isNotBlank()) "сохранена" else "не задана")
    return rows
}

@Composable
fun NativeDetailsCard(profile: Profile, onEdit: () -> Unit) {
    val rows = remember(profile.carrierConfig, profile.mtu, profile.server.host, profile.dns, profile.protocol) {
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
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    "Параметры профиля",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            OutlinedButton(
                onClick = onEdit,
                shape = RoundedCornerShape(10.dp),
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
    var name by remember { mutableStateOf(initial.name) }
    var mtu by remember { mutableStateOf(initial.mtu) }
    var transport by remember { mutableStateOf(parseCfg(initial).optString("transport").ifBlank { "yandex" }) }
    var docUrl by remember { mutableStateOf(parseCfg(initial).optString("doc_url")) }
    var docsText by remember {
        val arr = parseCfg(initial).optJSONArray("doc_urls")
        val text = if (arr != null) (0 until arr.length()).joinToString("\n") { arr.optString(it) } else ""
        mutableStateOf(text)
    }
    var controlUrl by remember { mutableStateOf(parseCfg(initial).optString("control_url")) }
    var keyToken by remember { mutableStateOf(parseCfg(initial).optString("key_token")) }
    var maxToken by remember { mutableStateOf(parseCfg(initial).optString("max_token")) }
    var maxUid by remember { mutableStateOf(parseCfg(initial).optString("max_uid")) }
    var e2e by remember { mutableStateOf(parseCfg(initial).optBoolean("e2e_encryption")) }
    var transportMenu by remember { mutableStateOf(false) }
    val isOpenFluxKey = initial.protocol.equals("openfluxkey", ignoreCase = true)

    fun builtProfile(): Profile {
        val base = initial.copy(
            name = name.trim().ifBlank { nativeProtocolTitle(initial.protocol) },
            mtu = mtu.coerceIn(576, 1500),
        )
        if (!isOpenFluxKey) return base
        val cfg = parseCfg(initial)
        cfg.put("transport", transport)
        if (controlUrl.isBlank()) cfg.remove("control_url") else cfg.put("control_url", controlUrl.trim())
        if (keyToken.isBlank()) cfg.remove("key_token") else cfg.put("key_token", keyToken.trim())
        cfg.put("e2e_encryption", e2e)
        cfg.put("mtu", base.mtu)
        if (transport == "max") {
            cfg.remove("doc_url")
            cfg.remove("doc_urls")
            if (maxToken.isBlank()) cfg.remove("max_token") else cfg.put("max_token", maxToken.trim())
            if (maxUid.toLongOrNull() != null) cfg.put("max_uid", maxUid.toLong()) else cfg.remove("max_uid")
        } else {
            cfg.remove("max_token")
            cfg.remove("max_uid")
            if (transport == "yandex_multistream") {
                cfg.remove("doc_url")
                val urls = docsText.lines().map { it.trim() }.filter { it.isNotEmpty() }
                cfg.put("doc_urls", JSONArray(urls))
            } else {
                cfg.remove("doc_urls")
                if (docUrl.isBlank()) cfg.remove("doc_url") else cfg.put("doc_url", docUrl.trim())
            }
        }
        val firstDoc = when {
            transport == "max" -> ""
            transport == "yandex_multistream" -> docsText.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty()
            else -> docUrl.trim()
        }
        val host = runCatching { URI(firstDoc).host }.getOrNull().orEmpty()
        cfg.put("type", "openfluxkey")
        return base.copy(
            carrierConfig = cfg.toString(),
            server = base.server.copy(host = host.ifBlank { base.server.host }, port = 443),
        )
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .navigationBarsPadding(),
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surface,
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
                            fontWeight = FontWeight.Bold,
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
                        .heightIn(max = 500.dp)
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
                    if (isOpenFluxKey) {
                        Text(
                            "Транспорт",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Box {
                            OutlinedButton(
                                onClick = { transportMenu = true },
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text(transport) }
                            DropdownMenu(transportMenu, { transportMenu = false }) {
                                openFluxTransports.forEach { item ->
                                    DropdownMenuItem(
                                        text = { Text(item) },
                                        onClick = { transport = item; transportMenu = false },
                                    )
                                }
                            }
                        }
                        if (transport == "max") {
                            OutlinedTextField(
                                maxToken,
                                { maxToken = it },
                                label = { Text("MAX token") },
                                visualTransformation = PasswordVisualTransformation(),
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                maxUid,
                                { maxUid = it.filter { c -> c.isDigit() } },
                                label = { Text("MAX UID") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        } else if (transport == "yandex_multistream") {
                            OutlinedTextField(
                                docsText,
                                { docsText = it },
                                label = { Text("doc_urls — по одному URL в строке") },
                                minLines = 2,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        } else {
                            OutlinedTextField(
                                docUrl,
                                { docUrl = it },
                                label = { Text("doc_url (документ / доска)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        OutlinedTextField(
                            controlUrl,
                            { controlUrl = it },
                            label = { Text("control_url (панель управления)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            keyToken,
                            { keyToken = it },
                            label = { Text("key_token") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            ProtocolChip(
                                "E2E шифрование",
                                e2e,
                                modifier = Modifier.weight(1f),
                            ) { e2e = !e2e }
                        }
                        OutlinedTextField(
                            mtu.toString(),
                            { mtu = it.toIntOrNull()?.coerceIn(576, 1500) ?: 1280 },
                            label = { Text("MTU") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        nativeProfileSummary(initial).forEach { (label, value) ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.width(112.dp),
                                )
                                Text(
                                    value,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                        HintText("Параметры протокола берутся из импортированной ссылки.")
                    }
                }
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = { vm.saveProfile(builtProfile()); onDismiss() },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f).height(50.dp),
                    ) { Text("Сохранить", fontWeight = FontWeight.SemiBold) }
                    Button(
                        onClick = {
                            val updated = builtProfile()
                            vm.saveProfile(updated)
                            vm.setActive(updated.id)
                            onDismiss()
                        },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f).height(50.dp),
                    ) { Text("Активировать", fontWeight = FontWeight.Bold) }
                }
            }
        }
    }
}
