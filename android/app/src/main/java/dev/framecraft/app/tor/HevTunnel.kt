package dev.framecraft.app.tor

object HevTunnel {
    val available: Boolean = try {
        System.loadLibrary("hev-tunnel-jni")
        true
    } catch (_: Throwable) {
        false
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
