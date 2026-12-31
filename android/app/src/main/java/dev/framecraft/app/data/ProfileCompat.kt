package dev.framecraft.app.data

import dev.framecraft.app.carrier.NativeCarrierRegistry
import dev.framecraft.app.carrier.NativeSchema

object ProfileCompat {
    fun supportsWg(carrier: String): Boolean = carrier == "turn" || carrier == "direct"

    fun supportsTransport(carrier: String): Boolean = supportsWg(carrier)

    private fun hasField(cfg: org.json.JSONObject, key: String): Boolean {
        val raw = cfg.opt(key) ?: return false
        return when (raw) {
            org.json.JSONObject.NULL -> false
            is org.json.JSONObject, is org.json.JSONArray -> true
            else -> raw.toString().isNotBlank()
        }
    }

    fun sanitize(p: Profile): Profile {
        if (NativeCarrierRegistry.isNativeProtocol(p.protocol)) return p
        var q = p
        if (q.mode != "raw" && q.mode != "wg") q = q.copy(mode = "raw")
        if ((q.provider == "vk" || q.provider == "vk-teams" || q.provider == "ok" ||
                q.provider == "max" || q.provider == "manual") && q.carrier != "tor"
        ) {
            q = q.copy(carrier = "turn")
        }
        if (!supportsWg(q.carrier) && q.mode != "raw") q = q.copy(mode = "raw")
        if (q.carrier == "direct" && q.transport == "tls" &&
            (q.server.password.isBlank() || q.obfs == "none")
        ) {
            q = q.copy(transport = "tcp")
        }
        if (q.provider == "vk-anon" && q.vkAccessToken.isNotBlank()) {
            q = q.copy(provider = "vk", authMode = "account")
        }
        if (q.provider == "vk-teams" && q.authMode != "guest") {
            q = q.copy(authMode = "guest")
        }
        return q
    }

