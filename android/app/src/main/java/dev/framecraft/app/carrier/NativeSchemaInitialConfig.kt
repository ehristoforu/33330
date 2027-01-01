package dev.framecraft.app.carrier
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import dev.framecraft.app.data.Profile
import org.json.JSONArray
import org.json.JSONObject

internal fun initialConfigOf(profile: Profile): JSONObject {
    val cfg = NativeSchema.parse(profile.carrierConfig)
    val protocol = NativeSchema.protocolKey(profile)
    if (cfg.optString("type").isBlank()) cfg.put("type", protocol)
    if (cfg.optString("name").isBlank() && profile.name.isNotBlank()) cfg.put("name", profile.name)
    if (!cfg.has("prefer_teams")) {
        val teams = when (protocol) {
            "mrtt" -> cfg.optString("provider", profile.provider).lowercase() in setOf("teams", "vk-teams") ||
                profile.provider.lowercase() in setOf("vk-teams", "teams")
            "freeturn" -> profile.preferTeams
            else -> profile.preferTeams
        }
        if (teams) cfg.put("prefer_teams", true)
    }
    when (protocol) {
        "qwdtt", "csqtt", "wdttplus", "mrtt", "freeturn" -> {
            fillText(cfg, "server", profile.server.host)
            fillText(cfg, "server_port", profile.server.port.toString())
            fillText(cfg, "password", profile.server.password)
            if (!cfg.has("workers")) cfg.put("workers", profile.workers)
        }
    }
    when (protocol) {
        "qwdtt", "wdtt", "wdttplus" -> {
            fillText(cfg, "mode", if (protocol == "qwdtt") "wg" else profile.mode)
            fillText(cfg, "raw_port", profile.server.rawPort.toString())
            if (!cfg.has("direct_port")) cfg.put("direct_port", 56002)
            fillHashes(cfg, profile.invite)
            if (!cfg.has("hash_source")) cfg.put("hash_source", "manual")
            if (!cfg.has("obfs")) cfg.put("obfs", if (profile.obfs == "rtp-srtp") "video" else "audio")
            if (!cfg.has("turn_transport") && cfg.has("turn_tcp")) {
                cfg.put("turn_transport", if (cfg.optBoolean("turn_tcp", true)) "tcp" else "udp")
            }
            if (!cfg.has("turn_transport")) cfg.put("turn_transport", "tcp")
            if (!cfg.has("vk_access_token") && profile.vkAccessToken.isNotBlank()) cfg.put("vk_access_token", profile.vkAccessToken)
            if (!cfg.has("prefer_teams") && cfg.optString("vk_auth") == "teams") cfg.put("prefer_teams", true)
        }
        "csqtt" -> {
            fillHashes(cfg, profile.invite)
            if (!cfg.has("vk_access_token") && profile.vkAccessToken.isNotBlank()) cfg.put("vk_access_token", profile.vkAccessToken)
            val token = cfg.optString("vk_access_token")
            if (!cfg.has("hash_source")) cfg.put("hash_source", if (token.isNotBlank()) "auto_js" else "manual")
            if (!cfg.has("vk_anon_path")) cfg.put("vk_anon_path", if (token.isNotBlank()) "auto_js" else "vkcalls")
            if (!cfg.has("csqtt_version")) cfg.put("csqtt_version", "2.5.0")
            if (!cfg.has("turn_transport")) {
                cfg.put("turn_transport", if (cfg.optBoolean("turn_tcp", false)) "tcp_tls" else "udp")
            }
            if (!cfg.has("srtp_mode")) cfg.put("srtp_mode", cfg.optString("native_srtp").ifBlank { "auto" })
            if (!cfg.has("obfs")) cfg.put("obfs", "unified")
            if (!cfg.has("fingerprint")) cfg.put("fingerprint", "firefox")
            if (!cfg.has("client_ids")) cfg.put("client_ids", "8202606,6287487")
        }
        "mrtt" -> {
            if (!cfg.has("provider")) {
                val mapped = when (profile.provider.lowercase()) {
                    "max" -> "max"
                    "vk-teams", "teams" -> "teams"
                    else -> cfg.optString("provider", "vk")
                }
                cfg.put("provider", mapped)
            }
            if (!cfg.has("turn_transport")) cfg.put("turn_transport", "udp")
            if (!cfg.has("srtp_mode")) cfg.put("srtp_mode", cfg.optString("native_srtp").ifBlank { "auto" })
            if (!cfg.has("use_server")) cfg.put("use_server", true)
            if (!cfg.has("client_port")) cfg.put("client_port", 9000)
            if (!cfg.has("prefer_teams") && cfg.optString("provider") == "teams") cfg.put("prefer_teams", true)
        }
        "freeturn" -> {
            if (!cfg.has("provider")) {
                cfg.put("provider", if (profile.provider == "manual" || profile.carrier == "direct") "direct" else "vk")
            }
            fillText(cfg, "links", profile.invite)
            if (!cfg.has("threads")) cfg.put("threads", 12)
            if (!cfg.has("streams_per_cred")) cfg.put("streams_per_cred", 12)
            if (!cfg.has("relay_transport")) cfg.put("relay_transport", "tcp")
            if (!cfg.has("tunnel_mode")) cfg.put("tunnel_mode", "udp")
            if (!cfg.has("obf_profile")) cfg.put("obf_profile", "none")
            if (!cfg.has("dns_mode")) cfg.put("dns_mode", "auto")
            if (!cfg.has("vk_access_token") && profile.vkAccessToken.isNotBlank()) cfg.put("vk_access_token", profile.vkAccessToken)
            if (cfg.optString("tunnel_mode") == "tcp") {
                cfg.put("tunnel_mode", "tcp")
            }
            if (cfg.has("provider") && cfg.optString("provider") == "direct") cfg.put("prefer_teams", false)
        }
        "openflux" -> {
            val transports = cfg.optJSONArray("transports")
            if (transports != null) {
                for (i in 0 until transports.length()) {
                    val item = transports.optJSONObject(i) ?: continue
                    val type = item.optString("type")
                    if (type !in openFluxKinds) continue
                    val value = if (type == "direct") item.optString("dial") else item.optString("url")
                    cfg.put("transport_$type", value)
                }
            }
            if (!cfg.has("negotiate")) cfg.put("negotiate", false)
        }
        "openfluxkey" -> {
            if (!cfg.has("transport")) cfg.put("transport", "yandex")
        }
        "olcrtc" -> {
            if (!cfg.has("provider")) cfg.put("provider", profile.provider.ifBlank { "jitsi" })
            if (!cfg.has("transport")) cfg.put("transport", "datachannel")
            fillText(cfg, "room", profile.room.url.ifBlank { profile.jitsiRoom })
            fillText(cfg, "key", profile.server.password)
            if (!cfg.has("dns")) cfg.put("dns", "8.8.8.8:53")
            val options = cfg.optJSONObject("options")
            if (cfg.optString("transport") == "datachannel" && options != null) {
                for (key in listOf("vp8-fps", "vp8-batch", "fps", "batch", "frag", "ack-ms",
                    "video-codec", "video-w", "video-h", "video-fps", "video-qr-size", "video-qr-recovery",
                    "video-tile-module", "video-tile-rs")) {
                    if (options.has(key) && cfg.optString("transport") != "videochannel") {
                        val keep = when (key) {
                            "vp8-fps", "vp8-batch" -> cfg.optString("transport") == "vp8channel"
                            "fps", "batch", "frag", "ack-ms" -> cfg.optString("transport") == "seichannel"
                            else -> false
                        }
                        if (!keep) options.remove(key)
                    }
                }
            }
            if (!cfg.has("device_id") && profile.id.isNotBlank()) cfg.put("device_id", profile.id)
        }
        "dnstt", "vaydns", "slipstream", "soar", "masterdns", "stormdns", "cottendns" -> {
            fillText(cfg, "domain", profile.server.host)
            if (protocol == "soar" && !cfg.has("pubkey") && cfg.has("server_public_key")) {
                cfg.put("pubkey", cfg.optString("server_public_key"))
            }
            if (!cfg.has("pubkey") && profile.server.password.isNotBlank() && protocol in setOf("dnstt", "vaydns", "soar")) {
                cfg.put("pubkey", profile.server.password)
            }
            if (!cfg.has("mkey") && profile.server.password.isNotBlank() && protocol in setOf("masterdns", "cottendns", "stormdns")) {
                cfg.put("mkey", profile.server.password)
            }
            if (!cfg.has("backend") && protocol in setOf("dnstt", "vaydns", "slipstream")) {
                cfg.put("backend", JSONObject().put("type", "socks"))
            }
            if (cfg.optJSONObject("backend") != null) {
                val backend = cfg.optJSONObject("backend")!!
                if (!backend.has("type")) backend.put("type", "socks")
            }
            when (protocol) {
                "vaydns" -> {
                    defaults(cfg, "record_type", "txt")
                    defaults(cfg, "dnstt_compat", false)
                    defaults(cfg, "clientid_size", 2)
                    defaults(cfg, "idle_timeout", "")
                    defaults(cfg, "keepalive", "")
                }
                "slipstream" -> {
                    defaults(cfg, "cert", "")
                    defaults(cfg, "authoritative", false)
                    defaults(cfg, "congestion_control", "bbr")
                    defaults(cfg, "keep_alive_interval", 400)
                }
                "masterdns", "cottendns", "stormdns" -> {
                    defaults(cfg, "encryption", 1)
                    if (protocol == "cottendns") normalizeCottenConfig(cfg)
                    if (protocol == "masterdns" || protocol == "stormdns") {
                        if (!cfg.has("options")) cfg.put("options", JSONObject())
                    }
                }
                "soar" -> {
                    cfg.put("domain", SoarConfig.normalizeZone(cfg.optString("domain")))
                    cfg.put("soar", SoarConfig.normalize(cfg.optJSONObject("soar")))
                }
            }
        }
        "s3bypass" -> {
            if (!cfg.has("storage")) cfg.put("storage", JSONObject())
            val storage = cfg.optJSONObject("storage") ?: JSONObject().also { cfg.put("storage", it) }
            defaults(storage, "endpoint", "")
            defaults(storage, "region", "ru-central1")
            defaults(storage, "bucket", "")
            defaults(storage, "prefix", "framecraft")
            defaults(storage, "sessionsDir", "sessions")
            defaults(storage, "accessKey", "")
            defaults(storage, "secretKey", "")
            if (!cfg.has("tuning")) cfg.put("tuning", JSONObject())
            val tuning = cfg.optJSONObject("tuning") ?: JSONObject().also { cfg.put("tuning", it) }
            defaults(tuning, "pollIntervalMs", 100)
            defaults(tuning, "writeIntervalMs", 80)
            defaults(tuning, "idleTimeoutSec", 3600)
            defaults(tuning, "maxFileSizeBytes", 16777216)
        }
        "aivpn" -> {
            fillText(cfg, "key", profile.invite)
            defaults(cfg, "mask", "auto")
            defaults(cfg, "polymorphic", false)
            defaults(cfg, "adaptive_level", 0)
            defaults(cfg, "dns", "")
        }
        "sstp" -> {
            fillText(cfg, "server", profile.server.host)
            if (!cfg.has("server_port")) cfg.put("server_port", if (profile.server.port == 56000) 443 else profile.server.port)
            fillText(cfg, "username", profile.turnUser)
            fillText(cfg, "password", profile.server.password)
            defaults(cfg, "sni", "")
            defaults(cfg, "allow_insecure", false)
            defaults(cfg, "use_server_dns", false)
        }
        "tots" -> {
            val config = cfg.optJSONObject("config") ?: JSONObject().also { cfg.put("config", it) }
            defaults(config, "version", 1)
            fillText(config, "peer", profile.server.host)
            defaults(config, "webrtc_port", if (profile.server.port == 56000) 0 else profile.server.port)
            defaults(config, "turn_port", 0)
            fillText(config, "password", profile.server.password)
            fillText(config, "device_id", profile.id.takeIf { runCatching { java.util.UUID.fromString(it) }.isSuccess }.orEmpty())
            defaults(config, "provider", "vk")
            if (!config.has("provider_data")) config.put("provider_data", JSONObject())
            defaultValue(config, "mtu", profile.mtu.coerceIn(576, 1400))
            defaults(cfg, "workers", profile.workers.coerceIn(1, 256))
            defaults(cfg, "relay_only", false)
            defaults(cfg, "no_egress_pinning", false)
        }
        "jorey" -> {
            val config = cfg.optJSONObject("config") ?: JSONObject().also { cfg.put("config", it) }
            defaults(config, "version", 1)
            defaults(config, "wss", "")
            defaults(config, "https", "")
            defaults(config, "tlsName", "")
            defaults(config, "seed", "")
            defaults(config, "caPem", "")
            defaults(config, "psk", "")
        }
    }
    return cfg
}
