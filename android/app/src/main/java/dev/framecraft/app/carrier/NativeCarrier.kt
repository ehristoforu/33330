package dev.framecraft.app.carrier
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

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
    STORMNDS("stormdns", "libstormdns.so", "--framecraft-config", 24, tcpOnly = true),
    SOAR("soar", "libsoar.so", "--framecraft-config", 24, tcpOnly = true),
    S3BYPASS("s3bypass", "libs3bypass.so", "--framecraft-config", 24),
    AIVPN("aivpn", "libaivpn.so", "--framecraft-config", 24),
    SSTP("sstp", "libsstp.so", "--framecraft-config", 24),
    JOREY("jorey", "libjorey.so", "", 24, tcpOnly = true),
    TOTS("tots", "libtots.so", "", 24),
}

data class CarrierBridgeCredentials(val username: String, val password: String) {
    companion object {
        fun fresh() = CarrierBridgeCredentials(UUID.randomUUID().toString(), UUID.randomUUID().toString())
    }
}

object NativeCarrierRegistry {
    private val csqttGeneration = java.util.concurrent.atomic.AtomicLong()
    val nativeProtocols: Set<String> = setOf(
        "openflux", "openfluxkey", "olcrtc", "csqtt", "mrtt", "qwdtt", "wdttplus", "freeturn",
        "dnstt", "vaydns", "slipstream", "masterdns", "cottendns", "stormdns", "soar", "s3bypass", "aivpn", "sstp",
        "jorey", "tots",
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
            "stormdns" -> CarrierKind.STORMNDS
            "soar" -> CarrierKind.SOAR
            "slipnet" -> CarrierKind.DNSTT
            "s3bypass", "s3-bypass" -> CarrierKind.S3BYPASS
            "aivpn" -> CarrierKind.AIVPN
            "sstp" -> CarrierKind.SSTP
            "jorey" -> CarrierKind.JOREY
            "tots" -> CarrierKind.TOTS
            else -> null
        }
    }

    fun isNativeProtocol(protocol: String): Boolean = kindFor(protocol) != null

    fun isDnsProtocol(protocol: String): Boolean = protocol.lowercase() in setOf(
        "dnstt", "vaydns", "slipstream", "masterdns", "stormdns", "cottendns", "soar", "slipnet",
    )

    fun kindForProfile(profile: Profile): CarrierKind? {
        val protocol = profile.protocol.lowercase()
        if (protocol == "slipnet") {
            val type = runCatching { JSONObject(profile.carrierConfig).optString("type").lowercase() }.getOrDefault("")
            return when (type) {
                "vaydns" -> CarrierKind.VAYDNS
                "slipstream" -> CarrierKind.SLIPSTREAM
                else -> CarrierKind.DNSTT
            }
        }
        if (protocol == "wdttplus" || protocol == "wdtt-plus") {
            val cfg = NativeSchema.initialConfig(profile)
            if (cfg.optBoolean("legacy") && cfg.optString("engine", "qwdtt") == "qwdtt") return CarrierKind.QWDTT
            return CarrierKind.WDTTPLUS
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
        stateDir: String = "",
        privateDir: String = "",
        resolverPool: List<String> = emptyList(),
        scanOnly: Boolean = false,
        speedMode: String = "balanced",
    ): String {
        require(socksPort in 1..65535 && udpPort in 1..65535) { UiText.get(R.string.ui_nekorrektnyy_lokalnyy_port) }
        val kind = kindForProfile(profile) ?: error(UiText.get(R.string.ui_protokol_ne_podderzhivaetsya_native_carrier, profile.protocol))
        val o = when (kind) {
            CarrierKind.OPENFLUX -> openfluxConfig(profile)
            CarrierKind.OPENFLUXKEY -> openfluxKeyConfig(profile)
            CarrierKind.OLCRTC -> olcrtcConfig(profile, deviceId)
            CarrierKind.CSQTT -> csqttConfig(profile, udpPort, dns, deviceId, systemDns)
            CarrierKind.MRTT -> mrttConfig(profile, udpPort, dns, deviceId, systemDns)
            CarrierKind.QWDTT -> qwdttConfig(profile, udpPort, dns, deviceId, systemDns)
            CarrierKind.FREETURN, CarrierKind.FREETURN_TCP -> freeturnConfig(profile, udpPort, credentials, stateDir)
            CarrierKind.WDTTPLUS -> wdttPlusConfig(profile, socksPort, udpPort, deviceId, credentials, privateDir)
            CarrierKind.DNSTT, CarrierKind.VAYDNS, CarrierKind.SLIPSTREAM,
            CarrierKind.MASTERDNS, CarrierKind.COTTENDNS, CarrierKind.STORMNDS, CarrierKind.SOAR ->
                dnsTunnelConfig(profile, kind.protocol, dns, systemDns, resolverPool, scanOnly, speedMode)
            CarrierKind.S3BYPASS -> s3BypassConfig(profile)
            CarrierKind.AIVPN -> aivpnConfig(profile)
            CarrierKind.SSTP -> sstpConfig(profile)
            CarrierKind.JOREY -> joreyConfig(profile, socksPort, udpPort)
            CarrierKind.TOTS -> error(UiText.get(R.string.ui_tots_zapuskaetsya_cherez_sistemnyy_tun_servis))
        }
        if (kind != CarrierKind.WDTTPLUS && kind != CarrierKind.JOREY && kind != CarrierKind.TOTS) {
            o.put("socks", "127.0.0.1:$socksPort")
            o.put("socks_user", credentials.username)
            o.put("socks_pass", credentials.password)
        }
        return o.toString()
    }

    private fun saved(profile: Profile): JSONObject? =
        profile.carrierConfig.takeIf { it.isNotBlank() }?.let { runCatching { JSONObject(it) }.getOrNull() }

    private fun openfluxConfig(profile: Profile): JSONObject {
        val o = saved(profile) ?: error(UiText.get(R.string.ui_profil_openflux_dolzhen_byt_importirovan_iz_ssyl))
        val transports = o.optJSONArray("transports") ?: error(UiText.get(R.string.ui_openflux_net_transports))
        require(transports.length() in 1..16) { UiText.get(R.string.ui_openflux_nedopustimoe_chislo_transportov) }
        val negotiate = o.optBoolean("negotiate", false)
        if (transports.length() > 1) require(negotiate) { UiText.get(R.string.ui_openflux_neskolko_transportov_trebuyut_negotiate) }
        val secret = o.optString("secret")
        if (negotiate) require(secret.length >= 16) { UiText.get(R.string.ui_openflux_secret_koroche_16_simvolov) }
        o.remove("type"); o.remove("name"); o.remove("tag")
        for (kind in listOf("yandex", "vyandex", "boards", "mailru", "cupsonline", "avito", "telemost", "direct")) {
            o.remove("transport_$kind")
        }
        return o
    }

    private fun openfluxKeyConfig(profile: Profile): JSONObject {
        val o = NativeSchema.initialConfig(profile)
        o.remove("type"); o.remove("name"); o.remove("tag")
        val transport = o.optString("transport").ifBlank { "yandex" }.lowercase()
        o.put("transport", transport)
        require(transport in setOf("yandex", "volga", "max", "boards", "mailru", "mts", "telemost", "cupsonline", "avito", "yandex_multistream")) {
            UiText.get(R.string.ui_openflux_key_neizvestnyy_transport)
        }
        if (transport == "max") {
            require(o.optString("max_token").isNotBlank() && o.optString("max_uid", "0").toLongOrNull() != 0L) {
                UiText.get(R.string.ui_openflux_key_dlya_max_nuzhny_token_i_id)
            }
            o.remove("doc_url"); o.remove("doc_urls")
        } else {
            o.remove("max_token"); o.remove("max_uid")
            val docs = o.optJSONArray("doc_urls")
            if (transport != "yandex_multistream" && o.optString("doc_url").isBlank() && docs != null && docs.length() == 1) {
                o.put("doc_url", docs.optString(0).trim())
            }
        }
        if (o.optBoolean("e2e_encryption") && o.optString("key_token").isBlank()) {
            error(UiText.get(R.string.ui_openflux_key_dlya_skvoznogo_shifrovaniya_nuzhen))
        }
        return o
    }

    private fun olcrtcConfig(profile: Profile, deviceId: String): JSONObject {
        val o = NativeSchema.initialConfig(profile)
        o.put("type", "olcrtc")
        if (o.optString("provider").isBlank()) o.put("provider", "jitsi")
        if (o.optString("transport").isBlank()) o.put("transport", "datachannel")
        if (o.optString("dns").isBlank()) o.put("dns", "8.8.8.8:53")
        if (o.optString("device_id").isBlank()) o.put("device_id", deviceId)
        if (o.optString("name").isBlank() && profile.name.isNotBlank()) o.put("name", profile.name)
        if (o.optString("key").isBlank() && profile.server.password.isNotBlank()) o.put("key", profile.server.password)
        if (o.optString("room").isBlank()) o.put("room", profile.room.url.ifBlank { profile.jitsiRoom })
        val provider = o.optString("provider", "jitsi").lowercase()
        val transport = o.optString("transport", "datachannel").lowercase()
        require(provider in setOf("jitsi", "telemost", "wbstream", "vkcalls", "vkteams", "mtslink", "dion", "salutejazz", "max", "ktalk")) {
            UiText.get(R.string.ui_olcrtc_neizvestnyy_provayder)
        }
        require(transport in setOf("datachannel", "vp8channel", "seichannel", "videochannel")) { UiText.get(R.string.ui_olcrtc_neizvestnyy_transport) }
        require(provider !in setOf("vkcalls", "vkteams", "mtslink", "dion") || transport == "vp8channel") {
            UiText.get(R.string.ui_olcrtc_dlya_etogo_servisa_nuzhen_transport_vp8ch)
        }
        require(provider !in setOf("salutejazz", "max", "ktalk") || transport == "datachannel") {
            UiText.get(R.string.ui_olcrtc_dlya_etogo_servisa_nuzhen_transport_datac)
        }
        require(provider != "telemost" || transport !in setOf("datachannel", "seichannel")) {
            UiText.get(R.string.ui_olcrtc_telemost_ne_podderzhivaet_vybrannyy_trans)
        }
        require(provider != "max" || o.optString("token").isNotBlank()) { UiText.get(R.string.ui_olcrtc_dlya_max_nuzhen_token) }
        require(provider != "wbstream" || transport != "datachannel" || o.optString("token").isNotBlank()) {
            UiText.get(R.string.ui_olcrtc_dlya_wb_stream_nuzhen_token)
        }
        require(o.optString("room").isNotBlank()) { UiText.get(R.string.ui_olcrtc_ne_zadana_komnata) }
        require(o.optString("key").matches(Regex("[0-9a-fA-F]{64}"))) { UiText.get(R.string.ui_olcrtc_klyuch_dolzhen_byt_64_hex_simvola) }
        return o
    }

    private fun qwdttConfig(profile: Profile, udpPort: Int, dns: List<String>, deviceId: String, systemDns: List<String>): JSONObject {
        val cfg = NativeSchema.initialConfig(profile)
        val teams = NativeSchema.isTeams(cfg)
        val host = cfg.optString("server").ifBlank { profile.server.host }.trim()
        val port = cfg.optInt("server_port", profile.server.port).takeIf { it in 1..65535 } ?: profile.server.port
        val password = cfg.optString("password").ifBlank { profile.server.password }
        require(host.isNotBlank()) { UiText.get(R.string.ui_qwdtt_ne_zadan_server) }
        require(port in 1..65535) { UiText.get(R.string.ui_qwdtt_nevernyy_port_servera) }
        require(password.isNotBlank()) { UiText.get(R.string.ui_qwdtt_ne_zadan_parol) }
        require(!password.contains('|') && !password.contains('\n') && !password.contains('\r')) { UiText.get(R.string.ui_qwdtt_nedopustimyy_simvol_v_parole) }
        val rawMode = cfg.optString("mode", "wg").ifBlank { "wg" }.lowercase() in setOf("raw", "rawtun")
        val rawPort = cfg.optInt("raw_port", profile.server.rawPort).takeIf { it in 1..65535 } ?: profile.server.rawPort
        val directPort = cfg.optInt("direct_port", 56002).takeIf { it in 1..65535 } ?: 56002
        val token = profile.vkAccessToken.ifBlank { cfg.optString("vk_access_token") }.trim()
        val hashSource = cfg.optString("hash_source", "manual").ifBlank { "manual" }
        val accountMode = !teams
        if (accountMode) {
            require(token.isNotBlank()) { UiText.get(R.string.ui_qwdtt_voydite_v_akkaunt_vk) }
            require(token.length <= 4096 && token.none(Char::isWhitespace)) { UiText.get(R.string.ui_qwdtt_nevernyy_vk_token) }
        }
        val maxWorkers = if (accountMode) 162 else 27
        val workers = normalizeWorkers(cfg.optInt("workers", profile.workers), maxWorkers)
        val obfs = cfg.optString("obfs", "audio").ifBlank { "audio" }
        require(obfs in setOf("audio", "video")) { UiText.get(R.string.ui_qwdtt_nevernaya_obfuskatsiya) }
        val goDns = cfg.optString("go_dns", "yandex").ifBlank { "yandex" }
        val vkAnonPath = cfg.optString("vk_anon_path", "vkcalls").ifBlank { "vkcalls" }
        val captcha = cfg.optString("captcha_mode", "auto").ifBlank { "auto" }
        require(vkAnonPath in setOf("vkcalls", "legacy")) { UiText.get(R.string.ui_qwdtt_nevernyy_rezhim_avtorizatsii_vk) }
        require(captcha in setOf("auto", "wv", "rjs")) { UiText.get(R.string.ui_qwdtt_nevernyy_rezhim_kapchi) }
        val turnTransport = when {
            cfg.has("turn_transport") -> cfg.optString("turn_transport").lowercase().let { if (it == "udp") "udp" else "tcp" }
            cfg.has("turn_tcp") -> if (cfg.optBoolean("turn_tcp", true)) "tcp" else "udp"
            else -> "tcp"
        }
        val device = cfg.optString("device_id").ifBlank { deviceId }
        require(device.isNotBlank() && device.none { it == '|' || it == '\n' || it == '\r' }) { UiText.get(R.string.ui_qwdtt_nevernyy_identifikator_ustroystva) }
        val o = JSONObject()
            .put("type", "qwdtt")
            .put("tag", profile.name)
            .put("server", host)
            .put("server_port", port)
            .put("peer", hostPort(host, if (rawMode) rawPort else port))
            .put("password", password)
            .put("hashes", JSONArray())
            .put("hash_source", if (accountMode) "manual" else hashSource)
            .put("mode", if (rawMode) "raw" else "wg")
            .put("raw_port", rawPort)
            .put("direct_port", directPort)
            .put("workers", workers)
            .put("turn_tcp", turnTransport == "tcp")
            .put("turn_transport", turnTransport)
            .put("obfs", obfs)
            .put("go_dns", goDns)
            .put("vk_anon_path", vkAnonPath)
            .put("captcha_mode", captcha)
            .put("device_id", device)
            .put("diag_key", if (cfg.optString("diag_key").length <= 512) cfg.optString("diag_key") else "")
            .put("custom_turn_ips", cfg.optString("custom_turn_ips"))
            .put("listen", "127.0.0.1:$udpPort")
            .put("diag_ports", "dtls=$port,raw=$rawPort,direct=$directPort")
            .put("network_dns", JSONArray(systemDns.ifEmpty { dns }))
        if (teams) {
            o.put("vk_auth", "teams")
            o.remove("turn_account")
        } else {
            o.put("turn_account", JSONObject().put("provider", "vk").put("token", token).put("device_id", device))
            o.remove("vk_auth")
        }
        return o
    }

    private fun csqttConfig(profile: Profile, udpPort: Int, dns: List<String>, deviceId: String, systemDns: List<String>): JSONObject {
        val cfg = NativeSchema.initialConfig(profile)
        val teams = NativeSchema.isTeams(cfg)
        val host = cfg.optString("server").ifBlank { profile.server.host }.trim()
        val port = cfg.optInt("server_port", profile.server.port).takeIf { it in 1..65535 } ?: profile.server.port
        val password = cfg.optString("password").ifBlank { profile.server.password }
        require(host.isNotBlank()) { UiText.get(R.string.ui_csqtt_ne_zadan_server) }
        require(port in 1..65535) { UiText.get(R.string.ui_csqtt_nevernyy_port_servera) }
        require(password.isNotBlank()) { UiText.get(R.string.ui_csqtt_ne_zadan_parol) }
        require(password.none { it == '|' || it == '\n' || it == '\r' }) { UiText.get(R.string.ui_csqtt_nedopustimyy_simvol_v_parole) }
        val hashes = NativeSchema.hashesFrom(cfg).take(6)
        val token = profile.vkAccessToken.ifBlank { cfg.optString("vk_access_token") }.trim()
        require(token.length <= 4096 && token.none(Char::isWhitespace)) { UiText.get(R.string.ui_csqtt_nevernyy_vk_token) }
        val autoJs = !teams && token.isNotBlank()
        if (!teams) {
            require(autoJs || hashes.isNotEmpty()) { UiText.get(R.string.ui_csqtt_dobavte_heshi_vk_voydite_v_akkaunt_ili_vyb) }
            if (!autoJs) {
                require(hashes.all { it.length >= 16 && it.none { ch -> ch == ',' || ch.isWhitespace() } }) { UiText.get(R.string.ui_csqtt_nekorrektnyy_hesh_zvonka) }
            }
        }
        val version = cfg.optString("csqtt_version", "2.5.0").ifBlank { "2.5.0" }
        require(version in setOf("2.5.0", "2.5.3", "2.1.9")) { UiText.get(R.string.ui_csqtt_neizvestnaya_versiya, version) }
        val variant = when (version) {
            "2.1.9" -> "compat"
            "2.5.3" -> "csqttr"
            else -> "legacy"
        }
        val workers = normalizeCsqttWorkers(cfg.optInt("workers", profile.workers))
        val turnTransport = when (cfg.optString("turn_transport").ifBlank { if (cfg.optBoolean("turn_tcp", false)) "tcp_tls" else "udp" }) {
            "tcp", "tcp-tls", "tcp/tls", "tcp_tls" -> "tcp_tls"
            else -> "udp"
        }
        val srtp = cfg.optString("srtp_mode").ifBlank { cfg.optString("native_srtp", "auto").ifBlank { "auto" } }.lowercase().let {
            when (it) {
                "wrap-srtp", "wrap_srtp", "legacy", "wrap" -> "wrap"
                "dtls-srtp", "dtls_srtp", "dtls" -> "dtls"
                else -> "auto"
            }
        }
        val obfs = cfg.optString("obfs", "unified").ifBlank { "unified" }
        require(obfs in setOf("audio", "video", "unified")) { UiText.get(R.string.ui_csqtt_nevernaya_obfuskatsiya) }
        val fingerprint = cfg.optString("fingerprint", "firefox").ifBlank { "firefox" }
        val clientIds = cfg.optString("client_ids", "8202606,6287487").ifBlank { "8202606,6287487" }
        val captcha = cfg.optString("captcha_mode", "auto").ifBlank { "auto" }
        require(captcha in setOf("auto", "wv", "rjs")) { UiText.get(R.string.ui_csqtt_nevernyy_rezhim_kapchi) }
        val vkAnonPath = if (teams) "vkcalls" else if (autoJs) "auto_js" else cfg.optString("vk_anon_path", "vkcalls").ifBlank { "vkcalls" }
        require(vkAnonPath in setOf("vkcalls", "legacy", "auto_js")) { UiText.get(R.string.ui_csqtt_nevernyy_rezhim_avtorizatsii_vk) }
        val device = cfg.optString("device_id").ifBlank { deviceId }
        require(device.isNotBlank() && device.none { it == '|' || it == '\n' || it == '\r' }) { UiText.get(R.string.ui_csqtt_nevernyy_identifikator_ustroystva) }
        val generation = cfg.optLong("generation", 0L).takeIf { it > 0L }
            ?: maxOf(csqttGeneration.incrementAndGet(), System.currentTimeMillis() / 1000L)
        val salt = cfg.optString("salt").ifBlank { UUID.randomUUID().toString().replace("-", "") }
        val o = JSONObject()
            .put("type", "csqtt")
            .put("tag", profile.name)
            .put("server", host)
            .put("server_port", port)
            .put("peer", hostPort(host, port))
            .put("password", password)
            .put("hashes", JSONArray(if (teams) listOf("framecraftvkteamsguest") else if (autoJs) emptyList<String>() else hashes))
            .put("hash_source", if (teams) "manual" else if (autoJs) "auto_js" else "manual")
            .put("vk_anon_path", vkAnonPath)
            .put("turn_transport", turnTransport)
            .put("turn_tcp", turnTransport.startsWith("tcp"))
            .put("srtp_mode", srtp)
            .put("native_srtp", srtp)
            .put("fingerprint", fingerprint)
            .put("client_ids", clientIds)
            .put("custom_turn_ips", cfg.optString("custom_turn_ips"))
            .put("csqtt_version", version)
            .put("obfs", obfs)
            .put("workers", workers)
            .put("device_id", device)
            .put("captcha_mode", captcha)
            .put("diag_key", if (cfg.optString("diag_key").length <= 512) cfg.optString("diag_key") else "")
            .put("generation", generation)
            .put("salt", salt)
            .put("protocol_variant", variant)
            .put("backend", "csqtt")
            .put("listen", "127.0.0.1:$udpPort")
            .put("network_dns", JSONArray(systemDns.ifEmpty { dns }))
        if (teams) {
            o.put("turn_account", JSONObject().put("provider", "teams"))
            o.remove("vk_access_token")
            o.remove("prefer_teams")
        } else {
            if (autoJs && token.isNotBlank()) o.put("vk_access_token", token) else o.remove("vk_access_token")
            o.remove("prefer_teams")
        }
        return o
    }

    private fun mrttConfig(profile: Profile, udpPort: Int, dns: List<String>, deviceId: String, systemDns: List<String>): JSONObject {
        val cfg = NativeSchema.initialConfig(profile)
        val host = cfg.optString("server").ifBlank { profile.server.host }.trim()
        val port = cfg.optInt("server_port", profile.server.port).takeIf { it in 1..65535 } ?: profile.server.port
        val password = cfg.optString("password").ifBlank { profile.server.password }
        require(host.isNotBlank()) { UiText.get(R.string.ui_mrtt_ne_zadan_server) }
        require(port in 1..65535) { UiText.get(R.string.ui_mrtt_nevernyy_port_servera) }
        require(password.isNotBlank()) { UiText.get(R.string.ui_mrtt_ne_zadan_parol) }
        require(password.none { it == '|' || it.isISOControl() }) { UiText.get(R.string.ui_mrtt_nedopustimyy_simvol_v_parole) }
        val provider = when (cfg.optString("provider", profile.provider).lowercase()) {
            "max" -> "max"
            "teams", "vk-teams" -> "teams"
            else -> "vk"
        }
        val vkToken = profile.vkAccessToken.ifBlank { cfg.optString("vk_access_token") }.trim()
        val maxToken = profile.maxToken.ifBlank { cfg.optString("max_token") }.trim()
        val token = if (provider == "max") maxToken else if (provider == "vk") vkToken else ""
        val device = cfg.optString("device_id").ifBlank { deviceId }
        val workers = cfg.optInt("workers", profile.workers).coerceIn(1, 100)
        val turnTransport = cfg.optString("turn_transport", "udp").ifBlank { "udp" }.let { if (it == "udp") "udp" else "tcp" }
        val srtp = cfg.optString("srtp_mode").ifBlank { cfg.optString("native_srtp", "auto").ifBlank { "auto" } }
        require(srtp in setOf("auto", "wrap", "dtls")) { UiText.get(R.string.ui_mrtt_nevernyy_rezhim_srtp) }
        val clientPort = cfg.optInt("client_port", 9000).takeIf { it in 1..65535 } ?: 9000
        val useServer = cfg.optBoolean("use_server", true)
        val o = JSONObject()
            .put("type", "mrtt")
            .put("tag", profile.name)
            .put("server", host)
            .put("server_port", port)
            .put("peer", hostPort(host, port))
            .put("password", password)
            .put("provider", provider)
            .put("server_access", jsonText(cfg, "server_access"))
            .put("binding", jsonText(cfg, "binding"))
            .put("use_server", useServer)
            .put("workers", workers)
            .put("client_port", clientPort)
            .put("diag_key", if (cfg.optString("diag_key").length <= 512) cfg.optString("diag_key") else "")
            .put("turn_transport", turnTransport)
            .put("native_srtp", srtp)
            .put("srtp_mode", srtp)
            .put("custom_turn_ips", cfg.optString("custom_turn_ips"))
            .put("device_id", device)
            .put("listen", "127.0.0.1:$udpPort")
            .put("network_dns", JSONArray(systemDns.ifEmpty { dns }))
        if (provider == "teams") {
            o.put("teams", true)
            o.remove("turn_account")
            o.remove("vk_token")
            o.remove("max_token")
        } else {
            if (token.isNotBlank()) {
                o.put("turn_account", JSONObject().put("provider", provider).put("token", token).put("device_id", device))
                if (provider == "max") o.put("max_token", token) else o.put("vk_token", token)
            }
            o.remove("teams")
        }
        return o
    }

    private fun freeturnConfig(profile: Profile, udpPort: Int, credentials: CarrierBridgeCredentials, stateDir: String): JSONObject {
        val cfg = NativeSchema.initialConfig(profile)
        val host = cfg.optString("server").ifBlank { profile.server.host }.trim()
        val port = cfg.optInt("server_port", profile.server.port).takeIf { it in 1..65535 } ?: profile.server.port
        require(host.isNotBlank()) { UiText.get(R.string.ui_freeturn_ne_zadan_server) }
        require(port in 1..65535) { UiText.get(R.string.ui_freeturn_nevernyy_port_servera) }
        val provider = cfg.optString("provider", "vk").ifBlank { "vk" }.let { if (it == "direct") "direct" else "vk" }
        val teams = provider != "direct" && NativeSchema.isTeams(cfg)
        val rawLinks = listText(cfg, "links").ifBlank { profile.invite }
        val links = rawLinks.split('\n', ',').map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { it.substringAfterLast("join/").substringBefore('?').substringBefore('#').trimEnd('/') }
            .filter { it.isNotEmpty() && it.none(Char::isWhitespace) }
            .distinct()
            .map { "https://vk.com/call/join/$it" }
        val effectiveLinks = when {
            links.isNotEmpty() -> links
            teams -> listOf("https://vk.com/call/join/vkteams")
            else -> emptyList()
        }
        require(provider == "direct" || effectiveLinks.isNotEmpty()) { UiText.get(R.string.ui_freeturn_dobavte_ssylku_na_zvonok_vk_ili_vyberit) }
        val threads = cfg.optInt("threads", 12).coerceIn(0, 256).let { if (it == 0) 12 else it }
        val streams = cfg.optInt("streams_per_cred", 12).coerceIn(0, 256).let { if (it == 0) 12 else it }
        val relayTransport = cfg.optString("relay_transport", "tcp").ifBlank { "tcp" }.let { if (it == "udp") "udp" else "tcp" }
        val tunnelMode = cfg.optString("tunnel_mode", "udp").ifBlank { "udp" }.let { if (it == "tcp") "tcp" else "udp" }
        val tcp = tunnelMode == "tcp"
        val wg = cfg.optString("wg_config").trim()
        require(wg.isEmpty() || wg.contains("[Interface]", ignoreCase = true)) { UiText.get(R.string.ui_freeturn_proverte_konfiguratsiyu_wireguard_ili_a) }
        val tunnel = !tcp && wg.isNotEmpty()
        val obfProfile = cfg.optString("obf_profile", "none").ifBlank { "none" }
        require(obfProfile in setOf("none", "rtpopus", "rtpopus2", "rtpopus3")) { UiText.get(R.string.ui_freeturn_nevernaya_obfuskatsiya) }
        val obfKey = cfg.optString("obf_key").trim()
        if (obfProfile != "none") require(obfKey.matches(Regex("[0-9a-fA-F]{64}"))) { UiText.get(R.string.ui_freeturn_klyuch_obfuskatsii_dolzhen_byt_64_hex_s) }
        val obfTiming = cfg.optInt("obf_timing", 0).coerceAtLeast(0)
        val clientId = cfg.optString("client_id").trim()
        val dnsMode = cfg.optString("dns_mode", "auto").ifBlank { "auto" }
        require(dnsMode in setOf("auto", "plain", "doh")) { UiText.get(R.string.ui_freeturn_nevernyy_rezhim_dns) }
        val dnsServers = cfg.optString("dns_servers").split(',').map { it.trim() }.filter { it.isNotEmpty() }
        val token = profile.vkAccessToken.ifBlank { cfg.optString("vk_access_token") }.trim()
        val bond = tcp && cfg.optBoolean("bond", false)
        val kcp = cfgValue(cfg, "kcp") as? JSONObject
        val proxy = JSONObject().put("mode", tunnelMode).put("listen", "127.0.0.1:$udpPort").also {
            if (bond) it.put("bond", true)
        }
        val core = JSONObject()
            .put("peer", hostPort(host, port))
            .put("clientId", clientId)
            .put("subUrl", "")
            .put("provider", provider)
            .put("routes", false)
            .put("turn", JSONObject()
                .put("n", if (provider == "direct") 1 else threads)
                .put("transport", relayTransport)
                .put("host", cfg.optString("turn_host").trim())
                .put("port", ""))
            .put("proxy", proxy)
            .put("vk", JSONObject()
                .put("links", JSONArray(effectiveLinks))
                .put("streamsPerCred", streams)
                .put("platform", "mobile"))
            .put("obf", JSONObject()
                .put("profile", obfProfile)
                .put("key", if (obfProfile == "none") "" else obfKey)
                .put("timingMs", if (obfProfile == "none") 0 else obfTiming))
            .put("dns", JSONObject()
                .put("mode", dnsMode)
                .put("servers", JSONArray(dnsServers)))
            .put("log", JSONObject().put("debug", false))
            .put("tunnel", JSONObject()
                .put("mode", if (tunnel) "awg" else "none")
                .put("config", if (tunnel) wg else "")
                .put("mtu", 1280))
        if (tcp && kcp != null) core.put("kcp", kcp)
        val o = JSONObject()
            .put("core", core)
            .put("state_dir", stateDir)
            .put("vk_token", if (provider == "direct" || teams) "" else token)
            .put("socks", "127.0.0.1:$udpPort")
            .put("socks_user", credentials.username)
            .put("socks_pass", credentials.password)
        if (teams && provider != "direct") o.put("teams", true)
        return o
    }

    private fun wdttPlusConfig(
        profile: Profile,
        socksPort: Int,
        udpPort: Int,
        deviceId: String,
        credentials: CarrierBridgeCredentials,
        privateDir: String,
    ): JSONObject {
        val cfg = NativeSchema.initialConfig(profile)
        val teams = NativeSchema.isTeams(cfg)
        val host = cfg.optString("server").ifBlank { profile.server.host }.trim()
        val port = cfg.optInt("server_port", profile.server.port).takeIf { it in 1..65535 } ?: profile.server.port
        val password = cfg.optString("password").ifBlank { profile.server.password }
        require(host.isNotBlank()) { UiText.get(R.string.ui_wdtt_plus_ne_zadan_server) }
        require(port in 1..65535) { UiText.get(R.string.ui_wdtt_plus_nevernyy_port_servera) }
        require(password.isNotBlank()) { UiText.get(R.string.ui_wdtt_plus_ne_zadan_parol) }
        require(password.none { it == '\n' || it == '\r' }) { UiText.get(R.string.ui_wdtt_plus_nedopustimyy_simvol_v_parole) }
        val device = cfg.optString("device_id").ifBlank { deviceId }
        require(device.isNotBlank() && device.none { it == '\n' || it == '\r' }) { UiText.get(R.string.ui_wdtt_plus_nevernyy_identifikator_ustroystva) }
        val hashes = NativeSchema.hashesFrom(cfg).take(4)
        val token = profile.vkAccessToken.ifBlank { cfg.optString("vk_access_token") }.trim()
        val accountMode = !teams && token.isNotBlank()
        require(teams || accountMode || hashes.isNotEmpty()) { UiText.get(R.string.ui_wdtt_plus_dobavte_heshi_vk_voydite_v_akkaunt_ili) }
        if (!teams && !accountMode) {
            require(hashes.all { it.length >= 16 && it.none { ch -> ch == ',' || ch.isWhitespace() } }) { UiText.get(R.string.ui_wdtt_plus_nekorrektnyy_hesh_zvonka) }
        }
        val maxWorkers = cfg.optInt("max_workers", 0).takeIf { it in 9..108 }?.let { it / 9 * 9 } ?: 108
        val workers = normalizeWorkers(cfg.optInt("workers", profile.workers), maxWorkers)
        val calls = when {
            teams -> emptyList()
            accountMode -> (1..((workers + 8) / 9).coerceIn(1, 4)).map { "account-group-$it" }
            else -> hashes
        }
        val fingerprint = cfg.optString("fingerprint", "firefox").ifBlank { "firefox" }
        require(fingerprint in setOf("firefox", "chrome", "safari", "ios", "android", "random")) { UiText.get(R.string.ui_wdtt_plus_nevernyy_otpechatok_tls) }
        val clientIds = cfg.optString("client_ids", "6287487,8202606").ifBlank { "6287487,8202606" }
        require(clientIds.matches(Regex("[0-9]+(?:,[0-9]+){0,15}"))) { UiText.get(R.string.ui_wdtt_plus_nevernyy_spisok_client_id) }
        val captcha = cfg.optString("captcha_mode", "auto").ifBlank { "auto" }
        require(captcha in setOf("auto", "wv", "rjs")) { UiText.get(R.string.ui_wdtt_plus_nevernyy_rezhim_kapchi) }
        val turnSni = cfg.optString("turn_sni", "ya.ru").trim().ifBlank { "ya.ru" }
        require(turnSni.length <= 253 && !turnSni.startsWith('.') && !turnSni.endsWith('.') && !turnSni.contains("..")) {
            UiText.get(R.string.ui_wdtt_plus_nevernyy_vneshniy_sni)
        }
        val tcpOnly = cfg.optBoolean("tcp_only", false)
        val rtMasque = cfg.optBoolean("rt_masque", false)
        val rtMasqueBootstrap = cfg.optBoolean("rt_masque_server_bootstrap", false)
        val vkCallsPreflight = if (cfg.has("vkcalls_preflight")) cfg.optBoolean("vkcalls_preflight", true) else true
        val args = JSONArray()
            .put("-peer").put(hostPort(host, port))
            .put("-startup-config-stdin=true")
            .put("-n").put(workers.toString())
            .put("-listen").put("127.0.0.1:$udpPort")
            .put("-transport-experiment").put("auto")
            .put("-mode").put("socks5")
            .put("-socks-listen").put("127.0.0.1:$socksPort")
            .put("-socks-udp=true")
            .put("-socks-auth=true")
            .put("-fingerprint").put(fingerprint)
            .put("-client-ids").put(clientIds)
            .put("-vkcalls-preflight=$vkCallsPreflight")
            .put("-turn-stream-first=$tcpOnly")
            .put("-connection-udp-backoff=0")
            .put("-rt-masque=$rtMasque")
            .put("-device-id").put(device)
            .put("-device-info").put(deviceInfoJson())
            .put("-config-first-start=true")
        if (teams) args.put("-vk-teams=true")
        if (turnSni.isNotBlank()) args.put("-turn-sni").put(turnSni)
        if (calls.size > 1) args.put("-hash-fallback=true")
        args.put("-captcha-mode").put(captcha)
        if (rtMasque && privateDir.isNotBlank()) {
            val state = File(privateDir, "wdttplus").apply { mkdirs() }
            args.put("-rt-masque-config").put(File(state, "rt-masque-v1.json").absolutePath)
            args.put("-rt-masque-accept-tos=true")
        }
        val start = JSONObject()
            .put("vk_hashes", calls.joinToString(","))
            .put("connection_password", password)
            .put("custom_vk_client_id", "")
            .put("custom_vk_client_secret", "")
            .put("socks_username", credentials.username)
            .put("socks_password", credentials.password)
        if (teams && privateDir.isNotBlank()) {
            val state = File(privateDir, "wdttplus/teams")
            require(state.isDirectory || state.mkdirs()) { UiText.get(R.string.ui_wdtt_plus_ne_udalos_sozdat_katalog_vk_teams) }
            val peer = hostPort(host, port)
            val digest = { value: String ->
                java.security.MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
            }
            val id = digest("wdttplus/teams/id\u0000$peer\u0000$device\u0000$password")
                .take(16)
                .joinToString("") { "%02x".format(it.toInt() and 255) }
            val secret = digest("wdttplus/teams/key\u0000$device\u0000$password\u0000$peer")
            start.put("teams_store", File(state, "$id.enc").absolutePath)
            start.put("teams_key", java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(secret))
        }
        val o = JSONObject()
            .put("args", args)
            .put("hashes", JSONArray(calls))
            .put("masque_server_bootstrap", rtMasqueBootstrap)
            .put("start", start)
        if (accountMode) {
            o.put("turn_account", JSONObject().put("provider", "vk").put("token", token).put("device_id", device))
        }
        return o
    }

    fun buildScanConfig(profile: Profile, resolvers: List<String>): String = buildConfig(
        profile = profile,
        socksPort = 1,
        udpPort = 1,
        credentials = CarrierBridgeCredentials("scan", "scan"),
        dns = resolvers,
        systemDns = emptyList(),
        resolverPool = emptyList(),
        scanOnly = true,
    )

    private fun dnsTunnelConfig(
        profile: Profile,
        type: String,
        dns: List<String>,
        systemDns: List<String>,
        resolverPool: List<String>,
        scanOnly: Boolean = false,
        speedMode: String = "balanced",
    ): JSONObject {
        val o = NativeSchema.initialConfig(profile)
        o.put("type", type)
        require(o.optString("domain").isNotBlank()) { UiText.get(R.string.ui_dns_profil_ne_zadan_domen) }
        if (type == "soar") {
            val zone = SoarConfig.normalizeZone(o.optString("domain"))
            require(SoarConfig.isValidZone(zone)) { UiText.get(R.string.ui_soar_nevernyy_domen) }
            val pub = o.optString("pubkey").ifBlank { o.optString("server_public_key") }.trim()
            val raw = SoarConfig.publicKey(pub) ?: error(UiText.get(R.string.ui_soar_nekorrektnyy_publichnyy_klyuch))
            o.put("domain", zone)
            o.put("server_public_key", java.util.Base64.getEncoder().encodeToString(raw))
            o.put("soar", applySoarSpeed(SoarConfig.normalize(o.optJSONObject("soar")), speedMode))
        }
        val profileResolvers = buildList {
            val array = o.optJSONArray("resolvers")
            if (array != null) {
                for (i in 0 until array.length()) {
                    val value = array.optString(i).trim()
                    if (value.isNotEmpty()) add(value)
                }
            }
        }
        val inputResolvers = if (scanOnly) dns else profileResolvers + systemDns.ifEmpty { dns } + resolverPool
        val merged = if (scanOnly) {
            val exact = LinkedHashSet<String>()
            inputResolvers.forEach { raw ->
                val normalized = if (type == "soar") SoarConfig.normalizeResolver(raw) else DnsResolverPool.normalizeForScan(raw)
                if (normalized != null && (type != "slipstream" || !normalized.contains("://"))) exact.add(normalized)
            }
            exact.toList()
        } else {
            DnsResolverPool.merge(profileResolvers, systemDns.ifEmpty { dns }, type, resolverPool)
        }
        o.put("resolvers", JSONArray(merged))
        val system = if (scanOnly) emptyList() else DnsResolverPool.merge(emptyList(), systemDns.ifEmpty { dns }, type, emptyList())
        o.put("system_resolvers", JSONArray(if (scanOnly) emptyList() else system.ifEmpty { merged.take(8) }))
        if (type == "dnstt" || type == "vaydns") {
            if (o.optString("record_type").isBlank()) o.put("record_type", "txt")
            if (!o.has("clientid_size")) o.put("clientid_size", 2)
        }
        if (type == "slipstream" && !o.has("authoritative")) o.put("authoritative", false)
        if (type == "masterdns" || type == "cottendns" || type == "stormdns") {
            val enc = o.optString("encryption", "1").toIntOrNull()?.coerceIn(0, 5) ?: 1
            o.put("encryption", enc)
            val userOptions = o.optJSONObject("options")
            val generated = when (type) {
                "cottendns" -> cottenNativeOptions(o.optJSONObject("cotten") ?: JSONObject(), o.optString("domain"), speedMode)
                "stormdns" -> stormNativeOptions(speedMode)
                else -> masterNativeOptions()
            }
            if (userOptions != null) {
                for (key in userOptions.keys()) generated.put(key, userOptions.get(key))
            }
            if (scanOnly) {
                generated.put("STARTUP_MODE", "resolvers")
                generated.put("LOG_LEVEL", "INFO")
            }
            o.remove("cotten")
            o.put("options", generated)
        }
        for (key in listOf("backend.type", "backend.user", "backend.password", "backend.pk", "backend.method")) {
            val value = NativeSchema.getPath(o, key)?.toString().orEmpty()
            if (key == "backend.type" && value.isBlank() && type in setOf("dnstt", "vaydns", "slipstream")) {
                o.put("backend", (o.optJSONObject("backend") ?: JSONObject()).put("type", "socks"))
            }
        }
        return o
    }

    private fun s3BypassConfig(profile: Profile): JSONObject {
        val o = NativeSchema.initialConfig(profile)
        o.put("type", "s3bypass")
        val storage = o.optJSONObject("storage") ?: error(UiText.get(R.string.ui_s3_profil_net_storage))
        require(storage.optString("bucket").isNotBlank() && storage.optString("accessKey").isNotBlank() && storage.optString("secretKey").isNotBlank()) {
            UiText.get(R.string.ui_s3_profil_zapolnite_bucket_accesskey_secretkey)
        }
        require(storage.optString("endpoint").isNotBlank() || storage.optString("region").isNotBlank()) {
            UiText.get(R.string.ui_s3_profil_ukazhite_endpoint_ili_region)
        }
        return o
    }

    private fun aivpnConfig(profile: Profile): JSONObject {
        val o = NativeSchema.initialConfig(profile)
        val key = o.optString("key").trim()
        require(key.startsWith("aivpn://", true)) { UiText.get(R.string.ui_ai_profil_nekorrektnyy_klyuch) }
        val payload = runCatching {
            val raw = key.substring(8).trimEnd('=')
            JSONObject(String(java.util.Base64.getUrlDecoder().decode(raw), Charsets.UTF_8))
        }.getOrNull() ?: error(UiText.get(R.string.ui_ai_profil_nekorrektnyy_klyuch))
        require(payload.optString("s").isNotBlank() && payload.optString("k").isNotBlank()) { UiText.get(R.string.ui_ai_profil_nekorrektnyy_klyuch) }
        val mask = o.optString("mask", "auto").ifBlank { "auto" }
        require(mask in setOf(
            "auto", "webrtc_zoom_v3", "quic_https_v2", "webrtc_yandex_telemost_v1",
            "webrtc_vk_teams_v1", "webrtc_sberjazz_v1", "telegram_calls_v1", "whatsapp_voip_v1",
            "vk_video_v1", "sber_salute_v1", "avito_api_v1",
        )) { UiText.get(R.string.ui_ai_profil_neizvestnyy_profil_trafika) }
        val adaptive = o.optInt("adaptive_level", 0)
        require(adaptive in 0..3) { UiText.get(R.string.ui_ai_profil_nevernyy_uroven_adaptatsii) }
        val admin = java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")).use { it.localPort }
        val dnsValue = o.opt("dns")
        val dnsList = when (dnsValue) {
            is JSONArray -> (0 until dnsValue.length()).mapNotNull { dnsValue.optString(it).takeIf { v -> v.isNotBlank() } }
            is String -> dnsValue.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            else -> emptyList()
        }
        require(dnsList.size <= 4 && dnsList.all { it.matches(Regex("^(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)(\\.(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)){3}$")) }) {
            UiText.get(R.string.ui_ai_profil_dns_do_chetyreh_ipv4_adresov)
        }
        o.put("type", "aivpn")
        o.put("key", key)
        o.put("mask", mask)
        o.put("polymorphic", o.optBoolean("polymorphic", false))
        o.put("adaptive_level", adaptive)
        if (dnsList.isNotEmpty()) o.put("dns", JSONArray(dnsList)) else o.remove("dns")
        o.put("admin", "127.0.0.1:$admin")
        return o
    }

    private fun sstpConfig(profile: Profile): JSONObject {
        val o = NativeSchema.initialConfig(profile)
        o.put("type", "sstp")
        val server = o.optString("server").trim()
        val port = o.optInt("server_port", 443)
        require(server.isNotBlank() && port in 1..65535) { UiText.get(R.string.ui_sstp_nevernyy_server) }
        require(o.optString("username").isNotBlank() && o.optString("password").isNotBlank()) { UiText.get(R.string.ui_sstp_nuzhny_login_i_parol) }
        o.put("server", server)
        o.put("server_port", port)
        if (!o.has("allow_insecure")) o.put("allow_insecure", false)
        if (!o.has("use_server_dns")) o.put("use_server_dns", false)
        return o
    }

    private fun joreyConfig(profile: Profile, socksPort: Int, udpPort: Int): JSONObject {
        val wrapper = saved(profile) ?: error(UiText.get(R.string.ui_jorey_importiruyte_ssylku_jorey))
        val config = wrapper.optJSONObject("config")
            ?: runCatching { JSONObject(wrapper.optString("config")) }.getOrNull()
            ?: error(UiText.get(R.string.ui_jorey_net_konfiguratsii))
        val canonical = JSONObject(config.toString())
        val wss = canonical.optString("wss").trim()
        val https = canonical.optString("https").trim()
        val tlsName = canonical.optString("tlsName").trim()
        val seed = canonical.optString("seed").trim()
        val caPem = canonical.optString("caPem").trim()
        val psk = canonical.optString("psk").trim()
        require(wss.isNotBlank() && https.isNotBlank()) { UiText.get(R.string.ui_jorey_ne_zadany_adresa_wss_i_https) }
        require(tlsName.isNotBlank()) { UiText.get(R.string.ui_jorey_ne_zadano_imya_tls) }
        require(seed.isNotBlank()) { UiText.get(R.string.ui_jorey_ne_zadan_sid) }
        require(caPem.contains("BEGIN CERTIFICATE")) { UiText.get(R.string.ui_jorey_nevernyy_sertifikat_ca) }
        require(psk.matches(Regex("[0-9a-fA-F]{64}"))) { UiText.get(R.string.ui_jorey_psk_dolzhen_byt_64_hex_simvola) }
        canonical.put("version", canonical.optInt("version", 1))
        canonical.put("wss", wss)
        canonical.put("https", https)
        canonical.put("tlsName", tlsName)
        canonical.put("seed", seed)
        canonical.put("caPem", caPem)
        canonical.put("psk", psk)
        if (canonical.optString("clientId").isBlank()) canonical.remove("clientId")
        val link = "jorey://" + java.util.Base64.getUrlEncoder().withoutPadding()
            .encodeToString(canonical.toString().toByteArray(Charsets.UTF_8))
        return JSONObject()
            .put("type", "jorey")
            .put("link", link)
            .put("socks_port", socksPort)
            .put("udp_port", udpPort)
    }

    private fun jsonText(cfg: JSONObject, key: String): String {
        val raw = cfg.opt(key) ?: return ""
        return when (raw) {
            is JSONObject, is JSONArray -> raw.toString()
            JSONObject.NULL -> ""
            else -> raw.toString()
        }
    }

    private fun cfgValue(cfg: JSONObject, key: String): Any? = cfg.opt(key)

    private fun listText(cfg: JSONObject, key: String): String {
        val raw = cfg.opt(key) ?: return ""
        return when (raw) {
            is JSONArray -> (0 until raw.length()).joinToString("\n") { raw.optString(it) }
            JSONObject.NULL -> ""
            else -> raw.toString()
        }
    }

    private fun variantInt(obj: JSONObject, key: String, fallback: Int): Int {
        if (!obj.has(key)) return fallback
        val raw = obj.opt(key)
        return when (raw) {
            is Number -> raw.toInt()
            is String -> raw.trim().toIntOrNull() ?: fallback
            else -> fallback
        }
    }

    private fun looseBool(obj: JSONObject, key: String): Boolean {
        val raw = obj.opt(key) ?: return false
        return when (raw) {
            is Boolean -> raw
            is Number -> raw.toInt() != 0
            is String -> raw.trim().lowercase() in setOf("true", "1", "yes", "on")
            else -> false
        }
    }

    private fun pickOption(obj: JSONObject, key: String, allowed: List<String>, fallback: String): String {
        val value = obj.optString(key).trim().lowercase()
        return if (value in allowed) value else fallback
    }

    private fun masterNativeOptions(): JSONObject {
        val o = JSONObject()
        o.put("MIN_UPLOAD_MTU", 40)
        o.put("MIN_DOWNLOAD_MTU", 300)
        o.put("MAX_UPLOAD_MTU", 140)
        o.put("MAX_DOWNLOAD_MTU", 3000)
        o.put("MTU_TEST_RETRIES", 3)
        o.put("MTU_TEST_TIMEOUT", 2.5)
        o.put("MTU_TEST_PARALLELISM", 100)
        return o
    }

    private fun normalizeSpeedMode(raw: String): String = when (raw.trim().lowercase()) {
        "fast", "turbo" -> raw.trim().lowercase()
        else -> "balanced"
    }

    private fun applySoarSpeed(soar: JSONObject, speedMode: String): JSONObject {
        val speed = normalizeSpeedMode(speedMode)
        if (speed == "balanced") return soar
        val turbo = speed == "turbo"
        soar.put("maxInflight", maxOf(soar.optInt("maxInflight", 128), if (turbo) 1024 else 256).coerceIn(8, 1024))
        soar.put("maxPathWindow", maxOf(soar.optInt("maxPathWindow", 32), if (turbo) 128 else 64).coerceIn(2, 128))
        soar.put("maxStreams", maxOf(soar.optInt("maxStreams", 128), if (turbo) 256 else 192).coerceIn(8, 256))
        soar.put("streamWindowKiB", maxOf(soar.optInt("streamWindowKiB", 256), if (turbo) 1024 else 512).coerceIn(64, 1024))
        soar.put("sendBufferKiB", maxOf(soar.optInt("sendBufferKiB", 64), if (turbo) 1024 else 256).coerceIn(32, 1024))
        soar.put("holdMs", minOf(soar.optInt("holdMs", 500), if (turbo) 100 else 150).coerceIn(100, 1500))
        soar.put("sessionIdleSeconds", maxOf(soar.optInt("sessionIdleSeconds", 90), 110).coerceIn(15, 110))
        soar.put("maxAnswer", 1232)
        return soar
    }

    private fun applyStormSpeed(o: JSONObject, speedMode: String) {
        val speed = normalizeSpeedMode(speedMode)
        if (speed == "balanced") return
        val turbo = speed == "turbo"
        o.put("UPLOAD_PACKET_DUPLICATION_COUNT", if (turbo) 4 else 2)
        o.put("DOWNLOAD_PACKET_DUPLICATION_COUNT", if (turbo) 4 else 3)
        o.put("UPLOAD_SETUP_PACKET_DUPLICATION_COUNT", if (turbo) 4 else 3)
        o.put("DOWNLOAD_SETUP_PACKET_DUPLICATION_COUNT", if (turbo) 4 else 3)
        o.put("RX_TX_WORKERS", if (turbo) 16 else 8)
        o.put("TUNNEL_PROCESS_WORKERS", if (turbo) 8 else 4)
        o.put("TUNNEL_READER_WORKERS", if (turbo) 4 else 2)
        o.put("TUNNEL_WRITER_WORKERS", if (turbo) 4 else 2)
        o.put("TX_CHANNEL_SIZE", if (turbo) 65536 else 16384)
        o.put("RX_CHANNEL_SIZE", if (turbo) 65536 else 16384)
        o.put("RESOLVER_UDP_CONNECTION_POOL_SIZE", if (turbo) 1024 else 512)
        o.put("STREAM_QUEUE_INITIAL_CAPACITY", if (turbo) 2048 else 1024)
        o.put("ORPHAN_QUEUE_INITIAL_CAPACITY", if (turbo) 512 else 256)
        o.put("DNS_RESPONSE_FRAGMENT_STORE_CAPACITY", if (turbo) 4096 else 2048)
        o.put("MAX_ACTIVE_STREAMS", if (turbo) 8192 else 4096)
        o.put("MAX_PACKETS_PER_BATCH", if (turbo) 24 else 16)
        o.put("ARQ_WINDOW_SIZE", if (turbo) 4096 else 2048)
        o.put("MAX_UPLOAD_MTU", if (turbo) 200 else 180)
        o.put("MAX_DOWNLOAD_MTU", 4000)
        o.put("COMPRESSION_MIN_SIZE", 128)
    }

    private fun stormNativeOptions(speedMode: String = "balanced"): JSONObject = JSONObject()
        .put("STARTUP_MODE", "resolvers")
        .put("MIN_UPLOAD_MTU", 40)
        .put("MIN_DOWNLOAD_MTU", 300)
        .put("MAX_UPLOAD_MTU", 140)
        .put("MAX_DOWNLOAD_MTU", 3000)
        .put("MTU_TEST_RETRIES_RESOLVERS", 3)
        .put("MTU_TEST_TIMEOUT_RESOLVERS", 2.5)
        .put("MTU_TEST_PARALLELISM_RESOLVERS", 100)
        .put("MTU_TEST_RETRIES_LOGS", 5)
        .put("MTU_TEST_TIMEOUT_LOGS", 2.5)
        .put("MTU_TEST_PARALLELISM_LOGS", 32)
        .put("RESOLVER_RATE_LIMIT_ENABLED", true)
        .put("DNS_RANDOMIZE_QUERY_ID", true)
        .put("DNS_QNAME_CASE_RANDOMIZATION", false)
        .put("RESOLVER_IGNORE_INJECTED_NXDOMAIN", true)
        .put("RESOLVER_UDP_CONNECTION_POOL_SIZE", 64)
        .put("STREAM_QUEUE_INITIAL_CAPACITY", 128)
        .put("ORPHAN_QUEUE_INITIAL_CAPACITY", 32)
        .put("DNS_RESPONSE_FRAGMENT_STORE_CAPACITY", 256)
        .put("SOCKS_UDP_ASSOCIATE_READ_TIMEOUT_SECONDS", 30.0)
        .also { applyStormSpeed(it, speedMode) }

    private fun cottenNativeOptions(cotten: JSONObject, domain: String, speedMode: String = "balanced"): JSONObject {
        val o = JSONObject()
        o.put("TERMINAL_UI", "plain")
        o.put("STARTUP_MODE", "resolvers")
        o.put("MIN_UPLOAD_MTU", 40)
        o.put("MIN_DOWNLOAD_MTU", 300)
        o.put("MAX_UPLOAD_MTU", 140)
        o.put("MAX_DOWNLOAD_MTU", 3000)
        o.put("MTU_TEST_RETRIES_RESOLVERS", 3)
        o.put("MTU_TEST_TIMEOUT_RESOLVERS", 2.5)
        o.put("MTU_TEST_PARALLELISM_RESOLVERS", 100)
        o.put("MTU_TEST_RETRIES_LOGS", 5)
        o.put("MTU_TEST_TIMEOUT_LOGS", 2.5)
        o.put("MTU_TEST_PARALLELISM_LOGS", 32)
        o.put("RESOLVER_RATE_LIMIT_ENABLED", true)
        o.put("DNS_RANDOMIZE_QUERY_ID", true)
        o.put("DNS_QNAME_CASE_RANDOMIZATION", false)
        o.put("RESOLVER_IGNORE_INJECTED_NXDOMAIN", true)
        o.put("RESOLVER_UDP_CONNECTION_POOL_SIZE", 64)
        o.put("STREAM_QUEUE_INITIAL_CAPACITY", 128)
        o.put("ORPHAN_QUEUE_INITIAL_CAPACITY", 32)
        o.put("DNS_RESPONSE_FRAGMENT_STORE_CAPACITY", 256)
        o.put("SOCKS_UDP_ASSOCIATE_READ_TIMEOUT_SECONDS", 30.0)
        val presets = listOf("default", "speed", "survival", "tcp-survival", "master-storm")
        val preset = pickOption(cotten, "configPreset", presets, "default")
        val legacy = preset == "master-storm"
        val survival = preset == "survival"
        val transportMode = pickOption(
            cotten, "transportMode",
            listOf("auto", "udp", "tcp", "dot", "doh", "doh3", "doq"), "preset",
        )
        val deliveryMode = pickOption(
            cotten, "deliveryMode",
            listOf("txt", "txt-cname", "txt-https", "txt-aaaa", "all"), "preset",
        )
        val qnameMode = pickOption(cotten, "qnameMode", listOf("off", "moderate", "aggressive"), "preset")
        val ipMode = pickOption(cotten, "ipMode", listOf("auto", "dual", "ipv4", "ipv6", "preset"), "preset")
        val max = !legacy && cotten.optString("tunnelMode").trim().lowercase() == "cottenmax"
        o.put("CONFIG_PRESET", if (legacy) "default" else preset)
        o.put("LEGACY_SESSION_ID", legacy)
        if (!legacy) o.put("TUNNEL_MODE", if (max) "cottenmax" else "legacy")
        o.put("RESOLVER_IP_MODE", if (legacy || ipMode == "preset") "auto" else ipMode)
        val rate = cotten.optString("queryRateLimit").trim().toIntOrNull()?.takeIf { it in 1..10 } ?: 0
        val scope = pickOption(cotten, "queryRateScope", listOf("total", "resolver", "domain"), "total")
        o.put("QUERY_RATE_LIMIT_PER_SECOND", if (scope == "total") rate else 0)
        o.put("QUERY_RATE_LIMIT_PER_RESOLVER_PER_SECOND", if (scope == "resolver") rate else 0)
        o.put("QUERY_RATE_LIMIT_PER_DOMAIN_PER_SECOND", if (scope == "domain") rate else 0)
        o.put("QUERY_TIMING_JITTER", when (cotten.optString("timingMask").trim()) {
            "light" -> 0.3
            "strong" -> 0.6
            else -> 0.0
        })
        val transport = when {
            legacy -> "udp"
            transportMode != "preset" -> transportMode
            preset == "tcp-survival" -> "tcp"
            else -> "auto"
        }
        o.put("RESOLVER_TRANSPORT", transport)
        if (transport in listOf("dot", "doh", "doh3", "doq")) {
            cotten.optString("resolverTlsServerName").trim().takeIf { it.isNotBlank() }?.let {
                o.put("RESOLVER_TLS_SERVER_NAME", it)
            }
            cotten.optString("resolverTlsPin").trim().takeIf { it.isNotBlank() }?.let {
                o.put("RESOLVER_TLS_PIN", it)
            }
            fun port(key: String, fallback: Int): Int =
                variantInt(cotten, key, 0).takeIf { it in 1..65535 } ?: fallback
            when (transport) {
                "doq" -> o.put("RESOLVER_DOQ_PORT", port("resolverDoTPort", 853))
                "dot" -> o.put("RESOLVER_DOT_PORT", port("resolverDoTPort", 853))
                else -> {
                    o.put("RESOLVER_DOH_PORT", port("resolverDoHPort", 443))
                    o.put("RESOLVER_DOH_PATH", cotten.optString("resolverDoHPath").trim().ifEmpty { "/dns-query" })
                }
            }
        }
        val queryTypes = when {
            legacy -> listOf("TXT")
            deliveryMode == "txt-cname" -> listOf("TXT", "CNAME")
            deliveryMode == "txt-https" -> listOf("TXT", "HTTPS")
            deliveryMode == "txt-aaaa" -> listOf("TXT", "AAAA")
            deliveryMode == "all" -> listOf("TXT", "CNAME", "NULL", "HTTPS", "AAAA")
            deliveryMode != "preset" -> listOf("TXT")
            preset == "speed" || preset == "tcp-survival" -> listOf("TXT", "HTTPS")
            survival -> listOf("TXT", "CNAME", "HTTPS", "A")
            else -> listOf("TXT")
        }
        o.put("QUERY_TYPES", JSONArray(queryTypes))
        val labels = when {
            legacy || qnameMode == "off" -> 63
            qnameMode == "moderate" -> 42
            qnameMode == "aggressive" -> 32
            survival -> 42
            else -> 63
        }
        o.put("QNAME_LABEL_LENGTH", labels)
        o.put("FAST_CONNECT", true)
        o.put("MTU_BACKGROUND_PARALLELISM", variantInt(cotten, "backgroundScanParallelism", 1).coerceIn(1, 100))
        o.put("ADAPTIVE_DUPLICATION", !legacy)
        o.put("DUPLICATION_PREFER_DISTINCT_DOMAINS", !legacy)
        o.put("DNS_EDNS_COOKIE", !legacy)
        o.put("MTU_ADAPTIVE_GROUPING", !legacy)
        o.put("MTU_PROBE_SAMPLES", if (survival) 5 else 1)
        o.put("MTU_MAX_LOSS", if (survival) 0.5 else 0.0)
        if (!legacy) {
            o.put("ADAPTIVE_DUPLICATION_TARGET_DELIVERY", if (survival) 0.97 else 0.95)
            o.put("EDNS_UDP_SIZE", if (survival) 1232 else 4096)
            o.put("MTU_GROUP_GAP_RATIO", 0.25)
        }
        val m = cotten.optJSONObject("cottenMaxOptions") ?: JSONObject()
        if (!legacy && transport in listOf("dot", "doh", "doh3", "doq") && variantInt(m, "dnsPaddingBlockSize", 0) > 0) {
            o.put("DNS_PADDING_BLOCK_SIZE", variantInt(m, "dnsPaddingBlockSize", 0).coerceIn(16, 4096))
        }
        if (!legacy && transport == "doh3" && looseBool(m, "doh3FallbackToDoh")) {
            o.put("RESOLVER_HTTP3_FALLBACK", true)
        }
        if (max) {
            fun maxNum(key: String, fallback: Int): Int = if (m.has(key)) variantInt(m, key, fallback) else fallback
            val primary = domain.split(',').map { it.trim().trimEnd('.').lowercase() }.filter { it.isNotEmpty() }.distinct()
            val standby = m.optString("standbyDomains").split(',', '\n', ' ')
                .map { it.trim().trimEnd('.').lowercase() }
                .filter { it.isNotEmpty() && it !in primary }.distinct().take((8 - primary.size).coerceAtLeast(0))
            if (standby.isNotEmpty()) o.put("STANDBY_DOMAINS", JSONArray(standby))
            o.put(
                "COTTENMAX_TRAFFIC_PROFILE",
                if (m.optString("trafficProfile").trim().equals("low", ignoreCase = true)) "low" else "full",
            )
            o.put("COTTENMAX_LOW_REDUCTION_PERCENT", maxNum("lowReductionPercent", 35).coerceIn(10, 90))
            o.put("COTTENMAX_FAILOVER_AFTER_MILLISECONDS", maxNum("failoverAfterMs", 3000).coerceIn(100, 60000))
            val hello = (primary + standby).maxOfOrNull {
                "cottenmax-v1.$it".length + 1 + 55 + 54 / labels + (if (looseBool(m, "labelCountJitter")) 3 else 0)
            } ?: 101
            val safe = maxOf(maxNum("safeQName", 101).coerceIn(64, 253), hello).coerceAtMost(253)
            o.put("COTTENMAX_SAFE_QNAME", safe)
            o.put("COTTENMAX_MAX_QNAME", maxOf(maxNum("maxQName", 253).coerceIn(64, 253), safe))
            o.put("COTTENMAX_MAX_ANSWER", maxNum("maxAnswer", 1232).coerceIn(512, 1232))
            o.put("COTTENMAX_MAX_PATH_WINDOW", maxNum("maxPathWindow", 256).coerceIn(1, 1024))
            o.put("COTTENMAX_MAX_INFLIGHT", maxNum("maxInflight", 256).coerceIn(1, 4096))
            o.put("COTTENMAX_FEC_DOWNLOAD_ENABLED", looseBool(m, "fecDownloadEnabled"))
            o.put("COTTENMAX_FEC_DATA_SHARDS", maxNum("fecDataShards", 4).coerceIn(2, 16))
            o.put("COTTENMAX_FEC_PARITY_SHARDS", maxNum("fecParityShards", 1).coerceIn(1, 4))
            o.put("COTTENMAX_SESSION_IDLE_MILLISECONDS", maxNum("sessionIdleMs", 90000).coerceIn(1000, 90000))
            o.put("COTTENMAX_HOLD_MILLISECONDS", maxNum("holdMs", 500).coerceIn(0, 1500))
            o.put("QNAME_LABEL_COUNT_JITTER", looseBool(m, "labelCountJitter"))
            if (looseBool(m, "qnameLossGuard")) o.put("COTTENMAX_QNAME_LOSS_GUARD", true)
            o.put("RESOLVER_DISCOVERY_ENABLED", looseBool(m, "discoveryEnabled"))
            if (looseBool(m, "discoveryEnabled")) {
                o.put("RESOLVER_DISCOVERY_COUNTRY", m.optString("discoveryCountry").trim().lowercase().takeIf { it.matches(Regex("[a-z]{2}")) }.orEmpty())
                o.put("RESOLVER_DISCOVERY_SAMPLE_RANGES", maxNum("discoverySampleRanges", 0).coerceIn(0, 4096))
                o.put("RESOLVER_DISCOVERY_WANT", maxNum("discoveryWant", 16).coerceIn(1, 4096))
                o.put("RESOLVER_DISCOVERY_CONCURRENCY", maxNum("discoveryConcurrency", 16).coerceIn(1, 64))
                o.put("RESOLVER_DISCOVERY_PACE_MILLISECONDS", maxNum("discoveryPaceMs", 20).coerceIn(1, 60000))
                val candidates = m.optString("discoveryCandidates").split(',', '\n', ' ')
                    .map { it.trim() }.filter { it.isNotEmpty() }
                if (candidates.isNotEmpty()) o.put("RESOLVER_DISCOVERY_CANDIDATES", JSONArray(candidates))
                if (looseBool(m, "discoveryCacheEnabled")) {
                    o.put("RESOLVER_DISCOVERY_CACHE_FILE", "cottendns-discovery-cache.json")
                    o.put("RESOLVER_DISCOVERY_NETWORK_ID", m.optString("discoveryNetworkId").take(256).ifBlank { "framecraft" })
                }
            }
        }
        applyCottenSpeed(o, m, max, legacy, speedMode)
        return o
    }

    private fun applyCottenSpeed(o: JSONObject, m: JSONObject, max: Boolean, legacy: Boolean, speedMode: String) {
        val speed = normalizeSpeedMode(speedMode)
        if (speed == "balanced") return
        val turbo = speed == "turbo"
        if (!legacy) {
            o.put("CONFIG_PRESET", "speed")
            o.put("TUNNEL_MODE", "cottenmax")
            o.put("RESOLVER_TRANSPORT", "auto")
            o.put("QUERY_TYPES", JSONArray(listOf("TXT", "HTTPS")))
            o.put("QNAME_LABEL_LENGTH", 63)
            o.put("ADAPTIVE_DUPLICATION", true)
            o.put("ADAPTIVE_DUPLICATION_TARGET_DELIVERY", 0.95)
            o.put("DNS_EDNS_COOKIE", true)
            o.put("EDNS_UDP_SIZE", 4096)
            o.put("MTU_PROBE_SAMPLES", maxOf(o.optInt("MTU_PROBE_SAMPLES", 1), 4))
            o.put("MTU_MAX_LOSS", maxOf(o.optDouble("MTU_MAX_LOSS", 0.0), 0.25))
            o.put("MAX_UPLOAD_MTU", maxOf(o.optInt("MAX_UPLOAD_MTU", 140), if (turbo) 200 else 180))
            o.put("MAX_DOWNLOAD_MTU", maxOf(o.optInt("MAX_DOWNLOAD_MTU", 3000), 4000))
            o.put("DNS_RESPONSE_FRAGMENT_STORE_CAPACITY", if (turbo) 4096 else 2048)
            o.put("RESOLVER_UDP_CONNECTION_POOL_SIZE", if (turbo) 1024 else 512)
            o.put("STREAM_QUEUE_INITIAL_CAPACITY", if (turbo) 2048 else 1024)
            o.put("ORPHAN_QUEUE_INITIAL_CAPACITY", if (turbo) 512 else 256)
            o.put("MAX_PACKETS_PER_BATCH", if (turbo) 24 else 16)
            o.put("ARQ_WINDOW_SIZE", if (turbo) 4096 else 2048)
            o.put("ARQ_INITIAL_RTO_SECONDS", 0.45)
            o.put("ARQ_MAX_RTO_SECONDS", 2.5)
            o.put("RX_TX_WORKERS", if (turbo) 16 else 8)
            o.put("TUNNEL_PROCESS_WORKERS", if (turbo) 16 else 8)
            o.put("TX_CHANNEL_SIZE", if (turbo) 65536 else 32768)
            o.put("RX_CHANNEL_SIZE", if (turbo) 65536 else 32768)
            o.put("COTTENMAX_TRAFFIC_PROFILE", "full")
            o.put("COTTENMAX_MAX_ANSWER", 1232)
            o.put("COTTENMAX_MAX_PATH_WINDOW", maxOf(o.optInt("COTTENMAX_MAX_PATH_WINDOW", 256), if (turbo) 512 else 256))
            o.put("COTTENMAX_MAX_INFLIGHT", maxOf(o.optInt("COTTENMAX_MAX_INFLIGHT", 256), if (turbo) 1024 else 512))
            o.put("COTTENMAX_HOLD_MILLISECONDS", minOf(o.optInt("COTTENMAX_HOLD_MILLISECONDS", 500), if (turbo) 100 else 150))
            o.put("COTTENMAX_SESSION_IDLE_MILLISECONDS", 90000)
            o.put("COTTENMAX_MAX_QNAME", maxOf(o.optInt("COTTENMAX_MAX_QNAME", 253), 253))
            o.put("QNAME_LABEL_COUNT_JITTER", true)
            o.put("COTTENMAX_QNAME_LOSS_GUARD", true)
            if (turbo) {
                o.put("COTTENMAX_FEC_DOWNLOAD_ENABLED", true)
                o.put("COTTENMAX_FEC_DATA_SHARDS", maxOf(o.optInt("COTTENMAX_FEC_DATA_SHARDS", 4), 10).coerceIn(2, 16))
                o.put("COTTENMAX_FEC_PARITY_SHARDS", maxOf(o.optInt("COTTENMAX_FEC_PARITY_SHARDS", 1), 2).coerceIn(1, 4))
            }
        } else {
            o.put("MAX_PACKETS_PER_BATCH", if (turbo) 24 else 16)
            o.put("STREAM_QUEUE_INITIAL_CAPACITY", if (turbo) 2048 else 1024)
            o.put("RX_TX_WORKERS", if (turbo) 16 else 8)
        }
        if (max) {
            val userMax = m.optString("trafficProfile", "").lowercase()
            if (userMax.isBlank()) o.put("COTTENMAX_TRAFFIC_PROFILE", "full")
        }
    }

    private fun normalizeWorkers(requested: Int, max: Int): Int {
        val maximum = (max / 9 * 9).takeIf { it >= 9 } ?: 9
        val rounded = ((requested.coerceIn(9, maximum.coerceAtMost(162)) + 4) / 9) * 9
        return rounded.coerceIn(9, maximum)
    }

    private fun hostPort(host: String, port: Int): String =
        if (host.contains(':') && !host.startsWith('[')) "[$host]:$port" else "$host:$port"

    private fun deviceInfoJson(): String = runCatching {
        val locale = java.util.Locale.getDefault()
        val manufacturer = android.os.Build.MANUFACTURER.orEmpty()
        val model = android.os.Build.MODEL.orEmpty()
        val name = listOf(manufacturer, model).filter { it.isNotBlank() }.joinToString(" ").ifBlank { "Android device" }
        JSONObject()
            .put("name", name)
            .put("manufacturer", manufacturer)
            .put("brand", android.os.Build.BRAND.orEmpty())
            .put("model", model)
            .put("android_version", android.os.Build.VERSION.RELEASE.orEmpty())
            .put("sdk", android.os.Build.VERSION.SDK_INT)
            .put("abi", android.os.Build.SUPPORTED_ABIS?.firstOrNull().orEmpty())
            .put("app_version", "FrameCraft")
            .put("locale", locale.toLanguageTag())
            .put("country", locale.country.orEmpty())
            .put("time_zone", java.util.TimeZone.getDefault().id)
            .toString()
    }.getOrDefault("{}")

    private fun normalizeCsqttWorkers(requested: Int): Int {
        val n = requested.coerceIn(5, 100)
        return if (n <= 5) 5 else ((n / 10) * 10).coerceAtLeast(5)
    }

    fun redact(line: String): String = line
        .replace(Regex("(access_token|vk_token|vk_access_token|max_token|password|pass|credential|secret|token|hashes|teams_key|socks_pass)=([^&\\s]+)", RegexOption.IGNORE_CASE), "$1=<…>")
        .replace(Regex("(Bearer\\s+)[A-Za-z0-9._-]+"), "$1<…>")

    fun isNoisyLog(line: String): Boolean {
        val l = line.lowercase()
        if (l.contains("error") || l.contains("fatal") || l.contains("fail") || l.contains("panic") || l.contains(UiText.get(R.string.ui_oshib))) return false
        return l.contains(UiText.get(R.string.ui_debag)) || l.contains("[debug]") || l.contains("[raw-diag") ||
            l.contains(UiText.get(R.string.ui_statistika_54ebee)) || l.contains("throttling:") || l.contains("waiting...")
    }
}
