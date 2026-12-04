package dev.unitt.app.data

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.Inflater
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Parses unitt:// and imports the schemes used by the projects we studied. */
object LinkParser {
    private const val FLAGS = Base64.NO_WRAP or Base64.NO_PADDING or Base64.URL_SAFE

    fun parse(rawIn: String, passphrase: String = ""): Profile {
        val raw = rawIn.trim()
        val low = raw.lowercase()
        return when {
            low.startsWith("unitt://") -> parseUnitt(raw, passphrase)
            low.startsWith("qwdtt:") -> fromQwdtt(raw)
            low.startsWith("wdtt://") -> fromWdtt(raw)
            low.startsWith("freeturn://") -> fromFreeturn(raw)
            low.startsWith("mrtt://") -> fromEncryptedQuery(raw.substring(9), "mrtt-chiper-key")
            low.startsWith("csqtt://") -> fromEncryptedQuery(raw.substring(9), "csqtt-chiper-key")
            low.startsWith("olcrtc://") -> fromOlcrtc(raw)
            low.startsWith("openflux://") -> fromOpenFlux(raw)
            low.contains("vk.com/call/join/") || low.contains("vk.ru/call/join/") ->
                Profile(name = "VK", provider = "vk", invite = raw)
            low.contains("ok.ru/joincall/") ->
                Profile(name = "OK", provider = "ok", invite = raw)
            low.contains("telemost.yandex") ->
                Profile(name = "Telemost", carrier = "telemost", room = Room(url = raw))
            else -> throw IllegalArgumentException("unsupported link")
        }
    }

    private fun parseUnitt(raw: String, passphrase: String): Profile {
        val q = runCatching { android.net.Uri.parse(raw) }.getOrNull()
        if (raw.startsWith("unitt://config") || raw.startsWith("unitt://connect")) {
            val p = q ?: throw IllegalArgumentException("bad link")
            val host = p.getQueryParameter("host") ?: p.getQueryParameter("server")?.substringBefore(":")
            val port = p.getQueryParameter("port")?.toIntOrNull()
                ?: p.getQueryParameter("server")?.substringAfter(":", "56000")?.toIntOrNull()
                ?: 56000
            return Profile(
                name = p.getQueryParameter("name") ?: "Unitt",
                server = Server(host.orEmpty(), port, 56001, p.getQueryParameter("pass") ?: p.getQueryParameter("password") ?: ""),
                carrier = p.getQueryParameter("carrier") ?: "turn",
                provider = p.getQueryParameter("provider") ?: "vk",
                authMode = p.getQueryParameter("auth") ?: p.getQueryParameter("authMode") ?: "account",
                invite = p.getQueryParameter("invite") ?: p.getQueryParameter("vk") ?: "",
                mode = p.getQueryParameter("mode") ?: "raw",
                obfs = p.getQueryParameter("obfs") ?: "rtp-chacha",
                workers = p.getQueryParameter("workers")?.toIntOrNull() ?: 9,
            )
        }
        var body = raw.removePrefix("unitt://v1/")
        val query = if (body.contains('?')) body.substringAfter('?') else ""
        body = body.substringBefore('?').substringBefore('#')
        val blob = b64d(body)
        if (query.contains("enc=1") || (blob.size >= 28 && !looksInflated(blob) && !String(blob).startsWith("{"))) {
            require(passphrase.isNotEmpty()) { "encrypted link: passphrase required" }
            val salt = blob.copyOfRange(0, 16)
            val nonce = blob.copyOfRange(16, 28)
            val key = pbkdf2(passphrase, salt, 210000)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
            val plain = c.doFinal(blob.copyOfRange(28, blob.size))
            return fromJson(JSONObject(String(plain)))
        }
        val inflater = Inflater()
        inflater.setInput(blob)
        val out = ByteArray(1 shl 20)
        val n = runCatching { inflater.inflate(out) }.getOrDefault(0)
        inflater.end()
        return if (n > 0) fromJson(JSONObject(String(out, 0, n))) else fromJson(JSONObject(String(blob)))
    }

    private fun looksInflated(b: ByteArray): Boolean =
        b.isNotEmpty() && ((b[0].toInt() and 0xFF) and 0x0F) == 8

    private fun fromJson(o: JSONObject): Profile {
        val s = o.optJSONObject("server") ?: JSONObject()
        val r = o.optJSONObject("room") ?: JSONObject()
        val s3 = o.optJSONObject("s3") ?: JSONObject()
        val dns = o.optJSONArray("dns")?.let { a -> List(a.length()) { a.optString(it) } }
            ?: listOf("1.1.1.1", "1.0.0.1")
        return Profile(
            id = o.optString("id").ifBlank { UUID.randomUUID().toString() },
            name = o.optString("name", "Unitt"),
            server = Server(
                s.optString("host"), s.optInt("port", 56000),
                s.optInt("rawPort", 56001), s.optString("password"),
            ),
            carrier = o.optString("carrier", "turn"),
            provider = o.optString("provider", "vk"),
            invite = o.optString("invite"),
            mode = o.optString("mode", "raw"),
            obfs = o.optString("obfs", "rtp-chacha"),
            workers = o.optInt("workers", 9),
            transport = o.optString("transport", "udp"),
            dns = dns,
            mtu = o.optInt("mtu", 1280),
            room = Room(
                r.optString("url"), r.optString("roomId"), r.optString("token"),
                r.optString("userId"), r.optString("nickname", "Unitt"),
            ),
            s3 = S3(
                s3.optString("endpoint"), s3.optString("region", "ru-central1"),
                s3.optString("bucket"), s3.optString("prefix", "unitt"),
                s3.optString("accessKey"), s3.optString("secretKey"), s3.optString("sessionId"),
            ),
            vkAccessToken = o.optString("vkAccessToken"),
            maxToken = o.optString("maxToken"),
            jitsiRoom = o.optString("jitsiRoom"),
        )
    }

