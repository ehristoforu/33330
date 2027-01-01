package dev.framecraft.app.data
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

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

private val DNS_TYPES = setOf("dnstt", "vaydns", "slipstream", "masterdns", "stormdns", "cottendns", "soar")
private val DNS_RECORD_TYPES = setOf("txt", "cname", "a", "aaaa", "mx", "ns", "srv", "null", "caa")
private val DNS_BACKENDS = setOf("socks", "ssh", "shadowsocks")

private fun dnsProfile(protocol: String, type: String, name: String, domain: String, cfg: JSONObject): Profile {
    require(type in DNS_TYPES) { UiText.get(R.string.ui_dns_profil_neizvestnyy_tip, type) }
    require(domain.isNotBlank() && domain.length <= 253 && domain.none { it.isWhitespace() || it == '/' }) { UiText.get(R.string.ui_dns_profil_nevernyy_domen) }
    cfg.put("type", type)
    if (!cfg.has("domain")) cfg.put("domain", domain)
    val host = if (domain.contains(',')) domain.substringBefore(',') else domain
    return Profile(
        name = name.ifBlank { "$protocol / ${domain.substringBefore(',')}" },
        server = Server(host = host, password = cfg.optString("mkey").ifBlank { cfg.optString("pubkey") }),
        protocol = protocol, method = "raw",
        carrierConfig = cfg.toString(),
    )
}

internal fun fromDnst(raw: String): Profile {
    val scheme = raw.substringBefore("://").lowercase()
    val rest = raw.substringAfter("://")
    val fragment = rest.indexOf('#')
    val name = if (fragment >= 0) decodeComponent(rest.substring(fragment + 1).trim()) else ""
    val content = if (fragment >= 0) rest.substring(0, fragment) else rest
    val decoded = runCatching { JSONObject(String(b64dSafe(content.trim()) ?: error("no base64"), Charsets.UTF_8)) }.getOrNull()
    if (decoded != null && (decoded.has("transport") || decoded.optString("schema") == "whitedns.profile")) {
        if (decoded.optString("schema") == "whitedns.profile") return parseWhiteDnsJson(decoded, "")
        val transport = decoded.optJSONObject("transport") ?: throw IllegalArgumentException(UiText.get(R.string.ui_dnst_net_transport))
        val type = transport.optString("type").lowercase()
        val cfg = JSONObject()
        for (key in transport.keys()) if (key != "type") cfg.put(key, transport.get(key))
        cfg.put("type", type)
        val tag = decoded.optString("tag")
        decoded.optJSONObject("backend")?.let { if (it.length() > 0) cfg.put("backend", it) }
        decoded.optJSONArray("resolvers")?.let { cfg.put("resolvers", it) }
        if (type !in setOf("masterdns", "cottendns", "soar") && !cfg.has("backend")) cfg.put("backend", JSONObject().put("type", "socks"))
        val address = cfg.optString("domain").trim().trimEnd('.')
        return dnsProfile(schemeToProtocol(scheme, type), type, name.ifBlank { tag }, address, cfg)
    }
    if (!content.contains('/')) throw IllegalArgumentException(UiText.get(R.string.ui_dnst_nekorrektnaya_ssylka))
    val slash = content.indexOf('/')
    val domain = content.substring(0, slash).trim().trimEnd('.')
    val tail = content.substring(slash + 1)
    val path = tail.substringBefore('?').trim('/')
    val parts = path.split('/')
    require(parts.size >= 2) { UiText.get(R.string.ui_dnst_nevernyy_put) }
    val type = parts[0].lowercase()
    val backendType = parts[1].lowercase()
    require(backendType in DNS_BACKENDS) { UiText.get(R.string.ui_dnst_neizvestnyy_backend) }
    val q = parseQuery(tail.substringAfter('?', "")).mapValues { decodeComponent(it.value) }
    val cfg = JSONObject().put("type", type).put("domain", domain)
    q["pubkey"]?.takeIf { it.isNotBlank() }?.let { cfg.put("pubkey", it.trim()) }
    q["cert"]?.takeIf { it.isNotBlank() }?.let { cfg.put("cert", it) }
    q["record-type"]?.takeIf { it.isNotBlank() }?.let { cfg.put("record_type", it.trim().lowercase()) }
    q["idle-timeout"]?.takeIf { it.isNotBlank() }?.let { cfg.put("idle_timeout", it.trim()) }
    q["keepalive"]?.takeIf { it.isNotBlank() }?.let { cfg.put("keepalive", it.trim()) }
    q["mkey"]?.takeIf { it.isNotBlank() }?.let { cfg.put("mkey", it.trim()) }
    q["dnstt-compat"]?.let { cfg.put("dnstt_compat", it.equals("1", true) || it.equals("true", true)) }
    q["clientid-size"]?.toIntOrNull()?.let { cfg.put("clientid_size", it) }
    q["encryption"]?.toIntOrNull()?.let { cfg.put("encryption", it) }
    val backend = JSONObject().put("type", backendType)
    for (key in listOf("user", "password", "pk", "method")) q[key]?.takeIf { it.isNotBlank() }?.let { backend.put(key, it) }
    cfg.put("backend", backend)
    if (type == "dnstt" || type == "vaydns") require(cfg.optString("pubkey").matches(Regex("[0-9a-fA-F]{64}"))) { UiText.get(R.string.ui_dnst_nekorrektnyy_pubkey) }
    return dnsProfile(schemeToProtocol(scheme, type), type, name, domain, cfg)
}

