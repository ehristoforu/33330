package dev.framecraft.app.carrier
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import dev.framecraft.app.data.Profile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

internal val csqttGeneration = java.util.concurrent.atomic.AtomicLong()

internal fun saved(profile: Profile): JSONObject? =
    profile.carrierConfig.takeIf { it.isNotBlank() }?.let { runCatching { JSONObject(it) }.getOrNull() }

internal fun normalizeWorkers(requested: Int, max: Int): Int {
    val maximum = (max / 9 * 9).takeIf { it >= 9 } ?: 9
    val rounded = ((requested.coerceIn(9, maximum.coerceAtMost(162)) + 4) / 9) * 9
    return rounded.coerceIn(9, maximum)
}

internal fun hostPort(host: String, port: Int): String =
    if (host.contains(':') && !host.startsWith('[')) "[$host]:$port" else "$host:$port"

internal fun deviceInfoJson(): String = runCatching {
    val locale = java.util.Locale.getDefault()
    val manufacturer = android.os.Build.MANUFACTURER.orEmpty()
    val model = android.os.Build.MODEL.orEmpty()
    val name = listOf(manufacturer, model).filter { it.isNotBlank() }.joinToString(" ").ifBlank { "Android device" }
    JSONObject()
        .put("name", name)
        .put("manufacturer", manufacturer)
        .put("brand", android.os.Build.BRAND.orEmpty())
        .put("model", model)
        .put("android_version", android.os.Build.VERSION.RELEASE.orEmpty())
        .put("sdk", android.os.Build.VERSION.SDK_INT)
        .put("abi", android.os.Build.SUPPORTED_ABIS?.firstOrNull().orEmpty())
        .put("app_version", "FrameCraft")
        .put("locale", locale.toLanguageTag())
        .put("country", locale.country.orEmpty())
        .put("time_zone", java.util.TimeZone.getDefault().id)
        .toString()
}.getOrDefault("{}")

internal fun normalizeCsqttWorkers(requested: Int): Int {
    val n = requested.coerceIn(5, 100)
    return if (n <= 5) 5 else ((n / 10) * 10).coerceAtLeast(5)
}
