package dev.framecraft.app.base

object BaseMlTemplates {
    fun argsFor(
        template: String,
        f: BaseNetworkFeatures,
        sni: String,
        operator: StrategyOperatorProfile?,
    ): List<String> {
        val tuning = if (f.mobile) listOf("-T2:16384", "-W1.2:2:16384") else listOf("-T1.5:16384", "-W0.8:2:16384")
        val quic = if (f.udpAvailable && f.mobile) {
            listOf(
                "-Kq", "--udp-ttl", "0", "--quic-rand", "-l", "{blob:quic_google2}", "-a4",
                "--quic-upgrade", "--udp-pad", "32:1200:300", "-An",
                "-Ku", "-V443", "--rst", "-An",
            )
        } else {
            listOf("-Kq", "--drop-quic", "-An", "-Ku", "-V443", "--rst", "-An")
        }
        val discord = listOf("-Kd", "--udp-ttl", "0", "-l", "{blob:active_discord}", "-a6", "-An")
        val http = listOf("-Kh", "-V80", "-Mh,d,r,e", "--methodeol", "-s1+h", "-An")
        val tls = when (template) {
            "light" -> listOf(
                "-Kt", "-V443", "--wssize", "1024:2097152", "--no-drop-sack",
                "-r1+sm", "-d1", "-s0+sm", "-s3+s", "--autottl", "2:2-4", "-At,r,s",
                "-Kt", "-V443", "-f-1", "-r1+s", "-n", sni, "-Qorig,rand,rndsni",
            )
            "mobile" -> mobileTls(f, sni, operator)
            "aggressive" -> listOf(
                "-Kt", "-V443", "-n", sni, "-Qorig,rand,rndsni", "-l", "{blob:tls_google}",
                "--tls-pad", "1500", "--wssize", "1024:2097152", "-Y", "-f-1",
                "--autottl", "3:2-5", "-r1+sl", "-s0+sl", "-At,r,s,c", "-Ls",
                "-Kt", "-V443", "-r1+sl", "-d1", "-d0+sl", "--disorder-ttl", "2", "--no-drop-sack",
                "-At,r,s,c", "-Ls",
                "-Kt", "-V443", "-n", sni, "-Qorig,rand,rndsni", "-l", "{blob:tls_max}",
                "-f-1", "-t8", "-r1+sl", "-At,r,s,c", "-Ls",
                "-Kt", "-V443", "-o1", "-r-5+se",
            )
            else -> listOf(
                "-Kt", "-V443", "-r1+s", "-r1+sm", "-s0+s", "-s0+sm", "-s0+se",
                "--wssize", "1024:2097152", "-Y", "-At,r,s",
                "-Kt", "-V443", "-d1", "-s0+sm", "-s3+s", "--no-drop-sack", "-At,r,s",
                "-Kt", "-V443", "--hostfakesplit", "midsld,disorder", "-n", "mail.ru",
            )
        }
        return tuning + quic + discord + http + tls
    }

    private fun mobileTls(
        f: BaseNetworkFeatures,
        sni: String,
        operator: StrategyOperatorProfile?,
    ): List<String> = when {
        operator?.prefersFakePrimary == true -> listOf(
            "-Kt", "-V443", "-f-1", "-r1+s", "--autottl", "2:2-4",
            "-n", sni, "-Qorig,rand,rndsni", "-At,r,s",
            "-Kt", "-V443", "-r1+sm", "-d1", "-s0+sm", "-s3+s",
            "--disorder-ttl", "2", "--no-drop-sack", "-At,r,s",
            "-Kt", "-V443", "-q1", "-t1", "-r1+s", "--wssize", "1024:2097152",
        )
        operator?.recommendsMss == true -> listOf(
            "-Kt", "-V443", "-r1+s", "-r1+sm", "--mss", "216",
            "--wssize", "1024:2097152", "--no-drop-sack", "-d1", "-s0+sm", "-s3+s", "-At,r,s",
            "-Kt", "-V443", "-f-1", "-r1+s", "--autottl", "2:2-4",
            "-n", sni, "-Qorig,rand,rndsni", "-At,r,s",
            "-Kt", "-V443", "-q1", "-t1", "-r1+s", "--wssize", "1024:2097152",
        )
        else -> listOf(
            "-Kt", "-V443", "-r1+sl", "-s0+sd", "-s3+sd", "-s-1+se",
            "--wssize", "1024:2097152", "-Y", "-At,r,s",
            "-Kt", "-V443", "-d1", "-s3+s", "--disorder-ttl", "2", "--no-drop-sack", "-At,r,s",
            "-Kt", "-V443", "-n", sni, "-Qorig,rand,rndsni", "-l", "{blob:tls_sochi_park}",
            "-f-1", "--autottl", "2:2-4",
        )
    }
}
