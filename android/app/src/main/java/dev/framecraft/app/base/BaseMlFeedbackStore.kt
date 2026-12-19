package dev.framecraft.app.base

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

object BaseMlFeedbackStore {
    private const val FILE = "base_ml_feedback.json"
    private const val MAX_ITEMS = 64

    fun record(context: Context, template: String, result: BaseProbeResult) {
        if (template.isBlank()) return
        val list = (load(context) + BaseMlFeedback(template, result.ok, result.pqOk, result.ms))
            .takeLast(MAX_ITEMS)
        runCatching {
            val arr = JSONArray()
            list.forEach {
                arr.put(
                    JSONObject()
                        .put("template", it.template)
                        .put("ok", it.ok)
                        .put("pqOk", it.pqOk)
                        .put("ms", it.ms),
                )
            }
            File(context.filesDir, FILE).writeText(arr.toString())
        }
    }

    fun load(context: Context): List<BaseMlFeedback> {
        val text = runCatching { File(context.filesDir, FILE).takeIf { it.isFile }?.readText() }
            .getOrNull() ?: return emptyList()
        val arr = runCatching { JSONArray(text) }.getOrNull() ?: return emptyList()
        val out = ArrayList<BaseMlFeedback>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val template = o.optString("template")
            if (template.isBlank()) continue
            out += BaseMlFeedback(template, o.optBoolean("ok"), o.optBoolean("pqOk"), o.optLong("ms"))
        }
        return out
    }

    fun clear(context: Context) {
        runCatching { File(context.filesDir, FILE).delete() }
    }
}