private fun schemeToProtocol(scheme: String, type: String): String = when (scheme) {
    "slipnet" -> "slipnet"
    "stormdns" -> "stormdns"
    "cottendns" -> "cottendns"
    "soar" -> "soar"
    "masterdns" -> "masterdns"
    else -> type
}

private data class ResolverToken(val host: String, val port: Int, val flag: String)

private fun parseResolverToken(item: String): ResolverToken? {
    val text = item.trim()
    if (text.isEmpty()) return null
    if (text.startsWith("[")) {
        val end = text.indexOf(']')
        if (end <= 1) return null
        val host = text.substring(1, end).trim()
        val rest = text.substring(end + 1).trimStart(':').split(':')
        val port = rest.getOrNull(0)?.toIntOrNull()?.coerceIn(1, 65535) ?: 53
        return if (host.isBlank()) null else ResolverToken(host, port, rest.getOrNull(1).orEmpty())
    }
    val parts = text.split(':')
    return when {
        parts.size > 3 && parts[1].toIntOrNull() == null -> ResolverToken(text, 53, "")
        parts.size >= 3 -> {
            val port = parts[1].toIntOrNull()?.coerceIn(1, 65535) ?: 53
            if (parts[0].isBlank()) null else ResolverToken(parts[0].trim(), port, parts[2].trim())
        }
        parts.size == 2 -> {
            val port = parts[1].toIntOrNull()?.coerceIn(1, 65535)
            when {
                port != null && parts[0].isNotBlank() -> ResolverToken(parts[0].trim(), port, "")
                parts[0].isBlank() && port != null -> ResolverToken(text, 53, "")
                else -> ResolverToken(text, 53, "")
            }
        }
        else -> ResolverToken(text, 53, "")
    }
}

private fun resolverText(token: ResolverToken, mode: String): String? {
    if (token.host.isBlank()) return null
    return if (mode == "dot") "tls://${token.host}:${if (token.port == 53) 853 else token.port}"
    else if (token.port == 53) token.host else "${token.host}:${token.port}"
}

internal fun fromSlipnet(raw: String): Profile {
    val bytes = b64dSafe(raw.substring("slipnet://".length)) ?: throw IllegalArgumentException(UiText.get(R.string.ui_slipnet_nekorrektnyy_base64))
    return fromSlipnetFields(String(bytes, Charsets.UTF_8))
}

internal fun fromSlipnetEnc(raw: String, key: ByteArray?): Profile =
    fromSlipnetFields(SlipnetCrypto.decryptLink(raw, key))

