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

    val quota = mozillaQuotaSummary(state)
    val accounts = quota.accounts
    val activeAccount = quota.activeAccount
    val engine = quota.engine
    val unlimited = quota.unlimited
    val limitBytes = quota.limitBytes
    val usedBytes = quota.usedBytes
    val percent = quota.percent
    val hasQuota = quota.hasQuota
    val resetAt = quota.resetAt

    val serverText = mozillaServerText(settings, state)
    val engineLine = mozillaEngineLine(ui, engine, settings.mozillaTransport)

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        MozillaAccountHeader(
            activeAccount = activeAccount,
            engineLine = engineLine,
            accountCount = accounts.size,
            serverText = serverText,
        )
        MozillaQuotaBlock(
            hasQuota = hasQuota,
            unlimited = unlimited,
            percent = percent,
            usedBytes = usedBytes,
            limitBytes = limitBytes,
            resetAt = resetAt,
            hasActiveAccount = activeAccount != null,
        )
        MozillaActionsBlock(
            hasAccounts = accounts.isNotEmpty(),
            starting = ui.starting,
            running = running,
            serversRefreshing = serversRefreshing,
            quotaRefreshing = quotaRefreshing,
            hasActiveAccount = activeAccount != null,
            onPassword = { passwordDialog = true },
            onBrowser = { browserDialog = true },
            onServers = { serversOpen = true },
            onAccounts = { accountsOpen = true },
            onRefreshQuota = { refreshQuota(activeAccount?.id.orEmpty()) },
        )
        val problem = ui.error.takeIf { it.isNotBlank() } ?: engine?.lastError?.takeIf { it.isNotBlank() && engine?.connected == true }
        if (problem != null) {
            MozillaProblemText(problem)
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
