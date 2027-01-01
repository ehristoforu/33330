package dev.framecraft.app.data

import org.json.JSONObject
import java.util.UUID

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
    val dtlsPort: Int = 56001,
    val rawPort: Int = 56003,
    val password: String = "",
    val version: String = "",
    val kind: String = "qwdtt",
    val extra: String = "{}",
    val sudoPassword: String = "",
    val keyPassword: String = "",
    val installed: Boolean = false,
    val profileLink: String = "",
    val groupId: String = "",
    val groupName: String = "",
) {
    fun toJson() = JSONObject().apply {
        put("id", id); put("name", name); put("host", host)
        put("sshPort", sshPort); put("sshUser", sshUser); put("sshPassword", sshPassword)
        put("sshKey", sshKey); put("hostPin", hostPin)
        put("adminPort", adminPort); put("adminToken", adminToken); put("adminPin", adminPin)
        put("dtlsPort", dtlsPort); put("rawPort", rawPort)
        put("password", password); put("version", version)
        put("kind", kind); put("extra", extra)
        put("sudoPassword", sudoPassword); put("keyPassword", keyPassword)
        put("installed", installed); put("profileLink", profileLink)
        if (groupId.isNotBlank()) put("groupId", groupId)
        if (groupName.isNotBlank()) put("groupName", groupName)
    }

    companion object {
        fun fromJson(o: JSONObject) = ManagedHost(
            o.optString("id").ifBlank { UUID.randomUUID().toString() },
            o.optString("name"), o.optString("host"),
            o.optInt("sshPort", 22), o.optString("sshUser", "root"),
            o.optString("sshPassword"), o.optString("sshKey"), o.optString("hostPin"),
            o.optInt("adminPort", 56002), o.optString("adminToken"), o.optString("adminPin"),
            o.optInt("dtlsPort", 56001), o.optInt("rawPort", 56003),
            o.optString("password"), o.optString("version"),
            o.optString("kind").ifBlank { "qwdtt" }, o.optString("extra").ifBlank { "{}" },
            o.optString("sudoPassword"), o.optString("keyPassword"),
            o.optBoolean("installed", false), o.optString("profileLink"),
            o.optString("groupId"), o.optString("groupName"),
        )
    }
}
