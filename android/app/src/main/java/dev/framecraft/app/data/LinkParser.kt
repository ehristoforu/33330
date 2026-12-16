package dev.framecraft.app.data

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import java.util.zip.Deflater
import java.util.zip.Inflater
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

object LinkParser {
    private const val FLAGS = Base64.NO_WRAP or Base64.NO_PADDING or Base64.URL_SAFE

    fun encode(profile: Profile, passphrase: String = "", includeTokens: Boolean = false): String {
        val clean = if (includeTokens) profile else profile.copy(vkAccessToken = "", maxToken = "")
        val plain = clean.toJson().toString().toByteArray(Charsets.UTF_8)
        if (passphrase.isNotEmpty()) {
            val rng = SecureRandom()
            val salt = ByteArray(16).also { rng.nextBytes(it) }
            val nonce = ByteArray(12).also { rng.nextBytes(it) }
            val key = pbkdf2(passphrase, salt, 210000)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
            val enc = c.doFinal(plain)
            val blob = ByteArray(salt.size + nonce.size + enc.size)
            System.arraycopy(salt, 0, blob, 0, salt.size)
            System.arraycopy(nonce, 0, blob, salt.size, nonce.size)
            System.arraycopy(enc, 0, blob, salt.size + nonce.size, enc.size)
            return "fctt://v1/" + b64e(blob) + "?enc=1"
        }
        val deflater = Deflater(Deflater.BEST_COMPRESSION, true)
        deflater.setInput(plain)
        deflater.finish()
        val out = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        while (!deflater.finished()) {
            val n = deflater.deflate(buf)
            if (n <= 0) break
            out.write(buf, 0, n)
        }
        deflater.end()
        return "fctt://v1/" + b64e(out.toByteArray())
    }

    fun parseMany(rawIn: String, passphrase: String = ""): List<Profile> {
        val text = rawIn.trim()
        if (text.isEmpty()) throw IllegalArgumentException("empty input")
        if (text.startsWith("{")) {
            val obj = JSONObject(text)
            if (obj.has("profiles")) {
                val arr = obj.getJSONArray("profiles")
                return (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let { Profile.fromJson(it) } }
            }
            return listOf(fromJson(obj))
        }
        if (text.startsWith("[")) {
            val arr = JSONArray(text)
            return (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let { Profile.fromJson(it) } }
        }
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
        if (lines.size > 1) {
            val parsed = lines.mapNotNull { line -> runCatching { parse(line, passphrase) }.getOrNull() }
            if (parsed.isNotEmpty()) return parsed
        }
        return listOf(parse(text, passphrase))
    }

    fun parse(rawIn: String, passphrase: String = ""): Profile {
        val raw = rawIn.trim()
        val low = raw.lowercase()
        return when {
            low.startsWith("fctt://") -> parseFrameCraft(raw, passphrase)
            low.startsWith("qwdtt:") -> fromQwdtt(raw)
            low.startsWith("wdtt://") -> fromWdtt(raw)
            low.startsWith("freeturn://") -> fromFreeturn(raw)
            low.startsWith("mrtt://") -> fromEncryptedQuery(raw.substring(7), "mrtt-chiper-key", "mrtt")
            low.startsWith("csqtt://") -> fromEncryptedQuery(raw.substring(8), "csqtt-chiper-key", "csqtt")
            low.startsWith("olcrtc://") -> fromOlcrtc(raw)
            low.startsWith("openflux://") -> fromOpenFlux(raw)
            low.startsWith("telemost://") ->
                Profile(
                    name = "Telemost",
                    carrier = "telemost",
                    room = Room(url = raw.removePrefix("telemost://").let { if (it.startsWith("http")) it else "https://telemost.yandex.ru/j/$it" }),
                    protocol = "fctt",
                    method = "turn",
                )
            low.startsWith("max://") || low.startsWith("oneme://") ->
                Profile(
                    name = "MAX",
                    provider = "max",
                    authMode = "account",
                    invite = raw.substringAfter("://"),
                    protocol = "fctt",
                    method = "turn",
                )
            low.contains("vk.com/call/join/") || low.contains("vk.ru/call/join/") ->
                Profile(name = "VK", provider = "vk", invite = raw, protocol = "fctt", method = "turn")
            low.contains("ok.ru/joincall/") ->
                Profile(name = "OK", provider = "ok", authMode = "guest", invite = raw, protocol = "fctt", method = "turn")
            low.contains("max.ru/") || low.contains("oneme.ru/") ->
                Profile(
                    name = "MAX",
                    provider = "max",
                    authMode = "account",
                    invite = raw,
                    protocol = "fctt",
                    method = "turn",
                )
            low.contains("meet.jit.si/") || low.contains("8x8.vc/") ->
                Profile(
                    name = "Jitsi",
                    provider = "jitsi",
                    authMode = "room",
                    invite = raw,
                    jitsiRoom = raw.substringAfter("://").substringAfter("/"),
                    protocol = "fctt",
                    method = "turn",
                )
            low.contains("telemost.yandex") ->
                Profile(
                    name = "Telemost",
                    carrier = "telemost",
                    room = Room(url = raw),
                    protocol = "fctt",
                    method = "turn",
                )
            else -> throw IllegalArgumentException("unsupported link")
        }
    }

