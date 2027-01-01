package dev.framecraft.app.xray
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import java.net.URI

object XrayCatalog {
    const val MODE_AUTO = "auto"
    const val MODE_WIFI = "wifi"
    const val MODE_LTE = "lte"
    const val GROUP_WIFI = "wifi"
    const val GROUP_LTE = "lte"
    const val GROUP_CUSTOM = "custom"
    const val ENGINE_SINGBOX = "singbox"
    const val ENGINE_XRAY = "xray"
    const val YANDEX_PROXY_PREFIX = "https://translated.turbopages.org/proxy_u/en-ru.ru/"

    val wifiUrls: List<String> = listOf(
        "https://raw.githack.com/igareck/vpn-configs-for-russia/main/BLACK_VLESS_RUS_mobile.txt",
        "https://hub.mos.ru/rkp/subs/-/raw/main/bl",
        "https://subrostunnel.pages.dev/wf.txt",
    )

    val lteUrls: List<String> = listOf(
        "https://bitbucket.org/igareck/vpn-configs-for-russia/raw/main/Vless-Reality-White-Lists-Rus-Mobile.txt",
        "https://hub.mos.ru/rkp/subs/-/raw/main/wl",
        "https://subrostunnel.pages.dev/lte.txt",
        "https://raw.githubusercontent.com/zieng2/wl/main/vless_universal.txt",
        "https://raw.githubusercontent.com/aviamastersgh/vpn-free-russia/main/ru_configs.txt",
        "https://gitverse.ru/api/repos/bywarm/rser/raw/branch/master/selected.txt",
    )

    private val directSuffixes = listOf(".ru", ".su", ".рф", ".xn--p1ai")

    fun normalizeMode(mode: String): String {
        val value = mode.trim().lowercase()
        return when (value) {
            MODE_WIFI, "wi-fi" -> MODE_WIFI
            MODE_LTE -> MODE_LTE
            else -> MODE_AUTO
        }
    }

    fun label(mode: String): String = when (normalizeMode(mode)) {
        MODE_WIFI -> "Wi-Fi"
        MODE_LTE -> "LTE"
        else -> UiText.get(R.string.ui_avto)
    }

    fun groupForMode(mode: String, wifiNetwork: Boolean): String = when (normalizeMode(mode)) {
        MODE_WIFI -> GROUP_WIFI
        MODE_LTE -> GROUP_LTE
        else -> if (wifiNetwork) GROUP_WIFI else GROUP_LTE
    }

    fun groupLabel(group: String): String = when (group) {
        GROUP_WIFI -> "Wi-Fi"
        GROUP_CUSTOM -> UiText.get(R.string.ui_svoi_502950)
        else -> "LTE"
    }

    fun urlsForGroup(group: String): List<String> = if (group == GROUP_WIFI) wifiUrls else lteUrls

    fun groups(): List<String> = listOf(GROUP_WIFI, GROUP_LTE)

    fun isRussianHost(host: String): Boolean {
        val value = host.trim().lowercase().trimEnd('.')
        if (value.isEmpty()) return false
        return directSuffixes.any { value == it.removePrefix(".") || value.endsWith(it) }
    }

    fun hostOf(url: String): String = runCatching { URI(url).host.orEmpty() }.getOrNull().orEmpty()

    fun wrapYandexProxy(url: String): String {
        val trimmed = url.trim()
        val marker = trimmed.indexOf("://")
        if (marker <= 0) return trimmed
        val scheme = trimmed.substring(0, marker).lowercase()
        if (scheme != "http" && scheme != "https") return trimmed
        val rest = trimmed.substring(marker + 3)
        if (isRussianHost(hostOf(trimmed))) return trimmed
        return "$YANDEX_PROXY_PREFIX$scheme/$rest"
    }

    fun resolveUrls(group: String, yandexProxy: Boolean): List<String> {
        val urls = urlsForGroup(group)
        if (!yandexProxy || group != GROUP_LTE) return urls
        return urls.map { url ->
            val wrapped = wrapYandexProxy(url)
            if (wrapped == url) listOf(url) else listOf(wrapped, url)
        }.flatten()
    }
}
