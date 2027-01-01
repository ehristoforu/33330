package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.Context
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.base.BaseDiagnostics
import dev.framecraft.app.base.BaseMlAnalyzer
import dev.framecraft.app.base.BaseStrategies
import dev.framecraft.app.base.BaseStrategy
import dev.framecraft.app.connect.BaseModeCatalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun pinBaseDomainRule(vm: AppViewModel, host: String, action: String): String {
    val rule = "$host=$action"
    vm.updateSettings { st ->
        val existing = st.engineDomainRules.split(',', '\n', ';').map { it.trim() }.filter { it.isNotEmpty() }
        val kept = existing.filterNot { it.substringBeforeLast('=', "").trim().equals(host, ignoreCase = true) }
        st.copy(engineDomainRules = (kept + rule).joinToString("\n"))
    }
    return UiText.get(R.string.ui_pravilo, host, action)
}

internal fun applyBaseMode(vm: AppViewModel, picked: String): String {
    vm.updateSettings { it.copy(baseMode = picked) }
    return UiText.get(R.string.ui_rezhim, BaseModeCatalog.label(picked))
}

internal suspend fun runBaseModeAction(label: String, block: suspend () -> String): String {
    val result = runCatching { withContext(Dispatchers.IO) { block() } }
    return result.getOrElse { "${label.removeSuffix("…")}: ${it.message ?: UiText.get(R.string.ui_oshibka_de6012)}" }
}

internal suspend fun runBaseDiagnostics(ctx: Context, target: BaseStrategy?, host: String): String = try {
    withContext(Dispatchers.IO) { BaseDiagnostics.run(ctx, target, host, 3500) }.text()
} catch (t: Throwable) {
    UiText.get(R.string.ui_oshibka_diagnostiki, t.message ?: t.javaClass.simpleName)
}

internal suspend fun loadBaseStrategies(ctx: Context): List<BaseStrategy> =
    withContext(Dispatchers.IO) {
        runCatching { BaseMlAnalyzer.refresh(ctx, probeReachability = false) }
        BaseStrategies.load(ctx).distinctBy { it.id }
    }