    private fun parseFrameCraft(raw: String, passphrase: String): Profile {
        val low = raw.lowercase()
        val q = runCatching { android.net.Uri.parse(raw) }.getOrNull()
        if (low.startsWith("fctt://config") || low.startsWith("fctt://connect")) {
            val p = q ?: throw IllegalArgumentException("bad link")
            val host = p.getQueryParameter("host") ?: p.getQueryParameter("server")?.substringBefore(":")
            val port = p.getQueryParameter("port")?.toIntOrNull()
                ?: p.getQueryParameter("server")?.substringAfter(":", "56000")?.toIntOrNull()
                ?: 56000
            val rawPort = p.getQueryParameter("rawPort")?.toIntOrNull() ?: 56003
            val prov = p.getQueryParameter("provider") ?: "vk"
            return Profile(
                name = p.getQueryParameter("name") ?: "FrameCraft",
                server = Server(host.orEmpty(), port, rawPort, p.getQueryParameter("pass") ?: p.getQueryParameter("password") ?: ""),
                carrier = p.getQueryParameter("carrier") ?: "turn",
                provider = prov,
                authMode = p.getQueryParameter("auth") ?: p.getQueryParameter("authMode") ?: when (prov) {
                    "vk-anon" -> "hashes"; "ok" -> "guest"; "jitsi" -> "room"; else -> "account"
                },
                invite = p.getQueryParameter("invite") ?: p.getQueryParameter("vk") ?: "",
                protocol = p.getQueryParameter("protocol")?.takeIf { it.isNotBlank() } ?: "fctt",
                method = p.getQueryParameter("method")?.takeIf { it.isNotBlank() } ?: "raw",
                mode = p.getQueryParameter("mode") ?: "raw",
                obfs = p.getQueryParameter("obfs") ?: "rtp-chacha",
                wrapSalt = p.getQueryParameter("wrapSalt").orEmpty(),
                transport = p.getQueryParameter("transport") ?: "udp",
                workers = p.getQueryParameter("workers")?.toIntOrNull() ?: 9,
                mtu = p.getQueryParameter("mtu")?.toIntOrNull() ?: 1280,
                jitsiRoom = p.getQueryParameter("jitsiRoom").orEmpty(),
            )
        }
        if (!low.startsWith("fctt://v1/")) throw IllegalArgumentException("bad framecraft link")
        var body = raw.substring("fctt://v1/".length)
        val query = if (body.contains('?')) body.substringAfter('?') else ""
        body = body.substringBefore('?').substringBefore('#')
        val blob = b64d(body)
        if (query.contains("enc=1")) {
            require(passphrase.isNotEmpty()) { "encrypted link: passphrase required" }
            require(blob.size >= 28) { "encrypted link: too short" }
            val salt = blob.copyOfRange(0, 16)
            val nonce = blob.copyOfRange(16, 28)
            val key = pbkdf2(passphrase, salt, 210000)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
            val plain = c.doFinal(blob.copyOfRange(28, blob.size))
            return fromJson(JSONObject(String(plain, Charsets.UTF_8)))
        }
        inflateAny(blob)?.let { plain ->
            val str = String(plain, Charsets.UTF_8)
            if (str.trimStart().startsWith("{")) return fromJson(JSONObject(str))
        }
        val rawStr = String(blob, Charsets.UTF_8)
        if (rawStr.trimStart().startsWith("{")) return fromJson(JSONObject(rawStr))
        if (blob.size >= 28 && passphrase.isNotEmpty()) {
            val salt = blob.copyOfRange(0, 16)
            val nonce = blob.copyOfRange(16, 28)
            val key = pbkdf2(passphrase, salt, 210000)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
            val plain = c.doFinal(blob.copyOfRange(28, blob.size))
            return fromJson(JSONObject(String(plain, Charsets.UTF_8)))
        }
        throw IllegalArgumentException("encrypted or invalid fctt://v1 link")
    }

