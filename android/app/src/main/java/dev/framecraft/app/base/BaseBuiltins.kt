package dev.framecraft.app.base
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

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
            name = UiText.get(R.string.ui_sbalansirovannaya),
            description = UiText.get(R.string.ui_kaskad_youtube_profil_chistyy_multirec_razdeleni),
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
            name = UiText.get(R.string.ui_mobilnaya),
            description = UiText.get(R.string.ui_mobilnyy_kaskad_youtube_profil_razdelenie_hosta),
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
            name = UiText.get(R.string.ui_domashnyaya),
            description = UiText.get(R.string.ui_domashniy_kaskad_youtube_profil_multirec_okno_16),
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
            name = UiText.get(R.string.ui_usilennaya),
            description = UiText.get(R.string.ui_zhestkie_usloviya_profil_youtube_okno_16_kb_diso),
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
            description = UiText.get(R.string.ui_tolko_videodomeny_chistyy_multirec_disorder_i_kl),
            tags = listOf("preset", "tls", "youtube"),
            protocol = "any",
            sni = "www.youtube.com",
            weight = 200,
            args = BaseStrategies.splitArgs("$TUNING_WIFI $SERVICE_GROUPS$YOUTUBE_TLS"),
        ),
        BaseStrategy(
            id = "preset-pqtls",
            name = "PQ-TLS",
            description = UiText.get(R.string.ui_bolshoy_post_kvantovyy_clienthello_youtube_profi),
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
            description = UiText.get(R.string.ui_otklyuchenie_quic_s_imitatsiey_udp_pravila_youtu),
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
            name = UiText.get(R.string.ui_krugovaya),
            description = UiText.get(R.string.ui_rotatsiya_grupp_s_keshem_hostov_youtube_profilem),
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
