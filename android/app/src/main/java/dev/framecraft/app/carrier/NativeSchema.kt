package dev.framecraft.app.carrier
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import dev.framecraft.app.data.Profile
import org.json.JSONArray
import org.json.JSONObject

object NativeSchema {
    fun protocolKey(profile: Profile): String {
        val raw = profile.protocol.lowercase()
        if (raw == "slipnet") {
            val type = runCatching { JSONObject(profile.carrierConfig).optString("type").lowercase() }.getOrDefault("")
            return type.ifBlank { "dnstt" }
        }
        return when (raw) {
            "wdttplus", "wdtt-plus", "wdtt" -> "wdttplus"
            else -> raw
        }
    }

    fun fieldsFor(profile: Profile): List<NativeField> = fieldsFor(protocolKey(profile))

    fun fieldsFor(protocol: String): List<NativeField> = when (protocol.lowercase()) {
        "qwdtt", "wdtt" -> qwdttFields
        "csqtt" -> csqttFields
        "wdttplus" -> wdttPlusFields
        "mrtt" -> mrttFields
        "freeturn" -> freeturnFields
        "openflux" -> openFluxFields
        "openfluxkey" -> openFluxKeyFields
        "olcrtc" -> olcrtcFields
        "masterdns" -> masterDnsFields
        "stormdns" -> stormDnsFields
        "cottendns" -> cottendnsFields
        "dnstt", "vaydns", "slipstream", "soar" -> dnsFieldsFor(protocol.lowercase())
        "s3bypass" -> s3Fields
        "aivpn" -> aivpnFields
        "sstp" -> sstpFields
        "tots" -> totsFields
        "jorey" -> joreyFields
        else -> listOf(
            text("name", UiText.get(R.string.ui_nazvanie_profilya)),
            text("server", UiText.get(R.string.ui_server), UiText.get(R.string.ui_server)),
            number("server_port", UiText.get(R.string.ui_port_servera), UiText.get(R.string.ui_server), min = 1, max = 65535, default = "56000"),
            secret("password", UiText.get(R.string.ui_parol), UiText.get(R.string.ui_server)),
            text("device_id", UiText.get(R.string.ui_identifikator_ustroystva), UiText.get(R.string.ui_dopolnitelno)),
        )
    }

    fun supportsTeams(profile: Profile): Boolean =
        protocolKey(profile) in setOf("qwdtt", "csqtt", "wdttplus", "freeturn") ||
            (protocolKey(profile) == "mrtt")

    fun isTeams(cfg: JSONObject): Boolean {
        if (cfg.has("prefer_teams")) return cfg.optBoolean("prefer_teams", false)
        return cfg.optString("vk_auth") == "teams" ||
            cfg.optBoolean("teams", false) ||
            cfg.optString("provider") == "teams"
    }

    fun initialConfig(profile: Profile): JSONObject = initialConfigOf(profile)

    fun syncProfile(base: Profile, cfg: JSONObject, name: String, mtu: Int): Profile = syncProfileOf(base, cfg, name, mtu)

    fun workerValues(profile: Profile, cfg: JSONObject): List<Int> = when (protocolKey(profile)) {
        "qwdtt", "wdtt" -> {
            val max = if (isTeams(cfg)) 27 else 162
            (9..max step 9).toList()
        }
        "csqtt" -> listOf(5) + (10..100 step 10).toList()
        "wdttplus" -> {
            val limit = cfg.optInt("max_workers", 0).takeIf { it in 9..108 }?.let { it / 9 * 9 } ?: 108
            (9..limit step 9).toList()
        }
        "mrtt" -> (1..100).toList()
        "tots" -> (1..256).toList()
        else -> emptyList()
    }

    fun workerIndex(values: List<Int>, requested: Int): Int {
        if (values.isEmpty()) return 0
        val exact = values.indexOf(requested)
        if (exact >= 0) return exact
        return values.indices.minByOrNull { kotlin.math.abs(values[it] - requested) } ?: 0
    }

    fun getString(cfg: JSONObject, field: NativeField): String {
        val raw = getPath(cfg, field.key) ?: return field.defaultValue
        if (raw == JSONObject.NULL) return field.defaultValue
        return when {
            raw is JSONArray -> (0 until raw.length()).mapNotNull { raw.optString(it).takeIf { value -> value.isNotBlank() } }.joinToString("\n")
            raw is Boolean -> raw.toString()
            raw is Number && field.kind == NativeFieldKind.CHOICE && field.booleanValue -> raw.toString()
            else -> raw.toString()
        }
    }

