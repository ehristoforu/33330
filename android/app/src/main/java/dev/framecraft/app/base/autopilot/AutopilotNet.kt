package dev.framecraft.app.base.autopilot

import dev.framecraft.app.base.BaseDnsCache
import java.net.InetSocketAddress
import java.net.Socket

object AutopilotNet {
    private val controlHosts = listOf("ya.ru", "vk.com")

    fun ruControlReachable(timeoutMs: Int = 1500): Boolean {
        for (host in controlHosts) {
            val addresses = runCatching { BaseDnsCache.resolve(host) }.getOrDefault(emptyList())
            for (address in addresses.take(2)) {
                val ok = runCatching {
                    Socket().use { socket ->
                        socket.tcpNoDelay = true
                        socket.connect(InetSocketAddress(address, 443), timeoutMs)
                    }
                    true
                }.getOrDefault(false)
                if (ok) return true
            }
        }
        return false
    }
}
