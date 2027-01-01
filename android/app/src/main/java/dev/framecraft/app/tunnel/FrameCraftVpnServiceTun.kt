package dev.framecraft.app.tunnel
import dev.framecraft.app.ui.UiText
import android.net.IpPrefix
import android.net.VpnService
import android.os.Build
import dev.framecraft.app.R
import dev.framecraft.app.data.Profile
import dev.framecraft.app.data.FrameCraftStore
import dev.framecraft.app.network.SystemDnsPolicy
import java.net.InetAddress

internal fun FrameCraftVpnService.addTunDnsServers(
    builder: VpnService.Builder,
    servers: List<String>,
    addRoutes: Boolean = false,
) {
    val effective = SystemDnsPolicy.vpnDnsServers(this, servers.filter { it.isNotBlank() })
    effective.forEach { server ->
        runCatching { builder.addDnsServer(server) }
        if (addRoutes) {
            when {
                server.contains(':') -> runCatching { builder.addRoute(server, 128) }
                server.matches(Regex("\\d{1,3}(\\.\\d{1,3}){3}")) -> runCatching { builder.addRoute(server, 32) }
            }
        }
    }
}

internal fun FrameCraftVpnService.applyRouting(
    builder: VpnService.Builder,
    split: dev.framecraft.app.data.SplitTunnel,
    tunnelIpv6: Boolean = false,
) {
    val resolved = runCatching { DomainRouteResolver.resolve(this, split.domains) }.getOrDefault(emptyList())
    val systemDns = SystemDnsPolicy.bypassAddresses(this)
    val all = BypassRoutes.parseCidrs(split.cidrs + resolved + systemDns)
    val v4 = all.filter { it.family == 4 }
    val v6 = all.filter { it.family == 6 }
    if (Build.VERSION.SDK_INT >= 33) {
        builder.addRoute("0.0.0.0", 0)
        if (tunnelIpv6) builder.addRoute("::", 0)
        all.forEach { c ->
            runCatching {
                builder.excludeRoute(IpPrefix(InetAddress.getByAddress(c.bytes), c.prefix))
            }
        }
    } else {
        if (v4.isEmpty()) {
            builder.addRoute("0.0.0.0", 0)
        } else {
            val allowed = BypassRoutes.allowedRoutesExcluding(v4, 4)
            if (allowed.isEmpty()) {
                builder.addRoute("0.0.0.0", 0)
            } else {
                allowed.forEach { c -> runCatching { builder.addRoute(c.toAddressString(), c.prefix) } }
            }
        }
        if (tunnelIpv6) {
            if (v6.isEmpty()) {
                builder.addRoute("::", 0)
            } else {
                val allowedV6 = BypassRoutes.allowedRoutesExcluding(v6, 6)
                if (allowedV6.isEmpty()) {
                    builder.addRoute("::", 0)
                } else {
                    allowedV6.forEach { c -> runCatching { builder.addRoute(c.toAddressString(), c.prefix) } }
                }
            }
        }
    }
    if (split.domains.isNotEmpty()) {
        CoreController.log(UiText.get(R.string.ui_routing_domeny_ip, split.domains.size, resolved.size))
    }
    if (split.cidrs.isNotEmpty()) {
        CoreController.log("[routing] CIDR: ${split.cidrs.size} · IPv4 ${v4.size} · IPv6 ${v6.size}")
    }
}

internal fun FrameCraftVpnService.applyRoutingPackages(
    builder: VpnService.Builder,
    split: dev.framecraft.app.data.SplitTunnel,
    allowSelf: Boolean = false,
) {
    when (split.mode) {
        "include" -> {
            val targets = split.packages.filter { it != packageName }.distinct()
            if (targets.isEmpty()) {
                disallowAllApps(builder, allowSelf)
            } else {
                targets.forEach { pkg ->
                    runCatching { builder.addAllowedApplication(pkg) }
                        .onFailure { CoreController.log(UiText.get(R.string.ui_routing_prilozhenie_ne_naydeno, pkg)) }
                }
                if (allowSelf) runCatching { builder.addAllowedApplication(packageName) }
            }
        }
        "exclude" -> {
            if (!allowSelf) runCatching { builder.addDisallowedApplication(packageName) }
            split.packages.filter { it != packageName }.distinct().forEach { pkg ->
                runCatching { builder.addDisallowedApplication(pkg) }
            }
        }
        else -> if (!allowSelf) runCatching { builder.addDisallowedApplication(packageName) }
    }
}

