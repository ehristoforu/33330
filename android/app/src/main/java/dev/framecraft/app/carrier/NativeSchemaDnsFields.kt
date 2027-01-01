package dev.framecraft.app.carrier
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import dev.framecraft.app.data.Profile
import org.json.JSONArray
import org.json.JSONObject

private fun dnsBackendFields(typeProvider: () -> String) = listOf(
    choice(
        "backend.type", UiText.get(R.string.ui_servis_na_servere), UiText.get(R.string.ui_servernoe_podklyuchenie),
        options = backendTypes, default = "socks",
        visible = { typeProvider() !in setOf("masterdns", "cottendns", "soar") },
    ),
    text("backend.user", UiText.get(R.string.ui_login), UiText.get(R.string.ui_servernoe_podklyuchenie), visible = { typeProvider() in setOf("dnstt", "vaydns", "slipstream") && stringAt(it, "backend.type", "socks") in setOf("socks", "ssh") }),
    secret("backend.password", UiText.get(R.string.ui_parol), UiText.get(R.string.ui_servernoe_podklyuchenie), visible = { typeProvider() in setOf("dnstt", "vaydns", "slipstream") && stringAt(it, "backend.type", "socks") in setOf("socks", "ssh", "shadowsocks") }),
    multiline("backend.pk", UiText.get(R.string.ui_privatnyy_klyuch_ssh), UiText.get(R.string.ui_servernoe_podklyuchenie), visible = { typeProvider() in setOf("dnstt", "vaydns", "slipstream") && stringAt(it, "backend.type", "socks") == "ssh" }),
    choice(
        "backend.method", UiText.get(R.string.ui_metod_shifrovaniya), UiText.get(R.string.ui_servernoe_podklyuchenie),
        options = choices(
            "chacha20-ietf-poly1305" to "ChaCha20-IETF-Poly1305",
            "aes-256-gcm" to "AES-256-GCM",
            "aes-128-gcm" to "AES-128-GCM",
        ),
        default = "chacha20-ietf-poly1305",
        visible = { typeProvider() in setOf("dnstt", "vaydns", "slipstream") && stringAt(it, "backend.type") == "shadowsocks" },
    ),
)

internal val masterDnsFields = listOf(
    text("name", UiText.get(R.string.ui_nazvanie_profilya)),
    text("domain", UiText.get(R.string.ui_domen_dns), UiText.get(R.string.ui_protokol)),
    secret("mkey", UiText.get(R.string.ui_klyuch_shifrovaniya), UiText.get(R.string.ui_protokol)),
    choice("encryption", UiText.get(R.string.ui_shifrovanie), UiText.get(R.string.ui_protokol), encryptionOptions, "1"),
    multiline("resolvers", UiText.get(R.string.ui_dns_rezolvery), "DNS", array = true),
    choice(
        "options.RESOLVER_BALANCING_STRATEGY", UiText.get(R.string.ui_vybor_rezolverov), "DNS",
        options = choices(
            "" to UiText.get(R.string.ui_po_umolchaniyu), "1" to UiText.get(R.string.ui_sluchayno), "2" to UiText.get(R.string.ui_po_krugu),
            "3" to UiText.get(R.string.ui_menshe_poter), "4" to UiText.get(R.string.ui_menshe_zaderzhka), "5" to UiText.get(R.string.ui_gibridnaya_otsenka),
            "6" to UiText.get(R.string.ui_poteri_zatem_zaderzhka), "7" to UiText.get(R.string.ui_luchshie_po_poteryam_sluchayno),
            "8" to UiText.get(R.string.ui_luchshie_po_poteryam_po_krugu),
        ),
        default = "",
    ),
    number("options.PACKET_DUPLICATION_COUNT", UiText.get(R.string.ui_dublirovanie_paketov_1_10), "DNS", min = 0, max = 10),
    number("options.SETUP_PACKET_DUPLICATION_COUNT", UiText.get(R.string.ui_dublirovanie_paketov_ustanovki_potoka), "DNS", min = 0, max = 10),
    choice(
        "options.UPLOAD_COMPRESSION_TYPE", UiText.get(R.string.ui_szhatie_otpravki), "DNS",
        options = choices("" to UiText.get(R.string.ui_po_umolchaniyu), "0" to UiText.get(R.string.ui_net_d0cd22), "1" to "ZSTD", "2" to "LZ4", "3" to "ZLIB"),
        default = "",
    ),
    choice(
        "options.DOWNLOAD_COMPRESSION_TYPE", UiText.get(R.string.ui_szhatie_priema), "DNS",
        options = choices("" to UiText.get(R.string.ui_po_umolchaniyu), "0" to UiText.get(R.string.ui_net_d0cd22), "1" to "ZSTD", "2" to "LZ4", "3" to "ZLIB"),
        default = "",
    ),
    choice(
        "options.BASE_ENCODE_DATA", UiText.get(R.string.ui_base_kodirovanie_dannyh), "DNS",
        options = choices("" to UiText.get(R.string.ui_po_umolchaniyu), "true" to UiText.get(R.string.ui_vklyucheno_6b961a), "false" to UiText.get(R.string.ui_vyklyucheno_0c527b)),
        default = "",
    ),
    number("options.MIN_UPLOAD_MTU", UiText.get(R.string.ui_mtu_otpravki_minimum), "DNS", min = 0),
    number("options.MAX_UPLOAD_MTU", UiText.get(R.string.ui_mtu_otpravki_maksimum), "DNS", min = 0),
    number("options.MIN_DOWNLOAD_MTU", UiText.get(R.string.ui_mtu_priema_minimum), "DNS", min = 0),
    number("options.MAX_DOWNLOAD_MTU", UiText.get(R.string.ui_mtu_priema_maksimum), "DNS", min = 0),
    jsonField("options", UiText.get(R.string.ui_drugie_parametry_masterdns_json), UiText.get(R.string.ui_dopolnitelno)),
)