private fun fromSlipnetFields(plain: String): Profile {
    val f = plain.split('|')
    require(f.size >= 11) { UiText.get(R.string.ui_slipnet_korotkaya_ssylka) }
    fun field(i: Int) = f.getOrNull(i).orEmpty()
    fun b64(i: Int) = field(i).takeIf { it.isNotEmpty() }?.let { b64dSafe(it)?.toString(Charsets.UTF_8) }.orEmpty()
    fun resolversFrom(text: String): JSONArray {
        val out = JSONArray()
        for (item in text.split(',')) {
            val token = parseResolverToken(item) ?: continue
            resolverText(token, field(22))?.let { out.put(it) }
        }
        return out
    }
    val resolversHidden = field(36) == "1"
    val resolverSource = if (resolversHidden && field(37).isNotBlank()) field(37) else field(4)
    if (field(1) == "soar") {
        val cfg = JSONObject().put("type", "soar").put("domain", field(3)).put("pubkey", field(11)).put("resolvers", resolversFrom(resolverSource))
        return dnsProfile("soar", "soar", field(2), field(3), cfg)
    }
    val pair = mapOf(
        "dnstt" to ("dnstt" to "socks"), "dnstt_ssh" to ("dnstt" to "ssh"),
        "vaydns" to ("vaydns" to "socks"), "vaydns_ssh" to ("vaydns" to "ssh"),
        "ss" to ("slipstream" to "socks"), "slipstream_ssh" to ("slipstream" to "ssh"),
    )[field(1).lowercase()] ?: throw IllegalArgumentException(UiText.get(R.string.ui_slipnet_neizvestnyy_tip))
    val (type, backendType) = pair
    val cfg = JSONObject().put("type", type).put("domain", field(3))
    if (field(22) == "doh" && field(21).startsWith("https://")) {
        cfg.put("resolvers", JSONArray().put(field(21)))
    } else {
        cfg.put("resolvers", resolversFrom(resolverSource))
    }
    if (type != "slipstream") cfg.put("pubkey", field(11))
    if (type == "slipstream") {
        val resolverAuthoritative = resolverSource.split(',').any { parseResolverToken(it)?.flag == "1" }
        cfg.put("authoritative", field(5) == "1" || resolverAuthoritative)
        field(6).toIntOrNull()?.let { cfg.put("keep_alive_interval", it) }
        if (field(7) in setOf("bbr", "dcubic")) cfg.put("congestion_control", field(7))
    }
    if (type == "vaydns") {
        cfg.put("dnstt_compat", field(41) == "1")
        field(42).takeIf { it in DNS_RECORD_TYPES }?.let { cfg.put("record_type", it) }
        field(49).toIntOrNull()?.takeIf { it > 0 }?.let { cfg.put("clientid_size", it) }
    }
    val backend = JSONObject().put("type", backendType)
    if (backendType == "ssh") {
        backend.put("user", field(15)); backend.put("password", field(16))
        b64(24).takeIf { it.isNotBlank() }?.let { backend.put("pk", it) }
    } else {
        if (field(12).isNotEmpty()) backend.put("user", field(12))
        if (field(13).isNotEmpty()) backend.put("password", field(13))
    }
    cfg.put("backend", backend)
    return dnsProfile("slipnet", type, field(2), field(3), cfg)
}

internal fun fromWhiteDns(raw: String, schemeHint: String): Profile {
    val body = raw.substringAfter("://")
    val payload = body.substringBefore('#').substringBefore('?').trim()
    val json = runCatching { JSONObject(String(b64dSafe(payload) ?: error("no base64"), Charsets.UTF_8)) }.getOrNull()
        ?: runCatching { JSONObject(payload) }.getOrNull()
        ?: throw IllegalArgumentException(UiText.get(R.string.ui_whitedns_nekorrektnyy_klyuch))
    return parseWhiteDnsJson(json, schemeHint.ifBlank { raw.substringBefore("://").lowercase() })
}