internal fun FrameCraftVpnService.disallowAllApps(builder: VpnService.Builder, allowSelf: Boolean = false) {
    if (!allowSelf) runCatching { builder.addDisallowedApplication(packageName) }
    val installed = runCatching {
        packageManager.getInstalledApplications(0).map { it.packageName }
    }.getOrDefault(emptyList())
    installed.filter { it != packageName }.forEach { pkg ->
        runCatching { builder.addDisallowedApplication(pkg) }
    }
}

internal fun FrameCraftVpnService.openTun(split: dev.framecraft.app.data.SplitTunnel, ip: String, dns: String, mtu: Int, blockIPv6: Boolean) {
    if (tun != null || stopping) return
    val builder = VpnService.Builder()
        .setSession("FrameCraft")
        .setMtu(mtu.coerceIn(576, 1500))
        .addAddress(ip, 32)

    var useIpv6 = false
    if (blockIPv6) {
        useIpv6 = runCatching {
            builder.addAddress("fd00:77::2", 128)
            true
        }.getOrDefault(false)
    }
    applyRouting(builder, split, tunnelIpv6 = useIpv6)

    val dnsList = dns.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        .ifEmpty { listOf("1.1.1.1", "1.0.0.1") }
    addTunDnsServers(builder, dnsList)

    applyRoutingPackages(builder, split)

    applyUnderlying(builder)
    val fd = runCatching { builder.establish() }.getOrElse { e ->
        fatal("TUN: establish(): ${e.message ?: e.javaClass.simpleName}")
        return
    } ?: run {
        fatal(UiText.get(R.string.ui_tun_establish_vernul_null))
        return
    }
    tun = fd
    onTunUp()
    bridge = TunBridge(fd, 9000).also { it.start() }
    CoreController.setTunReady(ip)
    updateNotification(UiText.get(R.string.ui_podklyucheno_70db59, ip))
}

internal fun FrameCraftVpnService.openWgTun(p: Profile, b64: String) {
    if (tun != null || stopping) return
    val ini = runCatching {
        String(android.util.Base64.decode(b64, android.util.Base64.DEFAULT), Charsets.UTF_8)
    }.getOrElse {
        fatal(UiText.get(R.string.ui_wgconf_ne_dekodiruetsya))
        return
    }
    val wg = WgConfig.parse(ini)
    if (wg.address.isBlank()) {
        fatal(UiText.get(R.string.ui_wgconf_bez_adresa))
        return
    }
    val blockIPv6 = FrameCraftStore(this).load().settings.blockIPv6
    val builder = VpnService.Builder()
        .setSession("FrameCraft")
        .setMtu(wg.mtu.coerceIn(576, 1500))
    var hasV6 = false
    for (addr in wg.addresses) {
        val ip = addr.substringBefore("/")
        val v6 = ip.contains(":")
        val prefix = addr.substringAfter("/", if (v6) "128" else "32").toIntOrNull() ?: if (v6) 128 else 32
        runCatching { builder.addAddress(ip, prefix) }.onSuccess { if (v6) hasV6 = true }
    }
    var useIpv6 = hasV6
    if (!hasV6 && blockIPv6) {
        useIpv6 = runCatching {
            builder.addAddress("fd00:77::2", 128)
            true
        }.getOrDefault(false)
    }
    val routing = FrameCraftStore(this).load().settings.routing
    applyRouting(builder, routing, tunnelIpv6 = useIpv6)
    val dnsList = wg.dns.ifEmpty { p.dns.ifEmpty { listOf("1.1.1.1", "1.0.0.1") } }
    addTunDnsServers(builder, dnsList)
    applyRoutingPackages(builder, routing)

    applyUnderlying(builder)
    val fd = runCatching { builder.establish() }.getOrElse { e ->
        fatal("TUN: establish(): ${e.message ?: e.javaClass.simpleName}")
        return
    } ?: run {
        fatal(UiText.get(R.string.ui_tun_establish_vernul_null))
        return
    }
    tun = fd
    onTunUp()
    if (!CoreController.serveTunFd(CoreController.tunSockPath(this), fd)) {
        fatal(UiText.get(R.string.ui_tun_fd_ne_doshel_do_yadra))
        return
    }
    CoreController.setTunReady(wg.address)
    CoreController.log(UiText.get(R.string.ui_ok_wireguard_podnyat, wg.address))
    updateNotification(UiText.get(R.string.ui_podklyucheno_70db59, wg.address))
}
