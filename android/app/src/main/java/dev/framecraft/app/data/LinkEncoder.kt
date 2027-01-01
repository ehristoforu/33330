package dev.framecraft.app.data
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.zip.Deflater
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

object LinkEncoder {
    fun encode(profile: Profile): String = when (profile.protocol.lowercase()) {
        "qwdtt" -> encodeQwdtt(profile)
        "wdttplus", "wdtt" -> encodeWdttPlus(profile)
        "csqtt" -> encodeCsqtt(profile)
        "mrtt" -> encodeMrtt(profile)
        "freeturn" -> encodeFreeturn(profile)
        "openflux" -> encodeOpenFlux(profile)
        "openfluxkey" -> encodeOpenFluxKey(profile)
        "olcrtc" -> encodeOlcrtc(profile)
        "sstp" -> encodeSstp(profile)
        "tots" -> encodeWrapped(profile, "tots://")
        "jorey" -> encodeWrapped(profile, "jorey://")
        "aivpn" -> profile.invite.ifBlank { config(profile).optString("key") }
        else -> throw IllegalArgumentException(UiText.get(R.string.ui_dlya_protokola_net_vneshnego_formata_ssylki, profile.protocol))
    }

    private fun config(profile: Profile): JSONObject = runCatching { JSONObject(profile.carrierConfig) }.getOrElse { JSONObject() }

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")

