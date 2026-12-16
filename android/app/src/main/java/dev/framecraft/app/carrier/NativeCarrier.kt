package dev.framecraft.app.carrier

import dev.framecraft.app.data.Profile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

enum class CarrierKind(val protocol: String, val executable: String, val configFlag: String, val minimumApi: Int, val tcpOnly: Boolean = false) {
    OPENFLUX("openflux", "libopenflux.so", "--framecraft-config", 24),
    OPENFLUXKEY("openfluxkey", "libopenfluxkey.so", "--framecraft-config", 24),
    OLCRTC("olcrtc", "libolcrtc.so", "--framecraft-config", 24, tcpOnly = true),
    CSQTT("csqtt", "libqwdtt.so", "-csqtt-config", 26),
    MRTT("mrtt", "libmrtt.so", "-config", 26),
    QWDTT("qwdtt", "libqwdtt.so", "-config", 24),
    WDTTPLUS("wdttplus", "libwdttplus.so", "", 24),
    FREETURN("freeturn", "libfreeturn.so", "--framecraft-config", 24),
    FREETURN_TCP("freeturn-tcp", "libfreeturn.so", "--framecraft-config", 24, tcpOnly = true),
    DNSTT("dnstt", "libdnstun.so", "--framecraft-config", 24, tcpOnly = true),
    VAYDNS("vaydns", "libdnstun.so", "--framecraft-config", 24, tcpOnly = true),
    SLIPSTREAM("slipstream", "libdnstun.so", "--framecraft-config", 24, tcpOnly = true),
    MASTERDNS("masterdns", "libmasterdns.so", "--framecraft-config", 24, tcpOnly = true),
    COTTENDNS("cottendns", "libcottendns.so", "--framecraft-config", 24, tcpOnly = true),
    SOAR("soar", "libsoar.so", "--framecraft-config", 24, tcpOnly = true),
    S3BYPASS("s3bypass", "libs3bypass.so", "--framecraft-config", 24),
    AIVPN("aivpn", "libaivpn.so", "--framecraft-config", 24),
    SSTP("sstp", "libsstp.so", "--framecraft-config", 24),
}

data class CarrierBridgeCredentials(val username: String, val password: String) {
    companion object {
        fun fresh() = CarrierBridgeCredentials(UUID.randomUUID().toString(), UUID.randomUUID().toString())
    }
}

object NativeCarrierRegistry {
    val nativeProtocols: Set<String> = setOf(
        "openflux", "openfluxkey", "olcrtc", "csqtt", "mrtt", "qwdtt", "wdttplus", "freeturn",
        "dnstt", "vaydns", "slipstream", "masterdns", "cottendns", "soar", "s3bypass", "aivpn", "sstp",
    )

    fun kindFor(protocol: String, method: String = ""): CarrierKind? {
        val p = protocol.lowercase()
        return when (p) {
            "openflux" -> CarrierKind.OPENFLUX
            "openfluxkey" -> CarrierKind.OPENFLUXKEY
            "olcrtc" -> CarrierKind.OLCRTC
            "csqtt" -> CarrierKind.CSQTT
            "mrtt" -> CarrierKind.MRTT
            "qwdtt" -> CarrierKind.QWDTT
            "wdttplus", "wdtt-plus" -> CarrierKind.WDTTPLUS
            "freeturn" -> if (method == "tcp") CarrierKind.FREETURN_TCP else CarrierKind.FREETURN
            "dnstt" -> CarrierKind.DNSTT
            "vaydns" -> CarrierKind.VAYDNS
            "slipstream" -> CarrierKind.SLIPSTREAM
            "masterdns" -> CarrierKind.MASTERDNS
            "cottendns" -> CarrierKind.COTTENDNS
            "stormdns" -> CarrierKind.MASTERDNS
            "soar" -> CarrierKind.SOAR
            "slipnet" -> CarrierKind.DNSTT
            "s3bypass", "s3-bypass" -> CarrierKind.S3BYPASS
            "aivpn" -> CarrierKind.AIVPN
            "sstp" -> CarrierKind.SSTP
            "fctt" -> if (method == "socks") CarrierKind.QWDTT else null
            else -> null
        }
    }

