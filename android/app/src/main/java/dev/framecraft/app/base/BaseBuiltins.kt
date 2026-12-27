package dev.framecraft.app.base

object BaseBuiltins {
    internal const val TUNING_WIFI = "-T2:16384 -W2:2:16384"
    internal const val TUNING_MOBILE = "-T2.3:16384 -W2.3:2:16384"
    internal const val SERVICE_GROUPS =
        "-Kq --drop-quic -An " +
            "-Kd --udp-ttl 0 -a6 -An " +
            "-Kh -V80 -Mh,d,r,e --methodeol -s1+h -An " +
            "-Ku -V443 --rst -An "
    const val YOUTUBE_HOSTS =
        "-H googlevideo.com,youtube.com,youtubei.googleapis.com,ytimg.com,ggpht.com,youtu.be"
    private const val YOUTUBE_DISORDER = "-Kt -V443 -r1+sm -d1 -s0+sm -s3+s --disorder-ttl 1 --no-drop-sack"
    private const val YOUTUBE_CHAMELEON = "-Kt -V443 -f-1 -r1+s --wssize 1024:2097152 --no-drop-sack -At,r,s -n www.google.com -Q orig,rand,rndsni"
    private const val CLEAN_MULTIREC = "-Kt -V443 -r1+s -r1+sm -s0+s -s0+sm -s0+se -At,r,s"
    private const val HOST_FAKE_SPLIT = "-Kt -V443 -r1+s -r1+sm -d1 -s0+sm -s3+s --disorder-ttl 2 --no-drop-sack -At,r,s"
    private const val CLEAN_MULTIREC_WINDOW = "-Kt -V443 -r1+s -r1+sm -s0+s -s0+sm -s0+se --wssize 1024:2097152 --no-drop-sack -At,r,s"
    private const val CHAMELEON = "-Kt -V443 -f-1 -r1+s --autottl 2:3-5 -n www.google.com -Q orig,rand,rndsni -At,r,s"
    private const val PQ_LATE_SNI = "-Kt -V443 -r1+s -r1+sm -d1 -s0+sm -s3+s --disorder-ttl 1 --no-drop-sack -At,r,s"
    private const val CHAMELEON_WINDOW = "-Kt -V443 -f-1 -r1+s --wssize 1024:2097152 --no-drop-sack -At,r,s -n www.google.com -Q orig,rand,rndsni -At,r,s"

    val YOUTUBE_TLS: String =
        "$YOUTUBE_HOSTS $CLEAN_MULTIREC " +
            "$YOUTUBE_HOSTS $YOUTUBE_DISORDER -At,r,s " +
            "$YOUTUBE_HOSTS $YOUTUBE_CHAMELEON"

    fun youtubeHead(isMobile: Boolean): String =
        "${if (isMobile) TUNING_MOBILE else TUNING_WIFI} $SERVICE_GROUPS$YOUTUBE_TLS"

    fun withYoutubeCoverage(args: List<String>): List<String> {
        val command = args.joinToString(" ")
        if (Regex("(^|\\s)-H\\s+\\S*youtube\\.com").containsMatchIn(command)) return args
        if (command.isBlank()) return args
        val mobile = command.contains("-T2.3")
        return BaseStrategies.splitArgs(youtubeHead(mobile) + " -An " + command)
    }

