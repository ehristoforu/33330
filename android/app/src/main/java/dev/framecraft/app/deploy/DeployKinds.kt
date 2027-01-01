package dev.framecraft.app.deploy
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import dev.framecraft.app.data.ManagedHost
import org.json.JSONObject
import java.net.URLEncoder
import java.security.SecureRandom

data class DeployKindInfo(
    val id: String,
    val title: String,
    val subtitle: String,
    val badge: String,
)

object DeployKinds {
    const val QWDTT = "qwdtt"
    const val CSQTT = "csqtt"
    const val WDTT_PLUS = "wdttplus"
    const val MRTT = "mrtt"
    const val FREETURN = "freeturn"
    const val OPENFLUX = "openflux"
    const val OPENFLUX_KEY = "openfluxkey"
    const val OLCRTC = "olcrtc"

    val all = listOf(
        DeployKindInfo(QWDTT, "qWDTT", UiText.get(R.string.ui_turn_reley_vk_cherez_sobstvennyy_vps), "qW"),
        DeployKindInfo(CSQTT, "CSQTT", UiText.get(R.string.ui_turn_reley_s_veb_panelyu_i_klyuchami), "CS"),
        DeployKindInfo(WDTT_PLUS, "WDTT Plus", UiText.get(R.string.ui_klienty_klyuchi_wireguard_admin_api), "W+"),
        DeployKindInfo(MRTT, "MRTT", UiText.get(R.string.ui_multi_protokolnyy_turn_i_mdtt), "MR"),
        DeployKindInfo(FREETURN, "FreeTurn", UiText.get(R.string.ui_turn_i_webrtc_reley_s_klientami), "FT"),
        DeployKindInfo(OPENFLUX, "OpenFlux", UiText.get(R.string.ui_controlplane_panel_i_exit_noda), "OF"),
        DeployKindInfo(OPENFLUX_KEY, "OpenFlux Key", UiText.get(R.string.ui_openflux_s_klyuchami_openflux_import), "OK"),
        DeployKindInfo(OLCRTC, "olRTC", UiText.get(R.string.ui_zvonki_jitsi_ili_vk_teams_cherez_olcrtc), "ol"),
    )

    fun info(kind: String): DeployKindInfo = all.firstOrNull { it.id == kind } ?: all.first()

    fun title(kind: String): String = info(kind).title

    fun isInstalled(h: ManagedHost): Boolean = h.installed

