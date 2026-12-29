package dev.framecraft.app.deploy

import dev.framecraft.app.data.ManagedHost

object DeployBundle {
    private fun portKeys(kind: String): List<String> = when (kind) {
        DeployKinds.QWDTT -> listOf("dtlsPort", "wgPort", "directPort", "rawPort", "adminPort")
        DeployKinds.CSQTT -> listOf("dtlsPort", "webPort")
        DeployKinds.WDTT_PLUS -> listOf("dtlsPort", "wgPort", "localPort")
        DeployKinds.MRTT -> listOf("dtlsPort", "adminPort", "mrttRawPort")
        DeployKinds.FREETURN -> listOf("dtlsPort", "wgPort")
        DeployKinds.OPENFLUX, DeployKinds.OPENFLUX_KEY -> listOf("httpsPort")
        else -> emptyList()
    }

    fun conflicts(kind: String, existing: List<ManagedHost>): String? =
        kindsConflict(kind, existing.map { it.kind })

    fun kindsConflict(kind: String, existing: Collection<String>): String? {
        if (kind in existing) return "Протокол ${DeployKinds.title(kind)} уже добавлен на этот сервер"
        if (kind == DeployKinds.QWDTT && DeployKinds.WDTT_PLUS in existing ||
            kind == DeployKinds.WDTT_PLUS && DeployKinds.QWDTT in existing
        ) return "qWDTT и WDTT Plus нельзя ставить на один VPS: у них общие файлы и служба wdtt"
        if (kind in setOf(DeployKinds.OPENFLUX, DeployKinds.OPENFLUX_KEY) &&
            existing.any { it == DeployKinds.OPENFLUX || it == DeployKinds.OPENFLUX_KEY }
        ) return "OpenFlux и OpenFlux Key используют один controlplane — выберите один вариант"
        return null
    }

    fun available(existing: List<ManagedHost>): List<DeployKindInfo> =
        DeployKinds.all.filter { conflicts(it.id, existing) == null }

    fun createModule(template: ManagedHost, kind: String, siblings: List<ManagedHost>): ManagedHost {
        val groupName = template.groupName.ifBlank { template.name.ifBlank { template.host } }
        val base = DeployKinds.defaults(kind).copy(
            groupId = template.groupId,
            groupName = groupName,
            name = if (template.groupName.isNotBlank()) "${template.groupName} · ${DeployKinds.title(kind)}" else DeployKinds.title(kind),
            host = template.host,
            sshPort = template.sshPort,
            sshUser = template.sshUser,
            sshPassword = template.sshPassword,
            sshKey = template.sshKey,
            keyPassword = template.keyPassword,
            sudoPassword = template.sudoPassword,
            hostPin = template.hostPin,
        )
        return allocate(base, siblings)
    }

    fun allocate(host: ManagedHost, siblings: List<ManagedHost>): ManagedHost {
        val used = siblings.flatMap { portsOf(it).map { p -> p.second } }.toSet()
        var candidate = host
        var attempts = 0
        while (portsOf(candidate).any { it.second in used }) {
            attempts++
            if (attempts > 200) throw IllegalStateException("Не удалось подобрать свободные порты для протокола")
            candidate = shift(candidate, 10)
        }
        return candidate
    }

    fun portConflict(host: ManagedHost, siblings: List<ManagedHost>): String? {
        if (host.groupId.isBlank()) return null
        val mine = portsOf(host)
        for (other in siblings) {
            if (other.id == host.id || other.groupId != host.groupId) continue
            for ((name, port) in mine) {
                val clash = portsOf(other).firstOrNull { it.second == port } ?: continue
                return "Порт $port ($name) уже занят протоколом ${DeployKinds.title(other.kind)} (${clash.first})"
            }
        }
        return null
    }

    fun portsOf(h: ManagedHost): List<Pair<String, Int>> = when (h.kind) {
        DeployKinds.QWDTT -> listOf(
            "DTLS" to h.dtlsPort,
            "WG" to DeployKinds.port(h, "wgPort"),
            "Direct" to DeployKinds.port(h, "directPort"),
            "RAW" to h.rawPort,
            "Admin" to h.adminPort,
        )
        DeployKinds.CSQTT -> listOf("Peer" to h.dtlsPort, "Web" to DeployKinds.port(h, "webPort"))
        DeployKinds.WDTT_PLUS -> listOf(
            "DTLS" to h.dtlsPort,
            "WG" to DeployKinds.port(h, "wgPort"),
            "Local" to DeployKinds.port(h, "localPort"),
        )
        DeployKinds.MRTT -> listOf(
            "Peer" to h.dtlsPort,
            "Admin" to h.adminPort,
            "RAW" to DeployKinds.port(h, "mrttRawPort"),
        )
        DeployKinds.FREETURN -> listOf("Relay" to h.dtlsPort, "WG" to DeployKinds.port(h, "wgPort"))
        DeployKinds.OPENFLUX, DeployKinds.OPENFLUX_KEY -> listOf("HTTPS" to DeployKinds.port(h, "httpsPort"))
        else -> emptyList()
    }

    private fun shift(h: ManagedHost, delta: Int): ManagedHost {
        var out = h
        for (key in portKeys(h.kind)) {
            val value = DeployKinds.port(h, key)
            if (value > 0) out = DeployKinds.withPort(out, key, (value + delta).coerceAtMost(65535))
        }
        return out
    }
}
