package dev.unitt.app.data

/**
 * Совместимость параметров профиля для всех протоколов в одном месте.
 * Ядро и UI не должны допускать комбинации, которые заведомо не работают.
 */
object ProfileCompat {
    /** WG идёт только поверх TURN/direct (DTLS+obfs); у остальных каналов свой транспорт. */
    fun supportsWg(carrier: String): Boolean = carrier == "turn" || carrier == "direct"

    /** Выбор UDP/TCP/TLS и obfs имеет смысл только у TURN/direct. */
    fun supportsTransport(carrier: String): Boolean = supportsWg(carrier)

    /** Endpoint из [Peer] — по нему ядро выбирает TURN-пира для mode=warp. */
    fun warpEndpoint(ini: String): String {
        var section = ""
        for (raw in ini.lineSequence()) {
            val line = raw.trim()
            if (line.startsWith("[") && line.endsWith("]")) {
                section = line.trim('[', ']').lowercase()
                continue
            }
            val i = line.indexOf('=')
            if (i <= 0) continue
            if (section == "peer" && line.substring(0, i).trim().equals("endpoint", true)) {
                return line.substring(i + 1).trim()
            }
        }
        return ""
    }

    /** Заменяет ключи [Interface] значениями из values. */
    fun withInterface(ini: String, values: Map<String, String>): String {
        val keys = values.keys.map { it.lowercase() }.toSet()
        val lines = ini.lines().filterNot { l ->
            val eq = l.indexOf('=')
            eq > 0 && keys.contains(l.substring(0, eq).trim().lowercase())
        }.toMutableList()
        val at = lines.indexOfFirst { it.trim().equals("[Interface]", true) }
        val add = values.map { (k, v) -> "$k = $v" }
        if (at >= 0) lines.addAll(at + 1, add) else lines.addAll(0, add)
        return lines.joinToString("\n")
    }

    /** Ставит (или убирает) параметры мусора AmneziaWG; null = убрать. */
    fun withJunk(ini: String, jc: Int?, jmin: Int = 40, jmax: Int = 70): String {
        val keys = setOf("jc", "jmin", "jmax")
        val lines = ini.lines().filterNot { l ->
            val eq = l.indexOf('=')
            eq > 0 && keys.contains(l.substring(0, eq).trim().lowercase())
        }.toMutableList()
        if (jc == null) return lines.joinToString("\n")
        val add = listOf("Jc = $jc", "Jmin = $jmin", "Jmax = $jmax")
        val at = lines.indexOfFirst { it.trim().equals("[Interface]", true) }
        if (at >= 0) lines.addAll(at + 1, add) else lines.addAll(0, add)
        return lines.joinToString("\n")
    }

    /** Подставляет PrivateKey в [Interface]. */
    fun withPrivateKey(ini: String, key: String): String {
        val lines = ini.lines().map { line ->
            val eq = line.indexOf('=')
            if (eq > 0 && line.substring(0, eq).trim().equals("privatekey", true)) {
                "PrivateKey = $key"
            } else line
        }.toMutableList()
        if (lines.none { it.trim().lowercase().startsWith("privatekey") }) {
            val at = lines.indexOfFirst { it.trim().equals("[Interface]", true) }
            if (at >= 0) lines.add(at + 1, "PrivateKey = $key") else lines.add(0, "PrivateKey = $key")
        }
        return lines.joinToString("\n")
    }

    /** Меняет DNS в [Interface], не трогая остальной конфиг. */
    fun withDns(ini: String, servers: String): String {
        val lines = ini.lines().toMutableList()
        var section = ""
        var ifaceAt = -1
        for ((i, raw) in lines.withIndex()) {
            val line = raw.trim()
            if (line.startsWith("[") && line.endsWith("]")) {
                section = line.trim('[', ']').lowercase()
                if (section == "interface" && ifaceAt < 0) ifaceAt = i
                continue
            }
            val eq = line.indexOf('=')
            if (eq <= 0) continue
            if (section == "interface" && line.substring(0, eq).trim().equals("dns", true)) {
                lines[i] = "DNS = $servers"
                return lines.joinToString("\n")
            }
        }
        if (ifaceAt >= 0) {
            lines.add(ifaceAt + 1, "DNS = $servers")
            return lines.joinToString("\n")
        }
        return ("[Interface]\nDNS = $servers\n" + ini).trimStart()
    }