    private fun fromQwdtt(raw: String): Profile {
        val u = android.net.Uri.parse(raw.replace("qwdtt:config", "qwdtt://config"))
        val peer = u.getQueryParameter("peer") ?: throw IllegalArgumentException("no peer")
        val host = peer.substringBeforeLast(":", peer)
        val port = peer.substringAfterLast(":", "56000").toIntOrNull() ?: 56000
        val hash = u.getQueryParameter("hashes") ?: u.getQueryParameter("vkHashes").orEmpty()
        return Profile(
            name = u.getQueryParameter("name") ?: "qWDTT",
            server = Server(host, port, 56001, u.getQueryParameter("pass") ?: u.getQueryParameter("password").orEmpty()),
            provider = "vk-anon",
            authMode = "hashes",
            invite = hash,
            workers = u.getQueryParameter("workers")?.toIntOrNull() ?: 9,
        )
    }

    private fun fromWdtt(raw: String): Profile {
        val f = raw.removePrefix("wdtt://").split(":")
        require(f.size >= 6) { "wdtt: expected 6 fields" }
        return Profile(
            name = "WDTT ${f[0]}",
            server = Server(f[0], f[1].toIntOrNull() ?: 56000, 56001, f[4]),
            provider = "vk-anon",
            authMode = "hashes",
            invite = f.drop(5).joinToString(":"),
        )
    }

    private fun fromFreeturn(raw: String): Profile {
        val o = JSONObject(String(b64d(raw.removePrefix("freeturn://"))))
        val peer = o.optString("peer")
        val host = peer.substringBeforeLast(":", peer)
        val port = peer.substringAfterLast(":", "56000").toIntOrNull() ?: 56000
        return Profile(
            name = o.optString("name", "FreeTurn"),
            server = Server(host, port, 56001),
            carrier = if (o.optString("provider") == "vk") "turn" else "direct",
            provider = if (o.optString("provider") == "vk") "vk-anon" else o.optString("provider", "vk-anon"),
            authMode = "hashes",
            invite = o.optString("vk").ifBlank { o.optString("key") },
            obfs = if (o.optString("obfs").startsWith("rtpopus")) "rtp-chacha" else "rtp-chacha",
        )
    }

    private fun fromEncryptedQuery(body: String, seed: String): Profile {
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
            server = Server(host, port, 56001, params["password"].orEmpty()),
            provider = if (provider == "vk") "vk-anon" else provider,
            authMode = when (provider) { "vk" -> "hashes"; "jitsi" -> "room"; else -> "account" },
            invite = invite,
        )
    }

    private fun fromOlcrtc(raw: String): Profile {
        val body = raw.removePrefix("olcrtc://")
        val provider = body.substringBefore('?')
        val transport = body.substringAfter('?', "").substringBefore('@')
        val room = body.substringAfter('@', "").substringBefore('#')
        val key = body.substringAfter('#', "").substringBefore('$')
        return if (provider.contains("telemost", true)) {
            Profile(
                name = "Telemost",
                carrier = "telemost",
                room = Room(url = "https://telemost.yandex.ru/j/$room"),
                server = Server(password = key),
            )
        } else {
            Profile(
                name = "$provider / $transport",
                provider = "jitsi",
                invite = room,
                jitsiRoom = room,
                obfs = if (transport.contains("vp8") || transport.contains("sei")) "rtp-srtp" else "rtp-chacha",
                server = Server(password = key),
            )
        }
    }

    private fun fromOpenFlux(raw: String): Profile {
        val blob = b64d(raw.removePrefix("openflux://v1/"))
        val inflater = Inflater()
        inflater.setInput(blob)
        val out = ByteArray(1 shl 20)
        val n = inflater.inflate(out)
        inflater.end()
        val o = JSONObject(String(out, 0, n))
        var p = Profile(name = o.optString("name", "OpenFlux"), server = Server(password = o.optString("secret")))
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
                "yandex" -> p = p.copy(carrier = "room-yadocs", room = Room(url = t.optString("url")))
                "mailru" -> p = p.copy(carrier = "room-mailru", room = Room(url = t.optString("url")))
                "cupsonline" -> p = p.copy(carrier = "room-cups", room = Room(url = t.optString("url")))
                "avito" -> p = p.copy(carrier = "room-avito", room = Room(url = t.optString("url")))
                "telemost" -> p = p.copy(carrier = "telemost", room = Room(url = t.optString("url")))
            }
        }
        return p
    }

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