    fun presets(): List<BaseStrategy> = listOf(
        BaseStrategy(
            id = "preset-balanced",
            name = "Сбалансированная",
            description = "Каскад: YouTube-профиль, чистый MultiRec, разделение имени хоста, окно 16 КБ и клон ClientHello",
            tags = listOf("preset", "tls", "youtube", "universal", "wifi"),
            protocol = "any",
            sni = "www.youtube.com",
            weight = 240,
            args = BaseStrategies.splitArgs(
                "$TUNING_WIFI $SERVICE_GROUPS$YOUTUBE_TLS -An $CLEAN_MULTIREC $HOST_FAKE_SPLIT $CLEAN_MULTIREC_WINDOW $CHAMELEON",
            ),
        ),
        BaseStrategy(
            id = "preset-mobile",
            name = "Мобильная",
            description = "Мобильный каскад: YouTube-профиль, разделение хоста, disorder с TTL 1, клон и срочный байт",
            tags = listOf("preset", "tls", "youtube", "universal", "mobile"),
            protocol = "any",
            sni = "www.youtube.com",
            weight = 230,
            args = BaseStrategies.splitArgs(
                "$TUNING_MOBILE $SERVICE_GROUPS$YOUTUBE_TLS -An " +
                    "-Kt -V443 -r1+s -r1+sm -d1 -s0+s -s0+sm -s0+se --disorder-ttl 1 --no-drop-sack -At,r,s " +
                    "$PQ_LATE_SNI " +
                    "$CHAMELEON " +
                    "-Kt -V443 -q1 -t1 -r1+s -At,r,s",
            ),
        ),
        BaseStrategy(
            id = "preset-home",
            name = "Домашняя",
            description = "Домашний каскад: YouTube-профиль, MultiRec, окно 16 КБ, разделение хоста mail.ru и анти-16 КБ",
            tags = listOf("preset", "tls", "youtube", "universal", "wifi"),
            protocol = "any",
            sni = "www.youtube.com",
            weight = 220,
            args = BaseStrategies.splitArgs(
                "$TUNING_WIFI $SERVICE_GROUPS$YOUTUBE_TLS -An " +
                    "$CLEAN_MULTIREC " +
                    "-Kt -V443 -r1+s --hostfakesplit midsld,disorder -n mail.ru -At,r,s " +
                    "-Kt -V443 -r1+s -r1+sm -s0+s -s0+sm -s0+se --wssize 1024:2097152 -Y -At,r,s " +
                    "$CHAMELEON",
            ),
        ),
        BaseStrategy(
            id = "preset-hardened",
            name = "Усиленная",
            description = "Жёсткие ограничения: YouTube-профиль, окно 16 КБ, disorder TTL 1-2, клон ClientHello и срочный байт",
            tags = listOf("preset", "tls", "youtube", "universal"),
            protocol = "any",
            sni = "www.youtube.com",
            weight = 210,
            args = BaseStrategies.splitArgs(
                "$TUNING_MOBILE $SERVICE_GROUPS$YOUTUBE_TLS -An " +
                    "-Kt -V443 -r1+s -r1+sm -d1 -s0+sm --wssize 1024:2097152 --no-drop-sack --autottl 2:3-5 -At,r,s " +
                    "$CLEAN_MULTIREC_WINDOW " +
                    "$CHAMELEON_WINDOW " +
                    "-Kt -V443 -q1 -t1 -r1+s --autottl 2:2-4",
            ),
        ),
        BaseStrategy(
            id = "preset-youtube",
            name = "YouTube",
            description = "Только видеодомены: чистый MultiRec, disorder и клон с окном 16 КБ",
            tags = listOf("preset", "tls", "youtube"),
            protocol = "any",
            sni = "www.youtube.com",
            weight = 200,
            args = BaseStrategies.splitArgs("$TUNING_WIFI $SERVICE_GROUPS$YOUTUBE_TLS"),
        ),
        BaseStrategy(
            id = "preset-pqtls",
            name = "PQ-TLS",
            description = "Большой пост-квантовый ClientHello: YouTube-профиль, поздний SNI, disorder TTL 1 и клон",
            tags = listOf("preset", "tls", "youtube", "universal"),
            protocol = "any",
            sni = "www.youtube.com",
            weight = 190,
            args = BaseStrategies.splitArgs(
                "$TUNING_MOBILE $SERVICE_GROUPS$YOUTUBE_TLS -An " +
                    "-Kt -V443 -r1+sm -d1 -s0+sm -s3+s --disorder-ttl 1 --no-drop-sack -At,r,s " +
                    "-Kt -V443 -f-1 -r1+s --autottl 2:3-4 -n www.google.com -Q orig,rand,rndsni -At,r,s",
            ),
        ),
        BaseStrategy(
            id = "preset-quic",
            name = "QUIC + TLS",
            description = "Отключение QUIC с имитацией, UDP-правила, YouTube-профиль и чистый TLS-резерв",
            tags = listOf("preset", "quic", "udp", "universal"),
            protocol = "any",
            sni = "www.youtube.com",
            weight = 180,
            args = BaseStrategies.splitArgs(
                "$TUNING_WIFI " +
                    "-Kq --drop-quic --quic-upgrade --quic-rand -An " +
                    "-Kd --udp-ttl 0 -a6 -An " +
                    "-Kh -V80 -Mh,d,r,e --methodeol -s1+h -An " +
                    "-Ku -V443 --rst -An " +
                    "$YOUTUBE_TLS -An " +
                    "$CLEAN_MULTIREC " +
                    "-Kt -V443 -f-1 -r1+s --autottl 2:3-5 -n www.google.com -Q orig,rand,rndsni",
            ),
        ),
        BaseStrategy(
            id = "preset-circular",
            name = "Круговая",
            description = "Ротация групп с кэшем хостов, YouTube-профилем и предпочтением удачной группы",
            tags = listOf("preset", "tls", "youtube", "universal"),
            protocol = "any",
            sni = "www.youtube.com",
            weight = 170,
            args = BaseStrategies.splitArgs(
                "$TUNING_WIFI --circular --host-cache $SERVICE_GROUPS$YOUTUBE_TLS -An " +
                    "$CLEAN_MULTIREC " +
                    "$HOST_FAKE_SPLIT " +
                    "$CHAMELEON_WINDOW " +
                    "-Kt -V443 -q1 -t1 -r1+s --autottl 2:2-4",
            ),
        ),
    )
}
