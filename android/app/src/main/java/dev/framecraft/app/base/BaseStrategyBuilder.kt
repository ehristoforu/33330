package dev.framecraft.app.base

object BaseStrategyBuilder {
    val groups = StrategyStudioCatalog.groups
    val templates = StrategyStudioCatalog.templates

    fun validate(args: String): StrategyValidation = StrategyValidator.validate(args)

    fun validateTokens(rawTokens: List<String>): StrategyValidation = StrategyValidator.validateTokens(rawTokens)

    fun supportedTokens(rawTokens: List<String>): List<String> = StrategyValidator.supportedTokens(rawTokens)

    fun command(tokens: List<String>): String = sanitize(tokens).joinToString(" ")

    fun sanitize(tokens: List<String>): List<String> {
        val out = ArrayList<String>()
        tokens.forEach { t ->
            if (t.isNotBlank() && t != "desync" && t != "ciadpi") out += t
        }
        return out
    }

    fun templateToml(template: StrategyTemplate, existingIds: Set<String> = emptySet()): String {
        var id = template.id
        var suffix = 2
        while (id in existingIds) {
            id = "${template.id}-${suffix++}"
        }
        return BaseStrategies.formatToml(
            BaseStrategy(
                id = id,
                name = template.name,
                description = template.description,
                tags = listOf("custom"),
                protocol = "any",
                args = BaseStrategies.splitArgs(template.args),
                weight = 50,
            ),
        )
    }

    fun tomlFor(id: String, name: String, args: String): String? {
        val validation = validate(args)
        if (!validation.ok) return null
        val resolvedName = name.trim().ifBlank { id.trim() }
        val resolvedId = id.trim().ifBlank {
            resolvedName.lowercase().replace(Regex("[^a-z0-9а-яё]+"), "-").trim('-')
        }
        if (resolvedId.isBlank()) return null
        return BaseStrategies.formatToml(
            BaseStrategy(
                id = resolvedId,
                name = resolvedName,
                tags = listOf("custom"),
                protocol = "any",
                args = BaseStrategies.splitArgs(args),
            ),
        )
    }

    fun appendChip(current: String, chip: String): String {
        val original = BaseStrategies.splitArgs(current)
        val chipTokens = BaseStrategies.splitArgs(chip)
        val key = chipTokens.firstOrNull()?.let { optionKey(it) }.orEmpty()
        val kept = ArrayList<String>()
        var i = 0
        while (i < original.size) {
            val token = original[i]
            if (key.isNotEmpty() && optionKey(token) == key) {
                i += if (takesSeparateValue(token)) 2 else 1
                continue
            }
            kept += token
            i++
        }
        kept += chipTokens
        return kept.joinToString(" ")
    }

    private fun optionKey(token: String): String {
        if (token.startsWith("--")) return token.substringBefore('=')
        if (token.startsWith("-") && token.length >= 2) return "-${token[1]}"
        return token
    }

    private fun takesSeparateValue(token: String): Boolean {
        if (token.startsWith("--")) {
            return !token.contains('=') && token in StrategyValidator.longValueOptions
        }
        if (token.length == 2 && token[0] == '-') {
            return token[1] in StrategyValidator.shortValueOptions
        }
        return false
    }
}
