package dev.framecraft.app.connect
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import java.util.Base64

object VpnConfigParser {
    const val CLOUDFLARE_WARP_PUBKEY = "bmXOC+F1FxEMF9dyiK2H5/1SUtzH0JuVo51h2wPfgyo="
    const val MAX_BYTES = 64 * 1024

    fun parse(rawText: String, fallbackLabel: String = ""): Result<ParsedVpnConfig> {
        val cleaned = rawText.removePrefix("\uFEFF")
        if (cleaned.isBlank()) return Result.failure(IllegalArgumentException(UiText.get(R.string.ui_pustoy_fayl)))
        if (cleaned.toByteArray(Charsets.UTF_8).size > MAX_BYTES) {
            return Result.failure(IllegalArgumentException(UiText.get(R.string.ui_fayl_bolshe_64_kb)))
        }
        val iface = LinkedHashMap<String, String>()
        val peer = LinkedHashMap<String, String>()
        var section = ""
        cleaned.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#") || line.startsWith(";")) return@forEach
            if (line.startsWith("[") && line.endsWith("]")) {
                section = line.substring(1, line.length - 1).trim().lowercase()
                return@forEach
            }
            val eq = line.indexOf('=')
            if (eq <= 0) return@forEach
            val key = line.substring(0, eq).trim().lowercase()
            val value = line.substring(eq + 1).trim()
            if (value.isEmpty()) return@forEach
            when (section) {
                "interface" -> iface[key] = value
                "peer" -> peer[key] = value
            }
        }
        val privateKey = iface["privatekey"].orEmpty()
        if (!Keys.isValid(privateKey)) return Result.failure(IllegalArgumentException(UiText.get(R.string.ui_nevernyy_privatnyy_klyuch)))
        val publicKey = peer["publickey"].orEmpty()
        if (!Keys.isValid(publicKey)) return Result.failure(IllegalArgumentException(UiText.get(R.string.ui_nevernyy_publichnyy_klyuch)))
        val psk = peer["presharedkey"].orEmpty()
        if (psk.isNotEmpty() && !Keys.isValid(psk)) return Result.failure(IllegalArgumentException(UiText.get(R.string.ui_nevernyy_psk)))
        val endpoint = peer["endpoint"].orEmpty().trim()
        if (!Endpoint.isValid(endpoint)) return Result.failure(IllegalArgumentException(UiText.get(R.string.ui_nevernyy_endpoint)))
        var v4 = ""
        var v6 = ""
        iface["address"].orEmpty().split(',').forEach { token ->
            val ip = token.trim().substringBefore('/').trim()
            if (ip.isEmpty()) return@forEach
            if (ip.contains(':') && v6.isEmpty()) v6 = ip
            else if (v4.isEmpty() && ip.matches(Regex("\\d{1,3}(\\.\\d{1,3}){3}"))) v4 = ip
        }
        if (v4.isEmpty()) v4 = "172.16.0.2"
        val dns = iface["dns"].orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }
        val mtu = iface["mtu"]?.toIntOrNull()?.coerceIn(576, 1500) ?: 1280
        val reservedRaw = peer["reserved"].orEmpty()
            .ifBlank { iface["reserved"].orEmpty() }
            .ifBlank { peer["clientid"].orEmpty() }
            .ifBlank { iface["clientid"].orEmpty() }
            .ifBlank { iface["client_id"].orEmpty() }
        val reserved = parseReserved(reservedRaw)
        val jmin = iface["jmin"]?.toIntOrNull()?.coerceIn(0, 1024) ?: 0
        val jmaxRaw = iface["jmax"]?.toIntOrNull()?.coerceIn(0, 1024) ?: 0
        val awg = AwgParams(
            jc = iface["jc"]?.toIntOrNull()?.coerceIn(0, 12) ?: 0,
            jmin = jmin,
            jmax = jmaxRaw.coerceAtLeast(jmin),
            s1 = iface["s1"]?.toIntOrNull()?.coerceIn(0, 512) ?: 0,
            s2 = iface["s2"]?.toIntOrNull()?.coerceIn(0, 512) ?: 0,
            s3 = iface["s3"]?.toIntOrNull()?.coerceIn(0, 512) ?: 0,
            s4 = iface["s4"]?.toIntOrNull()?.coerceIn(0, 512) ?: 0,
            h1 = parseMagicHeader(iface["h1"], 1L),
            h2 = parseMagicHeader(iface["h2"], 2L),
            h3 = parseMagicHeader(iface["h3"], 3L),
            h4 = parseMagicHeader(iface["h4"], 4L),
            i1 = iface["i1"].orEmpty().trim(),
            i2 = iface["i2"].orEmpty().trim(),
            i3 = iface["i3"].orEmpty().trim(),
            i4 = iface["i4"].orEmpty().trim(),
            i5 = iface["i5"].orEmpty().trim(),
            contentPaddingAddition = iface["contentpaddingaddition"].orEmpty().trim(),
            maxHandshakeAttempts = iface["maxhandshakeattempts"].orEmpty().trim(),
            keepaliveTimeout = iface["keepalivetimeout"].orEmpty().trim(),
            rejectAfterTime = iface["rejectaftertime"].orEmpty().trim(),
            rekeyAfterTime = iface["rekeyaftertime"].orEmpty().trim(),
            rekeyTimeout = iface["rekeytimeout"].orEmpty().trim(),
            randomTrailers = iface["randomtrailers"].equals("on", true) || iface["randomtrailers"] == "true",
            disableCookies = iface["disablecookies"].equals("on", true) || iface["disablecookies"] == "true",
        )
        val isWarp = publicKey == CLOUDFLARE_WARP_PUBKEY || endpoint.contains("cloudflareclient.com")
        val label = fallbackLabel.trim().removeSuffix(".conf").take(48).ifBlank {
            if (isWarp) "WARP · $endpoint" else endpoint
        }
        return Result.success(
            ParsedVpnConfig(
                label = label,
                privateKey = privateKey,
                peerPublicKey = publicKey,
                presharedKey = psk,
                addressV4 = v4,
                addressV6 = v6,
                endpoint = endpoint,
                dns = dns,
                mtu = mtu,
                reserved = reserved,
                awg = awg,
                isWarp = isWarp,
            ),
        )
    }

    private fun parseMagicHeader(raw: String?, fallback: Long): Long {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return fallback
        val parsed = trimmed.substringBefore('-').trim().toLongOrNull() ?: return fallback
        return parsed.coerceIn(1L, 0xFFFF_FFFFL)
    }

    fun parseReserved(raw: String): List<Int> {
        val s = raw.trim()
        if (s.isEmpty()) return listOf(0, 0, 0)
        val parts = s.split(',')
        if (parts.size == 3) {
            val nums = parts.map { it.trim().toIntOrNull() }
            if (nums.all { it != null && it in 0..255 }) return nums.map { it!! }
        }
        runCatching {
            val dec = Base64.getDecoder().decode(s)
            if (dec.size == 3) return dec.map { it.toInt() and 0xff }
        }
        if (s.matches(Regex("[0-9a-fA-F]{6}"))) {
            return listOf(
                s.substring(0, 2).toInt(16),
                s.substring(2, 4).toInt(16),
                s.substring(4, 6).toInt(16),
            )
        }
        return listOf(0, 0, 0)
    }

    fun toIni(parsed: ParsedVpnConfig): String = buildString {
        appendLine("[Interface]")
        appendLine("PrivateKey = ${parsed.privateKey}")
        appendLine("Address = ${parsed.addressV4}/32" + if (parsed.addressV6.isNotBlank()) ", ${parsed.addressV6}/128" else "")
        if (parsed.dns.isNotEmpty()) appendLine("DNS = ${parsed.dns.joinToString(", ")}")
        appendLine("MTU = ${parsed.mtu}")
        parsed.awg.toIni().forEach { appendLine(it) }
        appendLine()
        appendLine("[Peer]")
        appendLine("PublicKey = ${parsed.peerPublicKey}")
        if (parsed.presharedKey.isNotBlank()) appendLine("PresharedKey = ${parsed.presharedKey}")
        appendLine("Endpoint = ${parsed.endpoint}")
        if (parsed.reserved.any { it != 0 }) appendLine("Reserved = ${parsed.reserved.joinToString(", ")}")
        appendLine("AllowedIPs = 0.0.0.0/0, ::/0")
        appendLine("PersistentKeepalive = 25")
    }
}

