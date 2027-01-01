package dev.framecraft.app.connect
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import java.util.Base64

enum class TunnelProtocol(val label: String) {
    WARP("WARP"),
    WIREGUARD("WireGuard"),
    AMNEZIAWG_15("AmneziaWG 1.5"),
    AMNEZIAWG_20("AmneziaWG 2.0"),
    AMNEZIAWG_30("AmneziaWG 3.0"),
    AMNEZIAWG_31("AmneziaWG 3.1"),
    MASQUE_H3("MASQUE H3"),
}

data class WgPeer(
    val publicKey: String,
    val presharedKey: String = "",
    val endpoint: String,
    val allowedIps: List<String> = listOf("0.0.0.0/0", "::/0"),
    val keepalive: Int = 25,
)

data class AwgParams(
    val jc: Int = 0,
    val jmin: Int = 0,
    val jmax: Int = 0,
    val s1: Int = 0,
    val s2: Int = 0,
    val s3: Int = 0,
    val s4: Int = 0,
    val h1: Long = 0,
    val h2: Long = 0,
    val h3: Long = 0,
    val h4: Long = 0,
    val i1: String = "",
    val i2: String = "",
    val i3: String = "",
    val i4: String = "",
    val i5: String = "",
    val j1: String = "",
    val j2: String = "",
    val j3: String = "",
    val contentPaddingAddition: String = "",
    val maxHandshakeAttempts: String = "",
    val keepaliveTimeout: String = "",
    val rejectAfterTime: String = "",
    val rekeyAfterTime: String = "",
    val rekeyTimeout: String = "",
    val randomTrailers: Boolean = false,
    val disableCookies: Boolean = false,
) {
    fun toIni(): List<String> = buildList {
        if (jc > 0) add("Jc = $jc")
        if (jmin > 0) add("Jmin = $jmin")
        if (jmax > 0) add("Jmax = $jmax")
        if (s1 > 0) add("S1 = $s1")
        if (s2 > 0) add("S2 = $s2")
        if (s3 > 0) add("S3 = $s3")
        if (s4 > 0) add("S4 = $s4")
        if (h1 > 0) add("H1 = $h1")
        if (h2 > 0) add("H2 = $h2")
        if (h3 > 0) add("H3 = $h3")
        if (h4 > 0) add("H4 = $h4")
        listOf(i1, i2, i3, i4, i5).forEachIndexed { i, v -> if (v.isNotBlank()) add("I${i + 1} = $v") }
        listOf(j1, j2, j3).forEachIndexed { i, v -> if (v.isNotBlank()) add("J${i + 1} = $v") }
        if (contentPaddingAddition.isNotBlank()) add("ContentPaddingAddition = $contentPaddingAddition")
        if (maxHandshakeAttempts.isNotBlank()) add("MaxHandshakeAttempts = $maxHandshakeAttempts")
        if (keepaliveTimeout.isNotBlank()) add("KeepaliveTimeout = $keepaliveTimeout")
        if (rejectAfterTime.isNotBlank()) add("RejectAfterTime = $rejectAfterTime")
        if (rekeyAfterTime.isNotBlank()) add("RekeyAfterTime = $rekeyAfterTime")
        if (rekeyTimeout.isNotBlank()) add("RekeyTimeout = $rekeyTimeout")
        if (randomTrailers) add("RandomTrailers = on")
        if (disableCookies) add("DisableCookies = on")
    }
}

