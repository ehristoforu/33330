package dev.framecraft.app.tor

import android.content.Context
import android.util.Log
import java.io.File

object HevTunnel {
    private const val TAG = "HevTunnel"
    private val names = listOf("hev_tunnel_jni", "hev-tunnel-jni")

    @Volatile var available: Boolean = false
        private set

    @Volatile var loadError: String = ""
        private set

    @Synchronized
    fun ensure(context: Context) {
        if (available || loadError.startsWith("loaded")) return
        val errors = mutableListOf<String>()
        runCatching { System.loadLibrary("hev-socks5-tunnel") }
            .onFailure { errors += "core: ${it.javaClass.simpleName}: ${it.message}" }
        for (name in names) {
            runCatching { System.loadLibrary(name) }
                .onSuccess {
                    available = true
                    loadError = "loaded:$name"
                    Log.i(TAG, "loaded $name")
                    return
                }
                .onFailure { errors += "$name: ${it.javaClass.simpleName}: ${it.message}" }
        }
        val dir = context.applicationInfo.nativeLibraryDir
        for (name in names) {
            val file = File(dir, "lib$name.so")
            if (!file.exists()) {
                errors += "${file.name}: отсутствует в $dir"
                continue
            }
            runCatching { System.load(file.absolutePath) }
                .onSuccess {
                    available = true
                    loadError = "loaded:${file.absolutePath}"
                    Log.i(TAG, "loaded ${file.absolutePath}")
                    return
                }
                .onFailure { errors += "${file.absolutePath}: ${it.javaClass.simpleName}: ${it.message}" }
        }
        loadError = errors.joinToString(" | ")
        Log.e(TAG, "load failed: $loadError")
    }

    external fun nativeStart(config: String, tunFd: Int): Int

    external fun nativeStop()

    external fun nativeSetRejectQuic(enabled: Boolean)
    external fun nativeSetRejectNonDnsUdp(enabled: Boolean)
    external fun nativeIsRunning(): Boolean

    external fun nativeGetStats(): LongArray?

    fun config(socksPort: Int, mtu: Int): String = """
        misc:
          log-level: warn
          task-stack-size: 81920
        tunnel:
          ipv4: 198.18.0.1
          ipv6: 'fc00::1'
          mtu: $mtu
        socks5:
          address: 127.0.0.1
          port: $socksPort
          udp: 'udp'
        mapdns:
          address: 198.18.0.2
          port: 53
          network: 240.0.0.0
          netmask: 240.0.0.0
          cache-size: 10000
    """.trimIndent() + "\n"
}
