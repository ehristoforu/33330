package dev.framecraft.app.connect

import org.json.JSONArray
import org.json.JSONObject

data class MozillaUsage(
    val unlimited: Boolean = false,
    val limitBytes: Long = 0L,
    val remainingBytes: Long = 0L,
    val usedBytes: Long = 0L,
    val usedPercent: Double = 0.0,
    val resetAt: String = "",
    val checkedAt: String = "",
) {
    companion object {
        fun fromJson(o: JSONObject?): MozillaUsage? {
            if (o == null) return null
            return MozillaUsage(
                unlimited = o.optBoolean("unlimited", false),
                limitBytes = o.optLong("limit_bytes", 0L),
                remainingBytes = o.optLong("remaining_bytes", 0L),
                usedBytes = o.optLong("used_bytes", 0L),
                usedPercent = o.optDouble("used_percent", 0.0),
                resetAt = o.optString("reset_at", ""),
                checkedAt = o.optString("checked_at", ""),
            )
        }
    }
}

data class MozillaAccount(
    val id: String = "",
    val email: String = "",
    val label: String = "",
    val name: String = "",
    val status: String = "",
    val reason: String = "",
    val reasonCode: String = "",
    val active: Boolean = false,
    val enabled: Boolean = true,
    val addedAt: String = "",
    val retryAt: String = "",
    val usage: MozillaUsage? = null,
    val deviceId: String = "",
) {
    val displayName: String get() = label.ifBlank { email.ifBlank { name.ifBlank { id } } }

    companion object {
        fun fromJson(o: JSONObject): MozillaAccount = MozillaAccount(
            id = o.optString("id", ""),
            email = o.optString("email", ""),
            label = o.optString("label", ""),
            name = o.optString("name", ""),
            status = o.optString("status", ""),
            reason = o.optString("reason", ""),
            reasonCode = o.optString("reason_code", ""),
            active = o.optBoolean("active", false),
            enabled = o.optBoolean("enabled", true),
            addedAt = o.optString("added_at", ""),
            retryAt = o.optString("retry_at", ""),
            usage = MozillaUsage.fromJson(o.optJSONObject("usage")),
            deviceId = o.optString("device_id", ""),
        )

        fun parseList(array: JSONArray?): List<MozillaAccount> {
            if (array == null) return emptyList()
            val out = ArrayList<MozillaAccount>(array.length())
            for (i in 0 until array.length()) {
                array.optJSONObject(i)?.let { out += fromJson(it) }
            }
            return out
        }
    }
}

data class MozillaServer(
    val addr: String = "",
    val countryName: String = "",
    val countryCode: String = "",
    val cityName: String = "",
    val cityCode: String = "",
    val recommended: Boolean = false,
) {
    val displayName: String
        get() {
            val title = CountryLabels.label(countryCode, countryName)
            val city = cityName.trim()
            val details = city.takeIf { it.isNotEmpty() && !it.equals(countryName.trim(), ignoreCase = true) }
            val base = title.ifBlank { city.ifBlank { countryName.trim() } }
            return when {
                details == null -> base
                base.isBlank() -> details
                else -> "$base ($details)"
            }
        }

    companion object {
        fun fromJson(o: JSONObject): MozillaServer? {
            val addr = o.optString("addr", "").trim()
            if (addr.isEmpty()) return null
            return MozillaServer(
                addr = addr,
                countryName = o.optString("country_name", ""),
                countryCode = o.optString("country_code", "").uppercase(),
                cityName = o.optString("city_name", ""),
                cityCode = o.optString("city_code", ""),
                recommended = o.optBoolean("recommended", false),
            )
        }

        fun parseList(array: JSONArray?): List<MozillaServer> {
            if (array == null) return emptyList()
            val out = ArrayList<MozillaServer>(array.length())
            for (i in 0 until array.length()) {
                array.optJSONObject(i)?.let { fromJson(it) }?.let { out += it }
            }
            return out.distinctBy { it.addr }
        }
    }
}

data class MozillaCountry(
    val code: String = "",
    val name: String = "",
    val count: Int = 0,
)

