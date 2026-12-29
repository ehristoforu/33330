package dev.framecraft.app.deploy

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
        DeployKindInfo(QWDTT, "qWDTT", "TURN-релей VK через собственный VPS", "qW"),
        DeployKindInfo(CSQTT, "CSQTT", "TURN-релей с веб-панелью и ключами", "CS"),
        DeployKindInfo(WDTT_PLUS, "WDTT Plus", "Клиенты, ключи WireGuard, admin API", "W+"),
        DeployKindInfo(MRTT, "MRTT", "Мульти-протокольный TURN и MDTT", "MR"),
        DeployKindInfo(FREETURN, "FreeTurn", "TURN и WebRTC-релей с клиентами", "FT"),
        DeployKindInfo(OPENFLUX, "OpenFlux", "Controlplane, панель и exit-нода", "OF"),
        DeployKindInfo(OPENFLUX_KEY, "OpenFlux Key", "OpenFlux с ключами openflux://import", "OK"),
        DeployKindInfo(OLCRTC, "olRTC", "Звонки Jitsi или VK Teams через olcRTC", "ol"),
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
        if (h.host.isBlank() || !Regex("[A-Za-z0-9.:_-]+").matches(h.host)) return "Укажите IP или домен без схемы и порта"
        if (h.sshUser.isBlank() || !Regex("[A-Za-z0-9_.-]+").matches(h.sshUser)) return "Укажите логин SSH"
        if (h.sshKey.isBlank() && h.sshPassword.isBlank()) return "Укажите пароль или ключ SSH"
        if (!install) return null
        when (h.kind) {
            QWDTT -> {
                if (h.password.isBlank() || h.password.contains('|')) return "Задайте пароль туннеля без символа |"
                val dns1 = extraString(h, "dns1", "1.1.1.1")
                val dns2 = extraString(h, "dns2", "1.0.0.1")
                if (!isIpv4(dns1) || !isIpv4(dns2)) return "DNS должен быть IPv4-адресом"
                if (deployPorts(h).any { it !in 1..65535 }) return "Порты должны быть в диапазоне 1..65535"
            }
            CSQTT -> {
                if (!Regex("[A-Za-z0-9]{16}").matches(h.password)) return "Пароль туннеля: ровно 16 латинских букв и цифр"
                if (!Regex("[A-Za-z0-9]+").matches(extraString(h, "webUser", "admin"))) return "Логин панели: латиница и цифры"
                if (!Regex("[A-Za-z0-9]+").matches(extraString(h, "webSecret"))) return "Пароль панели: латиница и цифры"
                if (!Regex("[A-Za-z0-9_-]{16,128}").matches(extraString(h, "secretPath"))) return "Секретный путь панели: 16–128 символов"
                val ports = listOf(h.dtlsPort, DeployKinds.port(h, "webPort"), h.sshPort)
                if (ports.distinct().size != 3) return "Порты туннеля, панели и SSH должны различаться"
                if (h.dtlsPort == 80) return "Порт туннеля не может быть 80"
            }
            WDTT_PLUS -> {
                if (h.password.length !in 8..256) return "Главный пароль: от 8 до 256 символов"
            }
            MRTT -> {
                if (h.password.isBlank() || h.password.any { it.isWhitespace() || it == '|' } || h.password.toByteArray().size > 128) return "Пароль владельца: без пробелов и |"
                if (h.adminToken.length < 32) return "Нет токена API: создайте сервер заново"
                if (listOf(h.dtlsPort, h.adminPort, h.sshPort).distinct().size != 3) return "Порты MRTT, API и SSH должны различаться"
            }
            FREETURN -> {
                if (extraString(h, "ftBackend") == "external" && !Regex("[A-Za-z0-9.:\\[\\]-]+:[0-9]{1,5}").matches(extraString(h, "ftConnect"))) return "Укажите адрес VPN хост:порт"
                if (extraString(h, "ftBackend", "new") != "external" && h.dtlsPort == DeployKinds.port(h, "wgPort")) return "Порт WireGuard должен отличаться от порта FreeTurn"
            }
            OPENFLUX, OPENFLUX_KEY -> {
                val tls = extraString(h, "tlsMode", "ip")
                if (tls == "domain" && extraString(h, "domain").isBlank()) return "Укажите домен для TLS"
                if (tls == "domain" && extraString(h, "leEmail").isBlank()) return "Укажите email для Let's Encrypt"
                if (h.adminToken.length < 8) return "Задайте admin token"
                if (h.kind == OPENFLUX_KEY && extraString(h, "docUrl").isBlank()) return "Укажите ссылку на документ для ключа"
            }
            OLCRTC -> {
                val service = extraString(h, "olService", "jitsi")
                val room = extraString(h, "olRoom").trim()
                if (service == "vkteams") {
                    if (room.isNotEmpty() && !Regex("^https://calls\\.myteam\\.mail\\.ru/join/[a-zA-Z0-9_-]+$").matches(room)) return "Укажите ссылку на звонок VK Teams или оставьте поле пустым"
                } else if (!Regex("^https://[a-zA-Z0-9.-]+(:[0-9]{1,5})?/[a-zA-Z0-9._/-]+$").matches(room)) {
                    return "Укажите ссылку на комнату Jitsi"
                }
            }
            else -> {
                if (h.password.isBlank()) return "Задайте пароль соединения"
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
