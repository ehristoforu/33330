package dev.framecraft.app.tor

import IPtProxy.Controller
import android.content.Context
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.data.Profile
import dev.framecraft.app.tunnel.CoreController
import org.torproject.jni.TorService
import java.io.File

object TorSpecWriter {
    fun configureSnowflake(c: Controller, spec: TorSpec) {
        val raw = spec.bridges.mapNotNull { TorBridges.parse(it) }.firstOrNull()
        val ice = raw?.raw?.let { bridgeIce(it) }.orEmpty()
        if (spec.amp) {
            c.snowflakeBrokerUrl = TorBridges.AMP_BROKER
            c.snowflakeFrontDomains = TorBridges.AMP_FRONTS.joinToString(",")
            c.snowflakeAmpCacheUrl = TorBridges.AMP_CACHE
        } else {
            c.snowflakeBrokerUrl = raw?.url?.takeIf { it.isNotBlank() } ?: TorBridges.AMP_BROKER
            c.snowflakeFrontDomains = raw?.fronts?.joinToString(",").orEmpty()
            c.snowflakeAmpCacheUrl = ""
        }
        c.snowflakeIceServers = ice
        c.snowflakeSqsUrl = ""
        c.snowflakeSqsCreds = ""
        CoreController.log(
            "[tor] Snowflake: broker=${c.snowflakeBrokerUrl} fronts=${c.snowflakeFrontDomains}" +
                if (spec.amp) " AMP=${c.snowflakeAmpCacheUrl}" else "",
        )
    }

    fun writeTorrc(ctx: Context, spec: TorSpec, p: Profile, ptPort: Int, s: AppSettings) {
        val torrc = buildString {
            appendLine("AvoidDiskWrites 1")
            appendLine("SocksPort auto")
            appendLine("DNSPort ${TorEngine.DNS_PORT}")
            appendLine("SafeSocks 0")
            appendLine("TestSocks 0")
            appendLine("VirtualAddrNetwork 10.192.0.0/10")
            appendLine("AutomapHostsOnResolve 1")
            appendLine("CircuitPadding 1")
            appendLine("ConnectionPadding ${if (s.torMasking && s.torPadding) 1 else 0}")
            if (s.torMasking && s.torReducedPadding) appendLine("ReducedConnectionPadding 1")
            if (s.torMasking && s.torFirewallPorts) appendLine("FascistFirewall 1")
            appendLine("DormantClientTimeout 10 minutes")
            appendLine("DormantCanceledByStartup 1")
            appendLine("DisableNetwork 0")
            appendLine("DataDirectory ${File(ctx.filesDir, "tor").absolutePath}")
            if (spec.bridges.isNotEmpty()) {
                appendLine("UseBridges 1")
                if (spec.plugin != null && ptPort > 0) {
                    appendLine("ClientTransportPlugin ${spec.pluginKey} socks5 127.0.0.1:$ptPort")
                }
                spec.bridges.forEach { appendLine("Bridge $it") }
            } else {
                appendLine("UseBridges 0")
            }
            val exit = p.torExit.trim().lowercase()
            if (exit.length == 2) {
                appendLine("ExitNodes {$exit}")
                appendLine("StrictNodes 1")
            }
        }
        val defaults = runCatching { TorService.getDefaultsTorrc(ctx).readText() }.getOrDefault("")
        TorService.getTorrc(ctx).writeText(defaults + "\n" + torrc + "\n")
        CoreController.log("[tor] torrc записан, запускаю TorService")
    }

    private fun bridgeIce(line: String): String =
        line.split(Regex("\\s+")).firstOrNull { it.startsWith("ice=") }?.substringAfter('=') ?: ""
}
