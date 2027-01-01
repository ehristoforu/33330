package dev.framecraft.app.data

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class Profile(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val server: Server = Server(),
    val carrier: String = "turn",
    val provider: String = "vk",
    val authMode: String = "account",
    val invite: String = "",
    val protocol: String = "turn",
    val method: String = "raw",
    val carrierConfig: String = "",
    val mode: String = "raw",
    val obfs: String = "rtp-chacha",
    val wrapSalt: String = "",
    val workers: Int = 9,
    val transport: String = "udp",
    val dns: List<String> = listOf("1.1.1.1", "1.0.0.1"),
    val mtu: Int = 1280,
    val room: Room = Room(),
    val s3: S3 = S3(),
    val vkAccessToken: String = "",
    val maxToken: String = "",
    val jitsiRoom: String = "",
    val turnUrls: List<String> = emptyList(),
    val turnUser: String = "",
    val turnPass: String = "",
    val split: SplitTunnel = SplitTunnel(),
    val torTransport: String = "",
    val torBridges: String = "",
    val torExit: String = "",
    val torBridgeSetId: String = "",
    val torBridgeGroup: String = "",
    val preferTeams: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id); put("name", name)
        put("server", server.toJson())
        put("carrier", carrier); put("provider", provider)
        put("authMode", authMode)
        put("invite", invite); put("protocol", protocol); put("method", method)
        if (carrierConfig.isNotBlank()) put("carrierConfig", carrierConfig)
        put("mode", mode); put("obfs", obfs)
        put("wrapSalt", wrapSalt)
        put("workers", workers); put("transport", transport)
        put("dns", JSONArray(dns)); put("mtu", mtu)
        put("room", room.toJson()); put("s3", s3.toJson())
        put("vkAccessToken", vkAccessToken)
        put("maxToken", maxToken); put("jitsiRoom", jitsiRoom)
        put("turnUrls", JSONArray(turnUrls))
        put("turnUser", turnUser); put("turnPass", turnPass)
        put("split", split.toJson())
        put("torTransport", torTransport); put("torBridges", torBridges); put("torExit", torExit)
        put("torBridgeSetId", torBridgeSetId); put("torBridgeGroup", torBridgeGroup)
        if (preferTeams) put("preferTeams", true)
    }

    companion object {
        fun fromJson(o: JSONObject) = Profile(
            id = o.optString("id").ifBlank { UUID.randomUUID().toString() },
            name = o.optString("name"),
            server = Server.fromJson(o.optJSONObject("server") ?: JSONObject()),
            carrier = o.optString("carrier", "turn"),
            provider = o.optString("provider", "vk"),
            authMode = o.optString("authMode").ifBlank { defaultAuthMode(o.optString("provider", "vk")) },
            invite = o.optString("invite"),
            protocol = o.optString("protocol").ifBlank { "turn" }.let {
                if (it.equals("fc" + "tt", ignoreCase = true)) "turn" else it
            },
            method = o.optString("method").ifBlank { "raw" },
            carrierConfig = o.optString("carrierConfig"),
            mode = o.optString("mode", "raw"),
            obfs = o.optString("obfs", "rtp-chacha"),
            wrapSalt = o.optString("wrapSalt"),
            workers = o.optInt("workers", 9),
            transport = o.optString("transport", "udp"),
            dns = o.optJSONArray("dns")?.let { a -> List(a.length()) { a.optString(it) } }
                ?: listOf("1.1.1.1", "1.0.0.1"),
            mtu = o.optInt("mtu", 1280),
            room = Room.fromJson(o.optJSONObject("room") ?: JSONObject()),
            s3 = S3.fromJson(o.optJSONObject("s3") ?: JSONObject()),
            vkAccessToken = o.optString("vkAccessToken"),
            maxToken = o.optString("maxToken"),
            jitsiRoom = o.optString("jitsiRoom"),
            turnUrls = o.optJSONArray("turnUrls")?.let { a -> List(a.length()) { a.optString(it) }.filter { it.isNotBlank() } } ?: emptyList(),
            turnUser = o.optString("turnUser"),
            turnPass = o.optString("turnPass"),
            split = SplitTunnel.fromJson((o.optJSONObject("split") ?: o.optJSONObject("splitTunnel")) ?: JSONObject()),
            torTransport = o.optString("torTransport"),
            torBridges = o.optString("torBridges"),
            torExit = o.optString("torExit"),
            torBridgeSetId = o.optString("torBridgeSetId"),
            torBridgeGroup = o.optString("torBridgeGroup"),
            preferTeams = o.optBoolean("preferTeams", false),
        )
    }
}

private fun defaultAuthMode(provider: String): String = when (provider) {
    "vk-anon" -> "hashes"
    "ok" -> "guest"
    "jitsi" -> "room"
    else -> "account"
}
