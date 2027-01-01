package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import dev.framecraft.app.ui.components.tactileClick

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.base.BaseStrategies
import dev.framecraft.app.base.BaseStrategy
import dev.framecraft.app.base.BaseStrategyBuilder
import dev.framecraft.app.base.BaseToml
import dev.framecraft.app.ui.components.ProtocolChip

@Composable
fun StrategyCreateDialog(
    vm: AppViewModel,
    onDismiss: () -> Unit,
    onCreate: (String) -> Boolean,
    onPickFile: () -> Unit,
    engineBusy: Boolean = false,
    probeHost: String = "www.google.com",
    existingCount: Int = 0,
    onSelectSaved: (BaseStrategy) -> Unit = {},
) {
    var mode by remember { mutableStateOf("constructor") }
    var tomlText by remember { mutableStateOf("") }
    var id by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var tags by remember { mutableStateOf("") }
    var protocol by remember { mutableStateOf("tls") }
    var sni by remember { mutableStateOf("") }
    var args by remember { mutableStateOf("") }
    var weight by remember { mutableStateOf("0") }
    var enabled by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf("") }
    var showTemplates by remember { mutableStateOf(false) }
    var showHelp by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    val validation = remember(args) { BaseStrategyBuilder.validate(args) }
    val argTokens = remember(args) { BaseStrategies.splitArgs(args) }

    fun candidate(): BaseStrategy? {
        if (!validation.ok) {
            error = validation.errors.firstOrNull() ?: UiText.get(R.string.ui_proverte_argumenty)
            return null
        }
        val resolvedName = name.trim().ifBlank { id.trim() }.ifBlank { UiText.get(R.string.ui_svoya_strategiya) }
        val resolvedId = id.trim().ifBlank {
            resolvedName.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), "-").trim('-')
        }.ifBlank { "custom" }
        return BaseStrategy(
            id = resolvedId,
            name = resolvedName,
            description = description.trim(),
            tags = tags.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() },
            protocol = protocol,
            sni = sni.trim(),
            weight = weight.toIntOrNull() ?: 0,
            args = argTokens,
            enabled = enabled,
        )
    }

    fun candidateForTest(): BaseStrategy? {
        if (argTokens.isEmpty()) return null
        val resolvedName = name.trim().ifBlank { id.trim() }.ifBlank { UiText.get(R.string.ui_svoya_strategiya) }
        val resolvedId = id.trim().ifBlank {
            resolvedName.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), "-").trim('-')
        }.ifBlank { "custom-test" }
        return BaseStrategy(
            id = resolvedId,
            name = resolvedName,
            description = description.trim(),
            tags = tags.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() },
            protocol = protocol,
            sni = sni.trim().ifBlank { probeHost },
            weight = weight.toIntOrNull() ?: 0,
            args = argTokens,
            enabled = enabled,
        )
    }

    fun save(text: String): Boolean {
        val ok = onCreate(text)
        if (ok) {
            val savedIds = BaseStrategies.parseToml(text).map { it.id }.toSet()
            BaseStrategies.load(ctx).filter { it.id in savedIds }.forEach(onSelectSaved)
        }
        return ok
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(UiText.get(R.string.ui_sozdat_strategiyu)) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 500.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    ProtocolChip(UiText.get(R.string.ui_konstruktor), mode == "constructor", modifier = Modifier.weight(1f)) { mode = "constructor" }
                    ProtocolChip("TOML", mode == "paste", modifier = Modifier.weight(1f)) { mode = "paste" }
                }
                if (mode == "constructor") {
                    Text(
                        UiText.get(R.string.ui_sohraneno, existingCount, BaseStrategies.MAX_USER_STRATEGIES),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(id, { id = it }, label = { Text("id") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(name, { name = it }, label = { Text(UiText.get(R.string.ui_nazvanie)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(description, { description = it }, label = { Text(UiText.get(R.string.ui_opisanie)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(tags, { tags = it }, label = { Text(UiText.get(R.string.ui_tegi_cherez_zapyatuyu)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        listOf("tls", "quic", "any").forEach { p ->
                            ProtocolChip(p, protocol == p, modifier = Modifier.weight(1f)) { protocol = p }
                        }
                    }
                    OutlinedTextField(sni, { sni = it }, label = { Text("SNI") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(
                        args,
                        { args = it; error = "" },
                        label = { Text(UiText.get(R.string.ui_argumenty)) },
                        placeholder = { Text("-s1+s -d3+s --autottl 2:3-12") },
                        modifier = Modifier.fillMaxWidth(),
                        maxLines = 4,
                    )
                    if (validation.errors.isNotEmpty()) {
                        Text(validation.errors.joinToString("\n"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(onClick = { showTemplates = !showTemplates }, modifier = Modifier.weight(1f)) {
                            Text(UiText.get(R.string.ui_shablony))
                        }
                        OutlinedButton(onClick = { showHelp = !showHelp }, modifier = Modifier.weight(1f)) {
                            Text(UiText.get(R.string.ui_spravka))
                        }
                    }
                    if (showTemplates) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            BaseStrategyBuilder.templates.forEach { template ->
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .tactileClick {
                                            args = template.args
                                            if (name.isBlank()) name = template.name
                                            if (description.isBlank()) description = template.description
                                            error = ""
                                            showTemplates = false
                                        }
                                        .padding(vertical = 5.dp),
                                ) {
                                    Text(template.name, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                    if (showHelp) {
                        Text(
                            UiText.get(R.string.ui_split_disorder_s_d_o_q_r_yakorya_h_sd_sl_nm_se_h) +
                                UiText.get(R.string.ui_imitatsiya_f_t_q_o_l_n_chameleon_autottl_disorde) +
                                UiText.get(R.string.ui_razdelenie_hosta_hostfakesplit_midsld_disorder_h) +
                                UiText.get(R.string.ui_okno_16kb_w_wssize_anti_16kb_y_rcvbuf_mss_circul) +
                                UiText.get(R.string.ui_parametry_k_h_v_a_l_t_n_new),
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    BaseStrategyBuilder.groups.forEach { group ->
                        Text(group.title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                        group.chips.chunked(3).forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
                                row.forEach { chip ->
                                    val chipTokens = remember(chip.value) { BaseStrategies.splitArgs(chip.value) }
                                    ProtocolChip(
                                        chip.label,
                                        argTokens.containsAll(chipTokens) && chipTokens.isNotEmpty(),
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        args = BaseStrategyBuilder.appendChip(args, chip.value)
                                        error = ""
                                    }
                                }
                                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            weight,
                            { weight = it.filter { c -> c.isDigit() || c == '-' } },
                            label = { Text(UiText.get(R.string.ui_ves)) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        Checkbox(checked = enabled, onCheckedChange = { enabled = it })
                        Text(UiText.get(R.string.ui_vkl_574f7b), style = MaterialTheme.typography.bodySmall)
                    }
                    BaseStrategyTestControl(
                        vm = vm,
                        strategyProvider = { candidateForTest() },
                        engineBusy = engineBusy,
                    )
                } else {
                    OutlinedTextField(
                        tomlText,
                        { tomlText = it },
                        label = { Text("TOML [[strategy]]") },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 140.dp),
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        maxLines = 8,
                    )
                    OutlinedButton(onClick = onPickFile, modifier = Modifier.fillMaxWidth()) { Text(UiText.get(R.string.ui_vybrat_fayl)) }
                }
                if (error.isNotBlank()) {
                    Text(error, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val text = if (mode == "paste") {
                    val entries = BaseToml.parse(tomlText)["strategy"] as? List<*>
                    if (entries.isNullOrEmpty()) {
                        error = UiText.get(R.string.ui_v_tekste_net_strategy_s_id)
                        null
                    } else tomlText
                } else {
                    if (!validation.ok) {
                        error = validation.errors.firstOrNull() ?: UiText.get(R.string.ui_proverte_argumenty)
                        null
                    } else candidate()?.let { BaseStrategies.formatToml(it) }
                }
                if (text != null) {
                    if (save(text)) onDismiss() else error = UiText.get(R.string.ui_ne_udalos_sohranit_strategiyu)
                }
            }) { Text(UiText.get(R.string.ui_sohranit)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(UiText.get(R.string.ui_otmena)) } },
    )
}
