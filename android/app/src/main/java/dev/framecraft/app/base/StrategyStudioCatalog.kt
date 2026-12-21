package dev.framecraft.app.base

data class StrategyChip(val label: String, val value: String)
data class StrategyChipGroup(val title: String, val chips: List<StrategyChip>)
data class StrategyTemplate(val id: String, val name: String, val args: String, val description: String)

object StrategyStudioCatalog {
    val groups = listOf(
        StrategyChipGroup(
            "Split",
            listOf(
                StrategyChip("SNI split", "-s1+s"),
                StrategyChip("Host split", "-s1+h"),
                StrategyChip("SNI +1", "-s2+sm"),
                StrategyChip("SLD start", "-s0+sd"),
                StrategyChip("Header end", "-s0+he"),
                StrategyChip("TLS record", "-r1+s"),
                StrategyChip("TLS SLD", "-r1+sm"),
                StrategyChip("TLS pad", "--tls-pad 1400"),
            ),
        ),
        StrategyChipGroup(
            "Disorder",
            listOf(
                StrategyChip("Disorder 1", "-d1+s"),
                StrategyChip("Disorder 3", "-d3+s"),
                StrategyChip("Disorder SNI", "-d1"),
                StrategyChip("OOB", "-o1+s"),
                StrategyChip("DisOOB", "-q1+s"),
                StrategyChip("DisOOB SDL", "-q1+sm"),
                StrategyChip("Drop SACK", "-Y"),
            ),
        ),
        StrategyChipGroup(
            "Fake / Chameleon",
            listOf(
                StrategyChip("Fake split", "-f-1"),
                StrategyChip("Chameleon", "--chameleon"),
                StrategyChip("HostFakeSplit", "--hostfakesplit midsld,disorder"),
                StrategyChip("HostFakeSplit 3", "--hostfakesplit host,chunks=3"),
                StrategyChip("TTL 4", "-t4"),
                StrategyChip("TTL 8", "-t8"),
                StrategyChip("Orig CH", "-Q orig"),
                StrategyChip("Clone mods", "-Q orig,rand,rndsni"),
                StrategyChip("GREASE", "-Q orig,rand,dupsid,grease"),
                StrategyChip("AutoTTL 3-5", "--autottl 2:3-5"),
                StrategyChip("AutoTTL 3-12", "--autottl 3:3-12"),
            ),
        ),
        StrategyChipGroup(
            "HTTP / 16KB / QUIC",
            listOf(
                StrategyChip("HTTP hOsT", "-Mh"),
                StrategyChip("HTTP domain", "-Md"),
                StrategyChip("HTTP space", "-Mr"),
                StrategyChip("HTTP LF", "-Me"),
                StrategyChip("Method EOL", "--methodeol"),
                StrategyChip("Anti-16KB", "--wssize 1024:2097152 -Y"),
                StrategyChip("WSSIZE 1:6", "--wssize 1:6"),
                StrategyChip("Rcvbuf 512K", "--rcvbuf 512:262144"),
                StrategyChip("MSS 216", "--mss 216"),
                StrategyChip("Drop QUIC", "--drop-quic"),
                StrategyChip("QUIC upgrade", "--quic-upgrade"),
                StrategyChip("QUIC rand", "--quic-rand"),
                StrategyChip("UDP fake", "-a4"),
                StrategyChip("UDP TTL 0", "--udp-ttl 0"),
                StrategyChip("Circular", "--circular"),
                StrategyChip("Circular cfg", "--circular-cfg 3:90"),
                StrategyChip("Host cache", "--host-cache"),
            ),
        ),
        StrategyChipGroup(
            "Протокол / фильтры",
            listOf(
                StrategyChip("TLS proto", "--proto tls_client_hello"),
                StrategyChip("HTTP proto", "--proto http_req"),
                StrategyChip("QUIC proto", "--proto quic_initial"),
                StrategyChip("-Kt", "-Kt"),
                StrategyChip("-Kq", "-Kq"),
                StrategyChip("Hosts YT", "-H googlevideo.com,youtube.com"),
                StrategyChip("Port 443", "-V 443"),
                StrategyChip("Ports 80/443", "-V 80,443"),
                StrategyChip("Auto sort", "-L s"),
                StrategyChip("No TLS rec", "--no-tlsrec"),
                StrategyChip("Keep SACK", "--no-drop-sack"),
                StrategyChip("TLS minor 2", "--tls-minor 2"),
                StrategyChip("TLS mods", "--tls-mod orig,rand,dupsid,grease"),
                StrategyChip("Fake SNI", "--fake-sni www.google.com"),
                StrategyChip("Hosts long", "--hosts googlevideo.com,youtube.com"),
                StrategyChip("UDP fake 4", "--udp-fake 4"),
            ),
        ),
    )

