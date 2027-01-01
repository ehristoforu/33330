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
    private const val DYNAMIC_FILE = "base_dynamic.toml"
    private const val AUTOPILOT_FILE = "base_autopilot.toml"
    private const val USER_FILE = "strategies.toml"
    const val MAX_USER_STRATEGIES = 32

    @Volatile private var cache: List<BaseStrategy>? = null

    fun load(context: Context): List<BaseStrategy> {
        cache?.let { return it }
        val builtin = runCatching {
            context.assets.list("").orEmpty()
                .filter { it.endsWith(".toml") }
                .sorted()
                .flatMap { name -> parseBaseStrategies(context.assets.open(name).bufferedReader().use { it.readText() }) }
        }.getOrNull().orEmpty()
        val user = runCatching { File(context.filesDir, USER_FILE).takeIf { it.isFile }?.readText() }
            .getOrNull()?.let { parseBaseStrategies(it) }.orEmpty().filterNot { BaseCatalog.isReserve(it) }
        val dynamic = runCatching { File(context.filesDir, DYNAMIC_FILE).takeIf { it.isFile }?.readText() }
            .getOrNull()?.let { parseBaseStrategies(it) }.orEmpty()
        val autopilot = runCatching { File(context.filesDir, AUTOPILOT_FILE).takeIf { it.isFile }?.readText() }
            .getOrNull()?.let { parseBaseStrategies(it) }.orEmpty()
        val merged = linkedMapOf<String, BaseStrategy>()
        BaseBuiltins.presets().forEach { merged[it.id] = it }
        builtin.forEach { merged[it.id] = it.copy(args = BaseBuiltins.withYoutubeCoverage(it.args)) }
        dynamic.forEach { merged[it.id] = it.copy(args = BaseBuiltins.withYoutubeCoverage(it.args)) }
        autopilot.forEach { merged[it.id] = it.copy(args = BaseBuiltins.withYoutubeCoverage(it.args)) }
        user.forEach { merged[it.id] = it }
        val list = merged.values.toList().distinctBy { it.id }.takeUnless { it.isEmpty() }
            ?: loadLegacyBaseStrategies(context).distinctBy { it.id }
        cache = list
        return list
    }

    fun saveDynamic(context: Context, strategy: BaseStrategy?) {
        val file = File(context.filesDir, DYNAMIC_FILE)
        runCatching {
            if (strategy == null) file.delete() else file.writeText(formatBaseStrategyToml(strategy))
        }
        reload()
    }

    fun dynamic(context: Context): BaseStrategy? =
        runCatching { File(context.filesDir, DYNAMIC_FILE).takeIf { it.isFile }?.readText() }
            .getOrNull()?.let { parseBaseStrategies(it).firstOrNull { s -> s.id == BaseMlAnalyzer.DYNAMIC_ID } }
            ?.let { it.copy(args = BaseBuiltins.withYoutubeCoverage(it.args)) }


    fun saveAutopilot(context: Context, strategy: BaseStrategy) {
        val file = File(context.filesDir, AUTOPILOT_FILE)
        runCatching { file.writeText(formatBaseStrategyToml(strategy)) }
        reload()
    }

    fun autopilot(context: Context): BaseStrategy? =
        runCatching { File(context.filesDir, AUTOPILOT_FILE).takeIf { it.isFile }?.readText() }
            .getOrNull()?.let { parseBaseStrategies(it) }?.firstOrNull()

    fun clearAutopilot(context: Context) {
        runCatching { File(context.filesDir, AUTOPILOT_FILE).delete() }
        reload()
    }

    fun saveUser(context: Context, text: String): Int {
        val parsed = parseBaseStrategies(text).filterNot { BaseCatalog.isReserve(it) }
        if (parsed.isEmpty()) return 0
        val file = File(context.filesDir, USER_FILE)
        val existing = if (file.isFile) runCatching { parseBaseStrategies(file.readText()) }.getOrDefault(emptyList()) else emptyList()
        val ids = parsed.map { it.id }.toSet()
        val merged = existing.filterNot { it.id in ids || BaseCatalog.isReserve(it) } + parsed
        val limited = if (merged.size > MAX_USER_STRATEGIES) merged.takeLast(MAX_USER_STRATEGIES) else merged
        file.writeText(limited.joinToString("\n\n") { formatBaseStrategyToml(it) } + "\n")
        reload()
        val savedIds = limited.map { it.id }.toSet()
        return parsed.count { it.id in savedIds }
    }

    fun userStrategies(context: Context): List<BaseStrategy> =
        runCatching { File(context.filesDir, USER_FILE).takeIf { it.isFile }?.readText() }
            .getOrNull()?.let { parseBaseStrategies(it) }.orEmpty().filterNot { BaseCatalog.isReserve(it) }

    fun exportJson(strategies: List<BaseStrategy>): String = exportBaseStrategiesJson(strategies)

    fun importJson(text: String): List<BaseStrategy> = importBaseStrategiesJson(text)

    fun exportUserJson(context: Context): String = exportJson(userStrategies(context))

    fun importUserJson(context: Context, text: String): Int {
        val strategies = importJson(text)
        if (strategies.isEmpty()) return 0
        return saveUser(context, strategies.joinToString("\n\n") { formatBaseStrategyToml(it) })
    }

    fun formatToml(s: BaseStrategy): String = formatBaseStrategyToml(s)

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

    fun parseToml(text: String): List<BaseStrategy> = parseBaseStrategies(text)

    fun splitArgs(command: String): List<String> = splitBaseStrategyArgs(command)

    fun argsFor(
        context: Context,
        strategy: BaseStrategy,
        host: String,
        port: Int,
        sni: String = "www.google.com",
    ): Array<String> = baseStrategyArgs(context, strategy, host, port, sni)

    fun custom(args: String) = BaseStrategy(id = "cmd", name = UiText.get(R.string.ui_svoya_komanda), args = splitBaseStrategyArgs(args))
}