    fun blockers(p: Profile): List<String> {
        val out = mutableListOf<String>()
        if (p.carrier == "tor") return out
        if (NativeCarrierRegistry.isNativeProtocol(p.protocol)) {
            if ((p.protocol == "openflux" || p.protocol == "openfluxkey") && p.carrierConfig.isBlank()) {
                out += "OpenFlux: импортируйте ссылку openflux://"
            }
            if (p.protocol == "olcrtc" && p.carrierConfig.isBlank()) out += "olcRTC: импортируйте ссылку olcrtc://"
            if (p.protocol == "s3bypass" && p.carrierConfig.isBlank()) out += "S3-профиль: импортируйте профиль"
            if (p.protocol == "aivpn" && p.carrierConfig.isBlank()) out += "AI-профиль: импортируйте ссылку aivpn://"
            if (p.protocol == "sstp" && p.carrierConfig.isBlank()) out += "SSTP: импортируйте ссылку sstp://"
            if (p.protocol == "tots" && p.carrierConfig.isBlank()) out += "ToTS: импортируйте ссылку tots://"
            if (p.protocol == "jorey" && p.carrierConfig.isBlank()) out += "Jorey: импортируйте ссылку jorey://"
            if (p.protocol in setOf("dnstt", "vaydns", "slipstream", "masterdns", "stormdns", "cottendns", "soar", "slipnet") &&
                p.carrierConfig.isBlank()
            ) out += "DNS-туннель: импортируйте профиль"
            if (p.protocol in setOf("mrtt", "csqtt", "qwdtt", "wdttplus", "freeturn") && p.server.host.isBlank()) {
                out += "не задан сервер"
            }
            if (p.protocol in setOf("mrtt", "csqtt", "qwdtt", "wdttplus") && p.server.password.isBlank()) {
                out += "не задан пароль"
            }
            val protocol = NativeSchema.protocolKey(p)
            val cfg = NativeSchema.initialConfig(p)
            val teams = NativeSchema.isTeams(cfg)
            if (protocol in setOf("qwdtt", "csqtt", "wdttplus") && !teams) {
                val token = p.vkAccessToken.ifBlank { cfg.optString("vk_access_token") }
                if (protocol == "qwdtt") {
                    if (token.isBlank()) out += "войдите в аккаунт VK (qWDTT работает через звонки аккаунта)"
                } else if (token.isBlank() && NativeSchema.hashesFrom(cfg).isEmpty() && p.invite.isBlank()) {
                    out += "войдите в аккаунт VK, добавьте хэши или выберите VK Teams"
                }
            }
            if (protocol == "mrtt") {
                val provider = cfg.optString("provider", p.provider)
                val hasBinding = hasField(cfg, "server_access") || hasField(cfg, "binding")
                if (provider == "max" && p.maxToken.isBlank() && !hasBinding) {
                    out += "MAX: войдите в аккаунт"
                }
                if (provider == "vk" && p.vkAccessToken.isBlank() && !hasBinding) {
                    out += "VK: войдите в аккаунт"
                }
            }
            if (protocol == "freeturn") {
                val direct = cfg.optString("provider", p.provider) == "direct"
                if (!direct && !teams) {
                    val links = cfg.optString("links").ifBlank { p.invite }
                    if (links.isBlank()) out += "FreeTurn: добавьте ссылку на звонок VK"
                }
            }
            if (protocol == "tots") {
                val config = cfg.optJSONObject("config")
                if (config == null) {
                    out += "ToTS: импортируйте ссылку tots://"
                } else {
                    if (config.optString("peer").isBlank()) out += "ToTS: не задан сервер"
                    if (config.optInt("webrtc_port", 0) !in 1..65535 ||
                        config.optInt("turn_port", 0) !in 1..65535
                    ) out += "ToTS: неверные порты"
                    if (config.optString("password").length < 8) out += "ToTS: пароль короче 8 символов"
                    if (runCatching { java.util.UUID.fromString(config.optString("device_id").trim()) }.isFailure) {
                        out += "ToTS: неверный ID устройства"
                    }
                    val provider = config.optString("provider", "vk").trim().lowercase()
                    val data = config.optJSONObject("provider_data")
                    if (data == null) out += "ToTS: данные провайдеров должны быть JSON-объектом"
                    else if (!data.has(provider)) out += "ToTS: провайдер $provider не настроен"
                }
            }
            if (protocol == "jorey") {
                val config = cfg.optJSONObject("config")
                if (config == null) {
                    out += "Jorey: импортируйте ссылку jorey://"
                } else {
                    if (config.optString("wss").isBlank() || config.optString("https").isBlank()) {
                        out += "Jorey: не заданы адреса WSS и HTTPS"
                    }
                    if (config.optString("tlsName").isBlank() || config.optString("seed").isBlank()) {
                        out += "Jorey: не заданы TLS-имя или сид"
                    }
                    if (!config.optString("caPem").contains("BEGIN CERTIFICATE")) {
                        out += "Jorey: неверный сертификат CA"
                    }
                    if (!config.optString("psk").trim().matches(Regex("[0-9a-fA-F]{64}"))) {
                        out += "Jorey: PSK должен быть 64 hex-символа"
                    }
                }
            }
            return out
        }
        if (p.server.host.isBlank()) out += "не задан сервер"
        if (p.carrier == "telemost") out += "Telemost не реализован"
        if (p.carrier == "s3" && (p.s3.endpoint.isBlank() || p.s3.bucket.isBlank())) {
            out += "S3: endpoint и bucket"
        }
        if (p.carrier.startsWith("room-") && p.room.url.isBlank()) out += "room: URL"
        if (p.provider == "ok" && p.invite.isBlank()) out += "OK: ссылка"
        if (p.provider == "max" && (p.maxToken.isBlank() || p.invite.isBlank())) {
            out += "MAX: токен и группа"
        }
        if (p.provider == "jitsi" && p.jitsiRoom.isBlank()) out += "Jitsi: host/room"
        if (p.provider == "manual" && p.turnUrls.isEmpty()) out += "manual: TURN URL"
        if (p.provider == "vk" && p.authMode == "account" && p.vkAccessToken.isBlank()) {
            out += "VK: войдите в аккаунт"
        }
        return out
    }
}

fun Profile.modeCategory(): String = when {
    isBridgeProfile() -> "tor"
    NativeCarrierRegistry.isDnsProtocol(protocol) -> "dns"
    else -> "tunnel"
}

fun Profile.compatibleWithMode(mode: String): Boolean = when (mode) {
    "base", "xray", "ray" -> false
    "tor" -> modeCategory() == "tor"
    "dns" -> modeCategory() == "dns"
    else -> modeCategory() == "tunnel"
}