data class MozillaServerList(
    val updatedAt: String = "",
    val countries: List<MozillaCountry> = emptyList(),
    val servers: List<MozillaServer> = emptyList(),
    val selected: String = "",
) {
    fun serversFor(country: String): List<MozillaServer> {
        val code = country.trim().uppercase()
        val pool = if (code.isEmpty()) servers else servers.filter { it.countryCode == code }
        return pool.sortedWith(compareBy<MozillaServer> { it.countryName.lowercase() }.thenBy { it.cityName.lowercase() })
    }

    companion object {
        fun fromJson(o: JSONObject?): MozillaServerList {
            if (o == null) return MozillaServerList()
            val countriesArray = o.optJSONArray("countries")
            val countries = ArrayList<MozillaCountry>()
            if (countriesArray != null) {
                for (i in 0 until countriesArray.length()) {
                    val c = countriesArray.optJSONObject(i) ?: continue
                    val code = c.optString("code", "").uppercase()
                    if (code.isEmpty()) continue
                    countries += MozillaCountry(
                        code = code,
                        name = c.optString("name", "").ifBlank { code },
                        count = c.optInt("count", 0),
                    )
                }
            }
            return MozillaServerList(
                updatedAt = o.optString("updated_at", ""),
                countries = countries.filter { it.code != "REC" && it.code.length == 2 },
                servers = MozillaServer.parseList(o.optJSONArray("servers"))
                    .filter { !it.recommended && it.countryCode != "REC" },
                selected = o.optString("selected", ""),
            )
        }
    }
}

data class MozillaEngineState(
    val running: Boolean = false,
    val listen: String = "",
    val connected: Boolean = false,
    val transport: String = "",
    val transports: List<String> = emptyList(),
    val server: String = "",
    val country: String = "",
    val countryName: String = "",
    val cityName: String = "",
    val selectionSource: String = "",
    val lastError: String = "",
    val activeAccount: String = "",
    val proxyPassExpiresAt: String = "",
    val secondsUntilExpiry: Long = 0L,
    val accepting: Boolean = false,
    val quotaUnlimited: Boolean = false,
    val quotaLimitBytes: Long? = null,
    val quotaRemainingBytes: Long? = null,
    val quotaResetAt: String = "",
    val openConnections: Int = 0,
    val inUse: Int = 0,
    val startedAt: String = "",
    val updatedAt: String = "",
) {
    companion object {
        fun fromJson(o: JSONObject?): MozillaEngineState {
            if (o == null) return MozillaEngineState()
            val transports = ArrayList<String>()
            o.optJSONArray("transports")?.let { a ->
                for (i in 0 until a.length()) {
                    val value = a.optString(i, "")
                    if (value.isNotBlank()) transports += value
                }
            }
            return MozillaEngineState(
                running = o.optBoolean("running", false),
                listen = o.optString("listen", ""),
                connected = o.optBoolean("connected", false),
                transport = o.optString("transport", ""),
                transports = transports,
                server = o.optString("server", ""),
                country = o.optString("country", ""),
                countryName = o.optString("country_name", ""),
                cityName = o.optString("city_name", ""),
                selectionSource = o.optString("selection_source", ""),
                lastError = o.optString("last_error", ""),
                activeAccount = o.optString("active_account", ""),
                proxyPassExpiresAt = o.optString("proxy_pass_expires_at", ""),
                secondsUntilExpiry = o.optLong("seconds_until_expiry", 0L),
                accepting = o.optBoolean("accepting", false),
                quotaUnlimited = o.optBoolean("quota_unlimited", false),
                quotaLimitBytes = if (o.has("quota_limit_bytes") && !o.isNull("quota_limit_bytes")) o.optLong("quota_limit_bytes", 0L) else null,
                quotaRemainingBytes = if (o.has("quota_remaining_bytes") && !o.isNull("quota_remaining_bytes")) o.optLong("quota_remaining_bytes", 0L) else null,
                quotaResetAt = o.optString("quota_reset_at", ""),
                openConnections = o.optInt("open_connections", 0),
                inUse = o.optInt("in_use", 0),
                startedAt = o.optString("started_at", ""),
                updatedAt = o.optString("updated_at", ""),
            )
        }
    }
}

