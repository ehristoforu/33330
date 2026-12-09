package dev.framecraft.app.data

data class RoutingPreset(
    val id: String,
    val name: String,
    val description: String,
    val packages: List<String> = emptyList(),
    val domains: List<String> = emptyList(),
    val cidrs: List<String> = emptyList(),
)

object RoutingPresets {
    val bankPackages = listOf(
        "ru.sberbankmobile",
        "ru.sberbank.sberbankir",
        "com.idamob.tinkoff.android",
        "com.idamob.tinkoff.invest",
        "ru.vtb24.mobilebanking.android",
        "com.alfa.bank.android",
        "ru.alfabank.mobile.android",
        "ru.gazprombank.android.mobilebank",
        "ru.raiffeisennews",
        "ru.rosbank.android",
        "ru.sovcombank.mobilebank",
        "ru.pochta.bank",
        "com.openbank",
        "ru.mkb.mobilebank",
        "ru.uralsib.mobilebank",
        "com.bsx.android.p2ptransfer",
        "ru.mts.mymts",
        "ru.beeline.services",
        "com.megafon.megafon",
        "ru.t2.mobile",
    )

    val ruDomains = listOf(
        ".ru",
        ".рф",
        ".su",
        "gosuslugi.ru",
        "mos.ru",
        "yandex.ru",
        "ya.ru",
        "mail.ru",
        "vk.com",
        "ok.ru",
        "avito.ru",
        "ozon.ru",
        "wildberries.ru",
        "sberbank.ru",
        "tinkoff.ru",
        "vtb.ru",
        "alfabank.ru",
        "gazprombank.ru",
        "rzd.ru",
        "aeroflot.ru",
        "kinopoisk.ru",
        "rutube.ru",
        "2gis.ru",
        "ria.ru",
        "lenta.ru",
        "rbc.ru",
    )

    val ruCidrs = listOf(
        "5.8.0.0/16",
        "5.16.0.0/16",
        "31.8.0.0/16",
        "37.9.0.0/16",
        "37.140.128.0/18",
        "46.29.0.0/16",
        "62.76.0.0/16",
        "77.88.0.0/18",
        "78.140.0.0/16",
        "81.19.0.0/16",
        "82.200.0.0/16",
        "85.140.0.0/16",
        "87.240.0.0/18",
        "88.212.0.0/16",
        "90.150.0.0/16",
        "93.80.0.0/16",
        "95.24.0.0/16",
        "128.68.0.0/16",
        "178.176.0.0/16",
        "185.32.248.0/22",
        "213.180.192.0/19",
        "217.20.144.0/20",
    )

    val presets = listOf(
        RoutingPreset(
            id = "banks",
            name = "Банки РФ",
            description = "Приложения банков и платежей идут напрямую, остальное — через защищённый канал.",
            packages = bankPackages,
        ),
        RoutingPreset(
            id = "domains",
            name = "Домены РФ",
            description = "Российские домены и сервисы исключаются из туннеля при разрешении имён.",
            domains = ruDomains,
        ),
        RoutingPreset(
            id = "cidrs",
            name = "IP РФ",
            description = "Подсети российских провайдеров и сервисов идут напрямую.",
            cidrs = ruCidrs,
        ),
        RoutingPreset(
            id = "full",
            name = "Всё РФ",
            description = "Банки, домены и IP-подсети РФ напрямую; весь остальной трафик — через туннель.",
            packages = bankPackages,
            domains = ruDomains,
            cidrs = ruCidrs,
        ),
    )

    fun byId(id: String): RoutingPreset? = presets.firstOrNull { it.id == id }

    fun normalizeDomain(raw: String): String? {
        val trimmed = raw.trim().lowercase().removePrefix("*.")
        val suffix = trimmed.startsWith(".")
        val s = trimmed.removePrefix(".")
        if (s.isEmpty() || s.contains(' ') || s.contains('/') || s.contains(':')) return null
        if (!s.contains('.') && s != "рф" && !suffix) return null
        return if (suffix) ".$s" else s
    }

    fun apply(split: SplitTunnel, preset: RoutingPreset): SplitTunnel =
        SplitTunnel(
            mode = "exclude",
            packages = split.packages + preset.packages,
            cidrs = split.cidrs + preset.cidrs,
            domains = split.domains + preset.domains,
        ).let {
            it.copy(
                packages = it.packages.distinct(),
                cidrs = it.cidrs.distinct(),
                domains = it.domains.distinct(),
            )
        }

    fun without(split: SplitTunnel, preset: RoutingPreset): SplitTunnel =
        SplitTunnel(
            mode = if (split.packages.isEmpty() && split.cidrs.isEmpty() && split.domains.isEmpty()) "off" else split.mode,
            packages = split.packages - preset.packages.toSet(),
            cidrs = split.cidrs - preset.cidrs.toSet(),
            domains = split.domains - preset.domains.toSet(),
        )

    fun contains(split: SplitTunnel, preset: RoutingPreset): Boolean =
        preset.packages.all { it in split.packages } &&
            preset.cidrs.all { it in split.cidrs } &&
            preset.domains.all { it in split.domains }

    fun matchesDomain(host: String, domains: List<String>): Boolean {
        val h = host.trim().lowercase().removeSuffix(".")
        if (h.isEmpty()) return false
        return domains.any { rule ->
            val r = normalizeDomain(rule) ?: return@any false
            if (r.startsWith(".")) h.endsWith(r) || h == r.removePrefix(".")
            else h == r || h.endsWith(".$r")
        }
    }
}