    private fun inflateAny(blob: ByteArray): ByteArray? {
        for (nowrap in booleanArrayOf(true, false)) {
            val inflater = Inflater(nowrap)
            try {
                inflater.setInput(blob)
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0
                while (!inflater.finished() && total < (1 shl 20)) {
                    val n = inflater.inflate(buf)
                    if (n == 0) {
                        if (inflater.needsInput() || inflater.needsDictionary()) break
                        continue
                    }
                    out.write(buf, 0, n)
                    total += n
                }
                if (out.size() > 0 && inflater.finished()) return out.toByteArray()
            } catch (_: Exception) {
            } finally {
                inflater.end()
            }
        }
        return null
    }

    private fun fromJson(o: JSONObject): Profile = Profile.fromJson(o)

    private fun fromQwdtt(raw: String): Profile {
        val u = android.net.Uri.parse(raw.replace("qwdtt:config", "qwdtt://config"))
        val peer = u.getQueryParameter("peer") ?: throw IllegalArgumentException("no peer")
        val host = peer.substringBeforeLast(":", peer)
        val port = peer.substringAfterLast(":", "56000").toIntOrNull() ?: 56000
        val rawPort = u.getQueryParameter("raw")?.toIntOrNull() ?: 56003
        val hash = u.getQueryParameter("hashes") ?: u.getQueryParameter("vkHashes").orEmpty()
        return Profile(
            name = u.getQueryParameter("name") ?: "qWDTT",
            server = Server(host, port, rawPort, u.getQueryParameter("pass") ?: u.getQueryParameter("password").orEmpty()),
            provider = "vk",
            authMode = "account",
            invite = hash,
            protocol = "qwdtt",
            method = "raw",
            workers = u.getQueryParameter("workers")?.toIntOrNull() ?: 9,
        )
    }

    private fun fromWdtt(raw: String): Profile {
        val f = raw.removePrefix("wdtt://").split(":")
        require(f.size >= 6) { "wdtt: expected 6 fields" }
        return Profile(
            name = "WDTT ${f[0]}",
            server = Server(f[0], f[1].toIntOrNull() ?: 56000, 56003, f[4]),
            provider = "vk-anon",
            authMode = "hashes",
            invite = f.drop(5).joinToString(":"),
            protocol = "qwdtt",
            method = "raw",
        )
    }

    private fun fromFreeturn(raw: String): Profile {
        val o = JSONObject(String(b64d(raw.removePrefix("freeturn://"))))
        val peer = o.optString("peer")
        val host = peer.substringBeforeLast(":", peer)
        val port = peer.substringAfterLast(":", "56000").toIntOrNull() ?: 56000
        return Profile(
            name = o.optString("name", "FreeTurn"),
            server = Server(host, port, 56003),
            carrier = if (o.optString("provider") == "vk") "turn" else "direct",
            provider = if (o.optString("provider") == "vk") "vk-anon" else o.optString("provider", "vk-anon"),
            authMode = "hashes",
            invite = o.optString("vk").ifBlank { o.optString("key") },
            obfs = if (o.optString("obfs").startsWith("rtpopus")) "rtp-chacha" else "rtp-chacha",
            carrierConfig = JSONObject(o.toString()).apply { remove("name") }.toString(),
        )
    }

