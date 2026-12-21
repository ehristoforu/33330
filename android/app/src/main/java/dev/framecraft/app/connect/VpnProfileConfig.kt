package dev.framecraft.app.connect

import org.json.JSONArray
import org.json.JSONObject

data class ParsedVpnConfig(
    val label: String,
    val privateKey: String,
    val peerPublicKey: String,
    val presharedKey: String = "",
    val addressV4: String = "172.16.0.2",
    val addressV6: String = "",
    val endpoint: String,
    val dns: List<String> = emptyList(),
    val mtu: Int = 1280,
    val reserved: List<Int> = listOf(0, 0, 0),
    val awg: AwgParams = AwgParams(),
    val isWarp: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("label", label)
        .put("privateKey", privateKey)
        .put("peerPublicKey", peerPublicKey)
        .put("presharedKey", presharedKey)
        .put("addressV4", addressV4)
        .put("addressV6", addressV6)
        .put("endpoint", endpoint)
        .put("dns", JSONArray(dns))
        .put("mtu", mtu)
        .put("reserved", JSONArray(reserved))
        .put("awg", awg.toJson())
        .put("isWarp", isWarp)

    private fun AwgParams.toJson(): JSONObject = JSONObject()
        .put("jc", jc)
        .put("jmin", jmin)
        .put("jmax", jmax)
        .put("s1", s1)
        .put("s2", s2)
        .put("s3", s3)
        .put("s4", s4)
        .put("h1", h1)
        .put("h2", h2)
        .put("h3", h3)
        .put("h4", h4)
        .put("i1", i1)
        .put("i2", i2)
        .put("i3", i3)
        .put("i4", i4)
        .put("i5", i5)

    companion object {
        fun fromJson(raw: String): ParsedVpnConfig? = runCatching {
            val o = JSONObject(raw)
            val awgObj = o.optJSONObject("awg") ?: JSONObject()
            val dnsArr = o.optJSONArray("dns")
            val dns = if (dnsArr != null) (0 until dnsArr.length()).map { dnsArr.optString(it) } else emptyList()
            val resArr = o.optJSONArray("reserved")
            val reserved = if (resArr != null && resArr.length() == 3) {
                (0 until 3).map { resArr.optInt(it).coerceIn(0, 255) }
            } else {
                listOf(0, 0, 0)
            }
            ParsedVpnConfig(
                label = o.optString("label"),
                privateKey = o.optString("privateKey").trim(),
                peerPublicKey = o.optString("peerPublicKey").trim(),
                presharedKey = o.optString("presharedKey").trim(),
                addressV4 = o.optString("addressV4").substringBefore('/').ifBlank { "172.16.0.2" },
                addressV6 = o.optString("addressV6").substringBefore('/'),
                endpoint = o.optString("endpoint").trim(),
                dns = dns,
                mtu = o.optInt("mtu", 1280).coerceIn(576, 1500),
                reserved = reserved,
                awg = AwgParams(
                    jc = awgObj.optInt("jc"),
                    jmin = awgObj.optInt("jmin"),
                    jmax = awgObj.optInt("jmax"),
                    s1 = awgObj.optInt("s1"),
                    s2 = awgObj.optInt("s2"),
                    s3 = awgObj.optInt("s3"),
                    s4 = awgObj.optInt("s4"),
                    h1 = awgObj.optLong("h1", 1),
                    h2 = awgObj.optLong("h2", 2),
                    h3 = awgObj.optLong("h3", 3),
                    h4 = awgObj.optLong("h4", 4),
                    i1 = awgObj.optString("i1"),
                    i2 = awgObj.optString("i2"),
                    i3 = awgObj.optString("i3"),
                    i4 = awgObj.optString("i4"),
                    i5 = awgObj.optString("i5"),
                ),
                isWarp = o.optBoolean("isWarp", false),
            )
        }.getOrNull()
    }
}

