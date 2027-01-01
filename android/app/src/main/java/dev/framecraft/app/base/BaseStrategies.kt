package dev.framecraft.app.base
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class BaseStrategy(
    val id: String,
    val name: String,
    val description: String = "",
    val tags: List<String> = emptyList(),
    val protocol: String = "any",
    val sni: String = "",
    val domains: List<String> = emptyList(),
    val ports: List<Int> = emptyList(),
    val weight: Int = 0,
    val args: List<String> = emptyList(),
    val enabled: Boolean = true,
) {
    val command: String get() = args.joinToString(" ")

    val label: String get() = if (name.isNotBlank()) name else id
}

object BaseStrategies {
    private const val ASSET_LIST = "base/strategies.list"
    private const val ASSET_BLOBS = "base/blobs"
    private const val ASSET_LISTS = "base/lists"
    private const val BLOBS_DIR = "base_blobs"
    private const val LISTS_DIR = "base_lists"
    private const val DYNAMIC_FILE = "base_dynamic.toml"
    private const val AUTOPILOT_FILE = "base_autopilot.toml"
    private const val USER_FILE = "strategies.toml"
    const val MAX_USER_STRATEGIES = 32

    private val aliases = mapOf(
        "active_discord" to "ACTIVE_DISCORD_UDP.bin",
        "active_game" to "ACTIVE_GAME_UDP.bin",
        "quic_4pda" to "quic_initial_4pda_to.bin",
        "quic_5ka" to "quic_initial_5ka_ru.bin",
        "quic_lemana" to "quic_initial_lemana_pro.bin",
        "quic_rutube" to "quic_initial_rutube_ru.bin",
        "quic_steam_chat" to "quic_initial_steam_chat_com.bin",
        "quic_steamcomm" to "quic_initial_steamcommunity_com.bin",
        "quic_steamstatic" to "quic_initial_steamstatic_com.bin",
        "quic_tencent" to "quic_initial_tencent_com.bin",
        "quic_google" to "quic_initial_www_google_com.bin",
        "quic_google2" to "quic_initial_www_google_com_2.bin",
        "quic_google3" to "quic_initial_www_google_com_3.bin",
        "stun" to "stun.bin",
        "stun2" to "stun2.bin",
        "tls_4pda" to "tls_clienthello_4pda_to.bin",
        "tls_5ka" to "tls_clienthello_5ka_ru.bin",
        "tls_awswaf" to "tls_clienthello_awswaf_com.bin",
        "tls_max" to "tls_clienthello_max_ru.bin",
        "tls_onetrust" to "tls_clienthello_max_ru.bin",
        "tls_sochi_park" to "tls_clienthello_sochi_park.bin",
        "tls_steam_chat" to "tls_clienthello_steam_chat_com.bin",
        "tls_steamstatic" to "tls_clienthello_steamstatic_com.bin",
        "tls_teamspeak" to "tls_clienthello_teamspeak_com.bin",
        "tls_google" to "tls_clienthello_www_google_com.bin",
        "tls_google2" to "tls_clienthello_www_google_com_2.bin",
        "tls_google3" to "tls_clienthello_www_google_com_3.bin",
        "tls_sferum" to "tls_clienthello_www_sferum_ru.bin",
    )

    @Volatile private var cache: List<BaseStrategy>? = null

    fun load(context: Context): List<BaseStrategy> {
        cache?.let { return it }
        val builtin = runCatching {
            context.assets.list("").orEmpty()
                .filter { it.endsWith(".toml") }
                .sorted()
                .flatMap { name -> parse(context.assets.open(name).bufferedReader().use { it.readText() }) }
        }.getOrNull().orEmpty()
        val user = runCatching { File(context.filesDir, USER_FILE).takeIf { it.isFile }?.readText() }
            .getOrNull()?.let { parse(it) }.orEmpty().filterNot { BaseCatalog.isReserve(it) }
        val dynamic = runCatching { File(context.filesDir, DYNAMIC_FILE).takeIf { it.isFile }?.readText() }
            .getOrNull()?.let { parse(it) }.orEmpty()
        val autopilot = runCatching { File(context.filesDir, AUTOPILOT_FILE).takeIf { it.isFile }?.readText() }
            .getOrNull()?.let { parse(it) }.orEmpty()
        val merged = linkedMapOf<String, BaseStrategy>()
        BaseBuiltins.presets().forEach { merged[it.id] = it }
        builtin.forEach { merged[it.id] = it.copy(args = BaseBuiltins.withYoutubeCoverage(it.args)) }
        dynamic.forEach { merged[it.id] = it.copy(args = BaseBuiltins.withYoutubeCoverage(it.args)) }
        autopilot.forEach { merged[it.id] = it.copy(args = BaseBuiltins.withYoutubeCoverage(it.args)) }
        user.forEach { merged[it.id] = it }
        val list = merged.values.toList().distinctBy { it.id }.takeUnless { it.isEmpty() }
            ?: loadLegacy(context).distinctBy { it.id }
        cache = list
        return list
    }