    /** Меняет Endpoint в ini, не трогая остальной конфиг. */
    fun withEndpoint(ini: String, endpoint: String): String {
        val lines = ini.lines().toMutableList()
        var section = ""
        var peerAt = -1
        for ((i, raw) in lines.withIndex()) {
            val line = raw.trim()
            if (line.startsWith("[") && line.endsWith("]")) {
                section = line.trim('[', ']').lowercase()
                if (section == "peer" && peerAt < 0) peerAt = i
                continue
            }
            val eq = line.indexOf('=')
            if (eq <= 0) continue
            if (section == "peer" && line.substring(0, eq).trim().equals("endpoint", true)) {
                lines[i] = "Endpoint = $endpoint"
                return lines.joinToString("\n")
            }
        }
        if (peerAt >= 0) {
            lines.add(peerAt + 1, "Endpoint = $endpoint")
            return lines.joinToString("\n")
        }
        return (ini.trimEnd() + "\n\n[Peer]\nEndpoint = $endpoint\n").trimStart()
    }

    fun sanitize(p: Profile): Profile {
        var q = p
        // warp — это WireGuard по локальному конфигу, значит нужен TURN-канал.
        if (q.mode == "warp" && !supportsWg(q.carrier)) q = q.copy(carrier = "turn")
        // Ключ VK/VK Teams — это только TURN-креды. Профиль, импортированный
        // из qwdtt://, больше не должен оставаться на чужом канале.
        if ((q.provider == "vk" || q.provider == "vk-teams" || q.provider == "ok" ||
                q.provider == "max" || q.provider == "manual") && q.carrier != "tor"
        ) {
            q = q.copy(carrier = "turn")
        }
        if (!supportsWg(q.carrier) && q.mode != "raw") q = q.copy(mode = "raw")
        // direct+tls без obfs и пароля ядро отвергает.
        if (q.carrier == "direct" && q.transport == "tls" &&
            (q.server.password.isBlank() || q.obfs == "none")
        ) {
            q = q.copy(transport = "tcp")
        }
        // Анонимный VK отключён; при токене — только аккаунт.
        if (q.provider == "vk-anon" && q.vkAccessToken.isNotBlank()) {
            q = q.copy(provider = "vk", authMode = "account")
        }
        // VK Teams работает гостем, но ключ профиля не трогаем: его выбирает
        // пользователь и он не привязан к способу получения кредов.
        if (q.provider == "vk-teams" && q.authMode != "guest") {
            q = q.copy(authMode = "guest")
        }
        return q
    }

    /** Чего не хватает профилю перед подключением. Пусто = можно пробовать. */
    fun blockers(p: Profile): List<String> {
        val out = mutableListOf<String>()
        if (p.carrier == "tor") return out
        if (p.mode == "warp") {
            if (warpEndpoint(p.warp).isBlank()) out += "WARP: в конфиге нет Endpoint"
        } else if (p.server.host.isBlank()) {
            out += "не задан сервер"
        }
        if (p.carrier == "telemost") out += "Telemost не реализован"
        if (p.carrier == "s3" && (p.s3.endpoint.isBlank() || p.s3.bucket.isBlank())) {
            out += "S3: endpoint и bucket"
        }
        if (p.carrier.startsWith("room-") && p.room.url.isBlank()) out += "room: URL"
        if (p.provider == "ok" && p.invite.isBlank()) out += "OK: ссылка"
        if (p.provider == "max" && (p.maxToken.isBlank() || p.invite.isBlank())) {
            out += "MAX: токен и группа"
        }
        if (p.provider == "jitsi" && p.jitsiRoom.isBlank()) out += "Jitsi: host/room"
        if (p.provider == "manual" && p.turnUrls.isEmpty()) out += "manual: TURN URL"
        if (p.provider == "vk" && p.authMode == "account" && p.vkAccessToken.isBlank()) {
            out += "VK: войдите в аккаунт"
        }
        return out
    }
}