private fun parseWhiteDnsJson(json: JSONObject, schemeHint: String): Profile {
    require(json.optString("schema") == "whitedns.profile") { UiText.get(R.string.ui_whitedns_nevernaya_shema) }
    val importType = json.optString("import_type").lowercase()
    val scheme = schemeHint.ifBlank { importType }
    val profile = json.optJSONObject("profile") ?: throw IllegalArgumentException(UiText.get(R.string.ui_whitedns_net_profile))
    val server = profile.optJSONObject("server") ?: throw IllegalArgumentException(UiText.get(R.string.ui_whitedns_net_server))
    val domains = mutableListOf<String>()
    server.optJSONArray("domains")?.let { a -> for (i in 0 until a.length()) a.optString(i).trim().takeIf { it.isNotEmpty() }?.let { domains.add(it) } }
    if (domains.isEmpty()) server.optString("domain").trim().takeIf { it.isNotEmpty() }?.let { domains.add(it) }
    if (domains.isEmpty()) profile.optString("domain").trim().takeIf { it.isNotEmpty() }?.let { domains.add(it) }
    require(domains.isNotEmpty()) { UiText.get(R.string.ui_whitedns_net_domena) }
    val name = profile.optString("name").ifBlank { profile.optString("tag") }.trim()
    if (scheme == "soar" || importType == "soar") {
        val zone = dev.framecraft.app.carrier.SoarConfig.normalizeZone(domains.first())
        require(dev.framecraft.app.carrier.SoarConfig.isValidZone(zone)) { UiText.get(R.string.ui_soar_nevernyy_domen_f6a988) }
        val keyText = server.optString("public_key").ifBlank { server.optString("pubkey") }.trim()
        val key = dev.framecraft.app.carrier.SoarConfig.publicKey(keyText)
            ?: throw IllegalArgumentException(UiText.get(R.string.ui_soar_nekorrektnyy_publichnyy_klyuch_2d841e))
        val rawResolvers = profile.optJSONArray("resolvers") ?: server.optJSONArray("resolvers")
        val resolvers = JSONArray()
        if (rawResolvers != null) {
            for (i in 0 until rawResolvers.length()) {
                val value = rawResolvers.optString(i).trim()
                if (value.isEmpty()) continue
                val normalized = dev.framecraft.app.carrier.SoarConfig.normalizeResolver(value)
                    ?: throw IllegalArgumentException(UiText.get(R.string.ui_soar_nevernyy_rezolver))
                if (resolvers.length() == 0 || (0 until resolvers.length()).none { resolvers.optString(it) == normalized }) {
                    resolvers.put(normalized)
                }
            }
        }
        if (resolvers.length() == 0) resolvers.put("1.1.1.1")
        val settings = dev.framecraft.app.carrier.SoarConfig.normalize(profile.optJSONObject("soarSettings"))
        val cfg = JSONObject()
            .put("type", "soar")
            .put("domain", zone)
            .put("pubkey", java.util.Base64.getEncoder().encodeToString(key))
            .put("resolvers", resolvers)
            .put("soar", settings)
        return dnsProfile("soar", "soar", name, zone, cfg)
    }
    val key = server.optString("encryption_key").ifBlank { server.optString("encryptionKey").ifBlank { server.optString("mkey") } }
    val method = when {
        server.has("encryption_method") -> server.optInt("encryption_method")
        server.has("encryptionMethod") -> server.optInt("encryptionMethod")
        else -> 1
    }
    val isCotten = scheme == "cottendns" || importType == "cottendns"
    val isStorm = scheme == "stormdns" || importType == "stormdns"
    val type = if (isCotten) "cottendns" else if (isStorm) "stormdns" else "masterdns"
    val protocol = type
    val cfg = JSONObject().put("type", type).put("domain", domains.joinToString(",")).put("mkey", key).put("encryption", method)
    (profile.optJSONArray("resolvers") ?: server.optJSONArray("resolvers"))?.let { cfg.put("resolvers", it) }
    if (isCotten) profile.optJSONObject("cottenSettings")?.let { cfg.put("cotten", it) }
    return dnsProfile(protocol, type, name, domains.joinToString(","), cfg)
}
