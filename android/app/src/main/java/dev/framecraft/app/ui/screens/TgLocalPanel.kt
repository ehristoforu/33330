package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.framecraft.app.ui.components.AppSwitch
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.base.MirrlyEngine
import dev.framecraft.app.base.TgProxy
import dev.framecraft.app.base.TgProxyLinks
import dev.framecraft.app.base.TgProxyQueries
import dev.framecraft.app.base.TgProxyBackground
import dev.framecraft.app.base.TgProxySecret
import dev.framecraft.app.base.TgProxyService
import dev.framecraft.app.base.TgProxyStats
import dev.framecraft.app.base.TgStatsPoint
import dev.framecraft.app.base.TgStatsRaw
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.tunnel.CoreController
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.rememberHaptics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun TgLocalPanel(vm: AppViewModel) {
    val cfg by vm.cfg.collectAsStateWithLifecycle()
    val status by TgProxy.status.collectAsStateWithLifecycle()
    val s = cfg.settings
    val haptics = rememberHaptics(s.hapticsEnabled)
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var statusLine by remember { mutableStateOf("") }
    var applyJob by remember { mutableStateOf<Job?>(null) }
    var settingsExpanded by remember { mutableStateOf(false) }
    var statsOpen by remember { mutableStateOf(false) }
    var statsSamples by remember { mutableStateOf(emptyList<TgStatsPoint>()) }
    var statsRaw by remember { mutableStateOf<TgStatsRaw?>(null) }
    var diagnosticsText by remember { mutableStateOf("") }

    val available = TgProxy.available
    val running = s.tgProxyEnabled && (status.running || TgProxy.running)
    val displayPort = if (status.port > 0) status.port else s.tgProxyPort
    val displayHost = if (s.tgProxyLan) "0.0.0.0" else (if (status.host.isNotBlank()) status.host else "127.0.0.1")
    val secret = s.tgProxySecret
    val link = if (TgProxySecret.valid(secret)) TgProxyLinks.link(displayPort, secret, TgProxy.effectiveTls(s)) else ""
    val statusMessage = statusLine.ifBlank {
        if (status.error.isNotBlank()) UiText.get(R.string.ui_oshibka_523167, status.error) else status.message
    }
    val statusIsError = statusMessage.contains(UiText.get(R.string.ui_oshibka), true) || statusMessage.contains(UiText.get(R.string.ui_ne_rabotaet), true)

    LaunchedEffect(Unit) {
        val current = vm.cfg.value.settings
        if (!TgProxySecret.valid(current.tgProxySecret)) {
            TgProxy.ensureSecret(current) { value ->
                vm.updateSettings { it.copy(tgProxySecret = value) }
            }
        }
    }

    LaunchedEffect(statsOpen) {
        if (!statsOpen) return@LaunchedEffect
        statsSamples = emptyList()
        statsRaw = null
        var previous: TgStatsRaw? = null
        var previousAt = 0L
        while (true) {
            val text = withContext(Dispatchers.IO) { runCatching { TgProxy.stats() }.getOrDefault("") }
            diagnosticsText = withContext(Dispatchers.IO) { runCatching { TgProxyQueries.diagnosticSummary() }.getOrDefault("") }
            val raw = TgProxyStats.parse(text)
            val now = System.currentTimeMillis()
            if (raw != null) {
                val point = TgProxyStats.sample(raw, previous, previousAt, now)
                previous = raw
                previousAt = now
                statsRaw = raw
                statsSamples = (statsSamples + point).takeLast(24)
            } else {
                statsRaw = null
            }
            delay(1400L)
        }
    }

    fun startProxy(restart: Boolean) {
        val current = vm.cfg.value.settings
        val sec = TgProxy.ensureSecret(current) { value ->
            vm.updateSettings { it.copy(tgProxySecret = value) }
        }
        val effective = current.copy(tgProxySecret = sec)
        haptics.tick()
        statusLine = if (restart) UiText.get(R.string.ui_perezapusk_139ec3) else UiText.get(R.string.ui_zapusk)
        scope.launch {
            CoreController.log(UiText.get(R.string.ui_tg_lokalnyy) + (if (restart) UiText.get(R.string.ui_perezapusk_d182a3) else UiText.get(R.string.ui_zapusk_2607e7)) + UiText.get(R.string.ui_port_90fd1d, effective.tgProxyPort))
            val rc = withContext(Dispatchers.IO) {
                if (restart) TgProxy.restart(ctx, effective, sec) else TgProxy.start(ctx, effective, sec)
            }
            if (rc == 0) {
                runCatching { TgProxyService.start(ctx) }
                CoreController.log(UiText.get(R.string.ui_tg_lokalnyy_zapuschen_127_0_0_1, TgProxy.activePort))
                statusLine = (if (restart) UiText.get(R.string.ui_perezapuschen) else UiText.get(R.string.ui_zapuschen)) + " · 127.0.0.1:${TgProxy.activePort}"
            } else {
                val err = TgProxy.status.value.error.ifBlank { UiText.get(R.string.ui_kod, rc) }
                CoreController.log(UiText.get(R.string.ui_tg_lokalnyy_oshibka_zapuska, err))
                statusLine = UiText.get(R.string.ui_oshibka_zapuska, err)
            }
        }
    }

    fun rotateSecret() {
        val current = vm.cfg.value.settings
        val next = TgProxy.rotateSecret { value ->
            vm.updateSettings { it.copy(tgProxySecret = value) }
        }
        haptics.tick()
        CoreController.log(UiText.get(R.string.ui_tg_lokalnyy_sekret_obnovlen))
        if (!current.tgProxyEnabled) {
            statusLine = UiText.get(R.string.ui_sekret_obnovlen)
            return
        }
        statusLine = UiText.get(R.string.ui_primenenie_novogo_sekreta)
        scope.launch {
            val effective = current.copy(tgProxySecret = next)
            val rc = withContext(Dispatchers.IO) { TgProxy.restart(ctx, effective, next) }
            if (rc == 0) {
                runCatching { TgProxyService.sync(ctx) }
                statusLine = UiText.get(R.string.ui_sekret_obnovlen_e8e90a, TgProxy.activePort)
            } else {
                statusLine = UiText.get(R.string.ui_oshibka_primeneniya, TgProxy.status.value.error.ifBlank { UiText.get(R.string.ui_kod, rc) })
            }
        }
    }

    fun stopProxy() {
        applyJob?.cancel()
        haptics.tick()
        statusLine = UiText.get(R.string.ui_ostanovka)
        scope.launch {
            val rc = withContext(Dispatchers.IO) { TgProxy.stop() }
            runCatching { TgProxyService.stop(ctx) }
            CoreController.log(UiText.get(R.string.ui_tg_lokalnyy_ostanovlen))
            statusLine = if (rc == 0 || rc == -1) UiText.get(R.string.ui_ostanovlen) else UiText.get(R.string.ui_ostanovlen_kod, rc)
        }
    }

    fun scheduleApply(transform: (AppSettings) -> AppSettings) {
        vm.updateSettings(transform)
        if (!vm.cfg.value.settings.tgProxyEnabled) return
        applyJob?.cancel()
        applyJob = scope.launch {
            delay(350L)
            val current = vm.cfg.value.settings
            if (!current.tgProxyEnabled) return@launch
            val sec = TgProxy.ensureSecret(current) { value ->
                vm.updateSettings { it.copy(tgProxySecret = value) }
            }
            val effective = current.copy(tgProxySecret = sec)
            statusLine = UiText.get(R.string.ui_primenenie_nastroek)
            val rc = withContext(Dispatchers.IO) { TgProxy.restart(ctx, effective, sec) }
            if (rc == 0) {
                runCatching { TgProxyService.sync(ctx) }
                CoreController.log(UiText.get(R.string.ui_tg_lokalnyy_nastroyki_primeneny_127_0_0_1, TgProxy.activePort))
                statusLine = UiText.get(R.string.ui_nastroyki_primeneny_127_0_0_1, TgProxy.activePort)
            } else {
                val err = TgProxy.status.value.error.ifBlank { UiText.get(R.string.ui_kod, rc) }
                CoreController.log(UiText.get(R.string.ui_tg_lokalnyy_oshibka_primeneniya_nastroek, err))
                statusLine = UiText.get(R.string.ui_oshibka_primeneniya, err)
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(UiText.get(R.string.ui_lokalnyy_telegram_servis), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                    Text(
                        "$displayHost:$displayPort · " +
                            when {
                                !s.tgProxyEnabled -> UiText.get(R.string.ui_vyklyuchen_345843)
                                status.starting -> UiText.get(R.string.ui_zapusk_d7061b)
                                running -> UiText.get(R.string.ui_rabotaet_v_fone)
                                status.error.isNotBlank() -> UiText.get(R.string.ui_oshibka_de6012)
                                else -> UiText.get(R.string.ui_ostanovlen_dea969)
                            },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                AppSwitch(
                    checked = s.tgProxyEnabled,
                    onCheckedChange = { on ->
                        applyJob?.cancel()
                        vm.updateSettings { it.copy(tgProxyEnabled = on) }
                        if (on) startProxy(restart = false) else stopProxy()
                    },
                )
            }
            if (!available) {
                Text(
                    UiText.get(R.string.ui_dvizhok_ne_rabotaet, MirrlyEngine.loadError.ifBlank { UiText.get(R.string.ui_biblioteka_ne_zagruzhena) }),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            TgLocalLinkRow(
                link = link,
                statsOpen = statsOpen,
                onOpen = {
                    if (link.isNotBlank()) openTelegramLink(ctx, link, haptics)
                },
                onCopy = {
                    copyToClipboard(ctx, "FrameCraft TG", link)
                    haptics.confirm()
                    Toast.makeText(ctx, UiText.get(R.string.ui_ssylka_skopirovana), Toast.LENGTH_SHORT).show()
                },
                onRestart = {
                    applyJob?.cancel()
                    if (!vm.cfg.value.settings.tgProxyEnabled) {
                        vm.updateSettings { it.copy(tgProxyEnabled = true) }
                    }
                    startProxy(restart = true)
                },
                onToggleStats = {
                    haptics.tick()
                    statsOpen = !statsOpen
                },
            )
            if (statsOpen) {
                TgStatsPanel(samples = statsSamples, raw = statsRaw, running = running)
                if (diagnosticsText.isNotBlank()) {
                    Text(
                        diagnosticsText,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (statusMessage.isNotBlank()) {
                Text(
                    statusMessage,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (statusIsError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (status.restarts > 0) {
                Text(
                    UiText.get(R.string.ui_perezapuskov, status.restarts),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TgSettingsAccordion(
                s = s,
                displayPort = displayPort,
                expanded = settingsExpanded,
                onToggle = { settingsExpanded = !settingsExpanded },
                onApply = { transform -> scheduleApply(transform) },
                onTick = { haptics.tick() },
                onRotateSecret = { rotateSecret() },
            )
        }

        if (TgProxyBackground.isRestricted(ctx)) {
            AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                BackgroundAccessBanner()
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                AppSecondaryButton(
                    text = UiText.get(R.string.ui_nastroyki_fona),
                    onClick = { TgProxyBackground.openAutostartSettings(ctx) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}