    fun randomPassword(kind: String): String {
        val alphabet = when (kind) {
            CSQTT -> "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"
            MRTT -> "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789"
            else -> "abcdefghijkmnopqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        }
        val rng = SecureRandom()
        val length = if (kind == CSQTT) 16 else 24
        return (1..length).map { alphabet[rng.nextInt(alphabet.length)] }.joinToString("")
    }

    fun randomSecretPath(): String = (1..32).map { "0123456789abcdef"[SecureRandom().nextInt(16)] }.joinToString("")

    fun randomToken(): String = (1..2).joinToString("") { java.util.UUID.randomUUID().toString().replace("-", "") }

    fun defaults(kind: String, password: String = randomPassword(kind)): ManagedHost {
        val base = ManagedHost(
            kind = kind,
            password = password,
            name = title(kind),
            adminToken = if (kind in setOf(QWDTT, MRTT, WDTT_PLUS, OPENFLUX, OPENFLUX_KEY)) randomToken() else "",
            dtlsPort = when (kind) {
                CSQTT, MRTT -> 46000
                else -> 56000
            },
            rawPort = if (kind == QWDTT) 56003 else 56003,
            adminPort = 56002,
        )
        val extra = JSONObject()
        when (kind) {
            QWDTT -> {
                extra.put("wgPort", 56001)
                extra.put("directPort", 56002)
                extra.put("adminId", "1")
                extra.put("dns1", "1.1.1.1")
                extra.put("dns2", "1.0.0.1")
            }
            CSQTT -> {
                extra.put("webPort", 46002)
                extra.put("webUser", "admin")
                extra.put("webSecret", randomPassword(CSQTT))
                extra.put("secretPath", randomSecretPath())
                extra.put("docker", false)
            }
            WDTT_PLUS -> {
                extra.put("wgPort", 56001)
                extra.put("localPort", 9000)
                extra.put("dns", "1.1.1.1")
            }
            MRTT -> {
                extra.put("rawPort", 46003)
                extra.put("dns1", "1.1.1.1")
                extra.put("dns2", "1.0.0.1")
                extra.put("mdttDomain", "")
                extra.put("docker", false)
            }
            FREETURN -> {
                extra.put("wgPort", 51820)
                extra.put("ftMethod", "docker")
                extra.put("ftBackend", "new")
                extra.put("ftMode", "udp")
                extra.put("ftObf", "rtpopus3")
                extra.put("ftConnect", "")
            }
            OLCRTC -> {
                extra.put("olService", "jitsi")
                extra.put("olRoom", "")
            }
            OPENFLUX, OPENFLUX_KEY -> {
                extra.put("tlsMode", "ip")
                extra.put("domain", "")
                extra.put("leEmail", "")
                extra.put("httpsPort", 443)
                extra.put("webPanel", true)
                extra.put("docUrl", "")
                extra.put("panelUrl", "")
                extra.put("nodeToken", "")
                extra.put("uninstallType", kind)
            }
        }
        return base.copy(extra = extra.toString())
    }

    fun extra(h: ManagedHost): JSONObject = runCatching { JSONObject(h.extra.ifBlank { "{}" }) }.getOrElse { JSONObject() }

    fun extraString(h: ManagedHost, key: String, def: String = ""): String {
        val v = extra(h).optString(key)
        return v.ifBlank { def }
    }

    fun extraInt(h: ManagedHost, key: String, def: Int): Int =
        extra(h).optInt(key, 0).takeIf { it > 0 } ?: def

    fun extraBool(h: ManagedHost, key: String, def: Boolean): Boolean {
        val o = extra(h)
        return if (o.has(key)) o.optBoolean(key, def) else def
    }

    fun withExtra(h: ManagedHost, vararg pairs: Pair<String, Any?>): ManagedHost {
        val o = extra(h)
        for ((k, v) in pairs) {
            if (v == null) o.remove(k) else o.put(k, v)
        }
        return h.copy(extra = o.toString())
    }

    fun port(h: ManagedHost, key: String): Int = when (key) {
        "peerPort", "dtlsPort" -> h.dtlsPort
        "rawPort" -> h.rawPort
        "adminPort" -> h.adminPort
        "sshPort" -> h.sshPort
        "wgPort" -> extraInt(h, "wgPort", if (h.kind == FREETURN) 51820 else 56001)
        "directPort" -> extraInt(h, "directPort", 56002)
        "localPort" -> extraInt(h, "localPort", 9000)
        "webPort" -> extraInt(h, "webPort", 46002)
        "mrttRawPort" -> extraInt(h, "rawPort", 46003)
        "httpsPort" -> extraInt(h, "httpsPort", 443)
        else -> extraInt(h, key, 0)
    }

    fun withPort(h: ManagedHost, key: String, value: Int): ManagedHost = when (key) {
        "peerPort", "dtlsPort" -> h.copy(dtlsPort = value)
        "rawPort" -> h.copy(rawPort = value)
        "adminPort" -> h.copy(adminPort = value)
        "sshPort" -> h.copy(sshPort = value)
        "mrttRawPort" -> withExtra(h, "rawPort" to value)
        else -> withExtra(h, key to value)
    }

    fun validate(h: ManagedHost, install: Boolean): String? {
        if (h.host.isBlank() || !Regex("[A-Za-z0-9.:_-]+").matches(h.host)) return UiText.get(R.string.ui_ukazhite_ip_ili_domen_bez_shemy_i_porta)
        if (h.sshUser.isBlank() || !Regex("[A-Za-z0-9_.-]+").matches(h.sshUser)) return UiText.get(R.string.ui_ukazhite_login_ssh)
        if (h.sshKey.isBlank() && h.sshPassword.isBlank()) return UiText.get(R.string.ui_ukazhite_parol_ili_klyuch_ssh)
        if (!install) return null
        when (h.kind) {
            QWDTT -> {
                if (h.password.isBlank() || h.password.contains('|')) return UiText.get(R.string.ui_zadayte_parol_bez_simvola)
                val dns1 = extraString(h, "dns1", "1.1.1.1")
                val dns2 = extraString(h, "dns2", "1.0.0.1")
                if (!isIpv4(dns1) || !isIpv4(dns2)) return UiText.get(R.string.ui_dns_dolzhen_byt_ipv4_adresom)
                if (deployPorts(h).any { it !in 1..65535 }) return UiText.get(R.string.ui_porty_dolzhny_byt_v_diapazone_1_65535)
            }
            CSQTT -> {
                if (!Regex("[A-Za-z0-9]{16}").matches(h.password)) return UiText.get(R.string.ui_parol_rovno_16_latinskih_bukv_i_tsifr)
                if (!Regex("[A-Za-z0-9]+").matches(extraString(h, "webUser", "admin"))) return UiText.get(R.string.ui_login_paneli_latinitsa_i_tsifry)
                if (!Regex("[A-Za-z0-9]+").matches(extraString(h, "webSecret"))) return UiText.get(R.string.ui_parol_paneli_latinitsa_i_tsifry)
                if (!Regex("[A-Za-z0-9_-]{16,128}").matches(extraString(h, "secretPath"))) return UiText.get(R.string.ui_sekretnyy_put_paneli_16_128_simvolov)
                val ports = listOf(h.dtlsPort, DeployKinds.port(h, "webPort"), h.sshPort)
                if (ports.distinct().size != 3) return UiText.get(R.string.ui_porty_dolzhny_razlichatsya)
                if (h.dtlsPort == 80) return UiText.get(R.string.ui_port_ne_mozhet_byt_80)
            }
            WDTT_PLUS -> {
                if (h.password.length !in 8..256) return UiText.get(R.string.ui_glavnyy_parol_ot_8_do_256_simvolov)
            }
            MRTT -> {
                if (h.password.isBlank() || h.password.any { it.isWhitespace() || it == '|' } || h.password.toByteArray().size > 128) return UiText.get(R.string.ui_parol_vladeltsa_bez_probelov_i)
                if (h.adminToken.length < 32) return UiText.get(R.string.ui_net_tokena_api_sozdayte_server_zanovo)
                if (listOf(h.dtlsPort, h.adminPort, h.sshPort).distinct().size != 3) return UiText.get(R.string.ui_porty_mrtt_api_i_ssh_dolzhny_razlichatsya)
            }
            FREETURN -> {
                if (extraString(h, "ftBackend") == "external" && !Regex("[A-Za-z0-9.:\\[\\]-]+:[0-9]{1,5}").matches(extraString(h, "ftConnect"))) return UiText.get(R.string.ui_ukazhite_adres_host_port)
                if (extraString(h, "ftBackend", "new") != "external" && h.dtlsPort == DeployKinds.port(h, "wgPort")) return UiText.get(R.string.ui_port_wireguard_dolzhen_otlichatsya_ot_porta_free)
            }
            OPENFLUX, OPENFLUX_KEY -> {
                val tls = extraString(h, "tlsMode", "ip")
                if (tls == "domain" && extraString(h, "domain").isBlank()) return UiText.get(R.string.ui_ukazhite_domen_dlya_tls)
                if (tls == "domain" && extraString(h, "leEmail").isBlank()) return UiText.get(R.string.ui_ukazhite_email_dlya_let_s_encrypt)
                if (h.adminToken.length < 8) return UiText.get(R.string.ui_zadayte_admin_token)
                if (h.kind == OPENFLUX_KEY && extraString(h, "docUrl").isBlank()) return UiText.get(R.string.ui_ukazhite_ssylku_na_dokument_dlya_klyucha)
            }
            OLCRTC -> {
                val service = extraString(h, "olService", "jitsi")
                val room = extraString(h, "olRoom").trim()
                if (service == "vkteams") {
                    if (room.isNotEmpty() && !Regex("^https://calls\\.myteam\\.mail\\.ru/join/[a-zA-Z0-9_-]+$").matches(room)) return UiText.get(R.string.ui_ukazhite_ssylku_na_zvonok_vk_teams_ili_ostavte_p)
                } else if (!Regex("^https://[a-zA-Z0-9.-]+(:[0-9]{1,5})?/[a-zA-Z0-9._/-]+$").matches(room)) {
                    return UiText.get(R.string.ui_ukazhite_ssylku_na_komnatu_jitsi)
                }
            }
            else -> {
                if (h.password.isBlank()) return UiText.get(R.string.ui_zadayte_parol_soedineniya)
            }
        }
        return null
    }

    private fun isIpv4(v: String): Boolean = v.split('.').let { p -> p.size == 4 && p.all { it.toIntOrNull()?.let { n -> n in 0..255 && it.length <= 3 } == true } }

    fun deployPorts(h: ManagedHost): List<Int> = when (h.kind) {
        QWDTT -> listOf(h.dtlsPort, DeployKinds.port(h, "wgPort"), h.rawPort, h.adminPort, DeployKinds.port(h, "directPort"))
        WDTT_PLUS -> listOf(h.dtlsPort, DeployKinds.port(h, "wgPort"), DeployKinds.port(h, "localPort"))
        CSQTT -> listOf(h.dtlsPort, DeployKinds.port(h, "webPort"), h.sshPort)
        MRTT -> listOf(h.dtlsPort, h.adminPort, h.sshPort, DeployKinds.port(h, "mrttRawPort"))
        FREETURN -> listOf(h.dtlsPort, DeployKinds.port(h, "wgPort"))
        OLCRTC -> listOf(h.sshPort)
        else -> listOf(h.dtlsPort, h.rawPort, h.adminPort)
    }

    fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")

    fun quote(value: String): String = DeploySsh.quote(value)

    fun peer(host: String, port: Int): String = if (host.contains(':') && !host.startsWith("[")) "[$host]:$port" else "$host:$port"

    fun csqttLink(h: ManagedHost, name: String = h.name, password: String = h.password): String =
        "csqtt://connect?v=2&host=${encode(h.host)}&peer=${h.dtlsPort}&password=${encode(password)}&name=${encode(name.ifBlank { "CSQTT ${h.host}" })}"

    fun qwdttLink(h: ManagedHost, name: String = h.name, password: String = h.password, rawPort: Int? = null, directPort: Int? = null, diagKey: String = ""): String {
        val q = linkedMapOf(
            "name" to name.ifBlank { "qWDTT" },
            "peer" to peer(h.host, h.dtlsPort),
            "hashes" to "",
            "workers" to "18",
            "port" to "9000",
            "raw" to (rawPort ?: h.rawPort).toString(),
            "direct" to (directPort ?: DeployKinds.port(h, "directPort")).toString(),
            "pass" to password,
        )
        if (diagKey.isNotBlank()) q["dk"] = diagKey
        return "qwdtt://config?" + q.entries.joinToString("&") { "${encode(it.key)}=${encode(it.value)}" }
    }

    fun wdttLink(h: ManagedHost, name: String, password: String, hashes: String = ""): String =
        "wdtt://connect?v=1&host=${encode(h.host)}&dtls=${h.dtlsPort}&wg=${DeployKinds.port(h, "wgPort")}&local=${DeployKinds.port(h, "localPort")}&password=${encode(password)}&hashes=${encode(hashes)}&name=${encode(name)}"

    fun csqttPanelUrl(h: ManagedHost): String =
        "https://${peer(h.host, DeployKinds.port(h, "webPort"))}/${extraString(h, "secretPath").trim('/')}"
}
