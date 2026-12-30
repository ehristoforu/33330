package dev.framecraft.app.ui.screens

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
                onSuccess = { "Guardian: серверов ${it.serverList.servers.size}" },
                onFailure = { "Guardian: ${it.message ?: "список серверов недоступен"}" },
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
                onSuccess = { "Guardian: квота обновлена" },
                onFailure = { "Guardian: ${it.message ?: "квота недоступна"}" },
            )
            onStatus(message)
        }
    }

    fun refreshAfterAdd() {
        scope.launch {
            val stateResult = withContext(Dispatchers.IO) { MozillaService.refreshState(ctx) }
            stateResult.onSuccess { onStatus("Guardian: аккаунт добавлен · ${it.accounts.size}") }
            withContext(Dispatchers.IO) { MozillaService.refreshQuota(ctx, "") }
        }
    }

    LaunchedEffect(Unit) {
        val started = withContext(Dispatchers.IO) { MozillaService.ensureStarted(ctx) }
        started.onFailure { onStatus("Guardian: ${it.message ?: "движок не запустился"}") }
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
            "Сервер: ${match?.displayName ?: CountryLabels.name(country).ifBlank { "выбранный" }}"
        }
        settings.mozillaCountry.isNotBlank() -> {
            val code = settings.mozillaCountry.uppercase()
            val match = state?.serverList?.countries?.firstOrNull { it.code == code }
            "Страна: ${CountryLabels.name(code, match?.name.orEmpty())}"
        }
        else -> "Сервер: авто (рекомендуемый)"
    }
    val engineLine = when {
        ui.starting -> "Запуск движка…"
        engine?.connected == true -> "Подключено · ${engine.transport.ifBlank { settings.mozillaTransport }}"
        engine?.running == true -> "Готов к подключению"
        ui.ready -> "Движок готов"
        else -> "Движок не запущен"
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                if (activeAccount != null) "Аккаунт: ${activeAccount.displayName}" else "Аккаунт не добавлен",
                style = MaterialTheme.typography.titleSmall,
                color = if (activeAccount != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
            )
            Text(
                "$engineLine · аккаунтов ${accounts.size}",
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
                        if (unlimited) "Квота: без лимита" else "Квота: ${formatGiB(usedBytes)} из ${formatGiB(limitBytes)}",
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
                        "Сброс квоты: ${resetAt.take(10)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else if (activeAccount != null) {
            Text(
                "Квота: нет данных — нажмите «Обновить квоту»",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (accounts.isEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                AppPrimaryButton(
                    text = "По паролю",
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
                text = "Серверы Guardian",
                onClick = { serversOpen = true },
                enabled = !running && !serversRefreshing,
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                AppPrimaryButton(
                    text = "Аккаунты",
                    onClick = { accountsOpen = true },
                    enabled = !ui.starting,
                    modifier = Modifier.weight(1f),
                )
                AppSecondaryButton(
                    text = "Серверы",
                    onClick = { serversOpen = true },
                    enabled = !running && !serversRefreshing,
                    modifier = Modifier.weight(1f),
                )
            }
            AppSecondaryButton(
                text = if (quotaRefreshing) "Обновление квоты…" else "Обновить квоту",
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
                onStatus("Guardian: авто-выбор сервера")
            },
            onCountry = { code ->
                save { it.copy(mozillaCountry = code, mozillaServer = "") }
                onStatus("Guardian: страна ${code.ifBlank { "авто" }}")
            },
            onPick = { server ->
                save { it.copy(mozillaServer = server.addr, mozillaCountry = "") }
                serversOpen = false
                onStatus("Guardian: сервер ${server.displayName}")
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
                    onStatus(result.fold({ "Guardian: активный аккаунт выбран" }, { "Guardian: ${it.message}" }))
                }
            },
            onEnabledChange = { id, enabled ->
                scope.launch {
                    val result = withContext(Dispatchers.IO) { MozillaService.setAccountEnabled(ctx, id, enabled) }
                    onStatus(result.fold({ "Guardian: аккаунт ${if (enabled) "включён" else "отключён"}" }, { "Guardian: ${it.message}" }))
                }
            },
            onRemove = { id ->
                scope.launch {
                    val result = withContext(Dispatchers.IO) { MozillaService.removeAccount(ctx, id) }
                    onStatus(result.fold({ "Guardian: аккаунт удалён" }, { "Guardian: ${it.message}" }))
                }
            },
            onOrder = { ids ->
                scope.launch {
                    val result = withContext(Dispatchers.IO) { MozillaService.setAccountOrder(ctx, ids) }
                    onStatus(result.fold({ "Guardian: порядок сохранён" }, { "Guardian: ${it.message}" }))
                }
            },
            onRefreshQuota = { id -> refreshQuota(id) },
        )
    }

    if (addChoice) {
        AlertDialog(
            onDismissRequest = { addChoice = false },
            title = { Text("Добавить аккаунт", fontWeight = FontWeight.Medium) },
            text = { Text("Выберите способ входа в аккаунт Guardian.", style = MaterialTheme.typography.bodyMedium) },
            confirmButton = {
                AppPrimaryButton(
                    text = "По паролю",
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
    String.format(Locale.ROOT, "%.2f ГБ", bytes.coerceAtLeast(0L) / GIB)
