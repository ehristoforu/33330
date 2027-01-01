package dev.framecraft.app.tunnel

import java.math.BigInteger
import java.net.InetAddress

object BypassRoutes {
    data class Cidr(val family: Int, val bytes: ByteArray, val prefix: Int) {
        fun toAddressString(): String = InetAddress.getByAddress(bytes).hostAddress.orEmpty().substringBefore('%')
        val bits: Int get() = if (family == 6) 128 else 32

        override fun equals(other: Any?): Boolean =
            other is Cidr && family == other.family && prefix == other.prefix && bytes.contentEquals(other.bytes)

        override fun hashCode(): Int = 31 * (31 * family + prefix) + bytes.contentHashCode()
    }

    fun parseCidrs(raw: List<String>): List<Cidr> = raw.mapNotNull { parseOne(it) }.distinct()

    fun parseOne(spec: String): Cidr? {
        val s = spec.trim()
        if (s.isEmpty()) return null
        val parts = s.split("/", limit = 2)
        val ipStr = parts[0].trim()
        if (!looksLikeIp(ipStr)) return null
        val addr = runCatching { InetAddress.getByName(ipStr) }.getOrNull() ?: return null
        val raw = addr.address
        val v6 = raw.size == 16
        val maxPrefix = if (v6) 128 else 32
        val prefix = if (parts.size == 2) parts[1].trim().toIntOrNull() ?: return null else maxPrefix
        if (prefix !in 0..maxPrefix) return null
        val bytes = normalize(raw, prefix)
        return Cidr(if (v6) 6 else 4, bytes, prefix)
    }

    private fun looksLikeIp(value: String): Boolean =
        value.isNotEmpty() && value.all { it.isDigit() || it == '.' || it == ':' || it in 'a'..'f' || it in 'A'..'F' }

    private fun normalize(raw: ByteArray, prefix: Int): ByteArray {
        val bits = raw.size * 8
        var value = BigInteger(1, raw)
        val shift = bits - prefix
        if (shift > 0) {
            value = value.shiftRight(shift).shiftLeft(shift)
        }
        val out = ByteArray(raw.size)
        val full = value.toByteArray()
        val offset = if (full.size > raw.size) full.size - raw.size else 0
        val copyLen = minOf(raw.size, full.size)
        System.arraycopy(full, offset, out, raw.size - copyLen, copyLen)
        return out
    }

    fun allowedRoutesExcluding(excluded: List<Cidr>, family: Int = 4, maxRoutes: Int = 256): List<Cidr> {
        val bits = if (family == 6) 128 else 32
        val size = if (family == 6) 16 else 4
        val own = excluded.filter { it.family == family }.distinct()
        if (own.isEmpty()) return listOf(Cidr(family, ByteArray(size), 0))
        val max = BigInteger.ONE.shiftLeft(bits).subtract(BigInteger.ONE)
        val ranges = own.map { c ->
            val start = BigInteger(1, c.bytes)
            val hostBits = bits - c.prefix
            val end = if (hostBits == 0) start else start.add(BigInteger.ONE.shiftLeft(hostBits).subtract(BigInteger.ONE))
            start to end
        }.sortedBy { it.first }.fold(mutableListOf<Pair<BigInteger, BigInteger>>()) { acc, (sRaw, eRaw) ->
            val s = sRaw.max(BigInteger.ZERO)
            val e = eRaw.min(max)
            if (s > e) return@fold acc
            if (acc.isEmpty() || s > acc.last().second.add(BigInteger.ONE)) {
                acc.add(s to e)
            } else {
                val prev = acc.last()
                acc[acc.lastIndex] = prev.first to prev.second.max(e)
            }
            acc
        }
        val out = ArrayList<Cidr>()
        var cursor = BigInteger.ZERO
        for ((s, e) in ranges) {
            if (cursor < s) emitRange(cursor, s.subtract(BigInteger.ONE), family, bits, out)
            if (e >= max) {
                cursor = max.add(BigInteger.ONE)
                break
            }
            cursor = e.add(BigInteger.ONE)
        }
        if (cursor <= max) emitRange(cursor, max, family, bits, out)
        return if (out.size > maxRoutes) emptyList() else out
    }

    fun subtract(allowed: List<Cidr>, excluded: List<Cidr>, maxRoutes: Int = 256): List<Cidr> {
        val out = ArrayList<Cidr>()
        allowed.distinct().forEach { base ->
            val family = base.family
            val bits = if (family == 6) 128 else 32
            val max = BigInteger.ONE.shiftLeft(bits).subtract(BigInteger.ONE)
            var segments = listOf(rangeOf(base, bits))
            excluded.filter { it.family == family }.map { rangeOf(it, bits) }.sortedBy { it.first }.forEach { (cs, ce) ->
                val next = ArrayList<Pair<BigInteger, BigInteger>>()
                segments.forEach { (s, e) ->
                    if (ce < s || cs > e) {
                        next += s to e
                    } else {
                        if (cs > s) next += s to cs.subtract(BigInteger.ONE)
                        if (ce < e) next += ce.add(BigInteger.ONE) to e
                    }
                }
                segments = next
            }
            segments.forEach { (s, e) -> if (s <= e && s <= max) emitRange(s, e.min(max), family, bits, out) }
        }
        return if (out.size > maxRoutes) emptyList() else out
    }

    private fun rangeOf(cidr: Cidr, bits: Int): Pair<BigInteger, BigInteger> {
        val max = BigInteger.ONE.shiftLeft(bits).subtract(BigInteger.ONE)
        val start = BigInteger(1, cidr.bytes).and(max)
        val hostBits = bits - cidr.prefix
        val end = if (hostBits == 0) {
            start
        } else {
            start.add(BigInteger.ONE.shiftLeft(hostBits).subtract(BigInteger.ONE)).min(max)
        }
        return start to end
    }

    private fun emitRange(from: BigInteger, to: BigInteger, family: Int, bits: Int, out: MutableList<Cidr>) {
        var cur = from
        while (cur <= to) {
            var prefix = bits
            while (prefix > 0) {
                val next = prefix - 1
                val block = BigInteger.ONE.shiftLeft(bits - next)
                val blockStart = cur.shiftRight(bits - next).shiftLeft(bits - next)
                if (blockStart != cur) break
                val end = cur.add(block).subtract(BigInteger.ONE)
                if (end > to) break
                prefix = next
            }
            val sizeBytes = if (family == 6) 16 else 4
            val raw = cur.toByteArray()
            val bytes = ByteArray(sizeBytes)
            val offset = if (raw.size > sizeBytes) raw.size - sizeBytes else 0
            val len = minOf(sizeBytes, raw.size)
            System.arraycopy(raw, offset, bytes, sizeBytes - len, len)
            out.add(Cidr(family, bytes, prefix))
            cur = cur.add(BigInteger.ONE.shiftLeft(bits - prefix))
        }
    }
}
