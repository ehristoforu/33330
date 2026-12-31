package dev.framecraft.app.connect

import android.content.Context
import android.telephony.TelephonyManager
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.data.FrameCraftStore
import java.security.SecureRandom
import java.util.Locale
import java.util.TimeZone

internal object LanternDefaults {
    fun settings(context: Context): AppSettings =
        runCatching { FrameCraftStore(context).load().settings }.getOrDefault(AppSettings())

    fun resolveLocale(context: Context, settings: AppSettings): String {
        val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
        val sim = runCatching { tm?.simCountryIso.orEmpty() }.getOrDefault("")
        val network = runCatching { tm?.networkCountryIso.orEmpty() }.getOrDefault("")
        val country = sim.trim().ifBlank { network.trim() }
        return LanternCatalog.localeFor(
            region = settings.lanternDnsRegion,
            custom = settings.lanternLocale,
            deviceLocale = Locale.getDefault().toLanguageTag(),
            simCountry = country,
            timeZone = TimeZone.getDefault().id,
        )
    }

    fun newControlToken(): String {
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }
}
