package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.carrier.NativeCarrierRegistry
import dev.framecraft.app.carrier.NativeSchema
import dev.framecraft.app.data.Profile
import dev.framecraft.app.data.compatibleWithMode
import dev.framecraft.app.ui.components.AppPrimaryButton
import dev.framecraft.app.ui.components.AppScreenHeader
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.components.ConnectionHeroCard
import dev.framecraft.app.ui.components.ProtocolChip
import dev.framecraft.app.ui.components.connectionStatus
import dev.framecraft.app.ui.components.rememberConnectCooldown
import kotlinx.coroutines.delay
import org.json.JSONObject
import kotlin.math.roundToInt

internal fun tunnelSecretsMissing(
    effectiveActive: Profile?,
    nativeProtocol: Boolean,
    nativeCfg: JSONObject?,
    nativeTeams: Boolean,
): Boolean = effectiveActive == null || if (nativeProtocol) {
        val protocol = NativeSchema.protocolKey(effectiveActive)
        val cfg = nativeCfg ?: JSONObject()
        when {
            protocol in setOf("openflux", "openfluxkey", "olcrtc", "s3bypass", "aivpn", "sstp") ->
                effectiveActive.carrierConfig.isBlank()
            NativeCarrierRegistry.isDnsProtocol(effectiveActive.protocol) ->
                effectiveActive.carrierConfig.isBlank()
            protocol in setOf("qwdtt", "csqtt", "wdttplus") -> {
                val hasToken = effectiveActive.vkAccessToken.isNotBlank() || cfg.optString("vk_access_token").isNotBlank()
                val hasHashes = NativeSchema.hashesFrom(cfg).isNotEmpty() || effectiveActive.invite.isNotBlank()
                effectiveActive.server.host.isBlank() || effectiveActive.server.password.isBlank() ||
                    (!nativeTeams && (if (protocol == "qwdtt") !hasToken else (!hasToken && !hasHashes)))
            }
            protocol == "mrtt" -> effectiveActive.server.host.isBlank() || effectiveActive.server.password.isBlank()
            protocol == "freeturn" -> {
                val direct = cfg.optString("provider", "vk") == "direct"
                val hasLinks = cfg.optString("links").ifBlank { effectiveActive.invite }.isNotBlank()
                effectiveActive.server.host.isBlank() ||
                    (!direct && !nativeTeams && !hasLinks)
            }
            protocol == "tots" -> {
                val config = cfg.optJSONObject("config")
                config == null ||
                    config.optString("peer").isBlank() ||
                    config.optInt("webrtc_port", 0) !in 1..65535 ||
                    config.optInt("turn_port", 0) !in 1..65535 ||
                    config.optString("password").length < 8 ||
                    runCatching { java.util.UUID.fromString(config.optString("device_id").trim()) }.isFailure ||
                    config.optJSONObject("provider_data")?.has(config.optString("provider", "vk").trim().lowercase()) != true
            }
            protocol == "jorey" -> {
                val config = cfg.optJSONObject("config")
                config == null ||
                    config.optString("wss").isBlank() ||
                    config.optString("https").isBlank() ||
                    config.optString("tlsName").isBlank() ||
                    config.optString("seed").isBlank() ||
                    !config.optString("caPem").contains("BEGIN CERTIFICATE") ||
                    !config.optString("psk").trim().matches(Regex("[0-9a-fA-F]{64}"))
            }
            else -> effectiveActive.server.host.isBlank() || effectiveActive.server.password.isBlank()
        }
} else effectiveActive.server.host.isBlank() || effectiveActive.server.password.isBlank()