    fun saveDynamic(context: Context, strategy: BaseStrategy?) {
        val file = File(context.filesDir, DYNAMIC_FILE)
        runCatching {
            if (strategy == null) file.delete() else file.writeText(formatToml(strategy))
        }
        reload()
    }

    fun dynamic(context: Context): BaseStrategy? =
        runCatching { File(context.filesDir, DYNAMIC_FILE).takeIf { it.isFile }?.readText() }
            .getOrNull()?.let { parse(it).firstOrNull { s -> s.id == BaseMlAnalyzer.DYNAMIC_ID } }
            ?.let { it.copy(args = BaseBuiltins.withYoutubeCoverage(it.args)) }


    fun saveAutopilot(context: Context, strategy: BaseStrategy) {
        val file = File(context.filesDir, AUTOPILOT_FILE)
        runCatching { file.writeText(formatToml(strategy)) }
        reload()
    }

    fun autopilot(context: Context): BaseStrategy? =
        runCatching { File(context.filesDir, AUTOPILOT_FILE).takeIf { it.isFile }?.readText() }
            .getOrNull()?.let { parse(it) }?.firstOrNull()

    fun clearAutopilot(context: Context) {
        runCatching { File(context.filesDir, AUTOPILOT_FILE).delete() }
        reload()
    }

    fun saveUser(context: Context, text: String): Int {
        val parsed = parse(text).filterNot { BaseCatalog.isReserve(it) }
        if (parsed.isEmpty()) return 0
        val file = File(context.filesDir, USER_FILE)
        val existing = if (file.isFile) runCatching { parse(file.readText()) }.getOrDefault(emptyList()) else emptyList()
        val ids = parsed.map { it.id }.toSet()
        val merged = existing.filterNot { it.id in ids || BaseCatalog.isReserve(it) } + parsed
        val limited = if (merged.size > MAX_USER_STRATEGIES) merged.takeLast(MAX_USER_STRATEGIES) else merged
        file.writeText(limited.joinToString("\n\n") { formatToml(it) } + "\n")
        reload()
        val savedIds = limited.map { it.id }.toSet()
        return parsed.count { it.id in savedIds }
    }

    fun userStrategies(context: Context): List<BaseStrategy> =
        runCatching { File(context.filesDir, USER_FILE).takeIf { it.isFile }?.readText() }
            .getOrNull()?.let { parse(it) }.orEmpty().filterNot { BaseCatalog.isReserve(it) }

    fun exportJson(strategies: List<BaseStrategy>): String {
        val array = JSONArray()
        strategies.forEach { s ->
            array.put(
                JSONObject().apply {
                    put("id", s.id)
                    put("name", s.name)
                    put("description", s.description)
                    put("tags", JSONArray(s.tags))
                    put("protocol", s.protocol)
                    put("sni", s.sni)
                    put("domains", JSONArray(s.domains))
                    put("ports", JSONArray(s.ports))
                    put("weight", s.weight)
                    put("args", JSONArray(s.args))
                    put("enabled", s.enabled)
                },
            )
        }
        return array.toString()
    }

