package dev.framecraft.app.carrier
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import dev.framecraft.app.data.Profile
import org.json.JSONArray
import org.json.JSONObject

enum class NativeFieldKind { TEXT, SECRET, MULTILINE, NUMBER, BOOL, CHOICE, JSON, SLIDER }

data class NativeChoice(val value: String, val label: String)

data class NativeField(
    val key: String,
    val title: String,
    val kind: NativeFieldKind = NativeFieldKind.TEXT,
    val section: String = UiText.get(R.string.ui_osnovnoe),
    val hint: String = "",
    val placeholder: String = "",
    val choices: List<NativeChoice> = emptyList(),
    val defaultValue: String = "",
    val array: Boolean = false,
    val booleanValue: Boolean = false,
    val min: Int? = null,
    val max: Int? = null,
    val visible: (JSONObject) -> Boolean = { true },
)

internal fun text(
    key: String,
    title: String,
    section: String = UiText.get(R.string.ui_osnovnoe),
    hint: String = "",
    placeholder: String = "",
    default: String = "",
    visible: (JSONObject) -> Boolean = { true },
) = NativeField(
    key = key,
    title = title,
    kind = NativeFieldKind.TEXT,
    section = section,
    hint = hint,
    placeholder = placeholder,
    defaultValue = default,
    visible = visible,
)

internal fun secret(
    key: String,
    title: String,
    section: String = UiText.get(R.string.ui_osnovnoe),
    hint: String = "",
    visible: (JSONObject) -> Boolean = { true },
) = NativeField(key, title, NativeFieldKind.SECRET, section, hint, visible = visible)

internal fun multiline(
    key: String,
    title: String,
    section: String = UiText.get(R.string.ui_osnovnoe),
    hint: String = "",
    placeholder: String = "",
    array: Boolean = false,
    visible: (JSONObject) -> Boolean = { true },
) = NativeField(key, title, NativeFieldKind.MULTILINE, section, hint, placeholder, array = array, visible = visible)

internal fun number(
    key: String,
    title: String,
    section: String = UiText.get(R.string.ui_osnovnoe),
    hint: String = "",
    default: String = "",
    min: Int? = null,
    max: Int? = null,
    visible: (JSONObject) -> Boolean = { true },
) = NativeField(key, title, NativeFieldKind.NUMBER, section, hint, defaultValue = default, min = min, max = max, visible = visible)

internal fun boolField(
    key: String,
    title: String,
    section: String = UiText.get(R.string.ui_osnovnoe),
    hint: String = "",
    default: Boolean = false,
    visible: (JSONObject) -> Boolean = { true },
) = NativeField(key, title, NativeFieldKind.BOOL, section, hint, defaultValue = default.toString(), visible = visible)

internal fun boolChoice(
    key: String,
    title: String,
    section: String,
    options: List<Pair<String, String>>,
    hint: String = "",
    visible: (JSONObject) -> Boolean = { true },
) = NativeField(
    key = key,
    title = title,
    kind = NativeFieldKind.CHOICE,
    section = section,
    hint = hint,
    choices = options.map { NativeChoice(it.first, it.second) },
    defaultValue = options.firstOrNull()?.first.orEmpty(),
    booleanValue = true,
    visible = visible,
)

internal fun choice(
    key: String,
    title: String,
    section: String = UiText.get(R.string.ui_osnovnoe),
    options: List<Pair<String, String>>,
    default: String = "",
    hint: String = "",
    visible: (JSONObject) -> Boolean = { true },
) = NativeField(
    key = key,
    title = title,
    kind = NativeFieldKind.CHOICE,
    section = section,
    hint = hint,
    choices = options.map { NativeChoice(it.first, it.second) },
    defaultValue = default.ifBlank { options.firstOrNull()?.first.orEmpty() },
    visible = visible,
)

internal fun jsonField(
    key: String,
    title: String,
    section: String = UiText.get(R.string.ui_dopolnitelno),
    hint: String = "",
    visible: (JSONObject) -> Boolean = { true },
) = NativeField(key, title, NativeFieldKind.JSON, section, hint, visible = visible)

internal fun slider(key: String, title: String, section: String, hint: String = "") =
    NativeField(key, title, NativeFieldKind.SLIDER, section, hint)

internal fun choices(vararg values: Pair<String, String>) = values.toList()

internal fun stringAt(cfg: JSONObject, path: String, default: String = ""): String =
    NativeSchema.getPath(cfg, path)?.toString() ?: default

internal fun schemaTeams(cfg: JSONObject): Boolean {
    if (cfg.has("prefer_teams")) return cfg.optBoolean("prefer_teams", false)
    return cfg.optString("vk_auth") == "teams" ||
        cfg.optBoolean("teams", false) ||
        cfg.optString("provider") == "teams"
}
