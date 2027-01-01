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

@Composable
fun TunnelTab(
    vm: AppViewModel,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onAddLink: () -> Unit,
    onEditProfile: (Profile) -> Unit,
    onOpenProfiles: () -> Unit,
    onVkLogin: () -> Unit,
    onMaxLogin: () -> Unit,
) {
    val cfg by vm.cfg.collectAsStateWithLifecycle()
    val core by vm.core.collectAsStateWithLifecycle()
    val vpnProfiles = cfg.profiles.filter { it.compatibleWithMode("tunnel") }
    val active = vpnProfiles.firstOrNull { it.id == cfg.activeId } ?: vpnProfiles.firstOrNull()
    val effective = active?.let { vm.effectiveProfile(it) }
    val nativeProtocol = active != null && NativeCarrierRegistry.isNativeProtocol(active.protocol)
    val nativeCfg = if (active != null && nativeProtocol) NativeSchema.initialConfig(active) else null
    val nativeTeams = nativeCfg?.let { NativeSchema.isTeams(it) } == true
    val effectiveActive = if (active != null) effective ?: active else null
    val vkAuthorized = cfg.settings.vkAccountToken.isNotBlank() ||
        effectiveActive?.vkAccessToken?.isNotBlank() == true ||
        nativeCfg?.optString("vk_access_token").orEmpty().isNotBlank()
    val maxAuthorized = cfg.settings.maxAccountToken.isNotBlank() ||
        effectiveActive?.maxToken?.isNotBlank() == true ||
        nativeCfg?.optString("max_token").orEmpty().isNotBlank()

    var profileMenu by remember { mutableStateOf(false) }
    var connectCancelArmed by remember { mutableStateOf(false) }

    val tunnelRunning = core.connected
    val tunnelConnecting = core.running && !core.connected
    val cooldown = rememberConnectCooldown()

    LaunchedEffect(tunnelConnecting, tunnelRunning) {
        connectCancelArmed = false
        if (tunnelConnecting) {
            delay(2500)
            if (vm.core.value.running && !vm.core.value.connected) {
                connectCancelArmed = true
            }
        }
    }

    val buttonColor by animateColorAsState(
        targetValue = when {
            tunnelRunning -> MaterialTheme.colorScheme.error
            tunnelConnecting && connectCancelArmed -> MaterialTheme.colorScheme.error
            else -> MaterialTheme.colorScheme.primary
        },
        animationSpec = tween(320),
        label = "connect_btn_color",
    )

    val secretsMissing = tunnelSecretsMissing(effectiveActive, nativeProtocol, nativeCfg, nativeTeams)

    val colors = MaterialTheme.colorScheme
    val (stateLabel, stateTone) = connectionStatus(core)
    val runningOrCancel = tunnelRunning || (tunnelConnecting && connectCancelArmed)
    val heroTitle = when {
        active == null -> "Turn"
        nativeProtocol -> nativeProtocolTitle(active.protocol)
        else -> "TURN · ${active.carrier.ifBlank { "turn" }}"
    }
    val heroSubtitle = when {
        active == null -> UiText.get(R.string.ui_importiruyte_ssylku_ili_sozdayte_profil)
        nativeProtocol -> {
            val summary = nativeProfileSummary(active).take(3).joinToString(" · ") { "${it.first}: ${it.second}" }
            summary.ifBlank { active.name.ifBlank { active.server.host.ifBlank { UiText.get(R.string.ui_bez_imeni) } } }
        }
        else -> "${active.server.host.ifBlank { UiText.get(R.string.ui_server_ne_zadan) }} · ${providerLabel(active.provider)}"
    }
    val headerSubtitle = when {
        active == null -> UiText.get(R.string.ui_net_aktivnogo_profilya)
        nativeProtocol -> "${nativeProtocolTitle(active.protocol)} · ${active.name.ifBlank { active.server.host.ifBlank { UiText.get(R.string.ui_bez_imeni) } }}"
        else -> "${active.name.ifBlank { active.server.host.ifBlank { UiText.get(R.string.ui_bez_imeni) } }} · ${active.carrier.ifBlank { "turn" }}"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        AppScreenHeader(
            showTitle = false,
            title = "Turn",
            subtitle = headerSubtitle,
        )

        ConnectionHeroCard(
            title = heroTitle,
            subtitle = heroSubtitle,
            statusLabel = stateLabel,
            statusTone = stateTone,
            secondaryLabel = if (active != null) UiText.get(R.string.ui_parametry) else UiText.get(R.string.ui_import),
            secondaryIcon = Icons.Filled.Key,
            secondaryToneError = active != null && secretsMissing,
            onSecondary = { if (active != null) onEditProfile(active) else onAddLink() },
            primaryLabel = when {
                tunnelConnecting && !connectCancelArmed -> UiText.get(R.string.ui_podklyuchenie)
                tunnelConnecting -> UiText.get(R.string.ui_otmena)
                tunnelRunning -> UiText.get(R.string.ui_ostanovit)
                cooldown > 0 -> UiText.get(R.string.ui_podozhdite_s, cooldown)
                else -> UiText.get(R.string.ui_zapustit)
            },
            primaryEnabled = (active != null && !secretsMissing && !tunnelConnecting && cooldown == 0) || runningOrCancel,
            primaryIcon = if (runningOrCancel) Icons.Filled.Stop else Icons.Filled.PowerSettingsNew,
            primaryContainerColor = buttonColor,
            primaryContentColor = if (runningOrCancel) colors.onError else colors.onPrimary,
            onPrimary = {
                when {
                    tunnelRunning || (tunnelConnecting && connectCancelArmed) -> onDisconnect()
                    tunnelConnecting -> Unit
                    else -> onConnect()
                }
            },
        ) {
            if (vpnProfiles.isNotEmpty() && active != null) {
                Box(modifier = Modifier.fillMaxWidth()) {
                    AppSecondaryButton(
                        text = UiText.get(R.string.ui_profil_2ff390, active.name.ifBlank { active.server.host.ifBlank { UiText.get(R.string.ui_bez_imeni) } }),
                        onClick = { profileMenu = true },
                        icon = Icons.Filled.PlayArrow,
                        height = 44.dp,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    DropdownMenu(expanded = profileMenu, onDismissRequest = { profileMenu = false }) {
                        vpnProfiles.forEach { p ->
                            val sel = p.id == active.id
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = p.name.ifBlank { p.server.host },
                                        fontWeight = if (sel) FontWeight.Medium else FontWeight.Normal,
                                        color = if (sel) colors.primary else colors.onSurface,
                                    )
                                },
                                onClick = {
                                    profileMenu = false
                                    vm.setActive(p.id)
                                },
                            )
                        }
                    }
                }
            }
        }

        ProbeCard(vm = vm)

        if (active != null && active.carrier == "turn" && cfg.settings.netMode != "tor" &&
            !NativeCarrierRegistry.isNativeProtocol(active.protocol)
        ) {
            TunnelProviderCard(vm = vm, active = active)
        }

        if (active != null && effectiveActive != null && nativeProtocol) {
            TunnelNativeParamsCard(
                vm = vm,
                active = active,
                effectiveActive = effectiveActive,
                nativeCfg = nativeCfg,
                nativeTeams = nativeTeams,
                vkAuthorized = vkAuthorized,
                maxAuthorized = maxAuthorized,
                onVkLogin = onVkLogin,
                onMaxLogin = onMaxLogin,
            )
        }

        if (active != null && NativeCarrierRegistry.isNativeProtocol(active.protocol)) {
            NativeDetailsCard(profile = active, onEdit = { onEditProfile(active) })
        }

        if (active != null && !NativeCarrierRegistry.isNativeProtocol(active.protocol) &&
            (active.provider == "vk" || active.provider == "max")
        ) {
            AppSectionCard(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    AppSecondaryButton(
                        text = if (active.provider == "vk") {
                            if (vkAuthorized) UiText.get(R.string.ui_vk_obnovit) else UiText.get(R.string.ui_voyti_v_vk)
                        } else {
                            if (maxAuthorized) UiText.get(R.string.ui_max_obnovit) else UiText.get(R.string.ui_voyti_v_max)
                        },
                        onClick = if (active.provider == "vk") onVkLogin else onMaxLogin,
                        modifier = Modifier.weight(1f),
                    )
                    if (active.provider == "vk") {
                        AppSecondaryButton(
                            text = UiText.get(R.string.ui_sozdat_zvonok),
                            onClick = { vm.createVkCallForActive { } },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}