data class MozillaConfig(
    val transport: String = "h2",
    val ipVersion: String = "auto",
    val country: String = "",
    val server: String = "",
    val upstreamConnections: Int = 1,
    val maxConnections: Int = 256,
    val idleSleepMinutes: Int = 15,
    val switchThresholdPercent: Double = 95.0,
    val apiRelay: String = "",
    val apiRelayEnabled: Boolean = false,
    val apiRelayEch: String = "on",
    val apiRelayEchConfig: String = "",
    val guardianEndpoint: String = "https://vpn.mozilla.org",
    val helloSplit: String = "auto",
    val edge: String = "",
    val upstreamProxy: String = "",
    val upstreamProxyEnabled: Boolean = false,
    val upstreamProxyType: String = "",
    val upstreamProxyUsername: String = "",
    val upstreamProxyPassword: String = "",
    val dnsServers: List<String> = emptyList(),
    val dnsFallbackToSystem: Boolean = true,
    val verbose: Boolean = false,
) {
    companion object {
        fun fromJson(o: JSONObject?): MozillaConfig {
            if (o == null) return MozillaConfig()
            val dns = ArrayList<String>()
            o.optJSONArray("dns_servers")?.let { a ->
                for (i in 0 until a.length()) {
                    val value = a.optString(i, "").trim()
                    if (value.isNotEmpty()) dns += value
                }
            }
            return MozillaConfig(
                transport = o.optString("transport", "h2").ifBlank { "h2" },
                ipVersion = o.optString("ip_version", "auto").ifBlank { "auto" },
                country = o.optString("country", ""),
                server = o.optString("server", ""),
                upstreamConnections = o.optInt("upstream_connections", 1).coerceAtLeast(1),
                maxConnections = o.optInt("max_connections", 256).coerceAtLeast(0),
                idleSleepMinutes = o.optInt("idle_sleep_minutes", 15).coerceAtLeast(0),
                switchThresholdPercent = o.optDouble("switch_threshold_percent", 95.0),
                apiRelay = o.optString("api_relay", ""),
                apiRelayEnabled = o.optBoolean("api_relay_enabled", false),
                apiRelayEch = o.optString("api_relay_ech", "on").ifBlank { "on" },
                apiRelayEchConfig = o.optString("api_relay_ech_config", ""),
                guardianEndpoint = o.optString("guardian_endpoint", "https://vpn.mozilla.org").ifBlank { "https://vpn.mozilla.org" },
                helloSplit = o.optString("hello_split", "auto").ifBlank { "auto" },
                edge = o.optString("edge", ""),
                upstreamProxy = o.optString("upstream_proxy", ""),
                upstreamProxyEnabled = o.optBoolean("upstream_proxy_enabled", false),
                upstreamProxyType = o.optString("upstream_proxy_type", ""),
                upstreamProxyUsername = o.optString("upstream_proxy_username", ""),
                upstreamProxyPassword = o.optString("upstream_proxy_password", ""),
                dnsServers = dns,
                dnsFallbackToSystem = o.optBoolean("dns_fallback_to_system", true),
                verbose = o.optBoolean("verbose", false),
            )
        }
    }
}

data class MozillaSignIn(
    val id: String = "",
    val email: String = "",
    val step: String = "",
    val message: String = "",
    val error: String = "",
    val errorCode: String = "",
    val passwordAccepted: Boolean = false,
    val captcha: String = "",
    val accountId: String = "",
    val updated: String = "",
) {
    val terminal: Boolean get() = step == "done" || step == "failed" || step == "cancelled"
    val needsInput: Boolean get() = step == "need_email_code" || step == "need_totp" || step == "need_unblock_code" || step == "need_captcha"

    companion object {
        fun fromJson(o: JSONObject?): MozillaSignIn {
            if (o == null) return MozillaSignIn()
            return MozillaSignIn(
                id = o.optString("id", ""),
                email = o.optString("email", ""),
                step = o.optString("step", ""),
                message = o.optString("message", ""),
                error = o.optString("error", ""),
                errorCode = o.optString("error_code", ""),
                passwordAccepted = o.optBoolean("password_accepted", false),
                captcha = o.optString("captcha", ""),
                accountId = o.optString("account_id", ""),
                updated = o.optString("updated", ""),
            )
        }
    }
}

data class MozillaState(
    val config: MozillaConfig = MozillaConfig(),
    val accounts: List<MozillaAccount> = emptyList(),
    val activeAccountId: String = "",
    val engine: MozillaEngineState = MozillaEngineState(),
    val serverList: MozillaServerList = MozillaServerList(),
    val signIn: MozillaSignIn? = null,
    val signInProxy: String = "",
) {
    val activeAccount: MozillaAccount? get() = accounts.firstOrNull { it.id == activeAccountId } ?: accounts.firstOrNull { it.active }

    companion object {
        fun fromJson(o: JSONObject): MozillaState {
            val signInObj = o.optJSONObject("signin")
            return MozillaState(
                config = MozillaConfig.fromJson(o.optJSONObject("config")),
                accounts = MozillaAccount.parseList(o.optJSONArray("accounts")),
                activeAccountId = o.optString("active_account_id", ""),
                engine = MozillaEngineState.fromJson(o.optJSONObject("engine")),
                serverList = MozillaServerList.fromJson(o.optJSONObject("server_list")),
                signIn = if (signInObj != null) MozillaSignIn.fromJson(signInObj) else null,
                signInProxy = o.optString("signin_proxy", ""),
            )
        }
    }
}