    fun isNativeProtocol(protocol: String): Boolean = kindFor(protocol) != null

    fun isDnsProtocol(protocol: String): Boolean = protocol.lowercase() in setOf(
        "dnstt", "vaydns", "slipstream", "masterdns", "stormdns", "cottendns", "soar", "slipnet",
    )

    fun kindForProfile(profile: Profile): CarrierKind? {
        if (profile.protocol.equals("slipnet", true)) {
            val type = runCatching { JSONObject(profile.carrierConfig).optString("type").lowercase() }.getOrDefault("")
            return when (type) {
                "vaydns" -> CarrierKind.VAYDNS
                "slipstream" -> CarrierKind.SLIPSTREAM
                else -> CarrierKind.DNSTT
            }
        }
        return kindFor(profile.protocol, profile.method)
    }

    fun executable(context: android.content.Context, kind: CarrierKind): File? {
        val dir = File(context.applicationInfo.nativeLibraryDir)
        val file = File(dir, kind.executable)
        return file.takeIf { it.exists() && it.canExecute() }
    }

    fun buildConfig(
        profile: Profile,
        socksPort: Int,
        udpPort: Int,
        credentials: CarrierBridgeCredentials,
        dns: List<String> = listOf("1.1.1.1", "8.8.8.8"),
        deviceId: String = profile.id,
        systemDns: List<String> = dns,
    ): String {
        require(socksPort in 1..65535 && udpPort in 1..65535) { "Некорректный локальный порт" }
        val kind = kindForProfile(profile) ?: error("Протокол ${profile.protocol} не поддерживается native carrier")
        val o = when (kind) {
            CarrierKind.OPENFLUX -> openfluxConfig(profile)
            CarrierKind.OPENFLUXKEY -> openfluxKeyConfig(profile)
            CarrierKind.OLCRTC -> olcrtcConfig(profile, deviceId)
            CarrierKind.CSQTT -> csqttConfig(profile, udpPort, dns, deviceId, systemDns)
            CarrierKind.MRTT -> mrttConfig(profile, udpPort, dns, deviceId, systemDns)
            CarrierKind.QWDTT -> qwdttConfig(profile, udpPort, dns, deviceId, systemDns)
            CarrierKind.FREETURN, CarrierKind.FREETURN_TCP -> freeturnConfig(profile, udpPort, credentials)
            CarrierKind.WDTTPLUS -> wdttPlusConfig(profile, socksPort, udpPort, deviceId, credentials)
            CarrierKind.DNSTT, CarrierKind.VAYDNS, CarrierKind.SLIPSTREAM,
            CarrierKind.MASTERDNS, CarrierKind.COTTENDNS, CarrierKind.SOAR -> dnsTunnelConfig(profile, kind.protocol, dns, systemDns)
            CarrierKind.S3BYPASS -> s3BypassConfig(profile)
            CarrierKind.AIVPN -> aivpnConfig(profile)
            CarrierKind.SSTP -> sstpConfig(profile)
        }
        if (kind != CarrierKind.WDTTPLUS) {
            o.put("socks", "127.0.0.1:$socksPort")
            o.put("socks_user", credentials.username)
            o.put("socks_pass", credentials.password)
        }
        return o.toString()
    }

    private fun baseConfig(profile: Profile, type: String): JSONObject {
        require(profile.server.host.isNotBlank()) { "Не задан сервер" }
        require(profile.server.password.isNotBlank()) { "Не задан пароль сервера" }
        return JSONObject().put("type", type).put("tag", profile.name)
    }

    private fun saved(profile: Profile): JSONObject? =
        profile.carrierConfig.takeIf { it.isNotBlank() }?.let { runCatching { JSONObject(it) }.getOrNull() }

