package dev.framecraft.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.base.BaseSmartPicker
import dev.framecraft.app.ui.components.AppScreenHeader
import dev.framecraft.app.ui.components.ConnectionHeroCard
import dev.framecraft.app.ui.components.connectionStatus
import dev.framecraft.app.ui.components.rememberConnectCooldown
import dev.framecraft.app.ui.rememberHaptics
import dev.framecraft.app.xray.XrayCatalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@Composable
fun XrayTab(
    vm: AppViewModel,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onOpenRouting: () -> Unit,
) {
    val cfg by vm.cfg.collectAsStateWithLifecycle()
    val core by vm.core.collectAsStateWithLifecycle()
    val refresh by vm.xrayRefresh.collectAsStateWithLifecycle()
    val s = cfg.settings
    val haptics = rememberHaptics(s.hapticsEnabled)
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("") }
    val colors = MaterialTheme.colorScheme
    val (stateLabel, stateTone) = connectionStatus(core)
    val running = core.running || core.connected
    val cooldown = rememberConnectCooldown()
    val group = XrayCatalog.groupForMode(s.xrayMode, BaseSmartPicker.isWifi(ctx))
    val modeLabel = XrayCatalog.label(s.xrayMode)
    val groupLabel = XrayCatalog.groupLabel(group)
    val summary = "$modeLabel · $groupLabel"

    fun refreshLists() {
        haptics.tick()
        vm.refreshXray(force = true) { ok ->
            scope.launch(Dispatchers.Main) {
                status = if (ok) "Ключи обновлены" else "Источники не отвечают"
                if (ok) haptics.confirm() else haptics.reject()
            }
        }
    }

    val heroSubtitle = when {
        running -> "$summary · подбор ключей"
        refresh.busy -> "$summary · обновление"
        else -> summary
    }
    val errorLine = core.error.isNotBlank() && !running && status.isBlank()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        AppScreenHeader(title = "Ray", subtitle = summary, showTitle = false)

        ConnectionHeroCard(
            title = "Ray",
            subtitle = heroSubtitle,
            statusLabel = stateLabel,
            statusTone = stateTone,
            secondaryLabel = if (refresh.busy) "Обновление…" else "Обновить",
            onSecondary = { refreshLists() },
            secondaryEnabled = !running && !refresh.busy,
            secondaryIcon = Icons.Filled.Refresh,
            primaryLabel = when {
                core.connected -> "Отключить"
                core.running -> "Отменить"
                cooldown > 0 -> "Подождите $cooldown с"
                else -> "Подключить Ray"
            },
            primaryEnabled = running || cooldown == 0,
            primaryIcon = if (running) Icons.Filled.Stop else Icons.Filled.PowerSettingsNew,
            primaryContainerColor = if (running) colors.error else colors.primary,
            primaryContentColor = if (running) colors.onError else colors.onPrimary,
            onPrimary = {
                haptics.confirm()
                if (running) onDisconnect() else onConnect()
            },
        ) {
            if (errorLine) {
                Text(
                    "Не удалось подключиться · проверьте сеть и повторите",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.error,
                )
            }
        }

        XrayModeCard(
            settings = s,
            enabled = !running,
            refresh = refresh,
            status = status,
            onMode = { mode ->
                haptics.tick()
                status = ""
                vm.setXrayMode(mode)
            },
            onYandexProxy = { enabled ->
                haptics.tick()
                vm.setXrayYandexProxy(enabled)
            },
            onAutoUpdate = { enabled ->
                haptics.tick()
                vm.setXrayAutoUpdate(enabled)
            },
            onRefresh = { refreshLists() },
        )

        XrayRoutingCard(onOpenRouting = onOpenRouting)

        ProbeCard(vm = vm)
    }
}
