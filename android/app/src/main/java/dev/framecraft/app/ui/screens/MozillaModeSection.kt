package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.connect.CountryLabels
import dev.framecraft.app.connect.MozillaServerList
import dev.framecraft.app.connect.MozillaService
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.ui.components.AppPrimaryButton
import dev.framecraft.app.ui.components.AppSecondaryButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

@Composable
internal fun MozillaModeSection(
    vm: AppViewModel,
    settings: AppSettings,
    running: Boolean,
    onStatus: (String) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val ui by MozillaService.state.collectAsStateWithLifecycle()
    val state = ui.state
    val save = rememberMozillaSettingsSaver(vm, settings)
    var accountsOpen by remember { mutableStateOf(false) }
    var serversOpen by remember { mutableStateOf(false) }
    var addChoice by remember { mutableStateOf(false) }
    var passwordDialog by remember { mutableStateOf(false) }
    var browserDialog by remember { mutableStateOf(false) }
    var quotaRefreshing by remember { mutableStateOf(false) }
    var serversRefreshing by remember { mutableStateOf(false) }

    fun refreshServers() {
        if (serversRefreshing) return
        serversRefreshing = true
        scope.launch {
            val result = withContext(Dispatchers.IO) { MozillaService.refreshServers(ctx) }
            serversRefreshing = false
            val message = result.fold(
                onSuccess = { UiText.get(R.string.ui_guardian_serverov, it.serverList.servers.size) },
                onFailure = { "Guardian: ${it.message ?: UiText.get(R.string.ui_spisok_serverov_nedostupen)}" },
            )
            onStatus(message)
        }
    }

    fun refreshQuota(id: String) {
        if (quotaRefreshing) return
        quotaRefreshing = true
        scope.launch {
            val result = withContext(Dispatchers.IO) { MozillaService.refreshQuota(ctx, id) }
            quotaRefreshing = false
            val message = result.fold(
                onSuccess = { UiText.get(R.string.ui_guardian_kvota_obnovlena) },
                onFailure = { "Guardian: ${it.message ?: UiText.get(R.string.ui_kvota_nedostupna)}" },
            )
            onStatus(message)
        }
    }

    fun refreshAfterAdd() {
        scope.launch {
            val stateResult = withContext(Dispatchers.IO) { MozillaService.refreshState(ctx) }
            stateResult.onSuccess { onStatus(UiText.get(R.string.ui_guardian_akkaunt_dobavlen, it.accounts.size)) }
            withContext(Dispatchers.IO) { MozillaService.refreshQuota(ctx, "") }
        }
    }

    LaunchedEffect(Unit) {
        val started = withContext(Dispatchers.IO) { MozillaService.ensureStarted(ctx) }
        started.onFailure { onStatus("Guardian: ${it.message ?: UiText.get(R.string.ui_dvizhok_ne_zapustilsya)}") }
        withContext(Dispatchers.IO) { MozillaService.refreshState(ctx) }
        val list = MozillaService.state.value.state?.serverList
        if (list == null || list.servers.isEmpty()) {
            withContext(Dispatchers.IO) { MozillaService.refreshServers(ctx) }
        }
    }
    LaunchedEffect(Unit) {
        while (true) {
            delay(5000L)
            withContext(Dispatchers.IO) { MozillaService.refreshState(ctx) }
        }
    }

    val accounts = state?.accounts.orEmpty()
    val activeAccount = state?.activeAccount
    val engine = state?.engine
    val usage = activeAccount?.usage
    val unlimited = engine?.quotaUnlimited == true || (engine?.quotaLimitBytes == null && usage?.unlimited == true)
    val limitBytes = engine?.quotaLimitBytes ?: usage?.limitBytes ?: 0L
    val remainingBytes = engine?.quotaRemainingBytes ?: usage?.remainingBytes ?: 0L
    val usedBytes = (limitBytes - remainingBytes).coerceAtLeast(0L)
    val percent = when {
        unlimited -> 0f
        limitBytes > 0L -> (usedBytes * 100.0 / limitBytes).toFloat()
        usage != null -> usage.usedPercent.toFloat()
        else -> 0f
    }
    val hasQuota = unlimited || limitBytes > 0L
    val resetAt = engine?.quotaResetAt?.takeIf { it.isNotBlank() } ?: usage?.resetAt.orEmpty()

    val serverText = when {
        settings.mozillaServer.isNotBlank() -> {
            val match = state?.serverList?.servers?.firstOrNull { it.addr == settings.mozillaServer }
            val country = match?.countryCode?.takeIf { it.isNotBlank() } ?: settings.mozillaCountry
            UiText.get(R.string.ui_server_6aec67, match?.displayName ?: CountryLabels.name(country).ifBlank { UiText.get(R.string.ui_vybrannyy) })
        }
        settings.mozillaCountry.isNotBlank() -> {
            val code = settings.mozillaCountry.uppercase()
            val match = state?.serverList?.countries?.firstOrNull { it.code == code }
            UiText.get(R.string.ui_strana, CountryLabels.name(code, match?.name.orEmpty()))
        }
        else -> UiText.get(R.string.ui_server_avto_rekomenduemyy)
    }
    val engineLine = when {
        ui.starting -> UiText.get(R.string.ui_zapusk_dvizhka)
        engine?.connected == true -> UiText.get(R.string.ui_podklyucheno_70db59, engine.transport.ifBlank { settings.mozillaTransport })
        engine?.running == true -> UiText.get(R.string.ui_gotov_k_podklyucheniyu)
        ui.ready -> UiText.get(R.string.ui_dvizhok_gotov)
        else -> UiText.get(R.string.ui_dvizhok_ne_zapuschen)
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                if (activeAccount != null) UiText.get(R.string.ui_akkaunt, activeAccount.displayName) else UiText.get(R.string.ui_akkaunt_ne_dobavlen),
                style = MaterialTheme.typography.titleSmall,
                color = if (activeAccount != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
            )
            Text(
                UiText.get(R.string.ui_akkauntov, engineLine, accounts.size),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
            )
            Text(
                serverText,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
            )
        }

        if (hasQuota) {
            val fraction = if (unlimited) 0f else (percent / 100f).coerceIn(0f, 1f)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Text(
                        if (unlimited) UiText.get(R.string.ui_kvota_bez_limita) else UiText.get(R.string.ui_kvota_iz_87580e, formatGiB(usedBytes), formatGiB(limitBytes)),
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                    )
                    if (!unlimited) {
                        Text(
                            String.format(Locale.ROOT, "%.0f%%", percent),
                            style = MaterialTheme.typography.labelMedium,
                            color = if (percent >= 90f) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                        )
                    }
                }
                if (!unlimited) {
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                        color = if (percent >= 90f) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.surfaceVariant,
                    )
                }
                if (resetAt.isNotBlank()) {
                    Text(
                        UiText.get(R.string.ui_sbros_kvoty, resetAt.take(10)),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else if (activeAccount != null) {
            Text(
                UiText.get(R.string.ui_kvota_net_dannyh_nazhmite_obnovit_kvotu),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (accounts.isEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                AppPrimaryButton(
                    text = UiText.get(R.string.ui_po_parolyu),
                    onClick = { passwordDialog = true },
                    enabled = !ui.starting,
                    modifier = Modifier.weight(1f),
                )
                AppSecondaryButton(
                    text = "WebView",
                    onClick = { browserDialog = true },
                    enabled = !ui.starting,
                    modifier = Modifier.weight(1f),
                )
            }
            AppSecondaryButton(
                text = UiText.get(R.string.ui_servery_guardian),
                onClick = { serversOpen = true },
                enabled = !running && !serversRefreshing,
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                AppPrimaryButton(
                    text = UiText.get(R.string.ui_akkaunty),
                    onClick = { accountsOpen = true },
                    enabled = !ui.starting,
                    modifier = Modifier.weight(1f),
                )
                AppSecondaryButton(
                    text = UiText.get(R.string.ui_servery),
                    onClick = { serversOpen = true },
                    enabled = !running && !serversRefreshing,
                    modifier = Modifier.weight(1f),
                )
            }
            AppSecondaryButton(
                text = if (quotaRefreshing) UiText.get(R.string.ui_obnovlenie_kvoty) else UiText.get(R.string.ui_obnovit_kvotu),
                onClick = { refreshQuota(activeAccount?.id.orEmpty()) },
                enabled = activeAccount != null && !quotaRefreshing,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        val problem = ui.error.takeIf { it.isNotBlank() } ?: engine?.lastError?.takeIf { it.isNotBlank() && engine?.connected == true }
        if (problem != null) {
            Text(
                problem,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
                maxLines = 3,
            )
        }
    }

    if (serversOpen) {
        MozillaServerDialog(
            list = state?.serverList ?: MozillaServerList(),
            selectedAddr = settings.mozillaServer,
            selectedCountry = settings.mozillaCountry,
            enabled = !running && !serversRefreshing,
            refreshing = serversRefreshing,
            onDismiss = { serversOpen = false },
            onRefresh = { refreshServers() },
            onAuto = {
                save { it.copy(mozillaServer = "", mozillaCountry = "") }
                serversOpen = false
                onStatus(UiText.get(R.string.ui_guardian_avto_vybor_servera))
            },
            onCountry = { code ->
                save { it.copy(mozillaCountry = code, mozillaServer = "") }
                onStatus(UiText.get(R.string.ui_guardian_strana, code.ifBlank { UiText.get(R.string.ui_avto_d3ce1b) }))
            },
            onPick = { server ->
                save { it.copy(mozillaServer = server.addr, mozillaCountry = "") }
                serversOpen = false
                onStatus(UiText.get(R.string.ui_guardian_server, server.displayName))
            },
        )
    }

    if (accountsOpen) {
        MozillaAccountsDialog(
            accounts = accounts,
            activeId = state?.activeAccountId.orEmpty(),
            enabled = !ui.starting,
            onDismiss = { accountsOpen = false },
            onAdd = {
                accountsOpen = false
                addChoice = true
            },
            onActivate = { id ->
                scope.launch {
                    val result = withContext(Dispatchers.IO) { MozillaService.activateAccount(ctx, id) }
                    onStatus(result.fold({ UiText.get(R.string.ui_guardian_aktivnyy_akkaunt_vybran) }, { "Guardian: ${it.message}" }))
                }
            },
            onEnabledChange = { id, enabled ->
                scope.launch {
                    val result = withContext(Dispatchers.IO) { MozillaService.setAccountEnabled(ctx, id, enabled) }
                    onStatus(result.fold({ UiText.get(R.string.ui_guardian_akkaunt, if (enabled) UiText.get(R.string.ui_vklyuchen) else UiText.get(R.string.ui_otklyuchen)) }, { "Guardian: ${it.message}" }))
                }
            },
            onRemove = { id ->
                scope.launch {
                    val result = withContext(Dispatchers.IO) { MozillaService.removeAccount(ctx, id) }
                    onStatus(result.fold({ UiText.get(R.string.ui_guardian_akkaunt_udalen) }, { "Guardian: ${it.message}" }))
                }
            },
            onOrder = { ids ->
                scope.launch {
                    val result = withContext(Dispatchers.IO) { MozillaService.setAccountOrder(ctx, ids) }
                    onStatus(result.fold({ UiText.get(R.string.ui_guardian_poryadok_sohranen) }, { "Guardian: ${it.message}" }))
                }
            },
            onRefreshQuota = { id -> refreshQuota(id) },
        )
    }

    if (addChoice) {
        AlertDialog(
            onDismissRequest = { addChoice = false },
            title = { Text(UiText.get(R.string.ui_dobavit_akkaunt), fontWeight = FontWeight.Medium) },
            text = { Text(UiText.get(R.string.ui_vyberite_sposob_vhoda_v_akkaunt_guardian), style = MaterialTheme.typography.bodyMedium) },
            confirmButton = {
                AppPrimaryButton(
                    text = UiText.get(R.string.ui_po_parolyu),
                    onClick = {
                        addChoice = false
                        passwordDialog = true
                    },
                )
            },
            dismissButton = {
                TextButton(onClick = {
                    addChoice = false
                    browserDialog = true
                }) { Text("WebView") }
            },
        )
    }

    if (passwordDialog) {
        MozillaSignInDialog(
            context = ctx,
            onDismiss = { passwordDialog = false },
            onAdded = { refreshAfterAdd() },
        )
    }
    if (browserDialog) {
        MozillaBrowserSignInDialog(
            context = ctx,
            onDismiss = { browserDialog = false },
            onAdded = { refreshAfterAdd() },
        )
    }
}

@Composable
internal fun MozillaModeSettings(
    vm: AppViewModel,
    settings: AppSettings,
    enabled: Boolean,
) {
    val save = rememberMozillaSettingsSaver(vm, settings)
    MozillaAdvancedSection(settings = settings, enabled = enabled, onSave = save)
}

@Composable
private fun rememberMozillaSettingsSaver(
    vm: AppViewModel,
    settings: AppSettings,
): ((AppSettings) -> AppSettings) -> Unit {
    val ctx = LocalContext.current
    var pending by remember { mutableStateOf<AppSettings?>(null) }
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(tick) {
        val next = pending ?: return@LaunchedEffect
        delay(300L)
        withContext(Dispatchers.IO) { MozillaService.applySettings(ctx, next) }
    }
    return { transform ->
        val next = transform(settings)
        vm.updateSettings(transform)
        pending = next
        tick += 1
    }
}

private fun formatGiB(bytes: Long): String =
    String.format(Locale.ROOT, UiText.get(R.string.ui_2f_gb), bytes.coerceAtLeast(0L) / GIB)