    fun importJson(text: String): List<BaseStrategy> {
        val array = runCatching { JSONArray(text) }.getOrNull() ?: return emptyList()
        val out = ArrayList<BaseStrategy>()
        for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: continue
            val id = o.optString("id").trim()
            if (id.isEmpty()) continue
            val argsArray = o.optJSONArray("args")
            val args = if (argsArray != null) {
                (0 until argsArray.length()).mapNotNull { argsArray.optString(it).takeIf { v -> v.isNotBlank() } }
            } else {
                splitArgs(o.optString("args"))
            }
            val tagsArray = o.optJSONArray("tags")
            val tags = if (tagsArray != null) (0 until tagsArray.length()).mapNotNull { tagsArray.optString(it).takeIf { v -> v.isNotBlank() } } else emptyList()
            val domainsArray = o.optJSONArray("domains")
            val domains = if (domainsArray != null) (0 until domainsArray.length()).mapNotNull { domainsArray.optString(it).takeIf { v -> v.isNotBlank() } } else emptyList()
            val portsArray = o.optJSONArray("ports")
            val ports = if (portsArray != null) (0 until portsArray.length()).mapNotNull { portsArray.optInt(it).takeIf { v -> v > 0 } } else emptyList()
            out += BaseStrategy(
                id = id,
                name = o.optString("name").ifBlank { id },
                description = o.optString("description"),
                tags = tags,
                protocol = o.optString("protocol").ifBlank { "any" },
                sni = o.optString("sni"),
                domains = domains,
                ports = ports,
                weight = o.optInt("weight", 0),
                args = args,
                enabled = o.optBoolean("enabled", true),
            )
        }
        return out
    }

    fun exportUserJson(context: Context): String = exportJson(userStrategies(context))

    fun importUserJson(context: Context, text: String): Int {
        val strategies = importJson(text)
        if (strategies.isEmpty()) return 0
        return saveUser(context, strategies.joinToString("\n\n") { formatToml(it) })
    }

    fun formatToml(s: BaseStrategy): String = buildString {
        appendLine("[[strategy]]")
        appendLine("id = \"${escape(s.id)}\"")
        appendLine("name = \"${escape(s.label)}\"")
        if (s.description.isNotBlank()) appendLine("description = \"${escape(s.description)}\"")
        if (s.tags.isNotEmpty()) appendLine("tags = [${s.tags.joinToString(", ") { "\"${escape(it)}\"" }}]")
        appendLine("protocol = \"${escape(s.protocol)}\"")
        if (s.sni.isNotBlank()) appendLine("sni = \"${escape(s.sni)}\"")
        if (s.domains.isNotEmpty()) appendLine("domains = [${s.domains.joinToString(", ") { "\"${escape(it)}\"" }}]")
        if (s.ports.isNotEmpty()) appendLine("ports = [${s.ports.joinToString(", ")}]")
        appendLine("weight = ${s.weight}")
        appendLine("enabled = ${s.enabled}")
        appendLine("args = [")
        s.args.forEach { appendLine("  \"${escape(it)}\",") }
        appendLine("]")
    }

    private fun escape(value: String): String =
        value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ")

    fun userFile(context: Context): File = File(context.filesDir, USER_FILE)

    fun reload() {
        cache = null
    }

    fun byId(context: Context, id: String): BaseStrategy? =
        load(context).firstOrNull { it.id == id }

    fun commandFor(context: Context, id: String): String? {
        val list = load(context)
        return (list.firstOrNull { it.id == id } ?: list.firstOrNull())?.command
    }

    fun candidates(context: Context): List<BaseStrategy> =
        load(context).filter { it.enabled && it.args.isNotEmpty() }
            .distinctBy { it.id }
            .sortedByDescending { it.weight }

    fun parseToml(text: String): List<BaseStrategy> = parse(text)

    private fun parse(text: String): List<BaseStrategy> = runCatching { parseUnsafe(text) }.getOrDefault(emptyList())

    private fun parseUnsafe(text: String): List<BaseStrategy> {
        val root = BaseToml.parse(text)
        @Suppress("UNCHECKED_CAST")
        val entries = root["strategy"] as? List<Map<String, Any>> ?: return emptyList()
        return entries.mapIndexedNotNull { i, e ->
            val id = (e["id"] as? String)?.trim().orEmpty()
            if (id.isEmpty()) return@mapIndexedNotNull null
            val args = when (val a = e["args"]) {
                is List<*> -> a.mapNotNull { it?.toString() }
                is String -> splitArgs(a)
                else -> emptyList()
            }
            val tags = when (val t = e["tags"]) {
                is List<*> -> t.mapNotNull { it?.toString() }
                is String -> t.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                else -> emptyList()
            }
            BaseStrategy(
                id = id,
                name = (e["name"] as? String) ?: id,
                description = (e["description"] as? String).orEmpty(),
                tags = tags,
                protocol = (e["protocol"] as? String) ?: "any",
                sni = (e["sni"] as? String).orEmpty(),
                domains = (e["domains"] as? List<*>)?.mapNotNull { it?.toString() } ?: emptyList(),
                ports = (e["ports"] as? List<*>)?.mapNotNull { (it as? Number)?.toInt() } ?: emptyList(),
                weight = (e["weight"] as? Number)?.toInt() ?: 0,
                args = args,
                enabled = e["enabled"] as? Boolean ?: true,
            )
        }
    }

    private fun loadLegacy(context: Context): List<BaseStrategy> = runCatching {
        context.assets.open(ASSET_LIST).bufferedReader().useLines { lines ->
            lines.map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("#") }
                .mapIndexed { i, line ->
                    BaseStrategy(
                        id = "legacy-${i + 1}",
                        name = UiText.get(R.string.ui_strategiya_9ad975, i + 1),
                        args = splitArgs(line),
                    )
                }
                .toList()
        }
    }.getOrDefault(emptyList())

    fun splitArgs(command: String): List<String> {
        val out = ArrayList<String>()
        val cur = StringBuilder()
        var quote = ' '
        var escaping = false
        for (ch in command) {
            when {
                escaping -> {
                    cur.append(ch)
                    escaping = false
                }
                ch == '\\' && quote != ' ' -> escaping = true
                quote != ' ' && ch == quote -> quote = ' '
                quote == ' ' && (ch == '\'' || ch == '"') -> quote = ch
                quote == ' ' && ch.isWhitespace() -> {
                    if (cur.isNotEmpty()) {
                        out += cur.toString()
                        cur.clear()
                    }
                }
                else -> cur.append(ch)
            }
        }
        if (cur.isNotEmpty()) out += cur.toString()
        return out
    }

    fun argsFor(
        context: Context,
        strategy: BaseStrategy,
        host: String,
        port: Int,
        sni: String = "www.google.com",
    ): Array<String> {
        ensureBlobs(context)
        val tokens = splitArgs(expand(context, strategy.command, sni))
        val hasHost = tokens.any { it == "--ip" || it == "--host" || it == "-i" }
        val hasPort = tokens.any { it == "--port" }
        val head = buildList {
            add("desync")
            if (!hasHost) addAll(listOf("--ip", host))
            if (!hasPort) addAll(listOf("--port", port.toString()))
        }
        val clean = BaseStrategyBuilder.supportedTokens(
            tokens.filter { it.isNotBlank() }
                .dropWhile { it == "desync" || it == "ciadpi" },
        )
        val args = head + clean
        return (args + matchFilters(strategy, args)).toTypedArray()
    }

    private fun matchFilters(strategy: BaseStrategy, args: List<String>): List<String> {
        val out = ArrayList<String>()
        if (strategy.domains.isNotEmpty() && args.none { it == "-H" || it == "--hosts" }) {
            out += "-H"
            out += ":" + strategy.domains.joinToString(" ")
        }
        if (strategy.ports.isNotEmpty() && args.none { it == "-V" || it == "--pf" }) {
            val ports = strategy.ports.filter { it in 1..65535 }.distinct().sorted()
            if (ports.size == 1) {
                out += "-V"
                out += ports[0].toString()
            } else if (ports.size > 1) {
                out += "-V"
                out += "${ports.first()}-${ports.last()}"
            }
        }
        return out
    }

    fun custom(args: String) = BaseStrategy(id = "cmd", name = UiText.get(R.string.ui_svoya_komanda), args = splitArgs(args))

    private fun expand(context: Context, command: String, sni: String): String {
        ensureAssets(context)
        return BasePlaceholders.expand(
            command = command,
            sni = sni,
            blobPath = { blobPath(context, it) },
            listPath = { listPath(context, it) },
        )
    }

    private fun ensureAssets(context: Context) {
        ensureBlobs(context)
        ensureLists(context)
    }

    private fun ensureLists(context: Context) {
        val dir = File(context.filesDir, LISTS_DIR)
        val assets = runCatching { context.assets.list(ASSET_LISTS)?.toList().orEmpty() }
            .getOrDefault(emptyList())
        if (dir.isDirectory && assets.isNotEmpty() && dir.list()?.size == assets.size) return
        dir.mkdirs()
        for (name in assets) {
            runCatching {
                context.assets.open("$ASSET_LISTS/$name").use { input ->
                    File(dir, name).outputStream().use { input.copyTo(it) }
                }
            }
        }
    }

    private fun listPath(context: Context, raw: String): String? {
        val name = raw.trim()
        if (name.isEmpty() || name.contains('/') || name.contains('\\') || name.contains("..")) return null
        val candidates = listOf(name, "$name.txt")
        for (candidate in candidates) {
            val out = File(File(context.filesDir, LISTS_DIR), candidate)
            if (out.isFile && out.length() > 0) return out.absolutePath
        }
        return null
    }

    private fun ensureBlobs(context: Context) {
        val dir = File(context.filesDir, BLOBS_DIR)
        val assets = runCatching { context.assets.list(ASSET_BLOBS)?.toList().orEmpty() }
            .getOrDefault(emptyList())
        if (dir.isDirectory && assets.isNotEmpty() && dir.list()?.size == assets.size) return
        dir.mkdirs()
        for (name in assets) {
            runCatching {
                context.assets.open("$ASSET_BLOBS/$name").use { input ->
                    File(dir, name).outputStream().use { input.copyTo(it) }
                }
            }
        }
    }

    private fun blobPath(context: Context, raw: String): String? {
        val name = raw.trim()
        if (name.isEmpty() || name.contains('/') || name.contains('\\') || name.contains("..")) return null
        val file = aliases[name.lowercase()]
            ?: aliases[name.lowercase().removeSuffix(".bin")]
            ?: name.takeIf { it.endsWith(".bin", true) }
            ?: "$name.bin"
        val out = File(File(context.filesDir, BLOBS_DIR), file)
        return if (out.isFile) out.absolutePath else null
    }
}
