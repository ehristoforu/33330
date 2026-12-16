package dev.framecraft.app.data

import dev.framecraft.app.carrier.NativeCarrierRegistry

object ProfileCompat {
    fun supportsWg(carrier: String): Boolean = carrier == "turn" || carrier == "direct"

    fun supportsTransport(carrier: String): Boolean = supportsWg(carrier)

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
            if (p.protocol in setOf("mrtt", "csqtt", "qwdtt", "wdttplus", "freeturn") && p.server.host.isBlank()) {
                out += "не задан сервер"
            }
            if (p.protocol in setOf("mrtt", "csqtt", "qwdtt", "wdttplus", "freeturn") && p.server.password.isBlank()) {
                out += "не задан пароль"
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
    "base" -> false
    "tor" -> modeCategory() == "tor"
    "dns" -> modeCategory() == "dns"
    else -> modeCategory() == "tunnel"
}
