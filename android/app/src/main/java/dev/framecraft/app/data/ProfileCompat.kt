package dev.framecraft.app.data
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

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
                out += UiText.get(R.string.ui_openflux_importiruyte_ssylku_openflux)
            }
            if (p.protocol == "olcrtc" && p.carrierConfig.isBlank()) out += UiText.get(R.string.ui_olcrtc_importiruyte_ssylku_olcrtc)
            if (p.protocol == "s3bypass" && p.carrierConfig.isBlank()) out += UiText.get(R.string.ui_s3_profil_importiruyte_profil)
            if (p.protocol == "aivpn" && p.carrierConfig.isBlank()) out += UiText.get(R.string.ui_ai_profil_importiruyte_ssylku)
            if (p.protocol == "sstp" && p.carrierConfig.isBlank()) out += UiText.get(R.string.ui_sstp_importiruyte_ssylku_sstp)
            if (p.protocol == "tots" && p.carrierConfig.isBlank()) out += UiText.get(R.string.ui_tots_importiruyte_ssylku_tots)
            if (p.protocol == "jorey" && p.carrierConfig.isBlank()) out += UiText.get(R.string.ui_jorey_importiruyte_ssylku_jorey)
            if (p.protocol in setOf("dnstt", "vaydns", "slipstream", "masterdns", "stormdns", "cottendns", "soar", "slipnet") &&
                p.carrierConfig.isBlank()
            ) out += UiText.get(R.string.ui_dns_profil_importiruyte_profil)
            if (p.protocol in setOf("mrtt", "csqtt", "qwdtt", "wdttplus", "freeturn") && p.server.host.isBlank()) {
                out += UiText.get(R.string.ui_ne_zadan_server)
            }
            if (p.protocol in setOf("mrtt", "csqtt", "qwdtt", "wdttplus") && p.server.password.isBlank()) {
                out += UiText.get(R.string.ui_ne_zadan_parol)
            }
            val protocol = NativeSchema.protocolKey(p)
            val cfg = NativeSchema.initialConfig(p)
            val teams = NativeSchema.isTeams(cfg)
            if (protocol in setOf("qwdtt", "csqtt", "wdttplus") && !teams) {
                val token = p.vkAccessToken.ifBlank { cfg.optString("vk_access_token") }
                if (protocol == "qwdtt") {
                    if (token.isBlank()) out += UiText.get(R.string.ui_voydite_v_akkaunt_vk_qwdtt_rabotaet_cherez_zvonk)
                } else if (token.isBlank() && NativeSchema.hashesFrom(cfg).isEmpty() && p.invite.isBlank()) {
                    out += UiText.get(R.string.ui_voydite_v_akkaunt_vk_dobavte_heshi_ili_vyberite)
                }
            }
            if (protocol == "mrtt") {
                val provider = cfg.optString("provider", p.provider)
                val hasBinding = hasField(cfg, "server_access") || hasField(cfg, "binding")
                if (provider == "max" && p.maxToken.isBlank() && !hasBinding) {
                    out += UiText.get(R.string.ui_max_voydite_v_akkaunt)
                }
                if (provider == "vk" && p.vkAccessToken.isBlank() && !hasBinding) {
                    out += UiText.get(R.string.ui_vk_voydite_v_akkaunt)
                }
            }
            if (protocol == "freeturn") {
                val direct = cfg.optString("provider", p.provider) == "direct"
                if (!direct && !teams) {
                    val links = cfg.optString("links").ifBlank { p.invite }
                    if (links.isBlank()) out += UiText.get(R.string.ui_freeturn_dobavte_ssylku_na_zvonok_vk)
                }
            }
            if (protocol == "tots") {
                val config = cfg.optJSONObject("config")
                if (config == null) {
                    out += UiText.get(R.string.ui_tots_importiruyte_ssylku_tots)
                } else {
                    if (config.optString("peer").isBlank()) out += UiText.get(R.string.ui_tots_ne_zadan_server)
                    if (config.optInt("webrtc_port", 0) !in 1..65535 ||
                        config.optInt("turn_port", 0) !in 1..65535
                    ) out += UiText.get(R.string.ui_tots_nevernye_porty)
                    if (config.optString("password").length < 8) out += UiText.get(R.string.ui_tots_parol_koroche_8_simvolov)
                    if (runCatching { java.util.UUID.fromString(config.optString("device_id").trim()) }.isFailure) {
                        out += UiText.get(R.string.ui_tots_nevernyy_id_ustroystva)
                    }
                    val provider = config.optString("provider", "vk").trim().lowercase()
                    val data = config.optJSONObject("provider_data")
                    if (data == null) out += UiText.get(R.string.ui_tots_dannye_provayderov_dolzhny_byt_json_obektom)
                    else if (!data.has(provider)) out += UiText.get(R.string.ui_tots_provayder_ne_nastroen, provider)
                }
            }
            if (protocol == "jorey") {
                val config = cfg.optJSONObject("config")
                if (config == null) {
                    out += UiText.get(R.string.ui_jorey_importiruyte_ssylku_jorey)
                } else {
                    if (config.optString("wss").isBlank() || config.optString("https").isBlank()) {
                        out += UiText.get(R.string.ui_jorey_ne_zadany_adresa_wss_i_https)
                    }
                    if (config.optString("tlsName").isBlank() || config.optString("seed").isBlank()) {
                        out += UiText.get(R.string.ui_jorey_ne_zadany_tls_imya_ili_sid)
                    }
                    if (!config.optString("caPem").contains("BEGIN CERTIFICATE")) {
                        out += UiText.get(R.string.ui_jorey_nevernyy_sertifikat_ca)
                    }
                    if (!config.optString("psk").trim().matches(Regex("[0-9a-fA-F]{64}"))) {
                        out += UiText.get(R.string.ui_jorey_psk_dolzhen_byt_64_hex_simvola)
                    }
                }
            }
            return out
        }
        if (p.server.host.isBlank()) out += UiText.get(R.string.ui_ne_zadan_server)
        if (p.carrier == "telemost") out += UiText.get(R.string.ui_telemost_ne_realizovan)
        if (p.carrier == "s3" && (p.s3.endpoint.isBlank() || p.s3.bucket.isBlank())) {
            out += UiText.get(R.string.ui_s3_endpoint_i_bucket)
        }
        if (p.carrier.startsWith("room-") && p.room.url.isBlank()) out += "room: URL"
        if (p.provider == "ok" && p.invite.isBlank()) out += UiText.get(R.string.ui_ok_ssylka)
        if (p.provider == "max" && (p.maxToken.isBlank() || p.invite.isBlank())) {
            out += UiText.get(R.string.ui_max_token_i_gruppa)
        }
        if (p.provider == "jitsi" && p.jitsiRoom.isBlank()) out += "Jitsi: host/room"
        if (p.provider == "manual" && p.turnUrls.isEmpty()) out += "manual: TURN URL"
        if (p.provider == "vk" && p.authMode == "account" && p.vkAccessToken.isBlank()) {
            out += UiText.get(R.string.ui_vk_voydite_v_akkaunt)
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