    private fun openfluxConfig(profile: Profile): JSONObject {
        val o = saved(profile) ?: error("Профиль OpenFlux должен быть импортирован из ссылки openflux://")
        val transports = o.optJSONArray("transports") ?: error("OpenFlux: нет transports")
        require(transports.length() in 1..16) { "OpenFlux: недопустимое число транспортов" }
        val negotiate = o.optBoolean("negotiate", false)
        if (transports.length() > 1) require(negotiate) { "OpenFlux: несколько транспортов требуют negotiate" }
        val secret = o.optString("secret")
        if (negotiate) require(secret.length >= 16) { "OpenFlux: secret короче 16 символов" }
        o.remove("type"); o.remove("name"); o.remove("tag")
        return o
    }

    private fun openfluxKeyConfig(profile: Profile): JSONObject {
        val o = saved(profile) ?: error("Профиль OpenFlux Key должен быть импортирован из ссылки openflux://import")
        o.remove("type"); o.remove("name"); o.remove("tag")
        val transport = o.optString("transport").ifBlank { "yandex" }.lowercase()
        o.put("transport", transport)
        require(transport in setOf("yandex", "volga", "max", "boards", "mailru", "mts", "telemost", "cupsonline", "avito", "yandex_multistream")) {
            "OpenFlux Key: неизвестный транспорт"
        }
        if (transport == "max") {
            require(o.optString("max_token").isNotBlank() && o.optLong("max_uid") != 0L) { "OpenFlux Key: для MAX нужны токен и ID" }
            o.remove("doc_url"); o.remove("doc_urls")
        } else {
            o.remove("max_token"); o.remove("max_uid")
            val docs = o.optJSONArray("doc_urls")
            if (transport != "yandex_multistream" && o.optString("doc_url").isBlank() && docs != null && docs.length() == 1) {
                o.put("doc_url", docs.optString(0).trim())
            }
        }
        if (o.optBoolean("e2e_encryption") && o.optString("key_token").isBlank()) {
            error("OpenFlux Key: для сквозного шифрования нужен key_token")
        }
        return o
    }

    private fun olcrtcConfig(profile: Profile, deviceId: String): JSONObject {
        val o = saved(profile) ?: JSONObject().apply {
            put("type", "olcrtc")
            put("provider", profile.provider.ifBlank { "jitsi" })
            put("transport", "datachannel")
            put("room", profile.room.url.ifBlank { profile.jitsiRoom })
            put("key", profile.server.password)
        }
        o.put("type", "olcrtc")
        if (!o.has("provider")) o.put("provider", "jitsi")
        if (!o.has("transport")) o.put("transport", "datachannel")
        if (!o.has("dns")) o.put("dns", "8.8.8.8:53")
        if (!o.has("device_id")) o.put("device_id", deviceId)
        if (o.optString("name").isBlank() && profile.name.isNotBlank()) o.put("name", profile.name)
        require(o.optString("room").isNotBlank()) { "olcRTC: не задана комната" }
        require(o.optString("key").matches(Regex("[0-9a-fA-F]{64}"))) { "olcRTC: ключ должен быть 64 hex-символа" }
        return o
    }

