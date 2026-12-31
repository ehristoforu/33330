package dev.framecraft.app.xray

import org.json.JSONArray
import org.json.JSONObject

object XrayWireguardParser {
    private val unsupportedKeys = setOf("jc", "jmin", "jmax", "s1", "s2", "s3", "s4", "h1", "h2", "h3", "h4", "i1", "i2", "i3", "i4", "i5")

    private fun firstNonBlank(vararg values: String?): String =
        values.firstOrNull { !it.isNullOrBlank() }?.trim().orEmpty()

    fun parse(link: String): XrayParsedNode? = runCatching {
        val parts = XrayLinks.parse(link) ?: return null
        if (parts.scheme != "wireguard" && parts.scheme != "wg") return null
        val q = parts.query
        if (unsupportedKeys.any { q.containsKey(it) }) return null
        val port = if (parts.port > 0) parts.port else 51820
        if (port !in 1..65535 || parts.host.isBlank()) return null
        val privateKey = firstNonBlank(q["privatekey"], q["private_key"], parts.userInfo)
        val publicKey = firstNonBlank(q["publickey"], q["public_key"], q["peer_public_key"])
        if (!XrayLinkValidation.wireguardKey(privateKey) || !XrayLinkValidation.wireguardKey(publicKey)) return null
        val peer = JSONObject()
            .put("publicKey", publicKey)
            .put("endpoint", "${if (parts.host.contains(':')) "[${parts.host}]" else parts.host}:$port")
        val preshared = firstNonBlank(q["presharedkey"], q["pre_shared_key"])
        if (preshared.isNotEmpty()) {
            if (!XrayLinkValidation.wireguardKey(preshared)) return null
            peer.put("preSharedKey", preshared)
        }
        val addresses = firstNonBlank(q["address"], q["local_address"])
            .split(',')
            .map { it.trim() }
            .filter { XrayLinkValidation.wireguardAddress(it) }
        val settings = JSONObject()
            .put("secretKey", privateKey)
            .put("address", JSONArray(addresses.ifEmpty { listOf("10.0.0.1") }))
            .put("noKernelTun", true)
            .put("peers", JSONArray().put(peer))
        val mtu = q["mtu"]?.toIntOrNull()
        if (mtu != null && mtu in 576..65535) settings.put("mtu", mtu)
        val reserved = q["reserved"].orEmpty().split(',').mapNotNull { it.trim().toIntOrNull() }.filter { it in 0..255 }
        if (reserved.size == 3) settings.put("reserved", JSONArray(reserved))
        val outbound = JSONObject().put("protocol", "wireguard").put("settings", settings)
        XrayParsedNode("wireguard", XrayCatalog.ENGINE_XRAY, outbound.toString(), parts.fragment.trim())
    }.getOrNull()
}
