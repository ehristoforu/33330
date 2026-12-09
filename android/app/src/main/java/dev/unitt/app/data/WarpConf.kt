package dev.unitt.app.data

import java.security.SecureRandom

/** Генерация ini WARP под выбранную версию протокола (WG / AmneziaWG). */
object WarpConf {
    val versions: List<Pair<String, String>> = listOf(
        "wg" to "WireGuard",
        "1.5" to "AmneziaWG 1.5",
        "2.0" to "AmneziaWG 2.0",
        "3.0" to "AmneziaWG 3.0",
        "3.1" to "AmneziaWG 3.1",
    )

    val i1Types: List<String> = listOf("Auto", "DNS", "SIP", "STUN", "TLS", "QUIC", "static")

    val endpoints: List<Pair<String, String>> = listOf(
        "☁️ Cloudflare 4500" to "engage.cloudflareclient.com:4500",
        "☁️ Cloudflare 500" to "engage.cloudflareclient.com:500",
        "☁️ Cloudflare 2408" to "engage.cloudflareclient.com:2408",
        "☁️ 162.159.192.1" to "162.159.192.1:4500",
        "☁️ 162.159.192.16" to "162.159.192.16:1701",
        "☁️ 8.6.112.1" to "8.6.112.1:4500",
        "☁️ 188.114.96.1" to "188.114.96.1:2408",
        "☁️ 188.114.97.66" to "188.114.97.66:4500",
        "☁️ 188.114.96.125" to "188.114.96.125:4500",
        "🇫🇮 РосТуннель" to "compup.ahpc.fi:500",
        "🇵🇱 LTE Польша" to "tel.pl.tribukvy.ltd:4500",
        "🇫🇮 LTE Финляндия" to "tel.fi.tribukvy.ltd:4500",
        "🇩🇪 LTE Германия" to "tel.de.tribukvy.ltd:4500",
    )

    val dnsPresets: List<Pair<String, String>> = listOf(
        "🌐 Cloudflare DNS" to "1.1.1.1, 1.0.0.1, 2606:4700:4700::1111, 2606:4700:4700::1001",
        "🌐 Google Public DNS" to "8.8.8.8, 8.8.4.4, 2001:4860:4860::8888, 2001:4860:4860::8844",
        "🇷🇺 Яндекс DNS" to "77.88.8.8, 77.88.8.1",
        "🚫 ASTRACAT DNS" to "135.106.217.200, 135.106.197.22",
        "🚫 Comss DNS" to "dns.comss.one",
        "🚫 Xbox DNS" to "xbox-dns.ru",
        "🚫 MALW DNS" to "dns.malw.link",
        "🚫 Mafioznik DNS" to "dns.mafioznik.xyz",
        "🚫 GeoHide DNS" to "dns.geohide.ru",
        "🛡️ Quad9" to "9.9.9.9, 149.112.112.112, 2620:fe::fe, 2620:fe::9",
        "🛡️ Control D" to "76.76.2.1, 76.76.10.1",
        "🛡️ Comodo Secure DNS" to "8.26.56.26, 8.20.247.20",
        "🟢 AdGuard DNS" to "94.140.14.14, 94.140.15.15, 2a10:50c0::ad1:ff, 2a10:50c0::ad2:ff",
        "🔵 Mullvad DNS" to "194.242.2.2, 194.242.2.3, 2a07:e340::2",
        "🔵 UncensoredDNS" to "91.239.100.100, 89.233.43.71",
    )

    private val v4Address = "172.16.0.2/32"
    private val dualAddress = "172.16.0.2, 2606:4700:110:8a17:f2ee:fbc6:a7f1:7e5a"

    fun versionOf(ini: String): String = when {
        ini.contains("RandomTrailers") || ini.contains("DisableCookies") -> "3.1"
        ini.contains("RekeyAfterTime") -> "3.0"
        ini.contains("S3") || ini.contains("S4") -> "2.0"
        ini.contains("Jc") || ini.contains("I1") -> "1.5"
        else -> "wg"
    }

