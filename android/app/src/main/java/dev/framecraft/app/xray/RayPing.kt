package dev.framecraft.app.xray
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

data class RayPingResult(
    val fingerprint: String,
    val latencyMs: Int? = null,
    val error: String = "",
)

typealias RayPingConnector = (String, Int, Int) -> Int?

object RayPing {
    private val defaultConnector: RayPingConnector = { host, port, timeoutMs ->
        val started = System.nanoTime()
        runCatching {
            Socket().use { socket ->
                socket.tcpNoDelay = true
                socket.connect(InetSocketAddress(host, port), timeoutMs)
                ((System.nanoTime() - started) / 1_000_000L).toInt().coerceAtMost(timeoutMs)
            }
        }.getOrNull()
    }

    fun endpoint(node: XrayNode): Pair<String, Int>? = RayCdn.serverAndPort(node)

    fun ping(node: XrayNode, timeoutMs: Int = 4_000, connector: RayPingConnector = defaultConnector): RayPingResult {
        val target = endpoint(node)
            ?: return RayPingResult(node.fingerprint, error = UiText.get(R.string.ui_net_adresa))
        val ms = connector(target.first, target.second, timeoutMs.coerceAtLeast(200))
        return if (ms != null) {
            RayPingResult(node.fingerprint, latencyMs = ms.coerceAtLeast(0))
        } else {
            RayPingResult(node.fingerprint, error = UiText.get(R.string.ui_net_otveta))
        }
    }

    fun pingAll(
        nodes: List<XrayNode>,
        timeoutMs: Int = 4_000,
        concurrency: Int = 8,
        connector: RayPingConnector = defaultConnector,
    ): List<RayPingResult> {
        if (nodes.isEmpty()) return emptyList()
        val pool = Executors.newFixedThreadPool(concurrency.coerceIn(1, 16)) { runnable ->
            Thread(runnable, "framecraft-ray-ping").apply { isDaemon = true }
        }
        return try {
            val futures = nodes.map { node ->
                pool.submit(Callable { ping(node, timeoutMs, connector) })
            }
            futures.mapIndexed { index, future ->
                runCatching { future.get((timeoutMs + 1500L), TimeUnit.MILLISECONDS) }
                    .getOrElse { RayPingResult(nodes[index].fingerprint, error = UiText.get(R.string.ui_taymaut)) }
            }
        } finally {
            pool.shutdownNow()
        }
    }

    fun nodeName(node: XrayNode): String {
        if (node.name.isNotBlank()) return node.name
        val endpoint = endpoint(node)
        return if (endpoint != null) "${endpoint.first}:${endpoint.second}" else node.protocol
    }
}