    private fun fromEncryptedQuery(body: String, seed: String, salt: String = ""): Profile {
        val blob = b64d(body)
        val key = MessageDigest.getInstance("SHA-256").digest(seed.toByteArray())
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, blob.copyOfRange(0, 12)))
        val plain = String(c.doFinal(blob.copyOfRange(12, blob.size)))
        val params = HashMap<String, String>()
        plain.substringAfter('?', plain).split('&').forEach {
            val k = it.substringBefore('=')
            val v = URLDecoder.decode(it.substringAfter('=', ""), "UTF-8")
            params[k] = v
        }
        val host = params["host"].orEmpty()
        val port = params["peer"]?.toIntOrNull() ?: 46000
        var provider = "vk"
        var invite = params["hashes"].orEmpty().replace("+", ",")
        if (!params["max"].isNullOrEmpty()) {
            provider = "max"; invite = params["max"]!!
        }
        if (!params["jitsi"].isNullOrEmpty()) {
            provider = "jitsi"; invite = params["jitsi"]!!
        }
        return Profile(
            name = params["name"] ?: "Legacy",
            server = Server(host, port, 56003, params["password"].orEmpty()),
            provider = if (provider == "vk") "vk-anon" else provider,
            authMode = when (provider) { "vk" -> "hashes"; "jitsi" -> "room"; else -> "account" },
            invite = invite,
            protocol = if (salt == "mrtt") "mrtt" else if (salt == "csqtt") "csqtt" else "fctt",
            method = "raw",
            wrapSalt = salt,
            vkAccessToken = params["vk_access_token"] ?: params["token"].orEmpty(),
            maxToken = params["max_token"].orEmpty(),
            carrierConfig = JSONObject(params).toString(),
        )
    }

    private fun fromOlcrtc(raw: String): Profile {
        val body = raw.removePrefix("olcrtc://")
        val provider = body.substringBefore('?')
        val spec = body.substringAfter('?', "").substringBefore('@')
        val transport = spec.substringBefore('<')
        val options = spec.substringAfter('<', "").substringBefore('>', "")
        val room = body.substringAfter('@', "").substringBefore('#')
        val key = body.substringAfter('#', "").substringBefore('$')
        val cfg = JSONObject().apply {
            put("type", "olcrtc")
            put("provider", provider.lowercase())
            put("transport", transport.lowercase())
            put("room", room)
            put("key", key)
            if (options.isNotBlank()) put("options", JSONObject().apply {
                options.split('&').filter { it.contains('=') }.forEach {
                    put(URLDecoder.decode(it.substringBefore('='), "UTF-8").trim().lowercase(), URLDecoder.decode(it.substringAfter('='), "UTF-8").trim())
                }
            })
        }
        return if (provider.contains("telemost", true)) {
            Profile(
                name = "Telemost",
                carrier = "telemost",
                room = Room(url = "https://telemost.yandex.ru/j/$room"),
                server = Server(password = key),
                protocol = "olcrtc",
                method = "turn",
                carrierConfig = cfg.toString(),
            )
        } else {
            Profile(
                name = "$provider / $transport",
                provider = "jitsi",
                invite = room,
                jitsiRoom = room,
                obfs = if (transport.contains("vp8") || transport.contains("sei")) "rtp-srtp" else "rtp-chacha",
                server = Server(password = key),
                protocol = "olcrtc",
                method = "turn",
                carrierConfig = cfg.toString(),
            )
        }
    }

    private fun fromOpenFlux(raw: String): Profile {
        val blob = b64d(raw.substring("openflux://v1/".length))
        val plain = inflateAny(blob) ?: throw IllegalArgumentException("invalid openflux payload")
        val o = JSONObject(String(plain, Charsets.UTF_8))
        val cfg = JSONObject(o.toString()).apply { remove("name"); remove("type"); remove("tag") }
        var p = Profile(
            name = o.optString("name", "OpenFlux"),
            server = Server(password = o.optString("secret")),
            protocol = "openflux",
            method = "raw",
            carrierConfig = cfg.toString(),
        )
        val arr: JSONArray = o.optJSONArray("transports") ?: JSONArray()
        for (i in 0 until arr.length()) {
            val t = arr.optJSONObject(i) ?: continue
            when (t.optString("type")) {
                "direct" -> {
                    val dial = t.optString("dial")
                    p = p.copy(
                        carrier = "direct",
                        server = p.server.copy(
                            host = dial.substringBeforeLast(":", ""),
                            port = dial.substringAfterLast(":", "56000").toIntOrNull() ?: 56000,
                        ),
                    )
                }
                "boards" -> p = p.copy(carrier = "room-boards", room = Room(url = t.optString("url")))
                "yandex", "vyandex" -> p = p.copy(carrier = "room-yadocs", room = Room(url = t.optString("url")))
                "mailru" -> p = p.copy(carrier = "room-mailru", room = Room(url = t.optString("url")))
                "cupsonline" -> p = p.copy(carrier = "room-cups", room = Room(url = t.optString("url")))
                "avito" -> p = p.copy(carrier = "room-avito", room = Room(url = t.optString("url")))
                "telemost" -> p = p.copy(carrier = "telemost", room = Room(url = t.optString("url")))
            }
        }
        return p
    }

    private fun b64e(b: ByteArray): String = Base64.encodeToString(b, FLAGS)

    private fun b64d(s: String): ByteArray {
        return runCatching { Base64.decode(s, FLAGS) }
            .recoverCatching { Base64.decode(s, Base64.URL_SAFE) }
            .recoverCatching { Base64.decode(s, Base64.DEFAULT) }
            .getOrThrow()
    }

    private fun pbkdf2(pass: String, salt: ByteArray, iter: Int): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(pass.toByteArray(), "HmacSHA256"))
        val out = ByteArray(32)
        var block = 1
        var off = 0
        while (off < out.size) {
            mac.reset()
            mac.update(salt)
            mac.update(byteArrayOf((block ushr 24).toByte(), (block ushr 16).toByte(), (block ushr 8).toByte(), block.toByte()))
            var u = mac.doFinal()
            val t = u.copyOf()
            for (i in 1 until iter) {
                mac.reset()
                u = mac.doFinal(u)
                for (j in t.indices) t[j] = (t[j].toInt() xor u[j].toInt()).toByte()
            }
            val n = minOf(t.size, out.size - off)
            System.arraycopy(t, 0, out, off, n)
            off += n
            block++
        }
        return out
    }
}