    /** Пересобирает ini под версию, сохраняя ключи, endpoint, DNS и MTU. */
    fun build(ini: String, version: String, i1Type: String = "Auto", staticI1: String = ""): String {
        val cfg = wgmodeParse(ini)
        val key = cfg["privatekey"] ?: WarpPresets.publicWarp.let { wgmodeParse(it)["privatekey"] ?: "" }
        val pub = cfg["publickey"] ?: "bmXOC+F1FxEMF9dyiK2H5/1SUtzH0JuVo51h2wPfgyo="
        val endpoint = cfg["endpoint"] ?: "compup.ahpc.fi:500"
        val dns = cfg["dns"] ?: "1.1.1.1, 1.0.0.1"
        val mtu = cfg["mtu"] ?: "1280"
        val address = if (version == "wg") v4Address else dualAddress
        val out = StringBuilder()
        out.appendLine("[Interface]")
        out.appendLine("PrivateKey = $key")
        out.appendLine("Address = $address")
        out.appendLine("DNS = $dns")
        out.appendLine("MTU = $mtu")
        if (version != "wg") {
            out.appendLine("Jc = 4")
            out.appendLine("Jmin = 40")
            out.appendLine("Jmax = 70")
            out.appendLine("S1 = 0")
            out.appendLine("S2 = 0")
            if (version != "1.5") {
                out.appendLine("S3 = 0")
                out.appendLine("S4 = 0")
            }
            out.appendLine("H1 = 1")
            out.appendLine("H2 = 2")
            out.appendLine("H3 = 3")
            out.appendLine("H4 = 4")
            out.appendLine("I1 = ${i1(i1Type, staticI1)}")
            if (version == "3.0" || version == "3.1") {
                out.appendLine("RekeyAfterTime = 100-120")
                out.appendLine("RekeyTimeout = 3-7")
                out.appendLine("RejectAfterTime = 180-240")
                out.appendLine("KeepaliveTimeout = 20-30")
                out.appendLine("MaxHandshakeAttempts = 5-10")
            }
            if (version == "3.1") {
                out.appendLine("RandomTrailers = off")
                out.appendLine("DisableCookies = off")
            }
        }
        out.appendLine()
        out.appendLine("[Peer]")
        out.appendLine("PublicKey = $pub")
        out.appendLine("AllowedIPs = 0.0.0.0/0" + if (version == "wg") "" else ", ::/0")
        out.appendLine("Endpoint = $endpoint")
        out.appendLine(
            "PersistentKeepalive = " + if (version == "3.0" || version == "3.1") "25-35" else "25",
        )
        return out.toString().trimEnd()
    }

    private fun wgmodeParse(ini: String): Map<String, String> {
        val out = mutableMapOf<String, String>()
        var section = ""
        for (raw in ini.lineSequence()) {
            val line = raw.trim()
            if (line.startsWith("[") && line.endsWith("]")) {
                section = line.trim('[', ']').lowercase()
                continue
            }
            val eq = line.indexOf('=')
            if (eq <= 0) continue
            val k = line.substring(0, eq).trim().lowercase()
            val v = line.substring(eq + 1).trim()
            if (section == "interface" && k in setOf("privatekey", "address", "dns", "mtu")) out[k] = v
            if (section == "peer" && k in setOf("publickey", "endpoint", "allowedips")) out[k] = v
        }
        return out
    }

    /** Случайные H1..H4 и S1..S4: сервер должен иметь те же значения. */
    fun randomHeaders(ini: String): String {
        val used = mutableSetOf(1, 2, 3, 4)
        val h = (1..4).map {
            var v: Int
            do {
                v = rnd.nextInt()
            } while (!used.add(v))
            "H$it" to v.toUInt().toString()
        }.toMap()
        val s = (1..4).associate { "S$it" to (12 + rnd.nextInt(53)).toString() }
        return ProfileCompat.withInterface(ini, h + s)
    }

    fun i1(type: String, staticHex: String = ""): String {
        val bytes = when (type) {
            "DNS" -> dnsQuery()
            "SIP" -> sipInvite()
            "STUN" -> stunRequest()
            "TLS" -> randomPrefix(0x16)
            "QUIC" -> randomPrefix(0xc0)
            "static" -> hexToBytes(staticHex)
            else -> dnsQuery()
        }
        return "<b 0x" + bytes.joinToString("") { "%02x".format(it) } + ">"
    }

    private val rnd = SecureRandom()

    private fun dnsQuery(): ByteArray {
        val tid = rnd.nextInt(65536)
        val name = "cloudflare.com"
        val out = mutableListOf<Byte>()
        out += listOf((tid shr 8).toByte(), tid.toByte(), 1, 0, 0, 1, 0, 0, 0, 0, 0, 0)
        for (label in name.split(".")) {
            out += label.length.toByte()
            label.forEach { out += it.code.toByte() }
        }
        out += listOf(0, 0, 1, 0, 1)
        return out.toByteArray()
    }

    private fun sipInvite(): ByteArray {
        val sip = "INVITE sip:bob@biloxi.com SIP/2.0\r\n" +
            "Via: SIP/2.0/UDP pc33.atlanta.com;branch=z9hG4bK${rnd.nextInt()}\r\n" +
            "To: <sip:bob@biloxi.com>\r\nFrom: <sip:alice@atlanta.com>\r\n" +
            "Call-ID: ${rnd.nextInt()}@pc33.atlanta.com\r\nCSeq: 1 INVITE\r\n" +
            "Content-Length: 0\r\n\r\n"
        return sip.toByteArray()
    }

    private fun stunRequest(): ByteArray {
        val out = ByteArray(20)
        val header = byteArrayOf(0x00, 0x01, 0x00, 0x00, 0x21, 0x12, 0xA4.toByte(), 0x42)
        header.copyInto(out, 0)
        val cookie = ByteArray(12)
        rnd.nextBytes(cookie)
        System.arraycopy(cookie, 0, out, 8, 12)
        return out
    }

    private fun randomPrefix(first: Int): ByteArray {
        val out = ByteArray(96 + rnd.nextInt(64))
        rnd.nextBytes(out)
        out[0] = first.toByte()
        return out
    }

    private fun hexToBytes(text: String): ByteArray {
        val clean = text.removePrefix("0x").filter { it.isLetterOrDigit() }
        val out = ByteArray(clean.length / 2)
        for (i in out.indices) {
            out[i] = clean.substring(i * 2, i * 2 + 2).toIntOrNull(16)?.toByte() ?: 0
        }
        return out
    }
}