    private fun b64Url(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    private fun peer(host: String, port: Int): String = if (host.contains(':') && !host.startsWith("[")) "[$host]:$port" else "$host:$port"

    private fun encodeQwdtt(profile: Profile): String {
        val c = config(profile)
        val host = c.optString("server").ifBlank { profile.server.host }
        val port = c.optInt("server_port", profile.server.port).takeIf { it > 0 } ?: profile.server.port
        val password = c.optString("password").ifBlank { profile.server.password }
        val hashes = c.optString("hashes").ifBlank { profile.invite }
        val rawPort = c.optInt("raw_port", profile.server.rawPort).takeIf { it > 0 } ?: profile.server.rawPort
        val directPort = c.optInt("direct_port", rawPort + 1).takeIf { it > 0 } ?: (rawPort + 1)
        val q = linkedMapOf(
            "name" to (profile.name.ifBlank { c.optString("tag") }),
            "peer" to peer(host, port),
            "hashes" to hashes,
            "workers" to "18",
            "port" to "9000",
            "raw" to rawPort.toString(),
            "direct" to directPort.toString(),
            "pass" to password,
        )
        if (c.optBoolean("prefer_teams") || profile.preferTeams) q["provider"] = "teams"
        return "qwdtt://config?" + q.entries.joinToString("&") { "${enc(it.key)}=${enc(it.value)}" }
    }

    private fun encodeWdttPlus(profile: Profile): String {
        val c = config(profile)
        val host = c.optString("server").ifBlank { profile.server.host }
        val port = c.optInt("server_port", profile.server.port).takeIf { it > 0 } ?: profile.server.port
        val password = c.optString("password").ifBlank { profile.server.password }
        val hashes = when {
            c.optJSONArray("hashes") != null -> {
                val a = c.optJSONArray("hashes")!!
                (0 until a.length()).joinToString(",") { a.optString(it) }
            }
            c.optString("hashes").isNotBlank() -> c.optString("hashes")
            else -> profile.invite
        }
        val wg = c.optInt("wg_port", 56001).takeIf { it > 0 } ?: 56001
        val local = c.optInt("local_port", 9000).takeIf { it > 0 } ?: 9000
        val q = linkedMapOf(
            "v" to "1",
            "host" to host,
            "dtls" to port.toString(),
            "wg" to wg.toString(),
            "local" to local.toString(),
            "password" to password,
            "hashes" to hashes,
            "name" to profile.name.ifBlank { c.optString("name").ifBlank { "WDTT Plus" } },
        )
        return "wdtt://connect?" + q.entries.joinToString("&") { "${enc(it.key)}=${enc(it.value)}" }
    }

    private fun encodeCsqtt(profile: Profile): String {
        val c = config(profile)
        val host = c.optString("server").ifBlank { profile.server.host }
        val port = c.optInt("server_port", profile.server.port).takeIf { it > 0 } ?: profile.server.port
        val password = c.optString("password").ifBlank { profile.server.password }
        val q = linkedMapOf(
            "v" to "2",
            "host" to host,
            "peer" to port.toString(),
            "password" to password,
        )
        val name = profile.name.ifBlank { c.optString("tag") }
        if (name.isNotBlank()) q["name"] = name
        val hashes = runCatching { c.optJSONArray("hashes") }.getOrNull()
        if (hashes != null && hashes.length() > 0) {
            q["hashes"] = (0 until hashes.length()).joinToString(",") { hashes.optString(it) }
        } else if (!c.has("hashes") && profile.invite.isNotBlank()) {
            q["hashes"] = profile.invite
        }
        if (c.optBoolean("prefer_teams") || profile.preferTeams) q["prefer_teams"] = "1"
        return "csqtt://connect?" + q.entries.joinToString("&") { "${enc(it.key)}=${enc(it.value)}" }
    }

    private fun encryptQuery(seed: String, plain: String): ByteArray {
        val key = MessageDigest.getInstance("SHA-256").digest(seed.toByteArray(Charsets.UTF_8))
        val nonce = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        return nonce + cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
    }

    private fun encodeMrtt(profile: Profile): String {
        val c = config(profile)
        val host = c.optString("server").ifBlank { profile.server.host }
        val port = c.optInt("server_port", profile.server.port).takeIf { it > 0 } ?: profile.server.port
        val password = c.optString("password").ifBlank { profile.server.password }
        val q = linkedMapOf("v" to "2", "host" to host, "peer" to port.toString(), "password" to password)
        val name = profile.name.ifBlank { c.optString("tag") }
        if (name.isNotBlank()) q["name"] = name
        val plain = "connect?" + q.entries.joinToString("&") { "${enc(it.key)}=${enc(it.value)}" }
        return "mrtt://" + b64Url(encryptQuery("mrtt-chiper-key", plain))
    }

    private fun encodeFreeturn(profile: Profile): String {
        val c = config(profile)
        val host = c.optString("server").ifBlank { profile.server.host }
        val port = c.optInt("server_port", profile.server.port).takeIf { it > 0 } ?: profile.server.port
        val out = JSONObject()
        for (key in c.keys()) {
            if (key !in setOf("type", "server", "server_port", "name", "password")) out.put(key, c.opt(key))
        }
        val provider = c.optString("provider", "vk")
        out.put("name", profile.name.ifBlank { c.optString("name").ifBlank { "FreeTurn" } })
        out.put("peer", peer(host, port))
        out.put("provider", provider)
        val links = c.optString("links").ifBlank { profile.invite }
        if (links.isNotBlank()) out.put("vk", links)
        val password = c.optString("password").ifBlank { profile.server.password }
        if (password.isNotBlank()) out.put("password", password)
        return "freeturn://" + b64Url(out.toString().toByteArray(Charsets.UTF_8))
    }

    private fun deflate(bytes: ByteArray): ByteArray {
        val deflater = Deflater(Deflater.BEST_COMPRESSION, true)
        deflater.setInput(bytes)
        deflater.finish()
        val out = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        while (!deflater.finished()) {
            val n = deflater.deflate(buf)
            if (n <= 0) break
            out.write(buf, 0, n)
        }
        deflater.end()
        return out.toByteArray()
    }

    private fun encodeOpenFlux(profile: Profile): String {
        val c = config(profile)
        val out = JSONObject(c.toString())
        out.put("name", profile.name.ifBlank { c.optString("name") })
        var transports = out.optJSONArray("transports")
        if (transports == null) {
            val host = profile.server.host.ifBlank { "127.0.0.1" }
            val port = profile.server.port.takeIf { it > 0 } ?: 56000
            transports = org.json.JSONArray().put(JSONObject().put("type", "direct").put("dial", peer(host, port)))
            out.put("transports", transports)
        }
        var hasDirect = false
        for (i in 0 until transports.length()) {
            if (transports.optJSONObject(i)?.optString("type") == "direct") hasDirect = true
        }
        if (hasDirect) {
            out.put("negotiate", true)
            if (out.optString("secret").isBlank()) out.put("secret", profile.server.password)
            require(out.optString("secret").length >= 16) { UiText.get(R.string.ui_openflux_sekret_koroche_16_simvolov) }
        }
        val raw = out.toString().toByteArray(Charsets.UTF_8)
        return "openflux://v1/" + b64Url(deflate(raw))
    }

    private fun encodeOpenFluxKey(profile: Profile): String {
        val c = config(profile)
        val out = JSONObject()
        for (key in c.keys()) {
            if (key != "type") out.put(key, c.opt(key))
        }
        if (out.optString("name").isBlank() && profile.name.isNotBlank()) out.put("name", profile.name)
        val data = b64Url(out.toString().toByteArray(Charsets.UTF_8))
        return "openflux://import?data=$data"
    }

    private fun encodeOlcrtc(profile: Profile): String {
        val c = config(profile)
        val provider = c.optString("provider").ifBlank { if (profile.carrier == "telemost") "telemost" else "jitsi" }
        val transport = c.optString("transport").ifBlank { "datachannel" }
        val room = c.optString("room").ifBlank { profile.room.url.ifBlank { profile.invite } }
        val key = c.optString("key").ifBlank { profile.server.password }
        val name = c.optString("name").ifBlank { profile.name }
        return "olcrtc://$provider?$transport@${enc(room)}#${key}${if (name.isNotBlank()) "$" + enc(name) else ""}"
    }

    private fun encodeSstp(profile: Profile): String {
        val c = config(profile)
        val host = c.optString("server").ifBlank { profile.server.host }
        val port = c.optInt("server_port", profile.server.port).takeIf { it > 0 } ?: 443
        val user = c.optString("username").ifBlank { profile.turnUser }
        val password = c.optString("password").ifBlank { profile.server.password }
        val query = mutableListOf<String>()
        if (c.optString("sni").isNotBlank()) query.add("sni=" + enc(c.optString("sni")))
        if (c.optBoolean("allow_insecure")) query.add("insecure=1")
        if (c.optBoolean("use_server_dns")) query.add("use_server_dns=1")
        val base = "sstp://${enc(user)}:${enc(password)}@${peer(host, port)}"
        return base + (if (query.isEmpty()) "" else "?" + query.joinToString("&")) +
            (if (profile.name.isNotBlank()) "#" + enc(profile.name) else "")
    }

    private fun encodeWrapped(profile: Profile, scheme: String): String {
        val c = config(profile)
        val inner = c.optJSONObject("config") ?: c
        return scheme + b64Url(inner.toString().toByteArray(Charsets.UTF_8))
    }
}