data class WgConfig(
    val privateKey: String,
    val addresses: List<String>,
    val dns: List<String> = listOf("1.1.1.1"),
    val mtu: Int = 1280,
    val listenPort: Int = 0,
    val peer: WgPeer,
    val awg: AwgParams = AwgParams(),
) {
    fun validate(): List<String> = buildList {
        if (!Keys.isValid(privateKey)) add(UiText.get(R.string.ui_privatekey_ozhidaetsya_base64_32_bayta))
        if (!Keys.isValid(peer.publicKey)) add(UiText.get(R.string.ui_peer_publickey_ozhidaetsya_base64_32_bayta))
        if (peer.presharedKey.isNotBlank() && !Keys.isValid(peer.presharedKey)) add(UiText.get(R.string.ui_peer_presharedkey_ozhidaetsya_base64_32_bayta))
        if (addresses.isEmpty()) add(UiText.get(R.string.ui_addresses_nuzhen_hotya_by_odin_adres))
        addresses.filterNot { Cidr.isValid(it) }.forEach { add("address: $it") }
        peer.allowedIps.filterNot { Cidr.isValid(it) }.forEach { add("allowedIps: $it") }
        if (!Endpoint.isValid(peer.endpoint)) add("endpoint: host:port")
        if (mtu !in 576..1500) add("mtu: 576..1500")
        if (peer.keepalive !in 0..65535) add("keepalive: 0..65535")
        if (awg.jc !in 0..128) add("Jc: 0..128")
        if (awg.jmin !in 0..1280 || awg.jmax !in 0..1280) add("Jmin/Jmax: 0..1280")
        if (awg.jmin > 0 && awg.jmax > 0 && awg.jmin > awg.jmax) add(UiText.get(R.string.ui_jmin_ne_mozhet_byt_bolshe_jmax))
        if (awg.s1 !in 0..1280 || awg.s2 !in 0..1280 || awg.s3 !in 0..1280 || awg.s4 !in 0..1280) add("S1..S4: 0..1280")
    }

    fun toIni(): String = buildString {
        appendLine("[Interface]")
        appendLine("PrivateKey = $privateKey")
        appendLine("Address = ${addresses.joinToString(", ")}")
        if (dns.isNotEmpty()) appendLine("DNS = ${dns.joinToString(", ")}")
        appendLine("MTU = $mtu")
        if (listenPort > 0) appendLine("ListenPort = $listenPort")
        awg.toIni().forEach { appendLine(it) }
        appendLine()
        appendLine("[Peer]")
        appendLine("PublicKey = ${peer.publicKey}")
        if (peer.presharedKey.isNotBlank()) appendLine("PresharedKey = ${peer.presharedKey}")
        appendLine("Endpoint = ${peer.endpoint}")
        appendLine("AllowedIPs = ${peer.allowedIps.joinToString(", ")}")
        if (peer.keepalive > 0) appendLine("PersistentKeepalive = ${peer.keepalive}")
    }
}

data class WarpConfig(
    val privateKey: String,
    val addresses: List<String>,
    val peerPublicKey: String,
    val endpoint: String = "engage.cloudflareclient.com:2408",
    val reserved: ByteArray = byteArrayOf(0, 0, 0),
    val mtu: Int = 1280,
) {
    fun validate(): List<String> = buildList {
        if (!Keys.isValid(privateKey)) add("privateKey")
        if (!Keys.isValid(peerPublicKey)) add("peerPublicKey")
        if (addresses.isEmpty()) add("addresses")
        if (!Endpoint.isValid(endpoint)) add("endpoint")
        if (reserved.size != 3) add(UiText.get(R.string.ui_reserved_3_bayta))
        if (mtu !in 576..1500) add("mtu")
    }

    fun toWgConfig(): WgConfig = WgConfig(
        privateKey = privateKey,
        addresses = addresses,
        dns = listOf("1.1.1.1", "1.0.0.1"),
        mtu = mtu,
        peer = WgPeer(peerPublicKey, endpoint = endpoint),
    )

    fun toIni(): String = toWgConfig().toIni()
}

data class MasqueConfig(
    val proxyUrl: String,
    val authority: String = "",
    val certPins: List<String> = emptyList(),
    val clientCertPath: String = "",
    val clientKeyPath: String = "",
    val udp: Boolean = true,
    val mtu: Int = 1280,
) {
    fun validate(): List<String> = buildList {
        if (!proxyUrl.startsWith("https://")) add(UiText.get(R.string.ui_proxyurl_nuzhen_https))
        if (mtu !in 1200..1500) add("mtu: 1200..1500")
        if (certPins.any { it.isNotBlank() && !it.startsWith("sha256/") }) add(UiText.get(R.string.ui_certpins_format_sha256_base64))
        if (clientCertPath.isBlank() != clientKeyPath.isBlank()) add(UiText.get(R.string.ui_clientcertpath_i_clientkeypath_zadayutsya_vmeste))
    }
}

object Keys {
    fun isValid(value: String): Boolean = runCatching {
        Base64.getDecoder().decode(value.trim()).size == 32
    }.getOrDefault(false)

    fun toHex(value: String): String =
        Base64.getDecoder().decode(value.trim()).joinToString("") { "%02x".format(it) }
}