private fun cottenOf(cfg: JSONObject): JSONObject = cfg.optJSONObject("cotten") ?: JSONObject()

private fun cottenMaxOf(cfg: JSONObject): JSONObject =
    cottenOf(cfg).optJSONObject("cottenMaxOptions") ?: JSONObject()

private fun cottenMaxVisible(cfg: JSONObject): Boolean {
    val c = cottenOf(cfg)
    return c.optString("tunnelMode", "legacy").trim().equals("cottenmax", ignoreCase = true) &&
        !c.optString("configPreset", "default").trim().equals("master-storm", ignoreCase = true)
}

private fun encryptedResolverVisible(cfg: JSONObject): Boolean =
    cottenOf(cfg).optString("transportMode", "preset").trim().lowercase() in setOf("dot", "doh", "doh3", "doq")

private val compressionChoices = choices(
    "" to UiText.get(R.string.ui_po_umolchaniyu), "0" to UiText.get(R.string.ui_net_d0cd22), "1" to "ZSTD", "2" to "LZ4", "3" to "ZLIB",
)

private fun engineTuningFields(includeMtuWeighted: Boolean): List<NativeField> {
    val strategies = mutableListOf("" to UiText.get(R.string.ui_po_umolchaniyu), "1" to UiText.get(R.string.ui_sluchayno), "2" to UiText.get(R.string.ui_po_krugu), "3" to UiText.get(R.string.ui_menshe_poter), "4" to UiText.get(R.string.ui_menshe_zaderzhka))
    if (includeMtuWeighted) strategies += "5" to UiText.get(R.string.ui_mtu_vzveshennyy)
    return listOf(
        choice("options.RESOLVER_BALANCING_STRATEGY", UiText.get(R.string.ui_vybor_rezolverov), UiText.get(R.string.ui_tyuning), strategies.toList(), ""),
        number("options.UPLOAD_PACKET_DUPLICATION_COUNT", UiText.get(R.string.ui_dublirovanie_otpravki_1_30), UiText.get(R.string.ui_tyuning), min = 1, max = 30),
        number("options.DOWNLOAD_PACKET_DUPLICATION_COUNT", UiText.get(R.string.ui_dublirovanie_priema_1_30), UiText.get(R.string.ui_tyuning), min = 1, max = 30),
        number("options.UPLOAD_SETUP_PACKET_DUPLICATION_COUNT", UiText.get(R.string.ui_dublirovanie_ustanovki_otpravki), UiText.get(R.string.ui_tyuning), min = 1, max = 30),
        number("options.DOWNLOAD_SETUP_PACKET_DUPLICATION_COUNT", UiText.get(R.string.ui_dublirovanie_ustanovki_priema), UiText.get(R.string.ui_tyuning), min = 1, max = 30),
        choice("options.UPLOAD_COMPRESSION_TYPE", UiText.get(R.string.ui_szhatie_otpravki), UiText.get(R.string.ui_tyuning), compressionChoices, ""),
        choice("options.DOWNLOAD_COMPRESSION_TYPE", UiText.get(R.string.ui_szhatie_priema), UiText.get(R.string.ui_tyuning), compressionChoices, ""),
        choice("options.BASE_ENCODE_DATA", UiText.get(R.string.ui_base_kodirovanie_dannyh), UiText.get(R.string.ui_tyuning), choices("" to UiText.get(R.string.ui_po_umolchaniyu), "true" to UiText.get(R.string.ui_vklyucheno_6b961a), "false" to UiText.get(R.string.ui_vyklyucheno_0c527b)), ""),
        number("options.MIN_UPLOAD_MTU", UiText.get(R.string.ui_mtu_otpravki_minimum), UiText.get(R.string.ui_tyuning), min = 0, max = 65535),
        number("options.MAX_UPLOAD_MTU", UiText.get(R.string.ui_mtu_otpravki_maksimum), UiText.get(R.string.ui_tyuning), min = 0, max = 65535),
        number("options.MIN_DOWNLOAD_MTU", UiText.get(R.string.ui_mtu_priema_minimum), UiText.get(R.string.ui_tyuning), min = 0, max = 65535),
        number("options.MAX_DOWNLOAD_MTU", UiText.get(R.string.ui_mtu_priema_maksimum), UiText.get(R.string.ui_tyuning), min = 0, max = 65535),
        jsonField("options", UiText.get(R.string.ui_drugie_parametry_dvizhka_json), UiText.get(R.string.ui_dopolnitelno)),
    )
}

