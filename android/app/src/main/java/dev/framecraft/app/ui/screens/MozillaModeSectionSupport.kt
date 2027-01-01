package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.connect.CountryLabels
import dev.framecraft.app.connect.MozillaAccount
import dev.framecraft.app.connect.MozillaEngineState
import dev.framecraft.app.connect.MozillaService
import dev.framecraft.app.connect.MozillaState
import dev.framecraft.app.connect.MozillaUiState
import dev.framecraft.app.data.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale

internal data class MozillaQuotaSummary(
    val accounts: List<MozillaAccount>,
    val activeAccount: MozillaAccount?,
    val engine: MozillaEngineState?,
    val unlimited: Boolean,
    val limitBytes: Long,
    val usedBytes: Long,
    val percent: Float,
    val hasQuota: Boolean,
    val resetAt: String,
)

internal fun mozillaQuotaSummary(mozilla: MozillaState?): MozillaQuotaSummary {
    val accounts = mozilla?.accounts.orEmpty()
    val activeAccount = mozilla?.activeAccount
    val engine = mozilla?.engine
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
    return MozillaQuotaSummary(
        accounts = accounts,
        activeAccount = activeAccount,
        engine = engine,
        unlimited = unlimited,
        limitBytes = limitBytes,
        usedBytes = usedBytes,
        percent = percent,
        hasQuota = hasQuota,
        resetAt = resetAt,
    )
}

internal fun mozillaServerText(settings: AppSettings, mozilla: MozillaState?): String = when {
    settings.mozillaServer.isNotBlank() -> {
        val match = mozilla?.serverList?.servers?.firstOrNull { it.addr == settings.mozillaServer }
        val country = match?.countryCode?.takeIf { it.isNotBlank() } ?: settings.mozillaCountry
        UiText.get(R.string.ui_server_6aec67, match?.displayName ?: CountryLabels.name(country).ifBlank { UiText.get(R.string.ui_vybrannyy) })
    }
    settings.mozillaCountry.isNotBlank() -> {
        val code = settings.mozillaCountry.uppercase()
        val match = mozilla?.serverList?.countries?.firstOrNull { it.code == code }
        UiText.get(R.string.ui_strana, CountryLabels.name(code, match?.name.orEmpty()))
    }
    else -> UiText.get(R.string.ui_server_avto_rekomenduemyy)
}

internal fun mozillaEngineLine(
    ui: MozillaUiState,
    engine: MozillaEngineState?,
    transportFallback: String,
): String = when {
    ui.starting -> UiText.get(R.string.ui_zapusk_dvizhka)
    engine?.connected == true -> UiText.get(R.string.ui_podklyucheno_70db59, engine.transport.ifBlank { transportFallback })
    engine?.running == true -> UiText.get(R.string.ui_gotov_k_podklyucheniyu)
    ui.ready -> UiText.get(R.string.ui_dvizhok_gotov)
    else -> UiText.get(R.string.ui_dvizhok_ne_zapuschen)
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
internal fun rememberMozillaSettingsSaver(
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

internal fun formatGiB(bytes: Long): String =
    String.format(Locale.ROOT, UiText.get(R.string.ui_2f_gb), bytes.coerceAtLeast(0L) / GIB)
