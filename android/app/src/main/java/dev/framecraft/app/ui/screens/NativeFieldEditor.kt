package dev.framecraft.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.framecraft.app.carrier.NativeField
import dev.framecraft.app.carrier.NativeFieldKind
import dev.framecraft.app.carrier.NativeSchema
import dev.framecraft.app.data.Profile
import dev.framecraft.app.ui.components.HintText
import dev.framecraft.app.ui.components.ProtocolChip
import org.json.JSONObject
import kotlin.math.roundToInt

@Composable
fun NativeSchemaFields(
    profile: Profile,
    cfg: JSONObject,
    includeName: Boolean = true,
    onCfgChange: (JSONObject) -> Unit,
) {
    val fields = NativeSchema.fieldsFor(profile).filter { (includeName || it.key != "name") && it.visible(cfg) }
    var section = ""
    fields.forEach { field ->
        if (field.section != section) {
            section = field.section
            Text(
                field.section,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        key(field.key) {
            NativeFieldRow(profile, cfg, field, onCfgChange)
        }
    }
}

@Composable
private fun NativeFieldRow(
    profile: Profile,
    cfg: JSONObject,
    field: NativeField,
    onCfgChange: (JSONObject) -> Unit,
) {
    val value = NativeSchema.getString(cfg, field)
    fun update(newValue: String) {
        val copy = JSONObject(cfg.toString())
        NativeSchema.setString(copy, field, newValue)
        onCfgChange(copy)
    }
    when (field.kind) {
        NativeFieldKind.SLIDER -> {
            val values = NativeSchema.workerValues(profile, cfg)
            if (values.isNotEmpty()) {
                val index = NativeSchema.workerIndex(values, cfg.optInt(field.key, profile.workers))
                Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.fillMaxWidth()) {
                    Text(
                        "${field.title}: ${values[index]}",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (values.size > 1) {
                        Slider(
                            value = index.toFloat(),
                            onValueChange = { raw ->
                                val next = values[raw.roundToInt().coerceIn(values.indices)]
                                if (next != cfg.optInt(field.key, profile.workers)) {
                                    val copy = JSONObject(cfg.toString())
                                    copy.put(field.key, next)
                                    onCfgChange(copy)
                                }
                            },
                            valueRange = 0f..(values.size - 1).toFloat(),
                            steps = (values.size - 2).coerceAtLeast(0),
                        )
                    }
                    HintText(field.hint, maxLines = 2)
                }
            }
        }
        NativeFieldKind.BOOL -> {
            val checked = value.equals("true", true)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.fillMaxWidth()) {
                ProtocolChip(
                    label = "${field.title}: ${if (checked) "да" else "нет"}",
                    selected = checked,
                    modifier = Modifier.fillMaxWidth(),
                ) { update(if (checked) "false" else "true") }
                HintText(field.hint, maxLines = 2)
            }
        }
        NativeFieldKind.CHOICE -> {
            var open by remember(field.key) { mutableStateOf(false) }
            val selectedLabel = field.choices.firstOrNull { it.value == value }?.label ?: value.ifBlank { "—" }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
                Text(
                    field.title,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Box(modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = { open = true },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().height(46.dp),
                    ) { Text(selectedLabel, maxLines = 1) }
                    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                        field.choices.forEach { option ->
                            DropdownMenuItem(
                                text = { Text(option.label) },
                                onClick = {
                                    open = false
                                    update(option.value)
                                },
                            )
                        }
                    }
                }
                HintText(field.hint, maxLines = 2)
            }
        }
        else -> {
            var text by remember(profile.id, field.key) { mutableStateOf(value) }
            LaunchedEffect(value) {
                if (value != text) text = value
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { raw ->
                        val cleaned = if (field.kind == NativeFieldKind.NUMBER) {
                            raw.filter { it.isDigit() || it == '-' }
                        } else {
                            raw
                        }
                        text = cleaned
                        update(cleaned)
                    },
                    label = { Text(field.title) },
                    placeholder = { if (field.placeholder.isNotBlank()) Text(field.placeholder) },
                    visualTransformation = if (field.kind == NativeFieldKind.SECRET) {
                        PasswordVisualTransformation()
                    } else {
                        androidx.compose.ui.text.input.VisualTransformation.None
                    },
                    keyboardOptions = if (field.kind == NativeFieldKind.NUMBER || field.kind == NativeFieldKind.SLIDER) {
                        KeyboardOptions(keyboardType = KeyboardType.Number)
                    } else {
                        KeyboardOptions()
                    },
                    singleLine = field.kind == NativeFieldKind.TEXT ||
                        field.kind == NativeFieldKind.SECRET ||
                        field.kind == NativeFieldKind.NUMBER,
                    minLines = if (field.kind == NativeFieldKind.MULTILINE || field.kind == NativeFieldKind.JSON) 3 else 1,
                    modifier = Modifier.fillMaxWidth(),
                )
                HintText(field.hint, maxLines = 2)
            }
        }
    }
}
