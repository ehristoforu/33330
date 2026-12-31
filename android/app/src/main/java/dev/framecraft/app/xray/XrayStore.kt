package dev.framecraft.app.xray

import android.content.Context
import org.json.JSONObject
import java.io.File

class XrayStore(context: Context) {
    private val appContext = context.applicationContext ?: context
    private val dir = File(appContext.filesDir, "xray")
    private val file = File(dir, "xray_subscriptions.json")
    private val libraryFile = File(dir, "ray_library.json")
    private val prefs = appContext.getSharedPreferences("framecraft_xray_prefs", Context.MODE_PRIVATE)

    fun load(): XrayCache {
        if (!file.exists()) return XrayCache()
        return runCatching { XrayCache.fromJson(JSONObject(file.readText(Charsets.UTF_8))) }
            .getOrElse { XrayCache() }
    }

    @Synchronized
    fun save(cache: XrayCache): Boolean {
        return runCatching {
            if (!dir.exists()) dir.mkdirs()
            val temp = File(dir, "xray_subscriptions.json.tmp")
            temp.writeText(cache.toJson().toString(), Charsets.UTF_8)
            runCatching {
                temp.setReadable(false, false)
                temp.setWritable(false, false)
                temp.setReadable(true, true)
                temp.setWritable(true, true)
            }
            if (!temp.renameTo(file)) {
                file.writeText(cache.toJson().toString(), Charsets.UTF_8)
                temp.delete()
            }
            true
        }.getOrDefault(false)
    }

    fun loadLibrary(): RayLibrary {
        if (!libraryFile.exists()) return RayLibrary()
        return runCatching {
            val raw = libraryFile.readText(Charsets.UTF_8)
            val obj = JSONObject(raw)
            val source = if (obj.has("enc")) {
                val plain = RayVault.decrypt(raw) ?: return RayLibrary()
                JSONObject(plain)
            } else {
                obj
            }
            RayLibrary.fromJson(source)
        }.getOrElse { RayLibrary() }
    }

    @Synchronized
    fun saveLibrary(library: RayLibrary): Boolean {
        return runCatching {
            if (!dir.exists()) dir.mkdirs()
            val json = library.toJson().toString()
            val payload = RayVault.encrypt(json) ?: json
            val temp = File(dir, "ray_library.json.tmp")
            temp.writeText(payload, Charsets.UTF_8)
            runCatching {
                temp.setReadable(false, false)
                temp.setWritable(false, false)
                temp.setReadable(true, true)
                temp.setWritable(true, true)
            }
            if (!temp.renameTo(libraryFile)) {
                libraryFile.writeText(payload, Charsets.UTF_8)
                temp.delete()
            }
            true
        }.getOrDefault(false)
    }

    fun loadProbeIndex(): Int = prefs.getInt(KEY_PROBE_URL, 0).coerceIn(0, XrayProbeSelector.urls.size - 1)

    fun saveProbeIndex(index: Int) {
        prefs.edit().putInt(KEY_PROBE_URL, index.coerceIn(0, XrayProbeSelector.urls.size - 1)).apply()
    }

    companion object {
        private const val KEY_PROBE_URL = "probe_url_index"
    }
}
