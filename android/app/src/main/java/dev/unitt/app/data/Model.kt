package dev.unitt.app.data

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class Server(
    val host: String = "",
    val port: Int = 56000,
    val rawPort: Int = 56001,
    val password: String = "",
) {
    companion object {
        fun fromJson(o: JSONObject) = Server(
            o.optString("host"), o.optInt("port", 56000),
            o.optInt("rawPort", 56001), o.optString("password"),
        )
    }
}

data class Room(
    val url: String = "",
    val roomId: String = "",
    val token: String = "",
    val userId: String = "",
    val nickname: String = "Unitt",
) {
    companion object {
        fun fromJson(o: JSONObject) = Room(
            o.optString("url"), o.optString("roomId"), o.optString("token"),
            o.optString("userId"), o.optString("nickname", "Unitt"),
        )
    }
}

data class S3(
    val endpoint: String = "",
    val region: String = "ru-central1",
    val bucket: String = "",
    val prefix: String = "unitt",
    val accessKey: String = "",
    val secretKey: String = "",
    val sessionId: String = "",
) {
    companion object {
        fun fromJson(o: JSONObject) = S3(
            o.optString("endpoint"), o.optString("region", "ru-central1"), o.optString("bucket"),
            o.optString("prefix", "unitt"), o.optString("accessKey"), o.optString("secretKey"),
            o.optString("sessionId"),
        )
    }
}

data class SplitTunnel(
    val mode: String = "off", // off|include|exclude
    val packages: List<String> = emptyList(),
    val cidrs: List<String> = emptyList(),
) {
    companion object {
        fun fromJson(o: JSONObject) = SplitTunnel(
            o.optString("mode", "off"),
            o.optJSONArray("packages")?.let { a -> List(a.length()) { a.optString(it) } } ?: emptyList(),
            o.optJSONArray("cidrs")?.let { a -> List(a.length()) { a.optString(it) } } ?: emptyList(),
        )
    }
}

data class Profile(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val server: Server = Server(),
    val carrier: String = "turn",
    val provider: String = "vk",
    val authMode: String = "account",
    val invite: String = "",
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
    val torTransport: String = "snowflake",
    val torBridges: String = "",
    val torExit: String = "",
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id); put("name", name)
        put("server", server.toJson())
        put("carrier", carrier); put("provider", provider)
        put("authMode", authMode)
        put("invite", invite); put("mode", mode); put("obfs", obfs)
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
            torTransport = o.optString("torTransport", "snowflake"),
            torBridges = o.optString("torBridges"),
            torExit = o.optString("torExit"),
        )
    }
}

private fun defaultAuthMode(provider: String): String = when (provider) {
    "vk-anon" -> "hashes"
    "ok" -> "guest"
    "jitsi" -> "room"
    else -> "account"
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
}
data class AppSettings(
    val theme: String = "system", // system|light|dark
    val palette: String = "mono", // mono|indigo|forest|espresso
    val dynamicColor: Boolean = false,
    val interfaceRole: String = "admin", // admin|user
    val autoSwitchToLogs: Boolean = true,
    val connectionPipelineEnabled: Boolean = true,
    val autoConnect: Boolean = false,
    val blockIPv6: Boolean = true,
    val killSwitch: Boolean = false,
    val logLevel: String = "info",
    val keepAliveSeconds: Int = 10,
    val vkAccountToken: String = "",
    val maxAccountToken: String = "",
    val netMode: String = "tunnel", // tunnel|tor
    val torTransport: String = "snowflake",
    val torBridges: String = "",
    val torExit: String = "",
)

