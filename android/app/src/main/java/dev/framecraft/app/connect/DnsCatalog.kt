package dev.framecraft.app.connect
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

data class DnsProvider(
    val key: String,
    val label: String,
    val note: String,
    val plain: List<String> = emptyList(),
    val doh: String = "",
    val dohIp: String = "",
    val dotHost: String = "",
    val dotIp: String = "",
)

object DnsCatalog {
    const val DEFAULT_SMART_PROVIDER = "webshift"
    const val CUSTOM_SMART_URL = "https://d.webshiftvpn.ru/dns-query"

    val providers = listOf(
        DnsProvider(
            key = "cloudflare",
            label = "Cloudflare",
            note = UiText.get(R.string.ui_bez_filtratsii),
            plain = listOf("1.1.1.1", "1.0.0.1"),
            doh = "https://cloudflare-dns.com/dns-query",
            dohIp = "1.1.1.1",
            dotHost = "cloudflare-dns.com",
            dotIp = "1.1.1.1",
        ),
        DnsProvider(
            key = "google",
            label = "Google",
            note = UiText.get(R.string.ui_bez_filtratsii),
            plain = listOf("8.8.8.8", "8.8.4.4"),
            doh = "https://dns.google/dns-query",
            dohIp = "8.8.8.8",
            dotHost = "dns.google",
            dotIp = "8.8.8.8",
        ),
        DnsProvider(
            key = "adguard",
            label = "AdGuard",
            note = UiText.get(R.string.ui_filtr_reklamy),
            plain = listOf("94.140.14.14", "94.140.15.15"),
            doh = "https://dns.adguard-dns.com/dns-query",
            dohIp = "94.140.14.14",
            dotHost = "dns.adguard-dns.com",
            dotIp = "94.140.14.14",
        ),
        DnsProvider(
            key = "quad9",
            label = "Quad9",
            note = UiText.get(R.string.ui_zaschita_ot_ugroz),
            plain = listOf("9.9.9.9", "149.112.112.112"),
            doh = "https://dns.quad9.net/dns-query",
            dohIp = "9.9.9.9",
            dotHost = "dns.quad9.net",
            dotIp = "9.9.9.9",
        ),
        DnsProvider(
            key = "yandex",
            label = UiText.get(R.string.ui_yandeks),
            note = UiText.get(R.string.ui_rossiyskie_servisy),
            plain = listOf("77.88.8.8", "77.88.8.1"),
            doh = "https://common.dot.dns.yandex.net/dns-query",
            dohIp = "77.88.8.8",
            dotHost = "common.dot.dns.yandex.net",
            dotIp = "77.88.8.8",
        ),
        DnsProvider(
            key = "comss",
            label = "Comss",
            note = UiText.get(R.string.ui_globalnye_servisy_ai_i_obnovleniya),
            plain = listOf("83.220.169.155", "212.109.195.93", "195.133.25.16"),
            doh = "https://dns.comss.one/dns-query",
            dohIp = "91.107.124.176",
            dotHost = "dns.comss.one",
            dotIp = "91.107.124.176",
        ),
        DnsProvider(
            key = "webshift",
            label = "WebShift",
            note = UiText.get(R.string.ui_globalnye_servisy_smart_dns),
            plain = listOf("31.31.207.68"),
            doh = "https://d.webshiftvpn.ru/dns-query",
            dohIp = "31.31.207.68",
            dotHost = "d.webshiftvpn.ru",
            dotIp = "31.31.207.68",
        ),
        DnsProvider(
            key = "magicdns",
            label = "MagicDNS",
            note = UiText.get(R.string.ui_globalnye_servisy),
            plain = listOf("109.120.177.170", "45.88.163.92"),
            doh = "https://api.magicdns.ru/sync",
            dohIp = "109.120.177.170",
            dotHost = "api.magicdns.ru",
            dotIp = "109.120.177.170",
        ),
        DnsProvider(
            key = "wlrus",
            label = "Wlrus",
            note = UiText.get(R.string.ui_globalnye_servisy_xbox_i_tv),
            plain = listOf("95.85.240.254", "138.124.254.134"),
            doh = "https://dns.wlrus.cfd/dns-query",
            dohIp = "95.85.240.254",
            dotHost = "dns.wlrus.cfd",
            dotIp = "95.85.240.254",
        ),
        DnsProvider(
            key = "zapret",
            label = "MoeDNS",
            note = UiText.get(R.string.ui_globalnye_servisy),
            plain = listOf("83.217.211.149"),
            doh = "https://dns.zapret.moe/dns-query",
            dohIp = "83.217.211.149",
            dotHost = "dns.zapret.moe",
            dotIp = "83.217.211.149",
        ),
        DnsProvider(
            key = "dnsai",
            label = "DNS AI",
            note = UiText.get(R.string.ui_globalnye_servisy_ai_domeny),
            plain = listOf("192.144.59.14", "186.246.49.127"),
            doh = "https://dns.dns-ai.ru/dns-query",
            dohIp = "192.144.59.14",
            dotHost = "dns.dns-ai.ru",
            dotIp = "192.144.59.14",
        ),
        DnsProvider(
            key = "geohide",
            label = "Geohide",
            note = UiText.get(R.string.ui_globalnye_servisy_ru),
            plain = listOf("193.233.112.67", "193.233.112.68"),
            doh = "https://geohide.ru/dns-query",
            dohIp = "193.233.112.67",
            dotHost = "geohide.ru",
            dotIp = "193.233.112.67",
        ),
        DnsProvider(
            key = "geodema",
            label = "Geodema",
            note = UiText.get(R.string.ui_globalnye_servisy),
            plain = listOf("179.236.130.10", "179.236.130.11"),
            doh = "https://dns.geodema.love/dns-query",
            dohIp = "179.236.130.10",
            dotHost = "dns.geodema.love",
            dotIp = "179.236.130.10",
        ),
        DnsProvider(
            key = "semqka",
            label = "Semqka",
            note = UiText.get(R.string.ui_globalnye_servisy),
            plain = listOf("31.77.59.46"),
            doh = "https://dns.semqka.xyz/dns-query",
            dohIp = "31.77.59.46",
            dotHost = "dns.semqka.xyz",
            dotIp = "31.77.59.46",
        ),
        DnsProvider(
            key = "meoww",
            label = "Meoww",
            note = UiText.get(R.string.ui_globalnye_servisy_smart_dns),
            plain = listOf("80.87.195.231"),
            doh = "https://dns.meoww.cfd/dns-query",
            dohIp = "80.87.195.231",
            dotHost = "dns.meoww.cfd",
            dotIp = "80.87.195.231",
        ),
        DnsProvider(
            key = "dagami",
            label = "Dagami",
            note = UiText.get(R.string.ui_globalnye_servisy),
            plain = listOf("185.149.145.6"),
            doh = "https://dns.dagami.ru/dns-query",
            dohIp = "185.149.145.6",
            dotHost = "dns.dagami.ru",
            dotIp = "185.149.145.6",
        ),
        DnsProvider(
            key = "tamaev",
            label = "Tamaev",
            note = UiText.get(R.string.ui_globalnye_servisy),
            plain = listOf("2.26.80.94"),
            doh = "https://tamaev-gifts.xyz/dns-query",
            dohIp = "2.26.80.94",
            dotHost = "tamaev-gifts.xyz",
            dotIp = "2.26.80.94",
        ),
        DnsProvider(
            key = "shecan",
            label = "Shecan",
            note = UiText.get(R.string.ui_globalnye_servisy),
            plain = listOf("185.51.200.2", "178.22.122.100"),
            doh = "https://free.shecan.ir/dns-query",
            dohIp = "185.51.200.2",
            dotHost = "free.shecan.ir",
            dotIp = "185.51.200.2",
        ),
        DnsProvider(
            key = "malw",
            label = "Malw",
            note = UiText.get(R.string.ui_filtr_vredonosnyh_saytov),
            doh = "https://dns.malw.link/dns-query",
            dotHost = "dns.malw.link",
        ),
        DnsProvider(
            key = "nullsproxy",
            label = "Nulls DNS",
            note = UiText.get(R.string.ui_igry_supercell_dot),
            dotHost = "dns.nullsproxy.com",
        ),
    )