private val cottendnsBaseFields = listOf(
    text("name", UiText.get(R.string.ui_nazvanie_profilya)),
    text("domain", UiText.get(R.string.ui_domen_dns), UiText.get(R.string.ui_protokol)),
    secret("mkey", UiText.get(R.string.ui_klyuch_shifrovaniya), UiText.get(R.string.ui_protokol)),
    choice("encryption", UiText.get(R.string.ui_shifrovanie), UiText.get(R.string.ui_protokol), encryptionOptions, "1"),
    choice(
        "cotten.configPreset", UiText.get(R.string.ui_preset_cottendns), "CottenDNS",
        options = choices(
            "default" to UiText.get(R.string.ui_obychnyy),
            "speed" to UiText.get(R.string.ui_skorost),
            "survival" to UiText.get(R.string.ui_vyzhivanie),
            "tcp-survival" to UiText.get(R.string.ui_tcp_vyzhivanie),
            "master-storm" to UiText.get(R.string.ui_master_storm_sovmestimost),
        ),
        default = "default",
    ),
    choice(
        "cotten.tunnelMode", UiText.get(R.string.ui_rezhim_soedineniya), "CottenDNS",
        options = choices("legacy" to UiText.get(R.string.ui_klassicheskiy), "cottenmax" to "CottenMax"),
        default = "legacy",
    ),
    choice(
        "cotten.transportMode", UiText.get(R.string.ui_transport_rezolverov), "CottenDNS",
        options = choices(
            "preset" to UiText.get(R.string.ui_iz_preseta), "auto" to UiText.get(R.string.ui_avto_udp_zatem_tcp), "udp" to "UDP/53",
            "tcp" to "TCP/53", "dot" to "DoT", "doh" to "DoH", "doh3" to "DoH3", "doq" to "DoQ",
        ),
        default = "preset",
    ),
    choice(
        "cotten.deliveryMode", UiText.get(R.string.ui_tipy_dns_zapisey), "CottenDNS",
        options = choices(
            "preset" to UiText.get(R.string.ui_iz_preseta), "txt" to "TXT", "txt-cname" to "TXT + CNAME",
            "txt-https" to "TXT + HTTPS", "txt-aaaa" to "TXT + AAAA", "all" to UiText.get(R.string.ui_vse),
        ),
        default = "preset",
    ),
    choice(
        "cotten.qnameMode", UiText.get(R.string.ui_forma_imeni_zaprosa), "CottenDNS",
        options = choices("preset" to UiText.get(R.string.ui_iz_preseta), "off" to UiText.get(R.string.ui_klassicheskaya_63), "moderate" to UiText.get(R.string.ui_srednyaya_42), "aggressive" to UiText.get(R.string.ui_korotkaya_32)),
        default = "preset",
    ),
    choice(
        "cotten.ipMode", UiText.get(R.string.ui_semeystvo_adresov_rezolverov), "CottenDNS",
        options = choices("preset" to UiText.get(R.string.ui_avto), "auto" to UiText.get(R.string.ui_ipv4_s_rezervom_ipv6), "dual" to "IPv4 + IPv6", "ipv4" to UiText.get(R.string.ui_tolko_ipv4), "ipv6" to UiText.get(R.string.ui_tolko_ipv6)),
        default = "preset",
    ),
    choice(
        "cotten.queryRateLimit", UiText.get(R.string.ui_limit_dns_zaprosov_zaprosov_s), "CottenDNS",
        options = choices("off" to UiText.get(R.string.ui_vyklyuchen), "2" to "2", "3" to "3", "5" to "5", "8" to "8", "10" to "10"),
        default = "off",
    ),
    choice(
        "cotten.queryRateScope", UiText.get(R.string.ui_oblast_limita_zaprosov), "CottenDNS",
        options = choices("total" to UiText.get(R.string.ui_vse_zaprosy), "resolver" to UiText.get(R.string.ui_na_rezolver), "domain" to UiText.get(R.string.ui_na_domen)),
        default = "total",
    ),
    choice(
        "cotten.timingMask", UiText.get(R.string.ui_nastroyka_taymingov), "CottenDNS",
        options = choices("off" to UiText.get(R.string.ui_vyklyuchena), "light" to UiText.get(R.string.ui_legkaya), "strong" to UiText.get(R.string.ui_silnaya)),
        default = "off",
    ),
    number("cotten.backgroundScanParallelism", UiText.get(R.string.ui_fonovyy_skan_rezolverov), "CottenDNS", min = 1, max = 100, default = "1"),
    text("cotten.resolverTlsServerName", UiText.get(R.string.ui_tls_imya_rezolvera_sni), "CottenDNS", visible = ::encryptedResolverVisible),
    text("cotten.resolverTlsPin", "TLS pin (base64 SHA-256)", "CottenDNS", visible = ::encryptedResolverVisible),
    text("cotten.resolverDoTPort", UiText.get(R.string.ui_port_dot_doq), "CottenDNS", default = "853", visible = ::encryptedResolverVisible),
    text("cotten.resolverDoHPort", UiText.get(R.string.ui_port_doh), "CottenDNS", default = "443", visible = ::encryptedResolverVisible),
    text("cotten.resolverDoHPath", UiText.get(R.string.ui_put_doh), "CottenDNS", default = "/dns-query", visible = ::encryptedResolverVisible),
)