    private fun qwdttConfig(profile: Profile, udpPort: Int, dns: List<String>, deviceId: String, systemDns: List<String>): JSONObject {
        val o = baseConfig(profile, "qwdtt")
        val rawMode = profile.mode != "wg"
        val hashes = splitHashes(profile.invite)
        o.put("server", profile.server.host)
        o.put("server_port", profile.server.port)
        o.put("peer", "${profile.server.host}:${if (rawMode) profile.server.rawPort else profile.server.port}")
        o.put("password", profile.server.password)
        o.put("hashes", JSONArray(hashes))
        o.put("hash_source", "manual")
        o.put("mode", if (rawMode) "raw" else "wg")
        o.put("raw_port", profile.server.rawPort)
        o.put("direct_port", 56002)
        o.put("workers", normalizeWorkers(profile.workers, hashes.size.coerceAtLeast(1) * 27))
        o.put("turn_tcp", true)
        o.put("obfs", "audio")
        o.put("go_dns", "yandex")
        o.put("device_id", deviceId)
        o.put("vk_anon_path", "vkcalls")
        o.put("captcha_mode", "auto")
        o.put("listen", "127.0.0.1:$udpPort")
        o.put("diag_ports", "dtls=${profile.server.port},raw=${profile.server.rawPort},direct=56002")
        o.put("network_dns", JSONArray(systemDns.ifEmpty { dns }))
        saved(profile)?.let { src ->
            src.optString("obfs").takeIf { it.isNotBlank() }?.let { o.put("obfs", it) }
            src.optString("hash_source").takeIf { it.isNotBlank() }?.let { o.put("hash_source", it) }
            src.optString("turn_transport").takeIf { it.isNotBlank() }?.let {
                o.put("turn_tcp", it.lowercase() != "udp")
                o.put("turn_transport", it)
            }
            (src.optInt("workers", 0)).takeIf { it > 0 }?.let { o.put("workers", normalizeWorkers(it, 108)) }
        }
        return o
    }

    private fun csqttConfig(profile: Profile, udpPort: Int, dns: List<String>, deviceId: String, systemDns: List<String>): JSONObject {
        val o = baseConfig(profile, "csqtt")
        val token = profile.vkAccessToken
        val hashes = splitHashes(profile.invite).take(6)
        val autoJs = token.isNotBlank()
        require(autoJs || hashes.isNotEmpty()) { "CSQTT: добавьте хэши VK или войдите в аккаунт" }
        require(hashes.all { it.length >= 16 }) { "CSQTT: некорректный хэш звонка" }
        val workers = normalizeCsqttWorkers(profile.workers)
        o.put("server", profile.server.host)
        o.put("server_port", profile.server.port)
        o.put("peer", "${profile.server.host}:${profile.server.port}")
        o.put("password", profile.server.password)
        o.put("hashes", JSONArray(hashes))
        o.put("hash_source", if (autoJs) "auto_js" else "manual")
        o.put("vk_anon_path", if (autoJs) "auto_js" else "vkcalls")
        o.put("vk_access_token", token)
        o.put("turn_transport", "udp")
        o.put("turn_tcp", false)
        o.put("srtp_mode", "auto")
        o.put("fingerprint", "firefox")
        o.put("client_ids", "8202606,6287487")
        o.put("custom_turn_ips", "")
        o.put("csqtt_version", "2.5.0")
        o.put("obfs", "unified")
        o.put("workers", workers)
        o.put("device_id", deviceId)
        o.put("captcha_mode", "auto")
        o.put("diag_key", "")
        o.put("generation", System.currentTimeMillis() / 1000)
        o.put("salt", UUID.randomUUID().toString().replace("-", ""))
        o.put("protocol_variant", "legacy")
        o.put("backend", "csqtt")
        o.put("listen", "127.0.0.1:$udpPort")
        o.put("network_dns", JSONArray(systemDns.ifEmpty { dns }))
        saved(profile)?.let { src ->
            src.optString("csqtt_version").takeIf { it.isNotBlank() }?.let { o.put("csqtt_version", it) }
            src.optString("turn_transport").takeIf { it.isNotBlank() }?.let { o.put("turn_transport", it) }
            src.optString("srtp_mode").takeIf { it.isNotBlank() }?.let { o.put("native_srtp", it) }
            src.optString("native_srtp").takeIf { it.isNotBlank() }?.let { o.put("native_srtp", it) }
            src.optString("fingerprint").takeIf { it.isNotBlank() }?.let { o.put("fingerprint", it) }
            src.optString("client_ids").takeIf { it.isNotBlank() }?.let { o.put("client_ids", it) }
            src.optString("hash_source").takeIf { it.isNotBlank() }?.let { o.put("hash_source", it) }
            src.optString("vk_anon_path").takeIf { it.isNotBlank() }?.let { o.put("vk_anon_path", it) }
            src.optString("obfs").takeIf { it.isNotBlank() }?.let { o.put("obfs", it) }
            src.optString("vk_access_token").takeIf { it.isNotBlank() }?.let { o.put("vk_access_token", it) }
            src.optString("protocol_variant").takeIf { it.isNotBlank() }?.let { o.put("protocol_variant", it) }
        }
        return o
    }

