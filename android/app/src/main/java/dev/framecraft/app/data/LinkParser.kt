package dev.framecraft.app.data

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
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
        val raw = rawIn.trim().removePrefix("﻿").trim()
        val low = raw.lowercase()
        return when {
            low.startsWith("fctt://") -> parseFrameCraft(raw, passphrase)
            low.startsWith("openflux://import") -> fromOpenFluxKey(raw)
            low.startsWith("openflux://") -> fromOpenFlux(raw)
            low.startsWith("olcrtc://") -> fromOlcrtc(raw)
            low.startsWith("mrtt://") -> fromMrtt(raw)
            low.startsWith("csqtt://") -> fromCsqtt(raw)
            low.startsWith("wdtt://") || low.startsWith("qwdtt:") || low.startsWith("qwdtt://") -> fromQwdtt(raw)
            low.startsWith("freeturn://") -> fromFreeturn(raw)
            low.startsWith("telemost://") -> Profile(
                name = "Telemost",
                carrier = "telemost",
                room = Room(url = raw.substringAfter("://").let { if (it.startsWith("http")) it else "https://telemost.yandex.ru/j/$it" }),
                protocol = "fctt",
                method = "turn",
            )
            low.startsWith("max://") || low.startsWith("oneme://") -> Profile(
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
            low.contains("max.ru/") || low.contains("oneme.ru/") -> Profile(
                name = "MAX",
                provider = "max",
                authMode = "account",
                invite = raw,
                protocol = "fctt",
                method = "turn",
            )
            low.contains("meet.jit.si/") || low.contains("8x8.vc/") -> Profile(
                name = "Jitsi",
                provider = "jitsi",
                authMode = "room",
                invite = raw,
                jitsiRoom = raw.substringAfter("://").substringAfter("/"),
                protocol = "fctt",
                method = "turn",
            )
            low.contains("telemost.yandex") -> Profile(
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
        if (low.startsWith("fctt://config") || low.startsWith("fctt://connect")) {
            val query = parseQuery(raw.substringAfter('?', "")).mapValues { decodeComponent(it.value) }
            val host = query["host"] ?: query["server"]?.substringBefore(':')
            val port = query["port"]?.toIntOrNull()
                ?: query["server"]?.substringAfter(':', "56000")?.toIntOrNull() ?: 56000
            val rawPort = query["rawPort"]?.toIntOrNull() ?: query["raw"]?.toIntOrNull() ?: 56003
            val prov = query["provider"] ?: "vk"
            return Profile(
                name = query["name"] ?: "FrameCraft",
                server = Server(host.orEmpty(), port, rawPort, query["pass"] ?: query["password"] ?: ""),
                carrier = query["carrier"] ?: "turn",
                provider = prov,
                authMode = query["auth"] ?: query["authMode"] ?: when (prov) {
                    "vk-anon" -> "hashes"; "ok" -> "guest"; "jitsi" -> "room"; else -> "account"
                },
                invite = query["invite"] ?: query["vk"] ?: "",
                protocol = query["protocol"]?.takeIf { it.isNotBlank() } ?: "fctt",
                method = query["method"]?.takeIf { it.isNotBlank() } ?: "raw",
                mode = query["mode"] ?: "raw",
                obfs = query["obfs"] ?: "rtp-chacha",
                wrapSalt = query["wrapSalt"].orEmpty(),
                transport = query["transport"] ?: "udp",
                workers = query["workers"]?.toIntOrNull() ?: 9,
                mtu = query["mtu"]?.toIntOrNull() ?: 1280,
                jitsiRoom = query["jitsiRoom"].orEmpty(),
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
            return fromJson(JSONObject(String(decryptGcm(blob, passphrase), Charsets.UTF_8)))
        }
        inflateAny(blob)?.let { plain ->
            val str = String(plain, Charsets.UTF_8)
            if (str.trimStart().startsWith("{")) return fromJson(JSONObject(str))
        }
        val rawStr = String(blob, Charsets.UTF_8)
        if (rawStr.trimStart().startsWith("{")) return fromJson(JSONObject(rawStr))
        if (blob.size >= 28 && passphrase.isNotEmpty()) {
            return fromJson(JSONObject(String(decryptGcm(blob, passphrase), Charsets.UTF_8)))
        }
        throw IllegalArgumentException("encrypted or invalid fctt://v1 link")
    }

    private fun decryptGcm(blob: ByteArray, passphrase: String): ByteArray {
        val salt = blob.copyOfRange(0, 16)
        val nonce = blob.copyOfRange(16, 28)
        val key = pbkdf2(passphrase, salt, 210000)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        return c.doFinal(blob.copyOfRange(28, blob.size))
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

    private fun fromOpenFlux(raw: String): Profile {
        val prefix = "openflux://v1/"
        require(raw.length <= 65536) { "OpenFlux: ссылка слишком长" }
        val text = raw.substring(prefix.length)
        val fragment = text.indexOf('#').takeIf { it >= 0 }
        val bodyRaw = if (fragment != null) text.substring(0, fragment) else text
        val label = if (fragment != null) runCatching { decodeComponent(text.substring(fragment + 1)) }.getOrDefault("") else ""
        val body = normalizeOpenFluxBody(bodyRaw)
        val packed = b64dSafe(body) ?: throw IllegalArgumentException("OpenFlux: некорректный base64")
        val plain = inflateAny(packed) ?: throw IllegalArgumentException("OpenFlux: не удалось распаковать конфигурацию")
        val o = JSONObject(String(plain, Charsets.UTF_8))
        val transports = o.optJSONArray("transports") ?: throw IllegalArgumentException("OpenFlux: нет transports")
        require(transports.length() in 1..16) { "OpenFlux: недопустимое число транспортов" }
        val secret = o.optString("secret")
        val negotiate = o.optBoolean("negotiate", false)
        val mode = o.optString("mode")
        if (mode.isNotEmpty()) {
            require(mode == "stream" && transports.length() == 1 && !negotiate && secret.isEmpty()) { "OpenFlux: неверный stream-профиль" }
        }
        if (transports.length() > 1) require(negotiate) { "OpenFlux: несколько транспортов требуют negotiate" }
        if (negotiate || secret.isNotEmpty()) require(secret.length >= 16) { "OpenFlux: secret короче 16 символов" }
        val allowed = setOf("yandex", "vyandex", "boards", "mailru", "cupsonline", "avito", "telemost", "direct")
        for (i in 0 until transports.length()) {
            val t = transports.optJSONObject(i) ?: throw IllegalArgumentException("OpenFlux: неверный транспорт")
            val type = t.optString("type")
            require(type in allowed) { "OpenFlux: неизвестный транспорт $type" }
            if (type == "direct") {
                require(t.optString("dial").isNotBlank() && negotiate) { "OpenFlux: direct требует dial и negotiate" }
            } else if (type != "telemost") {
                require(t.optString("url").isNotBlank()) { "OpenFlux: нет url транспорта $type" }
            }
        }
        val cfg = JSONObject(o.toString()).apply {
            remove("name"); remove("type"); remove("tag")
            if (optString("context") == "http://openflux") remove("context")
            if (optString("codec") == "batched") remove("codec")
        }
        val name = o.optString("name").ifBlank { o.optString("tag") }.ifBlank { label }.ifBlank { "OpenFlux" }
        var p = Profile(name = name, server = Server(password = secret), protocol = "openflux", method = "raw", carrierConfig = cfg.toString())
        for (i in 0 until transports.length()) {
            val t = transports.optJSONObject(i) ?: continue
            when (t.optString("type")) {
                "direct" -> {
                    val (h, port) = splitHostPort(t.optString("dial"), 56000)
                    p = p.copy(carrier = "direct", server = p.server.copy(host = h, port = port))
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

    private fun normalizeOpenFluxBody(s: String): String = buildString {
        for (c in s) when (c) {
            ' ', '\t', '\r', '\n', ' ', '​' -> {}
            '+' -> append('-')
            '/' -> append('_')
            else -> append(c)
        }
    }.trimEnd('=')

    private fun fromOpenFluxKey(raw: String): Profile {
        val query = parseQuery(raw.substringAfter('?', "")).mapValues { decodeComponent(it.value) }
        val encoded = query["data"] ?: throw IllegalArgumentException("OpenFlux Key: нет data")
        val body = normalizeOpenFluxBody(decodeComponent(encoded))
        val packed = b64dSafe(body) ?: throw IllegalArgumentException("OpenFlux Key: некорректный base64")
        val o = JSONObject(String(packed, Charsets.UTF_8))
        val name = o.optString("name").ifBlank { o.optString("tag") }.ifBlank { "OpenFlux Key" }
        val keys = listOf("transport", "doc_url", "doc_urls", "key_token", "control_url", "e2e_encryption", "max_token", "max_uid", "mtu")
        val cfg = JSONObject()
        for (k in keys) if (o.has(k)) cfg.put(k, o.get(k))
        if (!cfg.has("transport")) cfg.put("transport", "yandex")
        cfg.put("type", "openfluxkey")
        val transport = cfg.optString("transport").lowercase()
        require(transport in setOf("yandex", "volga", "max", "boards", "mailru", "mts", "telemost", "cupsonline", "avito", "yandex_multistream")) {
            "OpenFlux Key: неизвестный транспорт"
        }
        val doc = cfg.optString("doc_url").ifBlank { cfg.optJSONArray("doc_urls")?.optString(0).orEmpty() }
        val host = runCatching { URI(doc).host }.getOrNull().orEmpty()
        return Profile(
            name = name,
            server = Server(host = host, port = 443),
            protocol = "openfluxkey",
            method = "raw",
            carrierConfig = cfg.toString(),
        )
    }

    private fun fromQwdtt(raw: String): Profile {
        val low = raw.lowercase()
        if (low.startsWith("wdtt://")) {
            val value = raw.substring(7)
            val main = value.substringBefore('#')
            val label = if (value.contains('#')) decodeComponent(value.substringAfter('#')) else ""
            if (':' !in main) {
                val bytes = b64dSafe(main) ?: throw IllegalArgumentException("wdtt: некорректная ссылка")
                val json = JSONObject(String(bytes, Charsets.UTF_8))
                fun text(vararg keys: String) = keys.map { json.optString(it).trim() }.firstOrNull { it.isNotEmpty() }.orEmpty()
                val dtls = if (json.has("dtls")) json.optInt("dtls") else 56000
                require(text("ip", "add").isNotEmpty() && dtls in 1..65535) { "wdtt: нет адреса" }
                val peer = text("ip", "add")
                val cfg = JSONObject().apply {
                    put("type", "qwdtt"); put("legacy", true)
                    put("peer", "$peer:$dtls"); put("wg_port", dtls + 1); put("local_port", 9000)
                    put("password", text("pass", "id")); put("hashes", text("hash")); put("tag", text("name", "ps", "vpn"))
                    if (text("did").isNotEmpty()) put("device_id", text("did"))
                }
                return Profile(
                    name = cfg.optString("tag").ifBlank { label }.ifBlank { "WDTT $peer" },
                    server = Server(peer, dtls, 56003, cfg.optString("password")),
                    provider = "vk-anon", authMode = "hashes",
                    invite = cfg.optString("hashes"),
                    protocol = "qwdtt", method = "raw",
                    carrierConfig = cfg.toString(),
                )
            }
            val parts = main.split(':')
            require(parts.size in 5..6) { "wdtt: ожидается host:port:wg:local:password:hashes" }
            val dtls = parts[1].toIntOrNull() ?: throw IllegalArgumentException("wdtt: неверный порт")
            val wg = parts[2].toIntOrNull() ?: throw IllegalArgumentException("wdtt: неверный WG-порт")
            val local = parts[3].toIntOrNull() ?: throw IllegalArgumentException("wdtt: неверный локальный порт")
            val password = decodeComponent(parts[4])
            val hashes = if (parts.size == 6) decodeComponent(parts[5]) else ""
            val cfg = JSONObject().apply {
                put("type", "qwdtt"); put("legacy", true)
                put("peer", "${parts[0]}:$dtls")
                put("wg_port", if (wg == 0) dtls + 1 else wg)
                put("local_port", if (local == 0) 9000 else local)
                put("password", password); put("hashes", hashes); put("tag", label)
            }
            return Profile(
                name = label.ifBlank { "WDTT ${parts[0]}" },
                server = Server(parts[0], dtls, 56003, password),
                provider = "vk-anon", authMode = "hashes",
                invite = hashes,
                protocol = "qwdtt", method = "raw",
                carrierConfig = cfg.toString(),
            )
        }
        val normalized = raw.replaceFirst(Regex("(?i)^qwdtt:config"), "qwdtt://config")
        val query = parseQuery(normalized.substringAfter('?', "")).mapValues { decodeComponent(it.value) }
        val peer = query["peer"] ?: throw IllegalArgumentException("qwdtt: нет peer")
        val (host, port) = splitHostPort(peer, 56000)
        val rawPort = query["raw"]?.toIntOrNull() ?: query["raw_port"]?.toIntOrNull() ?: 56003
        val hashes = query["hashes"] ?: query["vkHashes"] ?: ""
        val name = query["name"]?.takeIf { it.isNotBlank() } ?: "qWDTT"
        val cfg = JSONObject().apply {
            put("type", "qwdtt")
            for ((k, v) in query) put(k, v)
        }
        return Profile(
            name = name,
            server = Server(host, port, rawPort, query["pass"] ?: query["password"].orEmpty()),
            provider = "vk",
            authMode = "account",
            invite = hashes,
            protocol = "qwdtt",
            method = "raw",
            workers = query["workers"]?.toIntOrNull() ?: 9,
            obfs = if (query["obfs"] == "video") "rtp-srtp" else "rtp-chacha",
            vkAccessToken = query["vk_access_token"].orEmpty(),
            maxToken = query["max_token"].orEmpty(),
            carrierConfig = cfg.toString(),
        )
    }

    private fun fromCsqtt(raw: String): Profile {
        val body = raw.substring(8).trim()
        if (body.startsWith("connect?", ignoreCase = true)) {
            return csqttFromQuery(parseQuery(body.substringAfter('?', "")))
        }
        val decrypted = decryptCipherBody(body, "csqtt-chiper-key")
        if (decrypted != null && (decrypted.contains("host=") || decrypted.contains("connect?"))) {
            val candidate = when {
                decrypted.startsWith("csqtt://connect?", true) -> decrypted.substringAfter('?', "")
                decrypted.startsWith("connect?", true) -> decrypted.substringAfter('?', "")
                decrypted.startsWith("csqtt://", true) -> decrypted.substring(8).substringAfter('?', "")
                else -> decrypted.substringAfter('?', decrypted)
            }
            return csqttFromQuery(parseQuery(candidate))
        }
        val rest = if (body.contains('@')) body.substringAfterLast('@') else body
        val secret = if (body.contains('@')) body.substringBeforeLast('@') else ""
        val (host, port) = splitHostPort(rest, 46000)
        require(host.isNotBlank()) { "csqtt: некорректная ссылка" }
        return Profile(
            name = "CSQTT $host",
            server = Server(host, port, 56003, secret),
            provider = "vk", authMode = "account",
            protocol = "csqtt", method = "raw",
            carrierConfig = JSONObject().put("type", "csqtt").put("server", host).put("server_port", port).put("password", secret).toString(),
        )
    }

    private fun csqttFromQuery(q: Map<String, String>): Profile {
        fun v(k: String) = decodeComponent(q[k] ?: "").trim()
        val version = v("v").ifBlank { "2" }
        require(version == "2") { "csqtt: неподдерживаемая версия ссылки $version" }
        val host = v("host")
        require(host.isNotBlank()) { "csqtt: нет host" }
        val port = v("peer").toIntOrNull()?.takeIf { it in 1..65535 } ?: throw IllegalArgumentException("csqtt: нет peer")
        val password = v("password")
        val hashes = parseHashes(q["hashes"]).take(6)
        val token = v("token")
        require(!(hashes.isNotEmpty() && token.isNotEmpty())) { "csqtt: token и hashes взаимоисключающие" }
        require(token.isEmpty() || token.none(Char::isWhitespace)) { "csqtt: неверный токен" }
        val name = v("name").ifBlank { v("remark") }.ifBlank { "CSQTT $host" }
        val csqttVersion = v("csqtt_version").ifBlank { "2.5.0" }
        val cfg = JSONObject().apply {
            put("type", "csqtt"); put("tag", name)
            put("server", host); put("server_port", port); put("password", password)
            put("hashes", JSONArray(hashes))
            put("hash_source", if (token.isNotEmpty()) "auto_js" else "manual")
            put("vk_anon_path", if (token.isNotEmpty()) "auto_js" else "vkcalls")
            if (token.isNotEmpty()) put("vk_access_token", token)
            put("csqtt_version", csqttVersion)
            v("device_id").takeIf { it.isNotBlank() }?.let { put("device_id", it) }
            put("turn_transport", v("turn_transport").ifBlank { "udp" })
            put("srtp_mode", v("srtp_mode").ifBlank { "auto" })
            put("obfs", "unified")
        }
        return Profile(
            name = name,
            server = Server(host, port, 56003, password),
            provider = "vk", authMode = "account",
            invite = hashes.joinToString(","),
            protocol = "csqtt", method = "raw",
            vkAccessToken = token,
            workers = v("workers").toIntOrNull() ?: 10,
            carrierConfig = cfg.toString(),
        )
    }

    private fun fromMrtt(raw: String): Profile {
        val body = raw.substring(7).trim()
        val plain = decryptCipherBody(body, "mrtt-chiper-key") ?: throw IllegalArgumentException("mrtt: не удалось расшифровать ссылку")
        if (plain.contains("://") || (!plain.contains("host=") && !plain.contains("connect?"))) throw IllegalArgumentException("mrtt: неверный формат")
        val q = parseQuery(if (plain.startsWith("connect?", true)) plain.substringAfter('?', "") else plain)
            .mapValues { decodeComponent(it.value) }
        val version = q["v"] ?: throw IllegalArgumentException("mrtt: нет версии")
        require(version == "2" || version == "3") { "mrtt: неподдерживаемая версия $version" }
        val host = q["host"]?.trim()?.trimStart('[')?.trimEnd(']').orEmpty()
        require(host.isNotBlank() && host !in setOf("0.0.0.0", "127.0.0.1", "::1", "localhost")) { "mrtt: неверный host" }
        val port = q["peer"]?.toIntOrNull()?.takeIf { it in 1..65535 } ?: throw IllegalArgumentException("mrtt: нет peer")
        val secret = q["password"].orEmpty()
        val name = (q["name"] ?: "MRTT $host").take(100)
        val cfg = JSONObject().apply {
            put("type", "mrtt"); put("tag", name)
            put("server", host); put("server_port", port); put("password", secret)
            q["sa"]?.takeIf { it.isNotBlank() }?.let { put("server_access", it) }
            q["binding"]?.takeIf { it.isNotBlank() }?.let { put("binding", it) }
            put("workers", (q["workers"]?.toIntOrNull() ?: 9).coerceIn(1, 100))
            q["client"]?.toIntOrNull()?.takeIf { it in 1..65535 }?.let { put("client_port", it) }
            q["dk"]?.let { put("diag_key", it.take(512)) }
            var provider = "vk"
            val access = runCatching { JSONObject(q["sa"] ?: "") }.getOrNull()
            val binding = runCatching { JSONObject(q["binding"] ?: "") }.getOrNull()
            if (binding != null) {
                provider = binding.optString("selected").ifBlank { binding.optString("provider") }.ifBlank { "vk" }
                if (binding.has("server_selected")) put("use_server", binding.optBoolean("server_selected"))
            } else {
                if (access?.has("server_selected") == true) put("use_server", access.optBoolean("server_selected"))
                val p = access?.optString("prov").orEmpty()
                provider = if (p == "vk" || p == "max") p else if (q["max"] != null || q["transport"] == "max") "max" else "vk"
            }
            put("provider", provider)
        }
        return Profile(
            name = name,
            server = Server(host, port, 56003, secret),
            provider = if (providerOf(cfg) == "max") "max" else if (providerOf(cfg) == "teams") "vk-teams" else "vk",
            authMode = "account",
            protocol = "mrtt", method = "raw",
            workers = cfg.optInt("workers", 9),
            carrierConfig = cfg.toString(),
        )
    }

    private fun providerOf(cfg: JSONObject): String = cfg.optString("provider", "vk")

    private fun fromFreeturn(raw: String): Profile {
        val packed = b64dSafe(raw.substring(11).trim()) ?: throw IllegalArgumentException("freeturn: некорректный base64")
        val o = JSONObject(String(packed, Charsets.UTF_8))
        if (o.has("v") && o.optInt("v") != 1) throw IllegalArgumentException("freeturn: неподдерживаемая версия")
        val (host, port) = splitHostPort(o.optString("peer"), 56000)
        require(host.isNotBlank()) { "freeturn: нет peer" }
        val provider = o.optString("provider").ifBlank { "vk" }
        val links = o.optString("vk").ifBlank { o.optString("links") }
        val name = o.optString("name").ifBlank { "FreeTurn" }
        val cfg = JSONObject().apply {
            put("type", "freeturn"); put("name", name)
            put("server", host); put("server_port", port)
            put("provider", provider)
            put("relay_transport", o.optString("transport").ifBlank { "tcp" })
            put("tunnel_mode", o.optString("mode").ifBlank { "udp" })
            put("bond", o.optBoolean("bond"))
            put("obf_profile", o.optString("obf").ifBlank { "none" })
            put("obf_key", o.optString("key"))
            put("obf_timing", o.optInt("timing"))
            put("client_id", o.optString("cid"))
            put("dns_mode", o.optString("dns").ifBlank { "auto" })
            put("dns_servers", o.optString("dnss"))
            put("manual_captcha", o.optBoolean("mcap"))
            put("links", links)
            put("wg_config", o.optString("wg"))
            if (o.optInt("n") != 0) put("threads", o.optInt("n"))
            if (o.optInt("spc") != 0) put("streams_per_cred", o.optInt("spc"))
            if (o.has("kcp")) put("kcp", o.get("kcp"))
            if (o.has("password")) put("password", o.optString("password"))
        }
        return Profile(
            name = name,
            server = Server(host, port, 56003, o.optString("password")),
            carrier = if (provider == "direct") "direct" else "turn",
            provider = if (provider == "direct") "manual" else "vk",
            authMode = "hashes",
            invite = links,
            protocol = "freeturn", method = "raw",
            carrierConfig = cfg.toString(),
        )
    }

    private fun fromOlcrtc(raw: String): Profile {
        require(raw.length <= 16384) { "olcRTC: ссылка слишком длинная" }
        val text = raw.substring(9)
        val question = text.indexOf('?')
        val at = text.indexOf('@', question + 1)
        require(question >= 1 && at > question) { "olcRTC: неверный формат" }
        val hash = olcrtcKeyStart(text, at)
        require(hash > at) { "olcRTC: нет ключа" }
        val provider = text.substring(0, question).trim().lowercase()
        val tail = text.substring(hash + 1)
        val dollar = tail.indexOf('$')
        val keyEnd = if (dollar < 0) tail.length else dollar
        val percent = tail.substring(0, keyEnd).indexOf('%')
        val key = tail.substring(0, if (percent < 0) keyEnd else percent).trim()
        require(key.matches(Regex("[0-9a-fA-F]{64}"))) { "olcRTC: ключ должен быть 64 hex-символа" }
        val room = decodeComponent(text.substring(at + 1, hash).trim())
        var spec = text.substring(question + 1, at).trim()
        val bracket = spec.indexOf('<')
        val opts = JSONObject()
        if (bracket >= 0) {
            require(spec.endsWith(">")) { "olcRTC: неверные options" }
            val query = spec.substring(bracket + 1, spec.length - 1)
            for ((k, v) in parseQuery(query)) {
                val option = decodeComponent(k).trim().lowercase()
                if (option !in setOf("video-bitrate", "video-hw")) opts.put(option, decodeComponent(v).trim())
            }
            spec = spec.substring(0, bracket).trim()
        }
        val transport = mapOf("dc" to "datachannel", "data" to "datachannel", "vp8" to "vp8channel", "sei" to "seichannel", "video" to "videochannel")[spec.lowercase()] ?: spec.lowercase()
        require(provider in setOf("jitsi", "telemost", "wbstream", "vkcalls", "vkteams", "mtslink", "dion", "salutejazz", "max", "ktalk")) { "olcRTC: неизвестный провайдер" }
        require(transport in setOf("datachannel", "vp8channel", "seichannel", "videochannel")) { "olcRTC: неизвестный транспорт" }
        val name = if (dollar < 0) "" else decodeComponent(tail.substring(dollar + 1).trim())
        val cfg = JSONObject().apply {
            put("type", "olcrtc"); put("provider", provider); put("transport", transport)
            put("room", room); put("key", key); put("name", name)
            put("dns", "8.8.8.8:53")
            if (opts.length() > 0) put("options", opts)
            put("device_id", UUID.randomUUID().toString())
        }
        val url = if (room.startsWith("https://", true)) room else "https://$room"
        return if (provider == "telemost") {
            Profile(
                name = name.ifBlank { "Telemost" },
                carrier = "telemost",
                room = Room(url = if (room.startsWith("http", true)) room else "https://telemost.yandex.ru/j/$room"),
                server = Server(host = runCatching { URI(url).host }.getOrNull().orEmpty(), password = key),
                protocol = "olcrtc", method = "turn",
                carrierConfig = cfg.toString(),
            )
        } else {
            val host = runCatching { URI(url).host }.getOrNull().orEmpty()
            Profile(
                name = name.ifBlank { "$provider / $transport" },
                provider = if (provider == "jitsi") "jitsi" else "manual",
                authMode = if (provider == "jitsi") "room" else "account",
                invite = room,
                jitsiRoom = room,
                server = Server(host = host, port = 443, password = key),
                protocol = "olcrtc", method = "turn",
                carrierConfig = cfg.toString(),
            )
        }
    }

    private fun olcrtcKeyStart(text: String, at: Int): Int {
        var i = text.indexOf('#', at + 1)
        val first = i
        while (i >= 0) {
            val end = i + 65
            if (end <= text.length && (i + 1 until end).all { text[it].isDigit() || text[it].lowercaseChar() in 'a'..'f' }) {
                val rest = text.substring(end).trimStart()
                if (rest.isEmpty() || rest[0] == '%' || rest[0] == '$') return i
            }
            i = text.indexOf('#', i + 1)
        }
        return first
    }

    private fun decryptCipherBody(body: String, seed: String): String? {
        val blob = b64dSafe(body) ?: return null
        if (blob.size < 28) return null
        return runCatching {
            val key = MessageDigest.getInstance("SHA-256").digest(seed.toByteArray(Charsets.UTF_8))
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, blob, 0, 12))
            String(c.doFinal(blob, 12, blob.size - 12), Charsets.UTF_8)
        }.getOrNull()
    }

    private fun parseHashes(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return raw.split('+').mapNotNull { part ->
            val v = decodeComponent(part).substringAfterLast("join/").substringBefore('?').substringBefore('#').trim('/')
            v.takeIf { it.length >= 16 && it.none(Char::isWhitespace) }
        }.distinct()
    }

    private fun parseQuery(raw: String): Map<String, String> {
        val result = linkedMapOf<String, String>()
        val text = raw.replace("&amp;", "&")
        for (part in text.split(Regex("[&;]"))) {
            if (part.isBlank()) continue
            val at = part.indexOf('=')
            if (at <= 0) continue
            val key = decodeComponent(part.substring(0, at))
            val value = part.substring(at + 1)
            if (key.isNotBlank()) result[key] = value
        }
        return result
    }

    private fun decodeComponent(s: String): String = runCatching { URLDecoder.decode(s, "UTF-8") }.getOrDefault(s)

    private fun splitHostPort(s: String, defaultPort: Int): Pair<String, Int> {
        val t = s.trim()
        if (t.isEmpty()) return "" to defaultPort
        if (t.startsWith("[")) {
            val end = t.indexOf(']')
            if (end > 0) {
                val host = t.substring(1, end)
                val port = t.substring(end + 1).removePrefix(":").toIntOrNull() ?: defaultPort
                return host to port
            }
        }
        val colon = t.lastIndexOf(':')
        if (colon > 0 && t.indexOf(':') == colon) {
            val port = t.substring(colon + 1).toIntOrNull()
            if (port != null) return t.substring(0, colon) to port
        }
        return t to defaultPort
    }

    private fun b64e(b: ByteArray): String = Base64.encodeToString(b, FLAGS)

    private fun b64d(s: String): ByteArray {
        return runCatching { Base64.decode(s, FLAGS) }
            .recoverCatching { Base64.decode(s, Base64.URL_SAFE) }
            .recoverCatching { Base64.decode(s, Base64.DEFAULT) }
            .getOrThrow()
    }

    private fun b64dSafe(s: String): ByteArray? {
        val clean = s.replace("\n", "").replace("\r", "").replace(" ", "").trim().trimEnd('=')
        if (clean.isEmpty()) return null
        return runCatching { Base64.decode(clean, FLAGS) }
            .recoverCatching { Base64.decode(clean, Base64.URL_SAFE) }
            .recoverCatching { Base64.decode(clean, Base64.DEFAULT) }
            .getOrNull()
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