private val cottenMaxFields = listOf(
    choice(
        "cotten.cottenMaxOptions.trafficProfile", UiText.get(R.string.ui_profil_trafika), "CottenMax",
        options = choices("full" to UiText.get(R.string.ui_full_polnyy), "low" to UiText.get(R.string.ui_low_ekonomnyy)),
        default = "full", visible = ::cottenMaxVisible,
    ),
    number("cotten.cottenMaxOptions.lowReductionPercent", UiText.get(R.string.ui_snizhenie_trafika_low), "CottenMax", min = 10, max = 90, default = "35", visible = ::cottenMaxVisible),
    text("cotten.cottenMaxOptions.standbyDomains", UiText.get(R.string.ui_rezervnye_domeny_cherez_zapyatuyu), "CottenMax", visible = ::cottenMaxVisible),
    number("cotten.cottenMaxOptions.failoverAfterMs", UiText.get(R.string.ui_pereklyuchenie_domena_ms), "CottenMax", min = 100, max = 60000, default = "3000", visible = ::cottenMaxVisible),
    number("cotten.cottenMaxOptions.safeQName", UiText.get(R.string.ui_bezopasnaya_dlina_qname), "CottenMax", min = 64, max = 253, default = "101", visible = ::cottenMaxVisible),
    number("cotten.cottenMaxOptions.maxQName", UiText.get(R.string.ui_maksimalnaya_dlina_qname), "CottenMax", min = 64, max = 253, default = "253", visible = ::cottenMaxVisible),
    number("cotten.cottenMaxOptions.maxAnswer", UiText.get(R.string.ui_maksimalnyy_otvet_dns_bayt), "CottenMax", min = 512, max = 1232, default = "1232", visible = ::cottenMaxVisible),
    number("cotten.cottenMaxOptions.maxPathWindow", UiText.get(R.string.ui_okno_na_put_rezolvera), "CottenMax", min = 1, max = 1024, default = "256", visible = ::cottenMaxVisible),
    number("cotten.cottenMaxOptions.maxInflight", UiText.get(R.string.ui_zaprosov_v_polete), "CottenMax", min = 1, max = 4096, default = "256", visible = ::cottenMaxVisible),
    boolField("cotten.cottenMaxOptions.fecDownloadEnabled", UiText.get(R.string.ui_fec_na_priem), "CottenMax", default = false, visible = ::cottenMaxVisible),
    number("cotten.cottenMaxOptions.fecDataShards", "FEC: data shards", "CottenMax", min = 2, max = 16, default = "4", visible = ::cottenMaxVisible),
    number("cotten.cottenMaxOptions.fecParityShards", "FEC: parity shards", "CottenMax", min = 1, max = 4, default = "1", visible = ::cottenMaxVisible),
    number("cotten.cottenMaxOptions.sessionIdleMs", UiText.get(R.string.ui_taym_aut_prostoya_sessii_ms), "CottenMax", min = 1000, max = 90000, default = "90000", visible = ::cottenMaxVisible),
    number("cotten.cottenMaxOptions.holdMs", UiText.get(R.string.ui_uderzhanie_oprosa_ms), "CottenMax", min = 0, max = 1500, default = "500", visible = ::cottenMaxVisible),
    boolField("cotten.cottenMaxOptions.discoveryEnabled", UiText.get(R.string.ui_avtopoisk_rezolverov), "CottenMax", default = false, visible = ::cottenMaxVisible),
    text("cotten.cottenMaxOptions.discoveryCountry", UiText.get(R.string.ui_strana_avtopoiska_ir_ili_pusto), "CottenMax", placeholder = "IR", visible = ::cottenMaxVisible),
    number("cotten.cottenMaxOptions.discoverySampleRanges", UiText.get(R.string.ui_primerov_diapazonov), "CottenMax", min = 0, max = 4096, default = "0", visible = ::cottenMaxVisible),
    boolField("cotten.cottenMaxOptions.discoveryCacheEnabled", UiText.get(R.string.ui_kesh_avtopoiska), "CottenMax", default = false, visible = ::cottenMaxVisible),
    text("cotten.cottenMaxOptions.discoveryNetworkId", UiText.get(R.string.ui_id_seti_dlya_kesha), "CottenMax", visible = ::cottenMaxVisible),
    text("cotten.cottenMaxOptions.discoveryCandidates", UiText.get(R.string.ui_kandidaty_avtopoiska_cherez_zapyatuyu), "CottenMax", visible = ::cottenMaxVisible),
    number("cotten.cottenMaxOptions.discoveryWant", UiText.get(R.string.ui_tsel_avtopoiska_rezolverov), "CottenMax", min = 1, max = 4096, default = "16", visible = ::cottenMaxVisible),
    number("cotten.cottenMaxOptions.discoveryConcurrency", UiText.get(R.string.ui_parallelnost_avtopoiska), "CottenMax", min = 1, max = 64, default = "16", visible = ::cottenMaxVisible),
    number("cotten.cottenMaxOptions.discoveryPaceMs", UiText.get(R.string.ui_pauza_avtopoiska_ms), "CottenMax", min = 1, max = 60000, default = "20", visible = ::cottenMaxVisible),
    number("cotten.cottenMaxOptions.dnsPaddingBlockSize", UiText.get(R.string.ui_razmer_dns_paddinga), "CottenMax", min = 0, max = 4096, default = "0", visible = ::cottenMaxVisible),
    boolField("cotten.cottenMaxOptions.labelCountJitter", UiText.get(R.string.ui_sluchaynoe_chislo_metok), "CottenMax", default = false, visible = ::cottenMaxVisible),
    boolField("cotten.cottenMaxOptions.qnameLossGuard", UiText.get(R.string.ui_zaschita_qname_ot_poter), "CottenMax", default = false, visible = ::cottenMaxVisible),
    boolField("cotten.cottenMaxOptions.doh3FallbackToDoh", UiText.get(R.string.ui_doh3_s_otkatom_na_doh), "CottenMax", default = false, visible = ::cottenMaxVisible),
)