    private fun mrttConfig(profile: Profile, udpPort: Int, dns: List<String>, deviceId: String, systemDns: List<String>): JSONObject {
        val o = baseConfig(profile, "mrtt")
        val provider = when (profile.provider.lowercase()) {
            "max" -> "max"
            "vk-teams", "teams" -> "teams"
            else -> "vk"
        }
        o.put("server", profile.server.host)
        o.put("server_port", profile.server.port)
        o.put("peer", "${profile.server.host}:${profile.server.port}")
        o.put("password", profile.server.password)
        o.put("provider", provider)
        o.put("server_access", "")
        o.put("binding", "")
        o.put("use_server", true)
        o.put("workers", profile.workers.coerceIn(1, 100))
        o.put("client_port", 9000)
        o.put("diag_key", "")
        o.put("turn_transport", "udp")
        o.put("native_srtp", "auto")
        o.put("custom_turn_ips", "")
        o.put("device_id", deviceId)
        o.put("listen", "127.0.0.1:$udpPort")
        o.put("network_dns", JSONArray(systemDns.ifEmpty { dns }))
        if (provider == "teams") o.put("teams", true)
        else if (provider == "max" && profile.maxToken.isNotBlank()) o.put("max_token", profile.maxToken)
        else if (provider == "vk" && profile.vkAccessToken.isNotBlank()) o.put("vk_token", profile.vkAccessToken)
        saved(profile)?.let { src ->
            src.optString("provider").takeIf { it.isNotBlank() }?.let { o.put("provider", it) }
            src.optString("server_access").takeIf { it.isNotBlank() }?.let { o.put("server_access", it) }
            src.optString("binding").takeIf { it.isNotBlank() }?.let { o.put("binding", it) }
            src.optString("turn_transport").takeIf { it.isNotBlank() }?.let { o.put("turn_transport", it) }
            src.optString("srtp_mode").takeIf { it.isNotBlank() }?.let { o.put("native_srtp", it) }
            src.optString("native_srtp").takeIf { it.isNotBlank() }?.let { o.put("native_srtp", it) }
            if (src.has("use_server")) o.put("use_server", src.optBoolean("use_server", true))
        }
        return o
    }

