package dev.unitt.app.tunnel

/** Мини-парсер WireGuard-ini из WGCONF (секции Interface/Peer, key = value). */
data class WgConfig(
    val address: String = "",
    val addresses: List<String> = emptyList(),
    val allowedIPs: String = "",
    val dns: List<String> = emptyList(),
    val mtu: Int = 1280,
    val privateKey: String = "",
    val peerPublic: String = "",
) {
    companion object {
        fun parse(ini: String): WgConfig {
            var section = ""
            var address = ""
            var allowedIPs = ""
            var dns = ""
            var mtu = 1280
            var privateKey = ""
            var peerPublic = ""
            for (raw in ini.lines()) {
                val line = raw.trim()
                if (line.isEmpty() || line.startsWith("#") || line.startsWith(";")) continue
                if (line.startsWith("[") && line.endsWith("]")) {
                    section = line.substring(1, line.length - 1).trim().lowercase()
                    continue
                }
                val k = line.substringBefore("=").trim().lowercase()
                val v = line.substringAfter("=", "").trim()
                when ("$section/$k") {
                    "interface/address" -> address = v
                    "peer/allowedips" -> allowedIPs = v
                    "interface/dns" -> dns = v
                    "interface/mtu" -> mtu = v.toIntOrNull() ?: mtu
                    "interface/privatekey" -> privateKey = v
                    "peer/publickey" -> peerPublic = v
                }
            }
            val addresses = address.split(",").map { it.trim() }.filter { it.isNotEmpty() }
            return WgConfig(
                address = addresses.firstOrNull().orEmpty(),
                addresses = addresses,
                allowedIPs = allowedIPs,
                dns = dns.split(",").map { it.trim() }.filter { it.isNotEmpty() },
                mtu = mtu,
                privateKey = privateKey,
                peerPublic = peerPublic,
            )
        }
    }
}