    fun setString(cfg: JSONObject, field: NativeField, value: String) {
        when {
            field.kind == NativeFieldKind.BOOL || (field.kind == NativeFieldKind.CHOICE && field.booleanValue) -> {
                val checked = value.equals("true", true)
                putPath(cfg, field.key, checked)
                if (field.key == "prefer_teams" && !checked) {
                    if (cfg.optString("vk_auth") == "teams") cfg.remove("vk_auth")
                    if (cfg.optBoolean("teams", false)) cfg.remove("teams")
                }
            }
            field.kind == NativeFieldKind.NUMBER || field.kind == NativeFieldKind.SLIDER -> {
                val n = value.trim().toIntOrNull()
                if (n == null || value.isBlank()) removePath(cfg, field.key) else putPath(cfg, field.key, n)
            }
            field.array -> {
                val parts = if (field.key == "hashes") {
                    value.split('\n', ',', ' ', ';').map { it.trim() }.filter { it.isNotEmpty() }
                } else if (field.key == "resolvers") {
                    value.split('\n', ',', ' ', ';').map { it.trim() }.filter { it.isNotEmpty() }
                } else {
                    value.lines().map { it.trim() }.filter { it.isNotEmpty() }
                }
                if (parts.isEmpty()) removePath(cfg, field.key)
                else putPath(cfg, field.key, JSONArray(parts))
            }
            field.kind == NativeFieldKind.JSON -> {
                val text = value.trim()
                if (text.isEmpty()) {
                    removePath(cfg, field.key)
                } else {
                    val parsed = runCatching { JSONObject(text) }.getOrNull()
                        ?: runCatching { JSONArray(text) }.getOrNull()
                    if (parsed != null) putPath(cfg, field.key, parsed)
                }
            }
            field.kind == NativeFieldKind.CHOICE && field.key.startsWith("options.") -> {
                val text = value.trim()
                if (text.isEmpty()) removePath(cfg, field.key)
                else when (text.lowercase()) {
                    "true" -> putPath(cfg, field.key, true)
                    "false" -> putPath(cfg, field.key, false)
                    else -> {
                        val number = text.toLongOrNull()
                        if (number != null) putPath(cfg, field.key, number) else putPath(cfg, field.key, text)
                    }
                }
            }
            else -> {
                val text = if (field.kind == NativeFieldKind.SECRET) value else value.trim()
                if (text.isEmpty()) removePath(cfg, field.key) else putPath(cfg, field.key, text)
            }
        }
    }

    fun parse(raw: String): JSONObject =
        raw.takeIf { it.isNotBlank() }?.let { runCatching { JSONObject(it) }.getOrNull() } ?: JSONObject()

    fun nativeTitle(protocol: String): String = when (protocol.lowercase()) {
        "openflux" -> "OpenFlux"
        "openfluxkey" -> "OpenFlux Key"
        "olcrtc" -> "olcRTC"
        "csqtt" -> "CSQTT"
        "mrtt" -> "MRTT"
        "qwdtt", "wdtt" -> "qWDTT"
        "wdttplus" -> "WDTT Plus"
        "freeturn" -> "FreeTurn"
        "dnstt" -> "DNSTT"
        "vaydns" -> "VayDNS"
        "slipstream" -> "Slipstream"
        "masterdns" -> "MasterDNS"
        "stormdns" -> "StormDNS"
        "cottendns" -> "CottenDNS"
        "soar" -> "Soar"
        "slipnet" -> "SlipNet"
        "s3bypass" -> UiText.get(R.string.ui_s3_profil)
        "aivpn" -> UiText.get(R.string.ui_ai_profil)
        "sstp" -> "SSTP"
        "tots" -> "ToTS"
        "jorey" -> "Jorey"
        else -> protocol.uppercase()
    }

    fun hashesFrom(cfg: JSONObject): List<String> {
        val raw = getPath(cfg, "hashes") ?: return emptyList()
        return when (raw) {
            is JSONArray -> (0 until raw.length()).map { raw.optString(it) }
            is String -> raw.split('\n', ',', ' ', ';').map { it }
            else -> emptyList()
        }.map { it.trim().substringAfterLast("join/").substringBefore("?").substringBefore("#").trim('/') }
            .filter { it.isNotEmpty() }.distinct()
    }

    fun getPath(cfg: JSONObject, path: String): Any? {
        if ('.' !in path) return if (cfg.has(path)) cfg.get(path) else null
        var current: JSONObject = cfg
        val parts = path.split('.')
        for (i in 0 until parts.size - 1) {
            val next = current.optJSONObject(parts[i]) ?: return null
            current = next
        }
        val leaf = parts.last()
        return if (current.has(leaf)) current.get(leaf) else null
    }
}
