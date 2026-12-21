package dev.framecraft.app.base

object BaseBuiltins {
    private const val TUNING_WIFI = "-T2:16384 -W2:2:16384"
    private const val TUNING_MOBILE = "-T2.3:16384 -W2.3:2:16384"
    private const val SERVICE_GROUPS =
        "-Kq --drop-quic -An " +
            "-Kd --udp-ttl 0 -a6 -An " +
            "-Kh -V80 -Mh,d,r,e --methodeol -s1+h -An " +
            "-Ku -V443 --rst -An "

    fun presets(): List<BaseStrategy> = listOf(
        BaseStrategy(
            id = "preset-balanced",
            name = "Сбалансированная",
            description = "Готовый профиль: чистый TLS-сплит, подмена имени, MSS и запасной клон",
            tags = listOf("preset", "tls", "youtube", "universal", "wifi"),
            protocol = "any",
            sni = "www.youtube.com",
            weight = 230,
            args = BaseStrategies.splitArgs(
                "$TUNING_WIFI $SERVICE_GROUPS" +
                    "-Kt -V443 -r1+s -r1+sm -s0+sm -s0+se --wssize 1024:2097152 --no-drop-sack --autottl 2:3-5 -At,r,s " +
                    "-Kt -V443 -r1+s -r1+sm -s0+sm -s0+se -d1 -s0+se --disorder-ttl 2 --no-drop-sack --autottl 2:3-5 -At,r,s " +
                    "-Kt -V443 -r1+s -r1+sm --mss 216 --wssize 1024:2097152 --no-drop-sack --autottl 2:3-5 -At,r,s " +
                    "-Kt -V443 -r1+s -r1+sm -s0+sm -s0+se -f-1 --autottl 2:3-5 -n www.google.com -Q orig,rand,rndsni",
            ),
        ),
        BaseStrategy(
            id = "preset-mobile",
            name = "Мобильная",
            description = "Готовый профиль для мобильной сети: мягкий disorder, MSS и клон ClientHello",
            tags = listOf("preset", "tls", "youtube", "universal", "mobile"),
            protocol = "any",
            sni = "www.youtube.com",
            weight = 220,
            args = BaseStrategies.splitArgs(
                "$TUNING_MOBILE $SERVICE_GROUPS" +
                    "-Kt -V443 -r1+s -r1+sm -s0+sm -s0+se --no-drop-sack -At,r,s " +
                    "-Kt -V443 -r1+s -r1+sm -s0+se -d1 -s0+sm -s3+s --disorder-ttl 2 --no-drop-sack -At,r,s " +
                    "-Kt -V443 -r1+s -r1+sm --mss 216 --wssize 1024:2097152 --no-drop-sack -At,r,s " +
                    "-Kt -V443 -r1+s -r1+sm -s0+sm -s0+se -f-1 --autottl 2:3-5 -n www.google.com -Q orig,rand,rndsni",
            ),
        ),
        BaseStrategy(
            id = "preset-home",
            name = "Домашняя",
            description = "Готовый профиль для Wi-Fi: MultiRec, подмена имени и защита от ограничения 16 КБ",
            tags = listOf("preset", "tls", "youtube", "universal", "wifi"),
            protocol = "any",
            sni = "www.youtube.com",
            weight = 210,
            args = BaseStrategies.splitArgs(
                "$TUNING_WIFI $SERVICE_GROUPS" +
                    "-Kt -V443 -r1+s -r1+sm -s0+s -s0+sm -s0+se --no-drop-sack -At,r,s " +
                    "-Kt -V443 -r1+s --hostfakesplit midsld,disorder -n mail.ru -At,r,s " +
                    "-Kt -V443 -r1+s -r1+sm --mss 216 --wssize 1024:2097152 -Y -At,r,s " +
                    "-Kt -V443 -f-1 -r1+s --autottl 2:2-4 -n www.google.com -Q orig,rand,rndsni",
            ),
        ),
        BaseStrategy(
            id = "preset-hardened",
            name = "Усиленная",
            description = "Готовый профиль для жёстких ограничений: клон ClientHello, AutoTTL и срочный байт",
            tags = listOf("preset", "tls", "youtube", "universal"),
            protocol = "any",
            sni = "www.youtube.com",
            weight = 200,
            args = BaseStrategies.splitArgs(
                "$TUNING_MOBILE $SERVICE_GROUPS" +
                    "-Kt -V443 -r1+s -r1+sm -s0+sm --mss 216 --wssize 1024:2097152 --no-drop-sack --autottl 2:3-5 -At,r,s " +
                    "-Kt -V443 -r1+s -r1+sm -s0+sm -s0+se -d1 -s0+se --disorder-ttl 2 --no-drop-sack --autottl 2:3-5 -At,r,s " +
                    "-Kt -V443 -f-1 -r1+s --autottl 3:2-5 -n www.google.com -Q orig,rand,rndsni -At,r,s " +
                    "-Kt -V443 -q1 -t1 -r1+s --autottl 2:2-4",
            ),
        ),
    )
}