    val templates = listOf(
        StrategyTemplate(
            "flowseal_multirec",
            "Flowseal MultiRec",
            "-r1+s -r1+sm -s0+s -s0+sm -s0+se",
            "Многозаписное разбиение TLS без задержек TTL.",
        ),
        StrategyTemplate(
            "rostelecom_hostfake_clean",
            "HostFakeSplit без OOB",
            "-r1+s -r1+sm -s0+s -s0+sm -s0+se -At,r --hostfakesplit midsld,disorder -n mail.ru",
            "Основной split и резервный HostFakeSplit с disorder.",
        ),
        StrategyTemplate(
            "pqtls_sni_disorder",
            "PQ-TLS SNI Disorder",
            "-r1+sm -d1 -s0+sm -s3+s -At,r -f-1 -r1+s --autottl 2:3-4 -n www.google.com",
            "Разбиение и низкий TTL для длинного PQ-TLS ClientHello.",
        ),
        StrategyTemplate(
            "tele2_chameleon_autottl",
            "Мобильный Chameleon",
            "-f-1 -r1+s --autottl 2:3-4 -n www.google.com -Q orig,rand,rndsni",
            "Клон ClientHello с безопасным AutoTTL и случайным поддоменом.",
        ),
        StrategyTemplate(
            "aggressive_16kb_sack",
            "Анти-16KB + Drop SACK",
            "-r1+s -r1+sm -s0+s -s0+sm -s0+se --wssize 1024:2097152 -Y",
            "Зажим окна 1024:2097152 и сброс SACK против shaping.",
        ),
        StrategyTemplate(
            "googlevideo_per_host",
            "YouTube / GGC (-H)",
            "-H googlevideo.com,youtube.com -r1+s -r1+sm -s0+s -s0+sm --wssize 1024:2097152 -Y -At,r -f-1 -r1+s --autottl 2:2-4 -n www.google.com",
            "Правила только для googlevideo.com и youtube.com.",
        ),
        StrategyTemplate(
            "mts_megafon_16kb_pq",
            "MSS + Anti-16KB",
            "-r1+s -r1+sm --mss 216 -d1 -s0+sm --wssize 1024:2097152 -At,r -f-1 -r1+s --autottl 2:2-4 -n www.google.com -At,s -q1 -t1 -r1+s",
            "Малый MSS, окно и резервные Chameleon/DisOOB.",
        ),
        StrategyTemplate(
            "mobile_disoob_rescue",
            "Мобильный DisOOB",
            "-q1 -t1 -r1+s -At,r -f-1 -r1+s --autottl 2:2-4 -n www.google.com",
            "Срочный байт с TTL=1 и резервный Chameleon.",
        ),
        StrategyTemplate(
            "http_tls_combo",
            "HTTP + TLS комбо",
            "-Mh,d,r,e --methodeol -r1+s -s0+sm -s0+se",
            "Обфускация HTTP-заголовков и разбиение TLS.",
        ),
        StrategyTemplate(
            "byedpi_circular_universal",
            "Универсальный Circular",
            "-r1+s -r1+sm -s0+s -s0+sm -s0+se --circular --host-cache -At,r -d1 -s0+sm -s3+s -At,s -f-1 -r1+s --autottl 2:3-4 -n www.google.com",
            "Круговая ротация групп с кэшем хостов.",
        ),
        StrategyTemplate(
            "split-disorder",
            "TLS split + disorder",
            "-s1+s -d3+s --autottl 3:3-12",
            "Базовый профиль для TLS/YouTube.",
        ),
        StrategyTemplate(
            "fake-google",
            "Fake TLS Google",
            "-f-1 -t8 -Q hostfake --autottl 3:3-12",
            "Fake ClientHello и управляемый TTL.",
        ),
        StrategyTemplate(
            "tls-records",
            "Multi-record split",
            "-r1+s -r200+s -s1+s --mss 1200",
            "Нарезка длинного PQ-TLS ClientHello.",
        ),
        StrategyTemplate(
            "quic-fallback",
            "QUIC-фолбэк",
            "--drop-quic --quic-upgrade -Q hostfake --autottl 3:3-12",
            "Принудительный переход YouTube на TCP/TLS.",
        ),
        StrategyTemplate(
            "disorder-sack",
            "Disorder + drop SACK",
            "-d1+s -d3+s -Y --disorder-ttl 2",
            "Защита disorder-потока от SACK-эффектов.",
        ),
        StrategyTemplate(
            "pq-tls",
            "PQ-TLS 1.8 КБ",
            "--tls-pad 1400 -r1+s -r300+s --mss 1200 --rcvbuf 16384:262144",
            "Длинный ClientHello и окно 16 КБ.",
        ),
        StrategyTemplate(
            "youtube-chain",
            "YouTube chain",
            "-s1+s -d3+s -f-1 -t6 --autottl 3:3-12 --rcvbuf 32768:262144",
            "Комбинированная цепочка для видео.",
        ),
        StrategyTemplate(
            "oob-fallback",
            "OOB fallback",
            "-o1+s -q3+s --autottl 4:4-15",
            "OOB/disorder запасной вариант.",
        ),
        StrategyTemplate(
            "discord-udp",
            "Discord UDP + QUIC",
            "--drop-quic -a2 --udp-ttl 0 --quic-rand",
            "Discord и QUIC/UDP трафик.",
        ),
        StrategyTemplate(
            "mobile-universal",
            "Mobile universal",
            "-s1+h -d3+s --autottl 4:4-15 --rcvbuf 32768:262144",
            "Мобильные сети и несколько транспортов.",
        ),
    )
}
