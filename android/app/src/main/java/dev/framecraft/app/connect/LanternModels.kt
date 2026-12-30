package dev.framecraft.app.connect

import org.json.JSONObject

data class LanternTunRequest(
    val mtu: Int,
    val autoRoute: Boolean,
    val inet4: List<Pair<String, Int>>,
    val inet6: List<Pair<String, Int>>,
    val dnsServers: List<String>,
    val routes4: List<Pair<String, Int>>,
    val routes6: List<Pair<String, Int>>,
    val excludes4: List<Pair<String, Int>>,
    val excludes6: List<Pair<String, Int>>,
    val routeRanges4: List<Pair<String, Int>>,
    val routeRanges6: List<Pair<String, Int>>,
) {
    companion object {
        fun parse(payload: String): LanternTunRequest {
            val json = JSONObject(payload)
            return LanternTunRequest(
                mtu = json.optInt("mtu", 1500).coerceIn(576, 9000),
                autoRoute = json.optBoolean("auto_route", true),
                inet4 = prefixes(json, "inet4_address"),
                inet6 = prefixes(json, "inet6_address"),
                dnsServers = json.optJSONArray("dns_servers")?.let { arr ->
                    (0 until arr.length()).map { arr.getString(it) }
                } ?: emptyList(),
                routes4 = prefixes(json, "routes4"),
                routes6 = prefixes(json, "routes6"),
                excludes4 = prefixes(json, "excludes4"),
                excludes6 = prefixes(json, "excludes6"),
                routeRanges4 = prefixes(json, "route_ranges4"),
                routeRanges6 = prefixes(json, "route_ranges6"),
            )
        }

        private fun prefixes(json: JSONObject, key: String): List<Pair<String, Int>> =
            json.optJSONArray(key)?.let { arr ->
                (0 until arr.length()).mapNotNull { i ->
                    val cidr = arr.optString(i)
                    val slash = cidr.lastIndexOf('/')
                    if (slash <= 0) return@mapNotNull null
                    val address = cidr.substring(0, slash).trim()
                    val prefix = cidr.substring(slash + 1).trim().toIntOrNull() ?: return@mapNotNull null
                    if (address.isEmpty() || prefix < 0) null else address to prefix
                }
            } ?: emptyList()
    }
}

data class LanternUiState(
    val starting: Boolean = false,
    val connected: Boolean = false,
    val pinging: Boolean = false,
    val error: String = "",
    val snapshot: LanternSnapshot? = null,
)
