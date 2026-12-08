package dev.unitt.app.data

object WarpPresets {
    /** Публичные точки входа WARP и известные шлюзы: подпись → host:port. */
    val endpoints: List<Pair<String, String>> = listOf(
        "RosTunnel (ahpc.fi)" to "compup.ahpc.fi:500",
        "Cloudflare engage" to "engage.cloudflareclient.com:2408",
        "Cloudflare 162.159.192.1" to "162.159.192.1:2408",
        "Cloudflare 162.159.193.10" to "162.159.193.10:2408",
        "Cloudflare 188.114.96.1" to "188.114.96.1:2408",
        "Cloudflare 188.114.97.1" to "188.114.97.1:2408",
    )

    val publicWarp: String = """
        [Interface]
        PrivateKey = Bxe+JzVm4wcPPS7rOMt+5Kcedy98berT7/NpsRmjsKQ=
        Address = 172.16.0.2/32
        DNS = 77.88.8.8, 77.88.8.1
        MTU = 1280
        Jc = 16
        Jmin = 40
        Jmax = 70

        [Peer]
        PublicKey = bmXOC+F1FxEMF9dyiK2H5/1SUtzH0JuVo51h2wPfgyo=
        AllowedIPs = 0.0.0.0/0
        Endpoint = compup.ahpc.fi:500
        PersistentKeepalive = 25
    """.trimIndent()
}
