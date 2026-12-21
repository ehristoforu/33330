package dev.framecraft.app.connect

import org.json.JSONArray
import org.json.JSONObject

data class WarpIdentity(
    val privateKey: String = "",
    val publicKey: String = "",
    val peerPublicKey: String = "",
    val clientId: String = "",
    val reserved: List<Int> = listOf(0, 0, 0),
    val addressV4: String = "172.16.0.2",
    val addressV6: String = "",
    val regId: String = "",
    val token: String = "",
    val accountType: String = "free",
) {
    fun isValid(): Boolean = Keys.isValid(privateKey) && Keys.isValid(peerPublicKey) && addressV4.isNotBlank()

    fun toJson(): JSONObject = JSONObject()
        .put("privateKey", privateKey)
        .put("publicKey", publicKey)
        .put("peerPublicKey", peerPublicKey)
        .put("clientId", clientId)
        .put("reserved", JSONArray(reserved))
        .put("addressV4", addressV4)
        .put("addressV6", addressV6)
        .put("regId", regId)
        .put("token", token)
        .put("accountType", accountType)

    companion object {
        fun fromJson(raw: String): WarpIdentity? = runCatching {
            val o = JSONObject(raw)
            if (!o.optBoolean("ok", true)) return null
            val arr = o.optJSONArray("reserved")
            val reserved = if (arr != null && arr.length() == 3) {
                (0 until 3).map { arr.optInt(it).coerceIn(0, 255) }
            } else {
                listOf(0, 0, 0)
            }
            WarpIdentity(
                privateKey = clean(o, "privateKey").trim(),
                publicKey = clean(o, "publicKey").trim(),
                peerPublicKey = clean(o, "peerPublicKey").trim(),
                clientId = clean(o, "clientId").trim(),
                reserved = reserved,
                addressV4 = clean(o, "addressV4").substringBefore('/').ifBlank { "172.16.0.2" },
                addressV6 = clean(o, "addressV6").substringBefore('/').takeIf { it.contains(':') }.orEmpty(),
                regId = clean(o, "regId"),
                token = clean(o, "token"),
                accountType = clean(o, "accountType").ifBlank { "free" },
            )
        }.getOrNull()

        private fun clean(o: JSONObject, key: String): String {
            if (!o.has(key) || o.isNull(key)) return ""
            return o.optString(key, "").takeIf { it != "null" }.orEmpty()
        }
    }
}

