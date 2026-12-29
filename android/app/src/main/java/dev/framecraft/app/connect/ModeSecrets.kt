package dev.framecraft.app.connect

import android.content.Context
import dev.framecraft.app.data.SecureStore
import org.json.JSONObject

object ModeSecrets {
    private const val PREFS = "base_mode_secrets"
    private const val KEY_WARP = "warp_identity"
    private const val KEY_AWG = "custom_awg"

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun saveWarpIdentity(context: Context, identity: WarpIdentity) {
        prefs(context).edit().putString(KEY_WARP, SecureStore.encrypt(identity.toJson().toString())).apply()
    }

    fun loadWarpIdentity(context: Context): WarpIdentity? {
        val raw = prefs(context).getString(KEY_WARP, null)?.takeIf { it.isNotBlank() } ?: return null
        return WarpIdentity.fromJson(SecureStore.decrypt(raw))
    }

    fun clearWarpIdentity(context: Context) {
        prefs(context).edit().remove(KEY_WARP).apply()
    }

    fun saveAwgConfig(context: Context, cfg: ParsedVpnConfig) {
        prefs(context).edit().putString(KEY_AWG, SecureStore.encrypt(cfg.toJson().toString())).apply()
    }

    fun loadAwgConfig(context: Context): ParsedVpnConfig? {
        val raw = prefs(context).getString(KEY_AWG, null)?.takeIf { it.isNotBlank() } ?: return null
        return ParsedVpnConfig.fromJson(SecureStore.decrypt(raw))
    }

    fun clearAwgConfig(context: Context) {
        prefs(context).edit().remove(KEY_AWG).apply()
    }

    private const val KEY_MASQUE = "masque_identity"

    fun saveMasqueIdentity(context: Context, identityJson: String) {
        prefs(context).edit().putString(KEY_MASQUE, SecureStore.encrypt(identityJson)).apply()
    }

    fun loadMasqueIdentity(context: Context): String? {
        val raw = prefs(context).getString(KEY_MASQUE, null)?.takeIf { it.isNotBlank() } ?: return null
        return SecureStore.decrypt(raw).takeIf { it.isNotBlank() }
    }

    fun clearMasqueIdentity(context: Context) {
        prefs(context).edit().remove(KEY_MASQUE).apply()
    }

    private const val KEY_WARP_ENDPOINTS = "warp_scanned_endpoints"
    private const val WARP_ENDPOINTS_KEEP = 12

    fun loadWarpEndpoints(context: Context): List<String> =
        prefs(context).getString(KEY_WARP_ENDPOINTS, null).orEmpty()
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(WARP_ENDPOINTS_KEEP)
            .toList()

    fun mergeWarpEndpoints(context: Context, endpoints: List<String>): List<String> {
        val merged = (endpoints.map { it.trim() }.filter { it.isNotEmpty() } + loadWarpEndpoints(context))
            .distinct()
            .take(WARP_ENDPOINTS_KEEP)
        prefs(context).edit().putString(KEY_WARP_ENDPOINTS, merged.joinToString("\n")).apply()
        return merged
    }

    fun clearWarpEndpoints(context: Context) {
        prefs(context).edit().remove(KEY_WARP_ENDPOINTS).apply()
    }

    private const val KEY_WARP_SCAN_PROFILE = "warp_scan_profile"

    fun saveWarpScanProfile(context: Context, profile: WarpScanProfile) {
        if (!profile.isValid()) return
        val json = JSONObject()
            .put("profile", profile.profile)
            .put("i1", profile.i1)
            .put("jc", profile.jc)
            .put("jmin", profile.jmin)
            .put("jmax", profile.jmax)
        prefs(context).edit().putString(KEY_WARP_SCAN_PROFILE, json.toString()).apply()
    }

    fun loadWarpScanProfile(context: Context): WarpScanProfile? {
        val raw = prefs(context).getString(KEY_WARP_SCAN_PROFILE, null)?.takeIf { it.isNotBlank() } ?: return null
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        val profile = WarpScanProfile(
            profile = obj.optString("profile"),
            i1 = obj.optString("i1"),
            jc = obj.optInt("jc", 0),
            jmin = obj.optInt("jmin", 0),
            jmax = obj.optInt("jmax", 0),
        )
        return profile.takeIf { it.isValid() }
    }

    fun clearWarpScanProfile(context: Context) {
        prefs(context).edit().remove(KEY_WARP_SCAN_PROFILE).apply()
    }

