package dev.framecraft.app.base

object TgProxyLinks {
    fun buildLink(port: Int, secret: String, tls: Boolean, host: String): String {
        val prefixed = MirrlyEngine.secretWithPrefix(secret, tls)
        val server = if (host == "0.0.0.0") "127.0.0.1" else host
        return "tg://proxy?server=$server&port=$port&secret=$prefixed"
    }

    fun link(port: Int, secret: String): String = link(port, secret, true)

    fun link(port: Int, secret: String, tls: Boolean): String =
        buildLink(if (TgProxy.activePort > 0) TgProxy.activePort else port, secret, tls, TgProxy.activeHost)
}
