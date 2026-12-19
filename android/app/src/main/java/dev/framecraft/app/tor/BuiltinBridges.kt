package dev.framecraft.app.tor

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

object BuiltinBridges {
    private const val ASSET = "builtin-bridges.json"
    private const val TTL_MS = 2L * 24 * 60 * 60 * 1000

    private fun cacheFile(ctx: Context) = File(ctx.cacheDir, "updated-bridges.json")

    fun isOutdated(ctx: Context): Boolean {
        val file = cacheFile(ctx)
        return !file.isFile || System.currentTimeMillis() - file.lastModified() > TTL_MS
    }

    fun strings(ctx: Context, key: String): List<String> {
        val array = read(ctx).optJSONArray(key) ?: return emptyList()
        return (0 until array.length()).map { array.optString(it).trim() }.filter { it.isNotBlank() }
    }

    fun snowflake(ctx: Context): List<String> = strings(ctx, "snowflake")
    fun obfs4(ctx: Context): List<String> = strings(ctx, "obfs4")
    fun meek(ctx: Context): List<String> = strings(ctx, "meek")
    fun webtunnel(ctx: Context): List<String> = strings(ctx, "webtunnel")

    fun refreshFromMoat(ctx: Context): Result<Unit> = runCatching {
        val fresh = Moat.fetchSettings(ctx).getOrThrow()
        val extra = JSONObject()
        for ((key, lines) in fresh) {
            if (lines.isNotEmpty()) extra.put(key, JSONArray(lines))
        }
        if (extra.length() == 0) throw IllegalStateException("Moat не вернул мостов")
        store(ctx, merge(read(ctx), extra))
    }

    fun markChecked(ctx: Context) {
        runCatching { store(ctx, read(ctx)) }
    }

    private fun read(ctx: Context): JSONObject {
        val asset = runCatching {
            JSONObject(ctx.assets.open(ASSET).bufferedReader().readText())
        }.getOrDefault(JSONObject())
        val cached = runCatching {
            JSONObject(cacheFile(ctx).readText())
        }.getOrNull() ?: return asset
        return merge(asset, cached)
    }

    private fun merge(base: JSONObject, extra: JSONObject): JSONObject {
        val out = JSONObject(base.toString())
        val keys = extra.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val value = extra.opt(key)
            if (value is JSONArray && value.length() > 0) out.put(key, value)
        }
        return out
    }

    private fun store(ctx: Context, json: JSONObject) {
        runCatching {
            cacheFile(ctx).parentFile?.mkdirs()
            cacheFile(ctx).writeText(json.toString())
        }
    }
}
