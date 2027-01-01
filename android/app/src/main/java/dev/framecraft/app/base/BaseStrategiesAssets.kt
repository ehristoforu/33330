package dev.framecraft.app.base
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.Context
import java.io.File

private const val ASSET_BLOBS = "base/blobs"
private const val ASSET_LISTS = "base/lists"
private const val BLOBS_DIR = "base_blobs"
private const val LISTS_DIR = "base_lists"

private val aliases = mapOf(
    "active_discord" to "ACTIVE_DISCORD_UDP.bin",
    "active_game" to "ACTIVE_GAME_UDP.bin",
    "quic_4pda" to "quic_initial_4pda_to.bin",
    "quic_5ka" to "quic_initial_5ka_ru.bin",
    "quic_lemana" to "quic_initial_lemana_pro.bin",
    "quic_rutube" to "quic_initial_rutube_ru.bin",
    "quic_steam_chat" to "quic_initial_steam_chat_com.bin",
    "quic_steamcomm" to "quic_initial_steamcommunity_com.bin",
    "quic_steamstatic" to "quic_initial_steamstatic_com.bin",
    "quic_tencent" to "quic_initial_tencent_com.bin",
    "quic_google" to "quic_initial_www_google_com.bin",
    "quic_google2" to "quic_initial_www_google_com_2.bin",
    "quic_google3" to "quic_initial_www_google_com_3.bin",
    "stun" to "stun.bin",
    "stun2" to "stun2.bin",
    "tls_4pda" to "tls_clienthello_4pda_to.bin",
    "tls_5ka" to "tls_clienthello_5ka_ru.bin",
    "tls_awswaf" to "tls_clienthello_awswaf_com.bin",
    "tls_max" to "tls_clienthello_max_ru.bin",
    "tls_onetrust" to "tls_clienthello_max_ru.bin",
    "tls_sochi_park" to "tls_clienthello_sochi_park.bin",
    "tls_steam_chat" to "tls_clienthello_steam_chat_com.bin",
    "tls_steamstatic" to "tls_clienthello_steamstatic_com.bin",
    "tls_teamspeak" to "tls_clienthello_teamspeak_com.bin",
    "tls_google" to "tls_clienthello_www_google_com.bin",
    "tls_google2" to "tls_clienthello_www_google_com_2.bin",
    "tls_google3" to "tls_clienthello_www_google_com_3.bin",
    "tls_sferum" to "tls_clienthello_www_sferum_ru.bin",
)

internal fun ensureBaseStrategyLists(context: Context) {
    val dir = File(context.filesDir, LISTS_DIR)
    val assets = runCatching { context.assets.list(ASSET_LISTS)?.toList().orEmpty() }
        .getOrDefault(emptyList())
    if (dir.isDirectory && assets.isNotEmpty() && dir.list()?.size == assets.size) return
    dir.mkdirs()
    for (name in assets) {
        runCatching {
            context.assets.open("$ASSET_LISTS/$name").use { input ->
                File(dir, name).outputStream().use { input.copyTo(it) }
            }
        }
    }
}

internal fun baseStrategyListPath(context: Context, raw: String): String? {
    val name = raw.trim()
    if (name.isEmpty() || name.contains('/') || name.contains('\\') || name.contains("..")) return null
    val candidates = listOf(name, "$name.txt")
    for (candidate in candidates) {
        val out = File(File(context.filesDir, LISTS_DIR), candidate)
        if (out.isFile && out.length() > 0) return out.absolutePath
    }
    return null
}

internal fun ensureBaseStrategyBlobs(context: Context) {
    val dir = File(context.filesDir, BLOBS_DIR)
    val assets = runCatching { context.assets.list(ASSET_BLOBS)?.toList().orEmpty() }
        .getOrDefault(emptyList())
    if (dir.isDirectory && assets.isNotEmpty() && dir.list()?.size == assets.size) return
    dir.mkdirs()
    for (name in assets) {
        runCatching {
            context.assets.open("$ASSET_BLOBS/$name").use { input ->
                File(dir, name).outputStream().use { input.copyTo(it) }
            }
        }
    }
}

internal fun baseStrategyBlobPath(context: Context, raw: String): String? {
    val name = raw.trim()
    if (name.isEmpty() || name.contains('/') || name.contains('\\') || name.contains("..")) return null
    val file = aliases[name.lowercase()]
        ?: aliases[name.lowercase().removeSuffix(".bin")]
        ?: name.takeIf { it.endsWith(".bin", true) }
        ?: "$name.bin"
    val out = File(File(context.filesDir, BLOBS_DIR), file)
    return if (out.isFile) out.absolutePath else null
}