    data class WarpScanProfile(
        val profile: String,
        val i1: String,
        val jc: Int,
        val jmin: Int,
        val jmax: Int,
    ) {
        fun isValid(): Boolean =
            i1.startsWith("<b 0x") && i1.endsWith(">") &&
                jc in 0..128 && jmin in 0..1280 && jmax in 0..1280 &&
                (jmin == 0 || jmax == 0 || jmin <= jmax)
    }

    private const val KEY_RISEUP = "riseup_cache"

    data class RiseupCache(
        val caPem: String,
        val clientPem: String,
        val eipJson: String,
        val fetchedAtMs: Long,
    ) {
        fun isValid(): Boolean = caPem.contains("BEGIN CERTIFICATE") && clientPem.contains("BEGIN CERTIFICATE") &&
            clientPem.contains("PRIVATE KEY") && eipJson.isNotBlank()
    }

    fun saveRiseupCache(context: Context, cache: RiseupCache) {
        val json = JSONObject()
            .put("caPem", cache.caPem)
            .put("clientPem", cache.clientPem)
            .put("eipJson", cache.eipJson)
            .put("fetchedAtMs", cache.fetchedAtMs)
        prefs(context).edit().putString(KEY_RISEUP, SecureStore.encrypt(json.toString())).apply()
    }

    fun loadRiseupCache(context: Context): RiseupCache? {
        val raw = prefs(context).getString(KEY_RISEUP, null)?.takeIf { it.isNotBlank() } ?: return null
        val obj = runCatching { JSONObject(SecureStore.decrypt(raw)) }.getOrNull() ?: return null
        val cache = RiseupCache(
            caPem = obj.optString("caPem"),
            clientPem = obj.optString("clientPem"),
            eipJson = obj.optString("eipJson"),
            fetchedAtMs = obj.optLong("fetchedAtMs", 0L),
        )
        return cache.takeIf { it.isValid() }
    }

    fun clearRiseupCache(context: Context) {
        prefs(context).edit().remove(KEY_RISEUP).apply()
    }

    private const val KEY_VPNGATE = "vpngate_cache"

    data class VpnGateCache(
        val csv: String,
        val fetchedAtMs: Long,
    )

    fun saveVpnGateCache(context: Context, cache: VpnGateCache) {
        val json = JSONObject()
            .put("csv", cache.csv)
            .put("fetchedAtMs", cache.fetchedAtMs)
        prefs(context).edit().putString(KEY_VPNGATE, SecureStore.encrypt(json.toString())).apply()
    }

    fun loadVpnGateCache(context: Context): VpnGateCache? {
        val raw = prefs(context).getString(KEY_VPNGATE, null)?.takeIf { it.isNotBlank() } ?: return null
        val obj = runCatching { JSONObject(SecureStore.decrypt(raw)) }.getOrNull() ?: return null
        val csv = obj.optString("csv")
        if (csv.isBlank()) return null
        return VpnGateCache(csv = csv, fetchedAtMs = obj.optLong("fetchedAtMs", 0L))
    }

    fun clearVpnGateCache(context: Context) {
        prefs(context).edit().remove(KEY_VPNGATE).apply()
    }

    private const val KEY_PROTON = "proton_cache"

    fun saveProtonCache(context: Context, cache: ProtonCache) {
        prefs(context).edit().putString(KEY_PROTON, SecureStore.encrypt(cache.toJson().toString())).apply()
    }

    fun loadProtonCache(context: Context): ProtonCache? {
        val raw = prefs(context).getString(KEY_PROTON, null)?.takeIf { it.isNotBlank() } ?: return null
        return ProtonCache.fromJson(SecureStore.decrypt(raw))
    }

    fun clearProtonCache(context: Context) {
        prefs(context).edit().remove(KEY_PROTON).apply()
    }

    private const val KEY_PROTON_CLIENT = "proton_client_key"

    fun saveProtonClientKey(context: Context, key: ProtonClientKey) {
        prefs(context).edit().putString(KEY_PROTON_CLIENT, SecureStore.encrypt(key.toJson().toString())).apply()
    }

    fun loadProtonClientKey(context: Context): ProtonClientKey? {
        val raw = prefs(context).getString(KEY_PROTON_CLIENT, null)?.takeIf { it.isNotBlank() } ?: return null
        return ProtonClientKey.fromJson(SecureStore.decrypt(raw))
    }

    fun clearProtonClientKey(context: Context) {
        prefs(context).edit().remove(KEY_PROTON_CLIENT).apply()
    }
}