@Composable
internal fun TunnelNativeParamsCard(
    vm: AppViewModel,
    active: Profile,
    effectiveActive: Profile,
    nativeCfg: JSONObject?,
    nativeTeams: Boolean,
    vkAuthorized: Boolean,
    maxAuthorized: Boolean,
    onVkLogin: () -> Unit,
    onMaxLogin: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val protocol = NativeSchema.protocolKey(effectiveActive)
    val nativeConfig = nativeCfg ?: JSONObject()
    val provider = if (protocol == "mrtt") {
        nativeConfig.optString("provider", "vk").let { if (it == "max" || it == "teams") it else "vk" }
    } else {
        nativeConfig.optString("provider", "vk").let { if (protocol == "freeturn" && it == "direct") "direct" else "vk" }
    }
    fun saveNativeCfg(mutator: (JSONObject) -> Unit) {
        val copy = JSONObject(nativeConfig.toString())
        mutator(copy)
        val updated = NativeSchema.syncProfile(active, copy, active.name, active.mtu)
        vm.saveProfile(updated)
    }
    val workerValues = NativeSchema.workerValues(effectiveActive, nativeConfig)
    val showTeamsChoice = (protocol in setOf("qwdtt", "csqtt", "wdttplus") || (protocol == "freeturn" && provider != "direct"))
    AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            UiText.get(R.string.ui_parametry_c13d8e, nativeProtocolTitle(protocol)),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.fillMaxWidth(),
        )
        if (showTeamsChoice || protocol == "mrtt") {
            if (protocol == "mrtt") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf("vk" to "VK", "max" to "MAX", "teams" to "VK Teams").forEach { (value, label) ->
                        ProtocolChip(
                            label,
                            selected = provider == value,
                            modifier = Modifier.weight(1f),
                        ) {
                            if (provider != value) {
                                saveNativeCfg {
                                    it.put("provider", value)
                                    it.put("prefer_teams", value == "teams")
                                }
                            }
                        }
                    }
                }
            } else {
                Text(UiText.get(R.string.ui_vhod_4c3fdc), style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ProtocolChip(
                        UiText.get(R.string.ui_akkaunt_vk),
                        selected = !nativeTeams,
                        modifier = Modifier.weight(1f),
                    ) {
                        if (nativeTeams) saveNativeCfg { it.put("prefer_teams", false) }
                    }
                    ProtocolChip(
                        "VK Teams",
                        selected = nativeTeams,
                        modifier = Modifier.weight(1f),
                    ) {
                        if (!nativeTeams) saveNativeCfg { it.put("prefer_teams", true) }
                    }
                }
            }
        }
        if (workerValues.isNotEmpty()) {
            val initialIndex = NativeSchema.workerIndex(workerValues, nativeConfig.optInt("workers", active.workers))
            var sliderIndex by remember(active.id, active.carrierConfig, active.workers, active.preferTeams, nativeConfig.toString()) {
                mutableStateOf(initialIndex)
            }
            val safeIndex = sliderIndex.coerceIn(workerValues.indices)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(UiText.get(R.string.ui_potoki_d828e6, workerValues[safeIndex]), style = MaterialTheme.typography.bodyMedium)
                if (workerValues.size > 1) {
                    Slider(
                        value = safeIndex.toFloat(),
                        onValueChange = { raw -> sliderIndex = raw.roundToInt().coerceIn(workerValues.indices) },
                        valueRange = 0f..(workerValues.size - 1).toFloat(),
                        steps = (workerValues.size - 2).coerceAtLeast(0),
                        onValueChangeFinished = {
                            val selected = workerValues[safeIndex]
                            if (selected != nativeConfig.optInt("workers", active.workers)) {
                                saveNativeCfg { it.put("workers", selected) }
                            }
                        },
                    )
                }
            }
        }
        if (protocol in setOf("qwdtt", "csqtt", "wdttplus", "freeturn") && provider != "direct" && !nativeTeams) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                AppSecondaryButton(
                    text = if (vkAuthorized) UiText.get(R.string.ui_vk_obnovit) else UiText.get(R.string.ui_voyti_v_vk),
                    onClick = onVkLogin,
                    modifier = Modifier.weight(1f),
                )
                if (protocol != "qwdtt") {
                    AppSecondaryButton(
                        text = UiText.get(R.string.ui_sozdat_zvonok),
                        onClick = { vm.createVkCallForActive { } },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        } else if (protocol == "mrtt" && provider != "teams") {
            AppSecondaryButton(
                text = when {
                    provider == "max" -> if (maxAuthorized) UiText.get(R.string.ui_max_obnovit) else UiText.get(R.string.ui_voyti_v_max)
                    else -> if (vkAuthorized) UiText.get(R.string.ui_vk_obnovit) else UiText.get(R.string.ui_voyti_v_vk)
                },
                onClick = if (provider == "max") onMaxLogin else onVkLogin,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
