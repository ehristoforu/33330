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
internal fun TunnelProviderCard(vm: AppViewModel, active: Profile) {
    var showProviders by remember { mutableStateOf(false) }
    var workers by remember(active.id) { mutableStateOf(active.workers.toFloat()) }
    AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                UiText.get(R.string.ui_parametry_turn),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            Box {
                AppSecondaryButton(
                    text = providerLabel(active.provider),
                    onClick = { showProviders = true },
                    height = 44.dp,
                    modifier = Modifier.width(136.dp),
                )
                DropdownMenu(expanded = showProviders, onDismissRequest = { showProviders = false }) {
                    listOf("vk", "vk-teams").forEach { prov ->
                        DropdownMenuItem(
                            text = { Text(providerLabel(prov)) },
                            onClick = {
                                showProviders = false
                                if (prov != active.provider) {
                                    vm.saveProfile(
                                        active.copy(provider = prov, authMode = modeForProvider(prov)),
                                    )
                                }
                            },
                        )
                    }
                }
            }
        }
        Text(UiText.get(R.string.ui_potoki_d828e6, workers.toInt()), style = MaterialTheme.typography.bodyMedium)
        Slider(
            value = workers,
            onValueChange = { workers = it },
            valueRange = 1f..32f,
            steps = 30,
            onValueChangeFinished = {
                val n = workers.toInt().coerceIn(1, 32)
                if (n != active.workers) vm.saveProfile(active.copy(workers = n))
            },
        )
    }
}
