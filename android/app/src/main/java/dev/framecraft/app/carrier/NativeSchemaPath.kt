package dev.framecraft.app.carrier
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import dev.framecraft.app.data.Profile
import org.json.JSONArray
import org.json.JSONObject

internal fun putPath(cfg: JSONObject, path: String, value: Any) {
    if ('.' !in path) {
        cfg.put(path, value)
        return
    }
    val parts = path.split('.')
    var current = cfg
    for (i in 0 until parts.size - 1) {
        val next = current.optJSONObject(parts[i])
        if (next == null) {
            val created = JSONObject()
            current.put(parts[i], created)
            current = created
        } else {
            current = next
        }
    }
    current.put(parts.last(), value)
}

internal fun removePath(cfg: JSONObject, path: String) {
    if ('.' !in path) {
        cfg.remove(path)
        return
    }
    val parts = path.split('.')
    var current = cfg
    for (i in 0 until parts.size - 1) {
        current = current.optJSONObject(parts[i]) ?: return
    }
    current.remove(parts.last())
}

internal fun fillText(cfg: JSONObject, key: String, value: String) {
    if (value.isBlank()) return
    val existing = if ('.' in key) NativeSchema.getPath(cfg, key)?.toString() else cfg.optString(key)
    if (existing.isNullOrBlank()) putPath(cfg, key, value)
}

internal fun fillHashes(cfg: JSONObject, invite: String) {
    if (invite.isBlank()) return
    val existing = NativeSchema.getPath(cfg, "hashes")
    val empty = when (existing) {
        null -> true
        is JSONArray -> existing.length() == 0
        is String -> existing.isBlank()
        else -> false
    }
    if (empty) {
        cfg.put("hashes", JSONArray(invite.split('\n', ',', ' ', ';').map { it.trim() }.filter { it.isNotEmpty() }))
    }
}

internal fun defaults(cfg: JSONObject, key: String, value: Any) {
    if (!cfg.has(key)) cfg.put(key, value)
}

internal fun defaultValue(cfg: JSONObject, key: String, value: Any) {
    if (!cfg.has(key) || cfg.opt(key) == null || cfg.optString(key).isBlank()) cfg.put(key, value)
}
