package dev.framecraft.app.data

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class Server(
    val host: String = "",
    val port: Int = 56000,
    val rawPort: Int = 56003,
    val password: String = "",
) {
    companion object {
        fun fromJson(o: JSONObject) = Server(
            o.optString("host"), o.optInt("port", 56000),
            o.optInt("rawPort", 56003), o.optString("password"),
        )
    }
}

data class Room(
    val url: String = "",
    val roomId: String = "",
    val token: String = "",
    val userId: String = "",
    val nickname: String = "FrameCraft",
) {
    companion object {
        fun fromJson(o: JSONObject) = Room(
            o.optString("url"), o.optString("roomId"), o.optString("token"),
            o.optString("userId"), o.optString("nickname", "FrameCraft"),
        )
    }
}

data class S3(
    val endpoint: String = "",
    val region: String = "ru-central1",
    val bucket: String = "",
    val prefix: String = "framecraft",
    val accessKey: String = "",
    val secretKey: String = "",
    val sessionId: String = "",
) {
    companion object {
        fun fromJson(o: JSONObject) = S3(
            o.optString("endpoint"), o.optString("region", "ru-central1"), o.optString("bucket"),
            o.optString("prefix", "framecraft"), o.optString("accessKey"), o.optString("secretKey"),
            o.optString("sessionId"),
        )
    }
}

data class SplitTunnel(
    val mode: String = "off",
    val packages: List<String> = emptyList(),
    val cidrs: List<String> = emptyList(),
    val domains: List<String> = emptyList(),
) {
    companion object {
        fun fromJson(o: JSONObject) = SplitTunnel(
            o.optString("mode", "off"),
            o.optJSONArray("packages")?.let { a -> List(a.length()) { a.optString(it) } } ?: emptyList(),
            o.optJSONArray("cidrs")?.let { a -> List(a.length()) { a.optString(it) } } ?: emptyList(),
            o.optJSONArray("domains")?.let { a -> List(a.length()) { a.optString(it) } } ?: emptyList(),
        )
    }
}

data class BridgeSet(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val bridges: List<String> = emptyList(),
    val source: String = "manual", // profile|imported|manual|legacy
    val profileId: String = "",
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis(),
    val lastTestedAtMs: Long = 0L,
    val lastAliveCount: Int = 0,
) {
    fun toJson() = JSONObject().apply {
        put("id", id); put("name", name)
        put("bridges", JSONArray(bridges))
        put("source", source); put("profileId", profileId)
        put("createdAtMs", createdAtMs); put("updatedAtMs", updatedAtMs)
        put("lastTestedAtMs", lastTestedAtMs); put("lastAliveCount", lastAliveCount)
    }

    companion object {
        fun fromJson(o: JSONObject) = BridgeSet(
            id = o.optString("id").ifBlank { UUID.randomUUID().toString() },
            name = o.optString("name"),
            bridges = o.optJSONArray("bridges")?.let { a -> List(a.length()) { a.optString(it).trim() } }
                ?.filter { it.isNotBlank() } ?: emptyList(),
            source = o.optString("source", "manual"),
            profileId = o.optString("profileId"),
            createdAtMs = o.optLong("createdAtMs"),
            updatedAtMs = o.optLong("updatedAtMs"),
            lastTestedAtMs = o.optLong("lastTestedAtMs"),
            lastAliveCount = o.optInt("lastAliveCount"),
        )
    }
}

data class AutoBridgeCache(
    val bridges: List<String> = emptyList(),
    val fetchedAtMs: Long = 0L,
    val source: String = "", // moat|page|webview
    val lastTestedAtMs: Long = 0L,
    val lastAliveCount: Int = 0,
) {
    fun toJson() = JSONObject().apply {
        put("bridges", JSONArray(bridges)); put("fetchedAtMs", fetchedAtMs)
        put("source", source); put("lastTestedAtMs", lastTestedAtMs)
        put("lastAliveCount", lastAliveCount)
    }

    companion object {
        fun fromJson(o: JSONObject) = AutoBridgeCache(
            bridges = o.optJSONArray("bridges")?.let { a -> List(a.length()) { a.optString(it).trim() } }
                ?.filter { it.isNotBlank() } ?: emptyList(),
            fetchedAtMs = o.optLong("fetchedAtMs"),
            source = o.optString("source"),
            lastTestedAtMs = o.optLong("lastTestedAtMs"),
            lastAliveCount = o.optInt("lastAliveCount"),
        )
    }
}

data class DnsAutoCache(
    val keys: List<String> = emptyList(),
    val fetchedAtMs: Long = 0L,
    val source: String = "",
    val lastTestedAtMs: Long = 0L,
    val lastAliveCount: Int = 0,
    val skippedLocked: Int = 0,
) {
    fun toJson() = JSONObject().apply {
        put("keys", JSONArray(keys))
        put("fetchedAtMs", fetchedAtMs)
        put("source", source)
        put("lastTestedAtMs", lastTestedAtMs)
        put("lastAliveCount", lastAliveCount)
        put("skippedLocked", skippedLocked)
    }

    companion object {
        fun fromJson(o: JSONObject) = DnsAutoCache(
            keys = o.optJSONArray("keys")?.let { a -> List(a.length()) { a.optString(it).trim() } }
                ?.filter { it.isNotBlank() } ?: emptyList(),
            fetchedAtMs = o.optLong("fetchedAtMs"),
            source = o.optString("source"),
            lastTestedAtMs = o.optLong("lastTestedAtMs"),
            lastAliveCount = o.optInt("lastAliveCount"),
            skippedLocked = o.optInt("skippedLocked"),
        )
    }
}

fun Server.toJson() = JSONObject().apply {
    put("host", host); put("port", port); put("rawPort", rawPort); put("password", password)
}
fun Room.toJson() = JSONObject().apply {
    put("url", url); put("roomId", roomId); put("token", token)
    put("userId", userId); put("nickname", nickname)
}
fun S3.toJson() = JSONObject().apply {
    put("endpoint", endpoint); put("region", region); put("bucket", bucket)
    put("prefix", prefix); put("accessKey", accessKey); put("secretKey", secretKey)
    put("sessionId", sessionId)
}
fun SplitTunnel.toJson() = JSONObject().apply {
    put("mode", mode); put("packages", JSONArray(packages)); put("cidrs", JSONArray(cidrs))
    put("domains", JSONArray(domains))
}