    private fun freeturnConfig(profile: Profile, udpPort: Int, credentials: CarrierBridgeCredentials): JSONObject {
        val rawCfg = saved(profile)
        if (rawCfg != null && rawCfg.has("core")) return rawCfg
        val src = rawCfg ?: JSONObject()
        val host = src.optString("server").ifBlank { profile.server.host }
        val port = src.optInt("server_port", 0).takeIf { it > 0 } ?: profile.server.port
        require(host.isNotBlank()) { "FreeTurn: не задан сервер" }
        val provider = src.optString("provider").ifBlank { if (profile.provider == "manual") "direct" else "vk" }
        val rawLinks = src.optString("links").ifBlank { profile.invite }
        val links = rawLinks.split('\n', ',').map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { if (it.startsWith("https://")) it else "https://vk.com/call/join/${it.substringAfterLast("join/")}" }
            .distinct()
        require(provider == "direct" || links.isNotEmpty()) { "FreeTurn: добавьте ссылку на звонок VK" }
        val threads = src.optInt("threads", 12).takeIf { it > 0 } ?: 12
        val tcp = src.optString("tunnel_mode").ifBlank { "udp" } == "tcp"
        val wg = src.optString("wg_config")
        val tunnel = !tcp && wg.isNotEmpty()
        val core = JSONObject().apply {
            put("peer", "$host:$port")
            put("clientId", src.optString("client_id"))
            put("subUrl", "")
            put("provider", provider)
            put("routes", false)
            put("turn", JSONObject()
                .put("n", if (provider == "direct") 1 else threads)
                .put("transport", src.optString("relay_transport").ifBlank { "tcp" })
                .put("host", src.optString("turn_host"))
                .put("port", ""))
            put("proxy", JSONObject().put("mode", src.optString("tunnel_mode").ifBlank { "udp" }).put("listen", "127.0.0.1:$udpPort"))
            put("vk", JSONObject().put("links", JSONArray(links)).put("streamsPerCred", src.optInt("streams_per_cred", 12).takeIf { it > 0 } ?: 12).put("platform", "mobile"))
            put("obf", JSONObject()
                .put("profile", src.optString("obf_profile").ifBlank { "none" })
                .put("key", if (src.optString("obf_profile", "none") == "none") "" else src.optString("obf_key"))
                .put("timingMs", if (src.optString("obf_profile", "none") == "none") 0 else src.optInt("obf_timing")))
            put("dns", JSONObject()
                .put("mode", src.optString("dns_mode").ifBlank { "auto" })
                .put("servers", JSONArray(src.optString("dns_servers").split(',').map { it.trim() }.filter { it.isNotEmpty() })))
            put("log", JSONObject().put("debug", false))
            put("tunnel", JSONObject().put("mode", if (tunnel) "awg" else "none").put("config", if (tunnel) wg else "").put("mtu", 1280))
        }
        return JSONObject()
            .put("core", core)
            .put("state_dir", "")
            .put("vk_token", profile.vkAccessToken)
            .put("socks", "")
            .put("socks_user", credentials.username)
            .put("socks_pass", credentials.password)
    }

    private fun wdttPlusConfig(profile: Profile, socksPort: Int, udpPort: Int, deviceId: String, credentials: CarrierBridgeCredentials): JSONObject {
        val hashes = splitHashes(profile.invite).take(4)
        require(hashes.isNotEmpty()) { "WDTT Plus: добавьте хэши VK в профиль" }
        val workers = normalizeWorkers(profile.workers, 108)
        val args = JSONArray()
            .put("-peer").put("${profile.server.host}:${profile.server.port}")
            .put("-startup-config-stdin=true")
            .put("-n").put(workers.toString())
            .put("-listen").put("127.0.0.1:$udpPort")
            .put("-transport-experiment").put("auto")
            .put("-mode").put("socks5")
            .put("-socks-listen").put("127.0.0.1:$socksPort")
            .put("-socks-udp=true")
            .put("-socks-auth=true")
            .put("-fingerprint").put("firefox")
            .put("-client-ids").put("8202606,6287487")
            .put("-connection-udp-backoff=0")
            .put("-device-id").put(deviceId)
            .put("-config-first-start=true")
            .put("-captcha-mode").put("auto")
        return JSONObject().put("args", args).put("hashes", JSONArray(hashes)).put("masque_server_bootstrap", false).put("start", JSONObject()
            .put("vk_hashes", hashes.joinToString(","))
            .put("connection_password", profile.server.password)
            .put("custom_vk_client_id", "")
            .put("custom_vk_client_secret", "")
            .put("socks_username", credentials.username)
            .put("socks_password", credentials.password))
    }

    private fun dnsTunnelConfig(profile: Profile, type: String, dns: List<String>, systemDns: List<String>): JSONObject {
        val o = saved(profile) ?: JSONObject().put("type", type).put("domain", profile.server.host)
        o.put("type", type)
        require(o.optString("domain").isNotBlank()) { "DNS-туннель: не задан домен" }
        if (type == "soar") {
            val pub = o.optString("pubkey").trim()
            val raw = runCatching { android.util.Base64.decode(pub, android.util.Base64.DEFAULT) }.getOrNull()
                ?: error("Soar: некорректный публичный ключ")
            o.put("server_public_key", android.util.Base64.encodeToString(raw, android.util.Base64.NO_WRAP))
        }
        val resolvers = JSONArray()
        for (r in systemDns.ifEmpty { dns }) if (r.isNotBlank()) resolvers.put(r)
        if (type == "masterdns" || type == "cottendns") {
            for (r in listOf("8.8.8.8", "1.1.1.1", "9.9.9.9", "77.88.8.8")) resolvers.put(r)
        }
        o.put("system_resolvers", resolvers)
        return o
    }

