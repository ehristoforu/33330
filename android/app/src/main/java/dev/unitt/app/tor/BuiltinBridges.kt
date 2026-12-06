package dev.unitt.app.tor

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * Встроенные мосты: asset плюс кэш, обновлённый из Moat (как в Orbot,
 * `cacheDir/updated-bridges.json`, TTL 2 дня).
 */
object BuiltinBridges {
    private const val ASSET = "builtin-bridges.json"
    private const val TTL_MS = 2L * 24 * 60 * 60 * 1000

    private fun cacheFile(ctx: Context) = File(ctx.cacheDir, "updated-bridges.json")

    fun isOutdated(ctx: Context): Boolean =
        System.currentTimeMillis() - cacheFile(ctx).lastModified() > TTL_MS

    fun strings(ctx: Context, key: String): List<String> {
        val array = read(ctx).optJSONArray(key) ?: return emptyList()
        return (0 until array.length()).map { array.optString(it).trim() }.filter { it.isNotBlank() }
    }

    fun snowflake(ctx: Context): List<String> = strings(ctx, "snowflake")
    fun obfs4(ctx: Context): List<String> = strings(ctx, "obfs4")
    fun meek(ctx: Context): List<String> = strings(ctx, "meek")
    fun webtunnel(ctx: Context): List<String> = strings(ctx, "webtunnel")

    /** Обновляет кэш из Moat. Вызывать с фонового потока. */
    fun refreshFromMoat(ctx: Context): Result<Unit> = runCatching {
        val fresh = Moat.fetchBuiltin(ctx).getOrThrow()
        store(ctx, merge(read(ctx), fresh))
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
            if (value is org.json.JSONArray && value.length() > 0) out.put(key, value)
        }
        return out
    }

    private fun store(ctx: Context, json: JSONObject) {
        runCatching { cacheFile(ctx).writeText(json.toString()) }
    }
}
