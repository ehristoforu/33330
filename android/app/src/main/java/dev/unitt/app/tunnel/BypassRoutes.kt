package dev.unitt.app.tunnel

import java.net.Inet4Address
import java.net.InetAddress

/**
 * Computes IPv4 complement routes for `0.0.0.0/0` minus excluded CIDRs so
 * split-tunnel CIDR bypass works on Android API 28-32 (API 33+ can use
 * `VpnService.Builder.excludeRoute` directly).
 */
object BypassRoutes {
    data class Cidr(val base: Long, val prefix: Int) {
        fun start(): Long = base and mask(prefix)
        fun end(): Long = start() or (mask(prefix).inv() and 0xFFFF_FFFFL)
        fun toAddressString(): String {
            val v = start()
            return "${(v ushr 24) and 0xFF}.${(v ushr 16) and 0xFF}.${(v ushr 8) and 0xFF}.${v and 0xFF}"
        }
    }

    private fun mask(prefix: Int): Long =
        if (prefix <= 0) 0L else (0xFFFF_FFFFL shl (32 - prefix)) and 0xFFFF_FFFFL

    fun parseCidrs(raw: List<String>): List<Cidr> = raw.mapNotNull { parseOne(it) }

    fun parseOne(spec: String): Cidr? {
        val s = spec.trim()
        if (s.isEmpty()) return null
        val parts = s.split("/", limit = 2)
        val ipStr = parts[0].trim()
        val prefix = if (parts.size == 2) parts[1].trim().toIntOrNull() ?: return null else 32
        if (prefix !in 0..32) return null
        val addr = runCatching { InetAddress.getByName(ipStr) }.getOrNull() as? Inet4Address ?: return null
        val b = addr.address
        val v = ((b[0].toLong() and 0xFF) shl 24) or
            ((b[1].toLong() and 0xFF) shl 16) or
            ((b[2].toLong() and 0xFF) shl 8) or
            (b[3].toLong() and 0xFF)
        return Cidr(v and mask(prefix), prefix)
    }

    /** Returns covering IPv4 CIDRs for `0.0.0.0/0` excluding [excluded]. */
    fun allowedRoutesExcluding(excluded: List<Cidr>): List<Cidr> {
        if (excluded.isEmpty()) return listOf(Cidr(0L, 0))
        val merged = excluded
            .filter { it.prefix > 0 }
            .sortedBy { it.start() }
            .fold(mutableListOf<Pair<Long, Long>>()) { acc, c ->
                val s = c.start()
                val e = c.end()
                if (acc.isEmpty() || s > acc.last().second + 1L) {
                    acc.add(s to e)
                } else {
                    acc[acc.lastIndex] = acc.last().first to maxOf(acc.last().second, e)
                }
                acc
            }
        val out = mutableListOf<Cidr>()
        var cursor = 0L
        val maxIp = 0xFFFF_FFFFL
        for ((s, e) in merged) {
            if (cursor < s) emitRange(cursor, s - 1L, out)
            if (e >= maxIp) {
                cursor = maxIp + 1L
                break
            }
            cursor = e + 1L
        }
        if (cursor <= maxIp) emitRange(cursor, maxIp, out)
        return out
    }

    private fun emitRange(from: Long, to: Long, out: MutableList<Cidr>) {
        var cur = from
        while (cur <= to) {
            var prefix = 32
            while (prefix > 0) {
                val nextPrefix = prefix - 1
                val m = mask(nextPrefix)
                if ((cur and m) != cur) break
                val end = cur or (m.inv() and 0xFFFF_FFFFL)
                if (end > to) break
                prefix = nextPrefix
            }
            out.add(Cidr(cur, prefix))
            val blockSize = 1L shl (32 - prefix)
            cur += blockSize
        }
    }
}
