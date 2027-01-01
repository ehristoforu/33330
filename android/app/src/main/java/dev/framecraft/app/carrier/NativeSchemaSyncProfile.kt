package dev.framecraft.app.carrier
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import dev.framecraft.app.data.Profile
import org.json.JSONArray
import org.json.JSONObject

internal fun syncProfileOf(base: Profile, cfg: JSONObject, name: String, mtu: Int): Profile {
    val protocol = NativeSchema.protocolKey(base)
    val out = JSONObject(cfg.toString())
    out.put("type", protocol)
    out.put("name", name.trim())
    if (protocol == "openfluxkey") out.put("mtu", mtu.coerceIn(576, 1500))
    if (protocol == "mrtt") {
        if (out.optString("provider") == "teams") out.put("prefer_teams", true) else out.remove("prefer_teams")
    } else if (protocol == "freeturn" && out.optString("provider") == "direct") {
        out.remove("prefer_teams")
    }
    val fields = NativeSchema.fieldsFor(protocol)
    for (field in fields) {
        if (!field.visible(out)) continue
        val value = NativeSchema.getString(out, field)
        if (field.kind == NativeFieldKind.CHOICE && field.booleanValue) {
            NativeSchema.setString(out, field, value)
        }
    }
    val workersField = fields.firstOrNull { it.key == "workers" && it.kind == NativeFieldKind.SLIDER }
    val workers = if (workersField != null && out.has("workers")) {
        out.optInt("workers", base.workers).coerceAtLeast(1)
    } else {
        base.workers
    }
    var updated = base.copy(
        name = name.trim().ifBlank { NativeSchema.nativeTitle(protocol) },
        mtu = mtu.coerceIn(576, 1500),
        workers = workers,
        carrierConfig = out.toString(),
    )
    val teams = NativeSchema.isTeams(out)
    if (protocol in setOf("qwdtt", "csqtt", "wdttplus")) {
        val nextToken = if (teams) base.vkAccessToken else out.optString("vk_access_token")
        out.remove("vk_access_token")
        updated = updated.copy(
            preferTeams = teams,
            provider = if (teams) "vk-teams" else "vk",
            authMode = if (teams) "guest" else "account",
            mode = if (out.has("mode")) out.optString("mode", base.mode).ifBlank { base.mode } else base.mode,
            server = updated.server.copy(
                host = out.optString("server").ifBlank { updated.server.host },
                port = out.optInt("server_port", updated.server.port).takeIf { it in 1..65535 } ?: updated.server.port,
                rawPort = out.optInt("raw_port", updated.server.rawPort).takeIf { it in 1..65535 } ?: updated.server.rawPort,
                password = out.optString("password"),
            ),
            invite = if (teams) base.invite else NativeSchema.hashesFrom(out).joinToString(","),
            vkAccessToken = nextToken,
            carrierConfig = out.toString(),
            obfs = when (out.optString("obfs")) {
                "video" -> "rtp-srtp"
                "audio" -> "rtp-chacha"
                else -> updated.obfs
            },
        )
    } else if (protocol == "mrtt") {
        val provider = out.optString("provider", "vk").lowercase()
        updated = updated.copy(
            preferTeams = provider == "teams",
            provider = when (provider) {
                "max" -> "max"
                "teams", "vk-teams" -> "vk-teams"
                else -> "vk"
            },
            server = updated.server.copy(
                host = out.optString("server").ifBlank { updated.server.host },
                port = out.optInt("server_port", updated.server.port).takeIf { it in 1..65535 } ?: updated.server.port,
                password = out.optString("password"),
            ),
        )
    } else if (protocol == "freeturn") {
        val direct = out.optString("provider", "vk") == "direct"
        val nextToken = if (teams) "" else out.optString("vk_access_token")
        out.remove("vk_access_token")
        updated = updated.copy(
            preferTeams = !direct && teams,
            provider = if (direct) "manual" else "vk",
            carrier = if (direct) "direct" else "turn",
            mode = out.optString("tunnel_mode", base.mode).let { if (it == "tcp" || it == "udp") it else base.mode },
            server = updated.server.copy(
                host = out.optString("server").ifBlank { updated.server.host },
                port = out.optInt("server_port", updated.server.port).takeIf { it in 1..65535 } ?: updated.server.port,
                password = out.optString("password"),
            ),
            invite = out.optString("links").ifBlank { if (teams) "" else base.invite },
            vkAccessToken = nextToken,
            carrierConfig = out.toString(),
            obfs = out.optString("obfs", base.obfs),
        )
    } else if (protocol == "openflux") {
        val oldTransports = NativeSchema.parse(base.carrierConfig).optJSONArray("transports")
        val oldByType = mutableMapOf<String, JSONObject>()
        if (oldTransports != null) {
            for (i in 0 until oldTransports.length()) {
                val item = oldTransports.optJSONObject(i) ?: continue
                val type = item.optString("type")
                if (type.isNotBlank()) oldByType[type] = item
            }
        }
        val rebuilt = JSONArray()
        for (kind in openFluxKinds) {
            val value = out.optString("transport_$kind").trim()
            if (value.isBlank()) continue
            val item = oldByType[kind]?.let { JSONObject(it.toString()) } ?: JSONObject().put("type", kind)
            if (kind == "direct") {
                item.put("type", "direct")
                item.put("dial", value)
                item.remove("url")
                if (!item.has("negotiate")) item.put("negotiate", true)
            } else {
                item.put("type", kind)
                item.put("url", value)
                item.remove("dial")
            }
            rebuilt.put(item)
        }
        out.put("transports", rebuilt)
        for (kind in openFluxKinds) out.remove("transport_$kind")
        if (rebuilt.length() > 0) {
            val first = rebuilt.optJSONObject(0)
            val rawUrl = if (first?.optString("type") == "direct") "udp://${first.optString("dial")}" else first?.optString("url").orEmpty()
            val host = runCatching { java.net.URI(rawUrl).host }.getOrNull().orEmpty()
            updated = updated.copy(
                carrierConfig = out.toString(),
                invite = out.optString("secret"),
                server = if (host.isNotBlank()) updated.server.copy(host = host) else updated.server,
            )
        } else {
            updated = updated.copy(carrierConfig = out.toString(), invite = out.optString("secret"))
        }
    } else if (protocol == "openfluxkey") {
        val doc = out.optString("doc_url").ifBlank {
            out.optJSONArray("doc_urls")?.optString(0).orEmpty()
        }
        val host = runCatching { java.net.URI(doc).host }.getOrNull().orEmpty()
        updated = updated.copy(
            carrierConfig = out.toString(),
            server = updated.server.copy(host = host.ifBlank { updated.server.host }, port = 443),
        )
    } else if (protocol == "olcrtc") {
        updated = updated.copy(
            provider = out.optString("provider").ifBlank { base.provider },
            room = updated.room.copy(url = out.optString("room")),
            server = updated.server.copy(password = out.optString("key")),
            carrierConfig = out.toString(),
        )
    } else if (protocol in setOf("dnstt", "vaydns", "slipstream", "soar", "masterdns", "stormdns", "cottendns")) {
        if (protocol == "soar") {
            out.put("domain", SoarConfig.normalizeZone(out.optString("domain")))
            out.put("soar", SoarConfig.normalize(out.optJSONObject("soar")))
        }
        val domain = out.optString("domain").trim()
        val host = if (domain.contains(',')) domain.substringBefore(',') else domain
        val secret = out.optString("pubkey").ifBlank { out.optString("server_public_key") }.ifBlank { out.optString("mkey") }
        updated = updated.copy(
            carrierConfig = out.toString(),
            server = updated.server.copy(host = host.ifBlank { updated.server.host }, password = secret),
        )
    } else if (protocol == "sstp") {
        updated = updated.copy(
            carrierConfig = out.toString(),
            turnUser = out.optString("username"),
            server = updated.server.copy(
                host = out.optString("server").ifBlank { updated.server.host },
                port = out.optInt("server_port", updated.server.port).takeIf { it in 1..65535 } ?: updated.server.port,
                password = out.optString("password"),
            ),
        )
    } else if (protocol == "aivpn") {
        updated = updated.copy(carrierConfig = out.toString(), invite = out.optString("key"))
    } else if (protocol == "tots") {
        val config = out.optJSONObject("config") ?: JSONObject()
        config.put("version", 1)
        config.put("mtu", mtu.coerceIn(576, 1400))
        val peer = config.optString("peer").trim()
        val password = config.optString("password")
        val workers = out.optInt("workers", base.workers).coerceIn(1, 256)
        updated = updated.copy(
            carrierConfig = out.toString(),
            workers = workers,
            provider = config.optString("provider", "vk"),
            server = updated.server.copy(
                host = peer.ifBlank { updated.server.host },
                port = config.optInt("webrtc_port", updated.server.port).takeIf { it in 1..65535 } ?: updated.server.port,
                rawPort = config.optInt("turn_port", updated.server.rawPort).takeIf { it in 1..65535 } ?: updated.server.rawPort,
                password = password,
            ),
            mtu = mtu.coerceIn(576, 1500),
        )
    } else if (protocol == "jorey") {
        val config = out.optJSONObject("config") ?: JSONObject()
        val wss = config.optString("wss").trim()
        val host = wss.substringBeforeLast(':', wss).trim('[', ']')
        updated = updated.copy(
            carrierConfig = out.toString(),
            server = updated.server.copy(host = host.ifBlank { updated.server.host }),
        )
    } else {
        updated = updated.copy(carrierConfig = out.toString())
    }
    return updated
}
