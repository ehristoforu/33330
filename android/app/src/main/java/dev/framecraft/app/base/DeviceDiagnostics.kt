package dev.framecraft.app.base
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.Context
import android.os.Build

object DeviceDiagnostics {
    fun summary(context: Context): String {
        val engine = when {
            TgProxy.running -> UiText.get(R.string.ui_rabotaet_4c7f9a, TgProxy.activePort, TgProxyQueries.diagnosticSummary())
            TgProxy.available -> UiText.get(R.string.ui_gotov)
            else -> UiText.get(R.string.ui_ne_rabotaet_d63dfb, TgProxy.unavailableReason.ifBlank { UiText.get(R.string.ui_ne_zagruzhen) })
        }
        val transports = listOf(Build.MANUFACTURER, Build.MODEL, "Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString(" · ")
        val oem = TgProxyBackground.currentOem().label
        val battery = if (TgProxyBackground.isBatteryExempt(context)) UiText.get(R.string.ui_bez_limitov) else UiText.get(R.string.ui_s_limitami)
        return listOf(
            UiText.get(R.string.ui_ustroystvo, transports),
            UiText.get(R.string.ui_proshivka_batareya, oem, battery),
            UiText.get(R.string.ui_telegram_servis_ec9d31, engine),
        ).joinToString("\n")
    }
}
