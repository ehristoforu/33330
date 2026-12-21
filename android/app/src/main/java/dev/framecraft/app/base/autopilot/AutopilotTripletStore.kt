package dev.framecraft.app.base.autopilot

import java.io.File

class AutopilotTripletStore {
    private val records = LinkedHashMap<String, MutableList<AutopilotTriplet>>()

    fun count(): Int = records.values.sumOf { it.size }

    fun lookup(networkKey: String, ispAsn: String): AutopilotTriplet? {
        val net = sanitize(networkKey, "default")
        val asn = sanitize(ispAsn, "unknown")
        bestHealthy(records[key(net, asn)])?.let { return it }
        if (asn == "unknown") return null
        var bestAsn: AutopilotTriplet? = null
        for ((k, list) in records) {
            if (!k.endsWith("\u0000$asn")) continue
            val candidate = bestHealthy(list) ?: continue
            if (bestAsn == null || candidate.scoreBps > bestAsn.scoreBps) bestAsn = candidate
        }
        return bestAsn
    }

    fun recordSuccess(record: AutopilotTriplet) {
        val normalized = record.copy(
            networkKey = sanitize(record.networkKey, "default"),
            ispAsn = sanitize(record.ispAsn, "unknown"),
            failures = 0,
        )
        val list = records.getOrPut(key(normalized.networkKey, normalized.ispAsn)) { ArrayList() }
        val index = list.indexOfFirst { it.strategyId == normalized.strategyId }
        if (index >= 0) list[index] = normalized else list += normalized
        list.sortByDescending { it.scoreBps }
        while (list.size > MAX_RECORDS_PER_KEY) list.removeAt(list.lastIndex)
    }

    fun recordFailure(networkKey: String, ispAsn: String, strategyId: String) {
        val k = key(sanitize(networkKey, "default"), sanitize(ispAsn, "unknown"))
        val list = records[k] ?: return
        val iterator = list.listIterator()
        while (iterator.hasNext()) {
            val item = iterator.next()
            if (item.strategyId == strategyId) {
                val nextFailures = item.failures + 1
                if (nextFailures >= MAX_FAILURES) iterator.remove() else iterator.set(item.copy(failures = nextFailures))
            }
        }
        if (list.isEmpty()) records.remove(k)
    }

    fun serialize(): String {
        val lines = ArrayList<String>(count() + 1)
        lines += HEADER
        for (list in records.values) {
            for (r in list) {
                lines += listOf(
                    escape(r.networkKey),
                    escape(r.ispAsn),
                    escape(r.strategyId),
                    escape(r.label),
                    escape(r.args),
                    r.scoreBps.toString(),
                    r.handshakeMs.toString(),
                    r.updatedAtMs.toString(),
                    r.failures.toString(),
                    escape(r.tspuProfile),
                ).joinToString("\t")
            }
        }
        return lines.joinToString("\n")
    }

    fun loadText(raw: String): AutopilotTripletStore {
        val lines = raw.lineSequence().iterator()
        if (!lines.hasNext() || lines.next().trim() != HEADER) return this
        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            val parts = trimmed.split('\t')
            if (parts.size < 10) continue
            val triple = AutopilotTriplet(
                networkKey = unescape(parts[0]),
                ispAsn = unescape(parts[1]),
                strategyId = unescape(parts[2]),
                label = unescape(parts[3]),
                args = unescape(parts[4]),
                scoreBps = parts[5].toLongOrNull() ?: 0L,
                handshakeMs = parts[6].toLongOrNull() ?: 0L,
                updatedAtMs = parts[7].toLongOrNull() ?: 0L,
                failures = parts[8].toIntOrNull() ?: 0,
                tspuProfile = unescape(parts[9]),
            )
            if (triple.strategyId.isBlank() || triple.args.isBlank()) continue
            val k = key(triple.networkKey, triple.ispAsn)
            val list = records.getOrPut(k) { ArrayList() }
            val existing = list.indexOfFirst { it.strategyId == triple.strategyId }
            if (existing >= 0) {
                if (triple.scoreBps >= list[existing].scoreBps) list[existing] = triple
            } else {
                list += triple
            }
            list.sortByDescending { it.scoreBps }
            while (list.size > MAX_RECORDS_PER_KEY) list.removeAt(list.lastIndex)
        }
        return this
    }

    fun save(file: File) {
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(serialize())
            if (!tmp.renameTo(file)) {
                file.writeText(tmp.readText())
                tmp.delete()
            }
        }
    }

    fun clear() = records.clear()

    private fun bestHealthy(list: List<AutopilotTriplet>?): AutopilotTriplet? =
        list?.firstOrNull { it.failures < MAX_FAILURES }

    companion object {
        const val HEADER = "FRAMECRAFT_TRIPLET_V1"
        const val MAX_RECORDS_PER_KEY = 3
        const val MAX_FAILURES = 3
        private const val MAX_KEY_LEN = 96

        fun load(file: File): AutopilotTripletStore {
            val raw = runCatching { if (file.isFile) file.readText() else "" }.getOrDefault("")
            return AutopilotTripletStore().loadText(raw)
        }

        fun computeScore(rxBytes: Long, totalMs: Long, handshakeMs: Long): Long {
            val elapsed = totalMs.coerceAtLeast(1L)
            val bps = (rxBytes * 8_000L) / elapsed
            return (bps - handshakeMs * 40L).coerceAtLeast(1L)
        }

        private fun key(networkKey: String, ispAsn: String): String = "$networkKey\u0000$ispAsn"

        private fun sanitize(raw: String, fallback: String): String {
            val clean = raw.trim().replace('\t', ' ').replace('\n', ' ').replace('\u0000', ' ').take(MAX_KEY_LEN)
            return clean.ifBlank { fallback }
        }

        private fun escape(raw: String): String = buildString(raw.length) {
            for (ch in raw) {
                when (ch) {
                    '\\' -> append("\\\\")
                    '\t' -> append("\\t")
                    '\n' -> append("\\n")
                    '\r' -> append("")
                    else -> append(ch)
                }
            }
        }

        private fun unescape(raw: String): String = buildString(raw.length) {
            var i = 0
            while (i < raw.length) {
                val ch = raw[i]
                if (ch == '\\' && i + 1 < raw.length) {
                    when (raw[i + 1]) {
                        't' -> { append('\t'); i += 2; continue }
                        'n' -> { append('\n'); i += 2; continue }
                        '\\' -> { append('\\'); i += 2; continue }
                    }
                }
                append(ch)
                i++
            }
        }
    }
}