    private val providerMap = providers.associateBy { it.key }

    val selectableDns = providers

    val smartProviders = providers.filter { it.doh.isNotBlank() }

    fun normalize(key: String): String {
        val clean = key.trim().lowercase()
        return if (clean in providerMap) clean else "auto"
    }

    fun normalizeSmart(key: String): String {
        val clean = key.trim().lowercase()
        return if (clean == "custom" || smartProviders.any { it.key == clean }) clean else DEFAULT_SMART_PROVIDER
    }

    fun provider(key: String): DnsProvider? = providerMap[normalize(key)]

    fun dohFor(key: String): String = provider(key)?.doh.orEmpty()

    fun dohIpFor(key: String): String = provider(key)?.dohIp.orEmpty()

    fun dotHostFor(key: String): String = provider(key)?.dotHost.orEmpty()

    fun dotIpFor(key: String): String = provider(key)?.dotIp.orEmpty()

    fun serversFor(key: String): List<String> {
        val provider = provider(key) ?: return listOf("1.1.1.1", "1.0.0.1")
        return provider.plain.ifEmpty { listOf("1.1.1.1", "1.0.0.1") }
    }

    fun optionalServersFor(key: String): List<String> = provider(key)?.plain.orEmpty()

    fun customSmartUrl(raw: String): String {
        val clean = raw.trim()
        return if (clean.startsWith("https://", ignoreCase = true) && clean.length > 8) clean.take(256) else ""
    }

    fun smartTarget(providerKey: String, customUrl: String): String {
        val key = normalizeSmart(providerKey)
        if (key == "custom") {
            return customSmartUrl(customUrl).ifEmpty { CUSTOM_SMART_URL }
        }
        return providerMap[key]?.doh?.ifBlank { CUSTOM_SMART_URL } ?: CUSTOM_SMART_URL
    }
}