data class ManagedHost(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val host: String = "",
    val sshPort: Int = 22,
    val sshUser: String = "root",
    val sshPassword: String = "",
    val sshKey: String = "",
    val hostPin: String = "",
    val adminPort: Int = 56002,
    val adminToken: String = "",
    val adminPin: String = "",
    val dtlsPort: Int = 56000,
    val rawPort: Int = 56001,
    val password: String = "",
    val version: String = "",
) {
    fun toJson() = JSONObject().apply {
        put("id", id); put("name", name); put("host", host)
        put("sshPort", sshPort); put("sshUser", sshUser); put("sshPassword", sshPassword)
        put("sshKey", sshKey); put("hostPin", hostPin)
        put("adminPort", adminPort); put("adminToken", adminToken); put("adminPin", adminPin)
        put("dtlsPort", dtlsPort); put("rawPort", rawPort)
        put("password", password); put("version", version)
    }

    companion object {
        fun fromJson(o: JSONObject) = ManagedHost(
            o.optString("id").ifBlank { UUID.randomUUID().toString() },
            o.optString("name"), o.optString("host"),
            o.optInt("sshPort", 22), o.optString("sshUser", "root"),
            o.optString("sshPassword"), o.optString("sshKey"), o.optString("hostPin"),
            o.optInt("adminPort", 56002), o.optString("adminToken"), o.optString("adminPin"),
            o.optInt("dtlsPort", 56000), o.optInt("rawPort", 56001),
            o.optString("password"), o.optString("version"),
        )
    }
}

data class AppConfig(
    val version: Int = 1,
    val activeId: String = "",
    val settings: AppSettings = AppSettings(),
    val profiles: List<Profile> = emptyList(),
    val managedHosts: List<ManagedHost> = emptyList(),
) {
    fun toJson() = JSONObject().apply {
        put("version", version); put("activeId", activeId)
        put("settings", JSONObject().apply {
            put("theme", settings.theme)
            put("palette", settings.palette)
            put("dynamicColor", settings.dynamicColor)
            put("interfaceRole", settings.interfaceRole)
            put("autoSwitchToLogs", settings.autoSwitchToLogs)
            put("connectionPipelineEnabled", settings.connectionPipelineEnabled)
            put("autoConnect", settings.autoConnect)
            put("blockIPv6", settings.blockIPv6)
            put("killSwitch", settings.killSwitch)
            put("logLevel", settings.logLevel)
            put("keepAliveSeconds", settings.keepAliveSeconds)
            put("vkAccountToken", settings.vkAccountToken)
            put("maxAccountToken", settings.maxAccountToken)
            put("netMode", settings.netMode)
            put("torTransport", settings.torTransport)
            put("torBridges", settings.torBridges)
            put("torExit", settings.torExit)
        })
        put("profiles", JSONArray().apply { profiles.forEach { put(it.toJson()) } })
        put("managedHosts", JSONArray().apply { managedHosts.forEach { put(it.toJson()) } })
    }

    companion object {
        fun fromJson(o: JSONObject): AppConfig {
            val s = o.optJSONObject("settings") ?: JSONObject()
            val oldVersion = o.optInt("version", 1)
            val storedPalette = s.optString("palette", "mono")
            // v2: чёрно-белая тема по умолчанию; старый дефолт indigo переносим.
            val palette = if (oldVersion < 2 && storedPalette == "indigo") "mono" else storedPalette
            return AppConfig(
                version = 2,
                activeId = o.optString("activeId"),
                settings = AppSettings(
                    theme = s.optString("theme", "system"),
                    palette = palette,
                    dynamicColor = s.optBoolean("dynamicColor", false),
                    interfaceRole = s.optString("interfaceRole", "admin"),
                    autoSwitchToLogs = s.optBoolean("autoSwitchToLogs", true),
                    connectionPipelineEnabled = s.optBoolean("connectionPipelineEnabled", true),
                    autoConnect = s.optBoolean("autoConnect", false),
                    blockIPv6 = s.optBoolean("blockIPv6", true),
                    killSwitch = s.optBoolean("killSwitch", false),
                    logLevel = s.optString("logLevel", "info"),
                    keepAliveSeconds = s.optInt("keepAliveSeconds", 10),
                    vkAccountToken = s.optString("vkAccountToken"),
                    maxAccountToken = s.optString("maxAccountToken"),
                    netMode = s.optString("netMode", "tunnel"),
                    torTransport = s.optString("torTransport", "snowflake"),
                    torBridges = s.optString("torBridges"),
                    torExit = s.optString("torExit"),
                ),
                profiles = o.optJSONArray("profiles")?.let { a ->
                    (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { Profile.fromJson(it) } }
                } ?: emptyList(),
                managedHosts = o.optJSONArray("managedHosts")?.let { a ->
                    (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { ManagedHost.fromJson(it) } }
                } ?: emptyList(),
            )
        }
    }
}
