package dev.unitt.app.data

object WarpPresets {

    val publicWarp: String = """
        [Interface]
        PrivateKey = Bxe+JzVm4wcPPS7rOMt+5Kcedy98berT7/NpsRmjsKQ=
        Address = 172.16.0.2/32
        DNS = 77.88.8.8, 77.88.8.1
        MTU = 1280

        [Peer]
        PublicKey = bmXOC+F1FxEMF9dyiK2H5/1SUtzH0JuVo51h2wPfgyo=
        AllowedIPs = 0.0.0.0/0
        Endpoint = compup.ahpc.fi:500
        PersistentKeepalive = 25
    """.trimIndent()
}
