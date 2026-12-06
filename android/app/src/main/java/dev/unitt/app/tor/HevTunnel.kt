package dev.unitt.app.tor

/**
 * JNI-биндинг hev-socks5-tunnel — ровно та библиотека, на которой работает
 * VPN в Orbot: TUN -> SOCKS5 Tor, DNS через mapdns внутри.
 *
 * Код C скопирован из рабочего примера (SlipNet/Orbot, hev-socks5-tunnel,
 * MIT) без переписывания; изменены только имена JNI-функций под этот класс.
 */
object HevTunnel {
    val available: Boolean = try {
        System.loadLibrary("hev-tunnel-jni")
        true
    } catch (_: Throwable) {
        false
    }

    /** Запускает туннель на готовом TUN-fd. 0 — успех. */
    external fun nativeStart(config: String, tunFd: Int): Int

    /** Останавливает туннель и ждёт поток. */
    external fun nativeStop()

    external fun nativeSetRejectQuic(enabled: Boolean)
    external fun nativeSetRejectNonDnsUdp(enabled: Boolean)
    external fun nativeIsRunning(): Boolean

    /** [txPackets, txBytes, rxPackets, rxBytes] */
    external fun nativeGetStats(): LongArray?

    /** Конфиг как у Orbot: mapdns и UDP поверх SOCKS5. */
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
