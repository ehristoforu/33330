package dev.framecraft.app.connect
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.Context
import android.content.SharedPreferences
import ca.psiphon.PsiphonTunnel
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.tunnel.CoreController
import dev.framecraft.app.tunnel.Telemetry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.net.ServerSocket
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

internal fun psiphonErrorDetail(t: Throwable): String {
    val parts = ArrayList<String>()
    var current: Throwable? = t
    var depth = 0
    while (current != null && depth < 4) {
        val name = current.javaClass.simpleName.ifBlank { current.javaClass.name }
        val message = current.message?.trim().orEmpty()
        parts.add(if (message.isEmpty() || message == name) name else "$name: $message")
        current = current.cause
        depth++
    }
    return parts.joinToString(" | ").take(500)
}

internal fun psiphonReservePort(): Int = runCatching { ServerSocket(0).use { it.localPort } }.getOrDefault(0)

internal fun psiphonServerEntries(app: Context): String {
    PsiphonService.serverEntriesCache?.let { return it }
    val text = runCatching {
        app.assets.open("server_entries.txt").bufferedReader().use { it.readText().trim() }
    }.getOrDefault("")
    PsiphonService.serverEntriesCache = text
    return text
}

internal fun psiphonDir(app: Context): File = File(app.filesDir, "psiphon").apply { mkdirs() }

internal fun psiphonLogServerListState(app: Context) {
    val file = File(psiphonDir(app), "psiphon_remote_server_list")
    if (file.isFile && file.length() > 0L) {
        CoreController.log("[psiphon] " + UiText.get(R.string.ui_spisok_serverov_bayt, file.length()))
    } else {
        CoreController.log("[psiphon] " + UiText.get(R.string.ui_spisok_serverov_vstroennyy_vneshniy_esche_ne_zag))
    }
}
