package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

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
    "s3bypass" to UiText.get(R.string.ui_s3_profil),
    "aivpn" to UiText.get(R.string.ui_ai_profil),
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
        if (NativeSchema.getPath(cfg, key)?.toString().orEmpty().isNotBlank()) add(label, UiText.get(R.string.ui_sohranen))
    }
    fun workerCount(): String = cfg.optInt("workers", profile.workers).toString()
    fun teamAuth(withLinks: Boolean = false): String = when {
        NativeSchema.isTeams(cfg) -> UiText.get(R.string.ui_vk_teams_bez_akkaunta)
        protocol == "freeturn" && cfg.optString("provider", "vk") == "direct" -> UiText.get(R.string.ui_napryamuyu_cdf01a)
        protocol == "qwdtt" -> if (cfg.optString("vk_access_token").isNotBlank()) UiText.get(R.string.ui_akkaunt_vk_token) else UiText.get(R.string.ui_akkaunt_vk_nuzhen_vhod)
        cfg.optString("vk_access_token").isNotBlank() -> UiText.get(R.string.ui_akkaunt_vk_token)
        NativeSchema.hashesFrom(cfg).isNotEmpty() -> UiText.get(R.string.ui_akkaunt_vk_heshey, NativeSchema.hashesFrom(cfg).size)
        withLinks && cfg.optString("links").isNotBlank() -> UiText.get(R.string.ui_akkaunt_vk_ssylok, cfg.optString("links").split('\n', ',').count { it.isNotBlank() })
        else -> UiText.get(R.string.ui_akkaunt_vk)
    }
    when (protocol) {
        "qwdtt" -> {
            add(UiText.get(R.string.ui_vhod_4c3fdc), teamAuth())
            add(UiText.get(R.string.ui_rezhim_7bff28), cfg.optString("mode", "wg").uppercase())
            add(UiText.get(R.string.ui_potoki), workerCount())
            add(UiText.get(R.string.ui_transport_turn), if (cfg.optString("turn_transport", "tcp") == "udp") "UDP" else "TCP")
            add(UiText.get(R.string.ui_obfuskatsiya), if (cfg.optString("obfs", "audio") == "video") UiText.get(R.string.ui_video) else UiText.get(R.string.ui_audio))
            add(UiText.get(R.string.ui_server), profile.server.host)
        }
        "csqtt" -> {
            add(UiText.get(R.string.ui_vhod_4c3fdc), teamAuth())
            add(UiText.get(R.string.ui_versiya), cfg.optString("csqtt_version", "2.5.0"))
            add(UiText.get(R.string.ui_potoki), workerCount())
            add(UiText.get(R.string.ui_transport_turn), if (cfg.optString("turn_transport", "udp") == "udp") "UDP" else "TCP/TLS")
            add("SRTP", cfg.optString("srtp_mode", "auto"))
            add(UiText.get(R.string.ui_server), profile.server.host)
        }
        "wdttplus" -> {
            add(UiText.get(R.string.ui_vhod_4c3fdc), teamAuth())
            add(UiText.get(R.string.ui_dvizhok), if (cfg.optBoolean("legacy") && cfg.optString("engine", "qwdtt") == "qwdtt") "qWDTT ${cfg.optString("mode", "wg").uppercase()}" else "TARVIS")
            add(UiText.get(R.string.ui_potoki), workerCount())
            add(UiText.get(R.string.ui_transport), if (cfg.optBoolean("tcp_only")) UiText.get(R.string.ui_tcp_tls_i_masque) else UiText.get(R.string.ui_udp_i_tcp))
            add(UiText.get(R.string.ui_otpechatok), cfg.optString("fingerprint", "firefox"))
            add(UiText.get(R.string.ui_server), profile.server.host)
        }
        "mrtt" -> {
            val provider = cfg.optString("provider", profile.provider)
            add(UiText.get(R.string.ui_vhod_4c3fdc), when (provider) {
                "teams" -> UiText.get(R.string.ui_vk_teams_bez_akkaunta)
                "max" -> UiText.get(R.string.ui_akkaunt_max)
                else -> UiText.get(R.string.ui_akkaunt_vk)
            })
            add(UiText.get(R.string.ui_akkaunt_servera), if (cfg.optBoolean("use_server", true)) UiText.get(R.string.ui_da) else UiText.get(R.string.ui_net))
            add(UiText.get(R.string.ui_potoki), workerCount())
            add(UiText.get(R.string.ui_transport_turn), cfg.optString("turn_transport", "udp").uppercase())
            add("SRTP", cfg.optString("srtp_mode", "auto"))
            add(UiText.get(R.string.ui_server), profile.server.host)
        }
        "freeturn" -> {
            val provider = cfg.optString("provider", "vk")
            add(UiText.get(R.string.ui_provayder), if (provider == "direct") UiText.get(R.string.ui_napryamuyu_k_serveru) else UiText.get(R.string.ui_cherez_turn_zvonka_vk))
            if (provider != "direct") add(UiText.get(R.string.ui_vhod_4c3fdc), teamAuth(withLinks = true))
            add(UiText.get(R.string.ui_potoki), cfg.optInt("threads", 12).toString())
            add(UiText.get(R.string.ui_rezhim_7bff28), cfg.optString("tunnel_mode", "udp").uppercase())
            add(UiText.get(R.string.ui_obfuskatsiya), cfg.optString("obf_profile", "none"))
            add(UiText.get(R.string.ui_server), profile.server.host)
        }
        "openfluxkey" -> {
            val transport = cfg.optString("transport").ifBlank { "yandex" }
            add(UiText.get(R.string.ui_transport), transport)
            if (transport == "max") {
                secret(UiText.get(R.string.ui_max_token), "max_token")
                val uid = cfg.optString("max_uid", "0")
                if (uid != "0") add("MAX UID", uid)
            } else {
                val docs = cfg.optJSONArray("doc_urls")
                val docUrl = cfg.optString("doc_url").ifBlank { docs?.optString(0).orEmpty() }
                add(UiText.get(R.string.ui_dokument), docUrl)
                if (docs != null && docs.length() > 1) add(UiText.get(R.string.ui_dokumentov), docs.length().toString())
            }
            add("Control URL", cfg.optString("control_url"))
            secret("Key token", "key_token")
            add(UiText.get(R.string.ui_e2e_shifrovanie), if (cfg.optBoolean("e2e_encryption")) UiText.get(R.string.ui_vklyucheno) else UiText.get(R.string.ui_vyklyucheno))
            add("MTU", profile.mtu.toString())
        }
        "openflux" -> {
            val transports = cfg.optJSONArray("transports")
            if (transports != null && transports.length() > 0) {
                val types = (0 until transports.length()).mapNotNull { transports.optJSONObject(it)?.optString("type")?.takeIf { t -> t.isNotBlank() } }
                add(UiText.get(R.string.ui_transporty), types.joinToString(", "))
            }
            add("Negotiate", if (cfg.optBoolean("negotiate")) UiText.get(R.string.ui_da) else UiText.get(R.string.ui_net))
            secret("Secret", "secret")
            add("MTU", profile.mtu.toString())
        }
        "olcrtc" -> {
            add(UiText.get(R.string.ui_provayder), cfg.optString("provider").ifBlank { profile.provider })
            add(UiText.get(R.string.ui_transport), cfg.optString("transport").ifBlank { "datachannel" })
            add(UiText.get(R.string.ui_komnata), cfg.optString("room").ifBlank { profile.room.url })
            secret(UiText.get(R.string.ui_klyuch), "key")
            add("DNS", cfg.optString("dns"))
        }
        "dnstt", "vaydns", "slipstream", "masterdns", "stormdns", "cottendns", "soar", "slipnet" -> {
            add(UiText.get(R.string.ui_tip), cfg.optString("type").ifBlank { profile.protocol })
            add(UiText.get(R.string.ui_domen), cfg.optString("domain"))
            if (cfg.optString("pubkey").isNotBlank()) add(UiText.get(R.string.ui_publichnyy_klyuch), UiText.get(R.string.ui_sohranen))
            if (cfg.optString("mkey").isNotBlank()) add(UiText.get(R.string.ui_klyuch_shifrovaniya), UiText.get(R.string.ui_sohranen))
            val backend = cfg.optJSONObject("backend")?.optString("type").orEmpty()
            if (backend.isNotBlank()) add(UiText.get(R.string.ui_servernoe_podklyuchenie), backend)
            val resolvers = cfg.optJSONArray("resolvers")
            if (resolvers != null && resolvers.length() > 0) add(UiText.get(R.string.ui_rezolverov_b4bbe5), resolvers.length().toString())
            add("DNS", profile.dns.joinToString(", "))
            if (protocol == "cottendns") {
                val cotten = cfg.optJSONObject("cotten")
                if (cotten != null) {
                    add(UiText.get(R.string.ui_preset), cotten.optString("configPreset", "default"))
                    val tunnel = cotten.optString("tunnelMode", "legacy")
                    add(UiText.get(R.string.ui_rezhim_7bff28), if (tunnel == "cottenmax") "CottenMax" else UiText.get(R.string.ui_klassicheskiy))
                    add(UiText.get(R.string.ui_transport), cotten.optString("transportMode", "preset"))
                    val max = cotten.optJSONObject("cottenMaxOptions")
                    if (tunnel == "cottenmax" && max != null) {
                        add(UiText.get(R.string.ui_profil_trafika), max.optString("trafficProfile", "full"))
                        if (max.optBoolean("fecDownloadEnabled")) {
                            add("FEC", "${max.optInt("fecDataShards", 4)}/${max.optInt("fecParityShards", 1)}")
                        }
                        if (max.optBoolean("discoveryEnabled")) add(UiText.get(R.string.ui_avtopoisk), UiText.get(R.string.ui_vklyuchen))
                    }
                }
            }
            if (protocol == "stormdns") {
                val opts = cfg.optJSONObject("options")
                if (opts != null) {
                    val strategy = opts.optString("RESOLVER_BALANCING_STRATEGY")
                    if (strategy.isNotBlank()) add(UiText.get(R.string.ui_vybor_rezolverov), strategy)
                }
            }
        }
        "sstp" -> {
            add(UiText.get(R.string.ui_server), cfg.optString("server").ifBlank { profile.server.host })
            add(UiText.get(R.string.ui_port), cfg.optString("server_port", "443"))
            add(UiText.get(R.string.ui_polzovatel), cfg.optString("username"))
            if (cfg.optString("sni").isNotBlank()) add("SNI", cfg.optString("sni"))
            add(UiText.get(R.string.ui_nebezopasnyy_tls), if (cfg.optBoolean("allow_insecure")) UiText.get(R.string.ui_da) else UiText.get(R.string.ui_net))
        }
        "s3bypass" -> {
            val storage = cfg.optJSONObject("storage") ?: JSONObject()
            add("Endpoint", storage.optString("endpoint"))
            add("Region", storage.optString("region"))
            add("Bucket", storage.optString("bucket"))
            add("Prefix", storage.optString("prefix"))
            if (storage.optString("accessKey").isNotBlank()) add("Access key", UiText.get(R.string.ui_sohranen))
            if (storage.optString("secretKey").isNotBlank()) add("Secret key", UiText.get(R.string.ui_sohranen))
        }
        "aivpn" -> {
            add(UiText.get(R.string.ui_klyuch), if (cfg.optString("key").isNotBlank()) UiText.get(R.string.ui_sohranen) else "")
            add(UiText.get(R.string.ui_profil_trafika), cfg.optString("mask", "auto"))
            if (cfg.optBoolean("polymorphic")) add(UiText.get(R.string.ui_polimorfnyy_profil), UiText.get(R.string.ui_da))
            add(UiText.get(R.string.ui_server), profile.server.host)
        }
        "tots" -> {
            val config = cfg.optJSONObject("config") ?: JSONObject()
            add(UiText.get(R.string.ui_server), config.optString("peer").ifBlank { profile.server.host })
            add(UiText.get(R.string.ui_provayder), config.optString("provider", "vk"))
            val data = config.optJSONObject("provider_data")
            if (data != null) add(UiText.get(R.string.ui_provayderov), data.length().toString())
            add(UiText.get(R.string.ui_potoki), cfg.optInt("workers", profile.workers).toString())
            if (cfg.optBoolean("relay_only")) add(UiText.get(R.string.ui_rezhim_7bff28), "relay-only")
            secret(UiText.get(R.string.ui_parol), "config.password")
            add("MTU", profile.mtu.toString())
        }
        "jorey" -> {
            val config = cfg.optJSONObject("config") ?: JSONObject()
            add("WSS", config.optString("wss"))
            add("HTTPS", config.optString("https"))
            add("TLS", config.optString("tlsName"))
            add(UiText.get(R.string.ui_sid), config.optString("seed"))
            secret("PSK", "config.psk")
            secret("CA", "config.caPem")
        }
        else -> add(UiText.get(R.string.ui_server), profile.server.host)
    }
    if (rows.isEmpty()) add(UiText.get(R.string.ui_konfiguratsiya), if (profile.carrierConfig.isNotBlank()) UiText.get(R.string.ui_sohranena) else UiText.get(R.string.ui_ne_zadana))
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
                    UiText.get(R.string.ui_parametry_profilya),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            OutlinedButton(
                onClick = onEdit,
                shape = AppShapes.sm,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                modifier = Modifier.height(38.dp),
            ) { Text(UiText.get(R.string.ui_izmenit), fontWeight = FontWeight.SemiBold) }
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
                            UiText.get(R.string.ui_redaktor_profilya),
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
                        Icon(Icons.Filled.Close, contentDescription = UiText.get(R.string.ui_zakryt))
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
                        label = { Text(UiText.get(R.string.ui_nazvanie_profilya)) },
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
                }
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = { vm.saveProfile(builtProfile()); onDismiss() },
                        shape = AppShapes.lg,
                        modifier = Modifier.weight(1f).height(44.dp),
                    ) { Text(UiText.get(R.string.ui_sohranit), fontWeight = FontWeight.SemiBold) }
                    Button(
                        onClick = {
                            val updated = builtProfile()
                            vm.saveProfile(updated)
                            vm.setActive(updated.id)
                            onDismiss()
                        },
                        shape = AppShapes.lg,
                        modifier = Modifier.weight(1f).height(44.dp),
                    ) { Text(UiText.get(R.string.ui_aktivirovat), fontWeight = FontWeight.Medium) }
                }
            }
        }
    }
}