object Endpoint {
    fun isValid(value: String): Boolean {
        val v = value.trim()
        val i = v.lastIndexOf(':')
        if (i <= 0 || i == v.lastIndex) return false
        val port = v.substring(i + 1).toIntOrNull() ?: return false
        if (port !in 1..65535) return false
        val host = v.substring(0, i)
        if (host.startsWith("[") && host.endsWith("]")) return true
        return host.isNotEmpty() && !host.contains(' ') && !host.contains('/')
    }
}

object Cidr {
    fun isValid(value: String): Boolean {
        val v = value.trim()
        val parts = v.split("/", limit = 2)
        val ip = parts[0]
        val prefix = if (parts.size == 2) parts[1].toIntOrNull() ?: return false else null
        val ipv6 = ip.contains(':')
        val ok = if (ipv6) isIpv6(ip) && (prefix == null || prefix in 0..128)
        else isIpv4(ip) && (prefix == null || prefix in 0..32)
        return ok
    }

    fun isIpv4(value: String): Boolean {
        val parts = value.split('.')
        if (parts.size != 4) return false
        return parts.all { p -> p.isNotEmpty() && p.all { it.isDigit() } && (p.toIntOrNull() ?: -1) in 0..255 }
    }

    fun isIpv6(value: String): Boolean {
        if (value.count { it == ':' } < 2) return false
        if (!value.all { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' || it == ':' }) return false
        if (value.contains(":::")) return false
        val compressed = value.contains("::")
        val groups = value.split(':').filter { it.isNotEmpty() }
        if (groups.size > 8) return false
        if (groups.any { it.length > 4 }) return false
        return if (compressed) groups.size < 8 else groups.size == 8
    }
}

object TunnelConfigs {
    fun build(protocol: TunnelProtocol, wg: WgConfig? = null, warp: WarpConfig? = null, masque: MasqueConfig? = null): Result<String> {
        val errors = when (protocol) {
            TunnelProtocol.WARP -> warp?.validate() ?: listOf(UiText.get(R.string.ui_warp_net_konfiguratsii))
            TunnelProtocol.MASQUE_H3 -> masque?.validate() ?: listOf(UiText.get(R.string.ui_masque_net_konfiguratsii))
            else -> {
                val e = wg?.validate() ?: listOf(UiText.get(R.string.ui_wireguard_net_konfiguratsii))
                if (protocol != TunnelProtocol.WIREGUARD && e.isEmpty() && wg != null) {
                    awgVersionErrors(protocol, wg.awg) + e
                } else e
            }
        }
        if (errors.isNotEmpty()) return Result.failure(IllegalArgumentException(errors.joinToString("; ")))
        val ini = when (protocol) {
            TunnelProtocol.WARP -> warp!!.toIni()
            TunnelProtocol.MASQUE_H3 -> masque!!.proxyUrl
            TunnelProtocol.AMNEZIAWG_15 -> wg!!.copy(awg = wg.awg.copy(i1 = "", i2 = "", i3 = "", i4 = "", i5 = "", j1 = "", j2 = "", j3 = "")).toIni()
            TunnelProtocol.AMNEZIAWG_20 -> wg!!.copy(awg = wg.awg.copy(j1 = "", j2 = "", j3 = "")).toIni()
            else -> wg!!.toIni()
        }
        return Result.success(ini)
    }

    fun awgVersionErrors(protocol: TunnelProtocol, p: AwgParams): List<String> = buildList {
        if (protocol == TunnelProtocol.AMNEZIAWG_15 && (p.i1.isNotBlank() || p.j1.isNotBlank())) {
            add(UiText.get(R.string.ui_i_j_pakety_trebuyut_2_0, protocol.label))
        }
        if (protocol == TunnelProtocol.AMNEZIAWG_20 && p.j1.isNotBlank()) {
            add(UiText.get(R.string.ui_j_pakety_trebuyut_3_0, protocol.label))
        }
        if (protocol == TunnelProtocol.AMNEZIAWG_30 && p.j1.isBlank() && p.j2.isBlank() && p.j3.isBlank()) {
            add(UiText.get(R.string.ui_ozhidaetsya_hotya_by_odin_j_paket, protocol.label))
        }
        if (protocol == TunnelProtocol.AMNEZIAWG_31 && p.i1.isBlank()) {
            add(UiText.get(R.string.ui_ozhidaetsya_i1, protocol.label))
        }
    }
}