    private fun s3BypassConfig(profile: Profile): JSONObject {
        val o = saved(profile) ?: error("S3 Bypass: импортируйте профиль S3 Bypass")
        val storage = o.optJSONObject("storage") ?: error("S3 Bypass: нет storage")
        require(storage.optString("bucket").isNotBlank() && storage.optString("accessKey").isNotBlank() && storage.optString("secretKey").isNotBlank()) {
            "S3 Bypass: заполните bucket, accessKey, secretKey"
        }
        o.put("type", "s3bypass")
        return o
    }

    private fun aivpnConfig(profile: Profile): JSONObject {
        val o = saved(profile) ?: error("AIVPN: импортируйте ссылку aivpn://")
        val key = o.optString("key").trim()
        require(key.startsWith("aivpn://", true)) { "AIVPN: некорректный ключ" }
        val payload = runCatching {
            val raw = key.substring(8).trimEnd('=')
            JSONObject(String(android.util.Base64.decode(raw, android.util.Base64.URL_SAFE or android.util.Base64.NO_PADDING), Charsets.UTF_8))
        }.getOrNull() ?: error("AIVPN: некорректный ключ")
        require(payload.optString("s").isNotBlank() && payload.optString("k").isNotBlank()) { "AIVPN: некорректный ключ" }
        val admin = java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")).use { it.localPort }
        o.put("type", "aivpn")
        o.put("key", key)
        if (!o.has("mask")) o.put("mask", "auto")
        if (!o.has("polymorphic")) o.put("polymorphic", false)
        if (!o.has("adaptive_level")) o.put("adaptive_level", 0)
        o.put("admin", "127.0.0.1:$admin")
        return o
    }

    private fun sstpConfig(profile: Profile): JSONObject {
        val o = saved(profile) ?: JSONObject().apply {
            put("server", profile.server.host)
            put("server_port", if (profile.server.port == 56000) 443 else profile.server.port)
            put("username", profile.turnUser)
            put("password", profile.server.password)
        }
        require(o.optString("server").isNotBlank() && o.optInt("server_port", 443) in 1..65535) { "SSTP: неверный сервер" }
        require(o.optString("username").isNotBlank() && o.optString("password").isNotBlank()) { "SSTP: нужны логин и пароль" }
        o.put("type", "sstp")
        if (!o.has("server_port")) o.put("server_port", 443)
        if (!o.has("allow_insecure")) o.put("allow_insecure", false)
        if (!o.has("use_server_dns")) o.put("use_server_dns", false)
        return o
    }

    private fun splitHashes(raw: String): List<String> =
        raw.split(Regex("[,;\\s]+")).map { it.trim().substringAfterLast("join/").substringBefore("?").substringBefore("#").trim('/') }
            .filter { it.isNotEmpty() }.distinct()

    private fun normalizeWorkers(requested: Int, max: Int): Int {
        val maximum = (max / 9 * 9).takeIf { it >= 9 } ?: 9
        val rounded = ((requested.coerceIn(9, 108) + 4) / 9) * 9
        return rounded.coerceIn(9, maximum)
    }

    private fun normalizeCsqttWorkers(requested: Int): Int {
        val n = requested.coerceIn(5, 100)
        return if (n <= 5) 5 else (n / 10) * 10
    }

    fun redact(line: String): String = line
        .replace(Regex("(access_token|vk_token|vk_access_token|max_token|password|pass|credential|secret|token|hashes)=([^&\\s]+)", RegexOption.IGNORE_CASE), "$1=<…>")
        .replace(Regex("(Bearer\\s+)[A-Za-z0-9._-]+"), "$1<…>")
}
