package dev.framecraft.app.connect

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import dev.framecraft.app.data.AppSettings
import org.json.JSONArray
import org.json.JSONObject

internal fun mozillaSystemDns(context: Context): List<String> {
    val app = context.applicationContext ?: context
    val cm = runCatching { app.getSystemService(ConnectivityManager::class.java) }.getOrNull() ?: return emptyList()
    val active = runCatching { cm.activeNetwork }.getOrNull()?.takeIf { n ->
        val caps = runCatching { cm.getNetworkCapabilities(n) }.getOrNull()
        caps != null && !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }
    val network = active ?: runCatching {
        @Suppress("DEPRECATION")
        cm.allNetworks.firstOrNull { n ->
            val caps = cm.getNetworkCapabilities(n)
            caps != null && !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }
    }.getOrNull() ?: return emptyList()
    val lp = runCatching { cm.getLinkProperties(network) }.getOrNull() ?: return emptyList()
    return lp.dnsServers.mapNotNull { it.hostAddress?.takeIf { value -> value.isNotBlank() } }.distinct().take(4)
}

fun mozillaPatch(settings: AppSettings, systemDns: List<String> = emptyList()): JSONObject {
    val server = settings.mozillaServer.trim()
    val country = if (server.isNotEmpty()) "" else settings.mozillaCountry.trim()
    val dns = JSONArray()
    settings.mozillaDnsServers.forEach { value ->
        val clean = value.trim()
        if (clean.isNotEmpty()) dns.put(clean)
    }
    return JSONObject()
        .put("transport", BaseModeCatalog.normalizeMozillaTransport(settings.mozillaTransport))
        .put("ip_version", BaseModeCatalog.normalizeMozillaIpVersion(settings.mozillaIpVersion))
        .put("country", country)
        .put("server", server)
        .put("upstream_connections", settings.mozillaUpstreamConnections.coerceIn(1, 16))
        .put("max_connections", settings.mozillaMaxConnections.coerceIn(0, 4096))
        .put("idle_sleep_minutes", settings.mozillaIdleSleepMinutes.coerceIn(0, 1440))
        .put("switch_threshold_percent", settings.mozillaSwitchThresholdPercent.coerceIn(1, 100).toDouble())
        .put("api_relay", settings.mozillaApiRelay.trim())
        .put("api_relay_enabled", settings.mozillaApiRelayEnabled)
        .put("api_relay_ech", BaseModeCatalog.normalizeMozillaEch(settings.mozillaApiRelayEch))
        .put("api_relay_ech_config", settings.mozillaApiRelayEchConfig.trim())
        .put(
            "guardian_endpoint",
            if (settings.mozillaGuardianEndpointCustom) {
                settings.mozillaGuardianEndpoint.trim().ifBlank { "https://vpn.mozilla.org" }
            } else {
                "https://vpn.mozilla.org"
            },
        )
        .put("hello_split", BaseModeCatalog.normalizeMozillaHelloSplit(settings.mozillaHelloSplit))
        .put("edge", settings.mozillaEdge.trim())
        .put("upstream_proxy", settings.mozillaUpstreamProxy.trim())
        .put("upstream_proxy_enabled", settings.mozillaUpstreamProxyEnabled)
        .put("upstream_proxy_type", BaseModeCatalog.normalizeMozillaProxyType(settings.mozillaUpstreamProxyType))
        .put("upstream_proxy_username", settings.mozillaUpstreamProxyUsername.trim())
        .put("upstream_proxy_password", settings.mozillaUpstreamProxyPassword)
        .put("dns_servers", dns)
        .put("system_dns", JSONArray(systemDns))
        .put("dns_fallback_to_system", settings.mozillaDnsFallbackToSystem)
        .put("verbose", settings.mozillaVerbose)
}