internal val cottendnsFields = cottendnsBaseFields + cottenMaxFields + engineTuningFields(includeMtuWeighted = true)

internal val stormDnsFields = listOf(
    text("name", UiText.get(R.string.ui_nazvanie_profilya)),
    text("domain", UiText.get(R.string.ui_domen_dns), UiText.get(R.string.ui_protokol)),
    secret("mkey", UiText.get(R.string.ui_klyuch_shifrovaniya), UiText.get(R.string.ui_protokol)),
    choice("encryption", UiText.get(R.string.ui_shifrovanie), UiText.get(R.string.ui_protokol), encryptionOptions, "1"),
) + engineTuningFields(includeMtuWeighted = false) + listOf(
    multiline("resolvers", UiText.get(R.string.ui_dns_rezolvery), "DNS", hint = UiText.get(R.string.ui_po_odnomu_v_stroke_pusto_sistemnye), array = true),
)

internal fun dnsFieldsFor(protocol: String): List<NativeField> {
    val base = mutableListOf<NativeField>()
    base += text("name", UiText.get(R.string.ui_nazvanie_profilya))
    base += text("domain", UiText.get(R.string.ui_domen_dns), UiText.get(R.string.ui_protokol))
    if (protocol == "dnstt" || protocol == "vaydns") {
        base += text("pubkey", UiText.get(R.string.ui_publichnyy_klyuch_servera), UiText.get(R.string.ui_protokol), placeholder = UiText.get(R.string.ui_64_hex_simvola))
    }
    if (protocol == "slipstream") {
        base += multiline("cert", UiText.get(R.string.ui_sertifikat_servera_pem), UiText.get(R.string.ui_protokol))
        base += boolField("authoritative", UiText.get(R.string.ui_rezolver_avtoritetnyy_server), UiText.get(R.string.ui_protokol))
        base += choice(
            "congestion_control", UiText.get(R.string.ui_upravlenie_peregruzkoy), UiText.get(R.string.ui_protokol),
            options = choices("bbr" to "BBR", "dcubic" to "DCUBIC"), default = "bbr",
        )
        base += number("keep_alive_interval", UiText.get(R.string.ui_keepalive_quic_ms), UiText.get(R.string.ui_protokol), min = 0)
    }
    if (protocol == "vaydns") {
        base += choice("record_type", UiText.get(R.string.ui_tip_dns_zapisi), UiText.get(R.string.ui_protokol), recordTypes, "txt")
        base += boolField("dnstt_compat", UiText.get(R.string.ui_sovmestimost_s_dnstt), UiText.get(R.string.ui_protokol))
        base += number("clientid_size", UiText.get(R.string.ui_razmer_clientid_bayt), UiText.get(R.string.ui_protokol), default = "2", min = 0)
        base += text("idle_timeout", UiText.get(R.string.ui_taym_aut_prostoya), UiText.get(R.string.ui_protokol))
        base += text("keepalive", UiText.get(R.string.ui_interval_keepalive), UiText.get(R.string.ui_protokol))
    }
    if (protocol == "soar") {
        base += text("pubkey", UiText.get(R.string.ui_publichnyy_klyuch_servera), UiText.get(R.string.ui_protokol), placeholder = "base64 Ed25519")
        base += choice(
            "soar.transport", UiText.get(R.string.ui_transport_dns_rezolvera), "Soar",
            options = choices(
                "auto" to UiText.get(R.string.ui_avto_udp_s_perehodom_na_tcp),
                "on" to UiText.get(R.string.ui_udp_i_tcp_vmeste),
                "only" to UiText.get(R.string.ui_tolko_tcp),
                "off" to UiText.get(R.string.ui_tolko_udp),
            ),
            default = "auto",
        )
        base += boolField("soar.discovery", UiText.get(R.string.ui_iskat_rabochie_rezolvery), "Soar", default = true)
        base += text("soar.country", UiText.get(R.string.ui_strana_seti_ir_ili_pusto), "Soar", placeholder = "IR", default = "IR")
        base += number("soar.discoveryWant", UiText.get(R.string.ui_tselevyh_zhivyh_rezolverov), "Soar", default = "2", min = 1, max = 32)
        base += number("soar.discoveryConcurrency", UiText.get(R.string.ui_parallelnost_poiska), "Soar", default = "2", min = 1, max = 16)
        base += number("soar.discoveryPaceMs", UiText.get(R.string.ui_pauza_mezhdu_popytkami_ms), "Soar", default = "1000", min = 100, max = 5000)
        base += number("soar.maxInflight", UiText.get(R.string.ui_zaprosov_v_polete_vsego), "Soar", default = "128", min = 8, max = 1024)
        base += number("soar.maxPathWindow", UiText.get(R.string.ui_okno_na_put_rezolvera), "Soar", default = "32", min = 2, max = 128)
        base += number("soar.maxAnswer", UiText.get(R.string.ui_maksimalnyy_otvet_dns_bayt), "Soar", default = "1232", min = 512, max = 1232)
        base += number("soar.maxQName", UiText.get(R.string.ui_maksimalnaya_dlina_imeni_zaprosa), "Soar", default = "253", min = 101, max = 253)
        base += number("soar.safeQName", UiText.get(R.string.ui_nachalnaya_bezopasnaya_dlina_imeni), "Soar", default = "101", min = 101, max = 253)
        base += number("soar.holdMs", UiText.get(R.string.ui_uderzhanie_oprosa_ms), "Soar", default = "500", min = 100, max = 1500)
        base += number("soar.maxStreams", UiText.get(R.string.ui_maksimum_tcp_potokov), "Soar", default = "128", min = 8, max = 256)
        base += number("soar.streamWindowKiB", UiText.get(R.string.ui_okno_priema_potoka_kib), "Soar", default = "256", min = 64, max = 1024)
        base += number("soar.sendBufferKiB", UiText.get(R.string.ui_bufer_otpravki_potoka_kib), "Soar", default = "64", min = 32, max = 1024)
        base += number("soar.sessionIdleSeconds", UiText.get(R.string.ui_taym_aut_prostoya_sessii_s), "Soar", default = "90", min = 15, max = 110)
        base += number("soar.dialTimeoutSeconds", UiText.get(R.string.ui_taym_aut_podklyucheniya_s), "Soar", default = "90", min = 5, max = 120)
    }
    base += multiline("resolvers", UiText.get(R.string.ui_dns_rezolvery), "DNS", hint = UiText.get(R.string.ui_po_odnomu_v_stroke_pusto_sistemnye), array = true)
    if (protocol !in setOf("masterdns", "cottendns", "soar")) {
        base += dnsBackendFields { protocol }
    }
    return base
}
