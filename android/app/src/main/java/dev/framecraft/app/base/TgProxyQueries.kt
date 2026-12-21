package dev.framecraft.app.base

object TgProxyQueries {
    fun diagnosticSummary(): String = MirrlyQueries.diagnosticSummary()

    fun statsJson(): String = MirrlyQueries.statsJson()

    fun usefulRxSliJson(): String = MirrlyQueries.usefulRxSliJson()

    fun domainBalancerJson(): String = MirrlyQueries.domainBalancerJson()

    fun transportPoolJson(): String = MirrlyQueries.transportPoolJson()

    fun socketBufferJson(): String = MirrlyQueries.socketBufferJson()

    fun flowsealConfigJson(): String = MirrlyQueries.flowsealDcConfigJson()

    fun networkProfileJson(): String = MirrlyQueries.networkProfileJson()

    fun tlsObservabilityJson(): String = MirrlyQueries.tlsObservabilityJson()

    fun pingHost(host: String, port: Int = 443, timeoutMs: Int = 2500): String =
        MirrlyQueries.pingHost(host, port, timeoutMs)

    fun pingWorker(domain: String, timeoutMs: Int = 5000): String =
        MirrlyQueries.pingWorker(domain, timeoutMs)

    fun probeHealth(mode: Int = 0, domain: String = "", timeoutMs: Int = 2500): String =
        MirrlyQueries.probeTransportHealth(mode, domain, timeoutMs)

    fun probePort(port: Int = TgProxy.activePort, timeoutMs: Int = 1500): Boolean {
        if (port <= 0) return false
        val timeout = timeoutMs.coerceIn(100, 3000)
        return runCatching {
            java.net.Socket().use {
                it.connect(java.net.InetSocketAddress("127.0.0.1", port), timeout)
                true
            }
        }.getOrDefault(false)
    }
}
