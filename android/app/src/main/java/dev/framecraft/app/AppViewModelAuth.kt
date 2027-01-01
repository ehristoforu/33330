package dev.framecraft.app
import dev.framecraft.app.ui.UiText

import androidx.lifecycle.viewModelScope
import dev.framecraft.app.carrier.NativeCarrierRegistry
import dev.framecraft.app.carrier.NativeSchema
import dev.framecraft.app.network.FrameCraftNetworkHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun AppViewModel.saveAuthTokenImpl(kind: String, token: String) {
    if (kind == "max") {
        _cfg.value = store.updateSettings { it.copy(maxAccountToken = token) }
        active()?.let { profile ->
            val updated = if (NativeCarrierRegistry.isNativeProtocol(profile.protocol)) {
                val cfg = NativeSchema.initialConfig(profile)
                if (NativeSchema.protocolKey(profile) == "mrtt") {
                    cfg.put("provider", "max")
                    cfg.put("prefer_teams", false)
                }
                val base = profile.copy(provider = "max", authMode = "account", maxToken = token, preferTeams = false)
                NativeSchema.syncProfile(base, cfg, base.name, base.mtu)
            } else {
                profile.copy(provider = "max", authMode = "account", maxToken = token)
            }
            saveProfile(updated)
        }
        _message.value = UiText.get(R.string.ui_token_max_sohranen)
    } else {
        _cfg.value = store.updateSettings { it.copy(vkAccountToken = token) }
        active()?.let { profile ->
            val updated = if (NativeCarrierRegistry.isNativeProtocol(profile.protocol)) {
                val cfg = NativeSchema.initialConfig(profile)
                val protocol = NativeSchema.protocolKey(profile)
                cfg.put("prefer_teams", false)
                if (protocol in setOf("qwdtt", "csqtt", "wdttplus", "freeturn")) {
                    cfg.put("vk_access_token", token)
                    if (protocol == "csqtt") {
                        cfg.put("hash_source", "auto_js")
                        cfg.put("vk_anon_path", "auto_js")
                    }
                }
                if (protocol == "mrtt") cfg.put("provider", "vk")
                val base = profile.copy(
                    provider = "vk",
                    authMode = "account",
                    vkAccessToken = token,
                    preferTeams = false,
                )
                NativeSchema.syncProfile(base, cfg, base.name, base.mtu)
            } else {
                profile.copy(provider = "vk", authMode = "account", vkAccessToken = token)
            }
            saveProfile(updated)
        }
        _message.value = UiText.get(R.string.ui_token_vk_sohranen)
    }
}

internal fun AppViewModel.clearAuthTokenImpl(kind: String) {
    if (kind == "max") {
        _cfg.value = store.updateSettings { it.copy(maxAccountToken = "") }
        active()?.let { profile ->
            if (profile.maxToken.isNotBlank()) {
                val updated = if (NativeCarrierRegistry.isNativeProtocol(profile.protocol)) {
                    val cfg = NativeSchema.initialConfig(profile)
                    cfg.remove("max_token")
                    cfg.remove("vk_access_token")
                    NativeSchema.syncProfile(profile.copy(maxToken = ""), cfg, profile.name, profile.mtu)
                } else profile.copy(maxToken = "")
                saveProfile(updated)
            }
        }
        _message.value = UiText.get(R.string.ui_token_max_udalen)
    } else {
        dev.framecraft.app.carrier.VkTokenRefresh.clear(getApplication())
        _cfg.value = store.updateSettings { it.copy(vkAccountToken = "") }
        active()?.let { profile ->
            if (profile.vkAccessToken.isNotBlank()) {
                val updated = if (NativeCarrierRegistry.isNativeProtocol(profile.protocol)) {
                    val cfg = NativeSchema.initialConfig(profile)
                    cfg.remove("vk_access_token")
                    if (NativeSchema.protocolKey(profile) in setOf("qwdtt", "csqtt", "wdttplus", "freeturn")) {
                        cfg.put("hash_source", "manual")
                    }
                    NativeSchema.syncProfile(profile.copy(vkAccessToken = ""), cfg, profile.name, profile.mtu)
                } else profile.copy(vkAccessToken = "")
                saveProfile(updated)
            }
        }
        _message.value = UiText.get(R.string.ui_token_vk_udalen)
    }
}

internal fun AppViewModel.createVkCallForActiveImpl(onResult: (String?) -> Unit = {}) {
    val p = active() ?: return
    val eff = effectiveProfile(p)
    if (eff.vkAccessToken.isBlank()) {
        _message.value = UiText.get(R.string.ui_snachala_voydite_v_akkaunt_vk)
        onResult(null)
        return
    }
    viewModelScope.launch {
        val prepared = withContext(Dispatchers.IO) {
            dev.framecraft.app.carrier.VkTokenRefresh.prepare(getApplication(), eff)
        }
        if (prepared.vkAccessToken != eff.vkAccessToken) _cfg.value = store.load()
        val res = withContext(Dispatchers.IO) { FrameCraftNetworkHelper.createVkCallLink(prepared.vkAccessToken) }
        res.onSuccess { link ->
            val nativeKey = if (NativeCarrierRegistry.isNativeProtocol(p.protocol)) NativeSchema.protocolKey(p) else ""
            val updated = when (nativeKey) {
                "qwdtt", "csqtt", "wdttplus" -> {
                    val nativeCfg = NativeSchema.initialConfig(p)
                    val limit = if (nativeKey == "wdttplus") 4 else 6
                    val allHashes = (listOf(link) + NativeSchema.hashesFrom(nativeCfg)).distinct().take(limit)
                    nativeCfg.put("hashes", org.json.JSONArray(allHashes))
                    nativeCfg.put("prefer_teams", false)
                    NativeSchema.syncProfile(p, nativeCfg, p.name, p.mtu)
                }
                "freeturn" -> {
                    val nativeCfg = NativeSchema.initialConfig(p)
                    val existing = nativeCfg.optString("links").ifBlank { p.invite }
                        .split('\n', ',').map { it.trim() }.filter { it.isNotEmpty() }
                    nativeCfg.put("links", (listOf(link) + existing).distinct().joinToString("\n"))
                    nativeCfg.put("prefer_teams", false)
                    NativeSchema.syncProfile(p, nativeCfg, p.name, p.mtu)
                }
                else -> p.copy(invite = link)
            }
            saveProfile(updated)
            _message.value = UiText.get(R.string.ui_zvonok_vk_sozdan_i_sohranen)
            onResult(link)
        }.onFailure { e ->
            _message.value = "VK: ${e.message}"
            onResult(null)
        }
    }
}
