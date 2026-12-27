package dev.framecraft.app.base

import android.content.Context
import android.os.Build

object DeviceDiagnostics {
    fun summary(context: Context): String {
        val engine = when {
            TgProxy.running -> "работает · ${TgProxy.activePort} · ${TgProxyQueries.diagnosticSummary()}"
            TgProxy.available -> "готов"
            else -> "не работает: ${TgProxy.unavailableReason.ifBlank { "не загружен" }}"
        }
        val transports = listOf(Build.MANUFACTURER, Build.MODEL, "Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString(" · ")
        val oem = TgProxyBackground.currentOem().label
        val battery = if (TgProxyBackground.isBatteryExempt(context)) "без ограничений" else "ограничена"
        return listOf(
            "устройство: $transports",
            "прошивка: $oem · батарея: $battery",
            "Telegram-сервис: $engine",
        ).joinToString("\n")
    }
}
