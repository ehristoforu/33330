package dev.framecraft.app.base
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

data class StrategyChip(val label: String, val value: String)
data class StrategyChipGroup(val title: String, val chips: List<StrategyChip>)
data class StrategyTemplate(val id: String, val name: String, val args: String, val description: String)

object StrategyStudioCatalog {
    val groups: List<StrategyChipGroup> = strategyStudioGroups

    val templates: List<StrategyTemplate> = strategyStudioTemplates
}
