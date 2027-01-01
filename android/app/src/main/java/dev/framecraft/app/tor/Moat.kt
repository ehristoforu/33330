package dev.framecraft.app.tor
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import IPtProxy.IPtProxy
import android.content.Context
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.Authenticator
import java.net.InetSocketAddress
import java.net.PasswordAuthentication
import java.net.Proxy
import java.util.concurrent.TimeUnit

object Moat {
    private const val BASE = "https://bridges.torproject.org/moat/circumvention/"
    private const val DEFAULT_MEEK_CONFIG = "url=https://1603026938.rsc.cdn77.org;front=www.phpmyadmin.net"
    private const val JSON_API = "application/vnd.api+json"
    private val TRANSPORTS = listOf(IPtProxy.Webtunnel, IPtProxy.Snowflake, IPtProxy.Obfs4)
    private val PREFERENCE = listOf(IPtProxy.Webtunnel, IPtProxy.Snowflake, IPtProxy.Obfs4, "meek")
    private const val USER_AGENT = "Mozilla/5.0 (Android 14; Mobile) FrameCraft"

    fun fetch(ctx: Context, allowMeek: Boolean = true, timeoutMs: Int = 20_000): Result<List<String>> =
        fetchSettings(ctx, allowMeek, timeoutMs).map { groups ->
            val lines = PREFERENCE.firstNotNullOfOrNull { key -> groups[key]?.takeIf { it.isNotEmpty() } }
                ?: throw IllegalStateException(UiText.get(R.string.ui_moat_ne_vernul_mostov))
            lines
        }

    fun fetchSettings(
        ctx: Context,
        allowMeek: Boolean = true,
        timeoutMs: Int = 20_000,
    ): Result<Map<String, List<String>>> = runCatching {
        val body = JSONObject()
            .put("country", JSONObject.NULL)
            .put("transports", JSONArray(TRANSPORTS))
            .toString()
        val text = withNetwork(ctx, timeoutMs, allowMeek) { client ->
            val settings = request(client, BASE + "settings", body)
            if (parse(settings).isEmpty()) request(client, BASE + "defaults", body) else settings
        }
        val groups = parse(text)
        if (groups.values.all { it.isEmpty() }) throw IllegalStateException(UiText.get(R.string.ui_moat_ne_vernul_mostov))
        groups
    }

    fun fetchBuiltin(ctx: Context): Result<JSONObject> = fetchSettings(ctx).map { groups ->
        val out = JSONObject()
        for ((key, lines) in groups) {
            if (lines.isNotEmpty()) out.put(key, JSONArray(lines))
        }
        out
    }

    private fun <T> withNetwork(
        ctx: Context,
        timeoutMs: Int,
        allowMeek: Boolean,
        block: (OkHttpClient) -> T,
    ): T {
        val direct = runCatching { block(directClient(timeoutMs)) }
        if (direct.isSuccess) return direct.getOrThrow()
        val directError = direct.exceptionOrNull() ?: IllegalStateException(UiText.get(R.string.ui_moat_ne_otvechaet))
        if (!allowMeek) {
            throw IllegalStateException(UiText.get(R.string.ui_moat_ne_otvechaet_56e480, directError.message ?: directError.javaClass.simpleName))
        }
        return runCatching { withMeek(ctx, timeoutMs, block) }.getOrElse { meekError ->
            throw IllegalStateException(
                UiText.get(R.string.ui_moat_ne_otvechaet_0a5435, directError.message ?: directError.javaClass.simpleName) +
                    "meek: ${meekError.message ?: meekError.javaClass.simpleName}",
            )
        }
    }

    private fun directClient(timeoutMs: Int): OkHttpClient {
        val timeout = timeoutMs.coerceIn(3_000, 12_000).toLong()
        return OkHttpClient.Builder()
            .connectTimeout(timeout, TimeUnit.MILLISECONDS)
            .readTimeout(timeout, TimeUnit.MILLISECONDS)
            .writeTimeout(timeout, TimeUnit.MILLISECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    private fun <T> withMeek(ctx: Context, timeoutMs: Int, block: (OkHttpClient) -> T): T {
        val controller = TorEngine.sharedController(ctx)
            ?: throw IllegalStateException(UiText.get(R.string.ui_iptproxy_ne_zapustilsya))
        runCatching { controller.stop(IPtProxy.MeekLite) }
        controller.start(IPtProxy.MeekLite, null)
        val port = waitPort(controller, IPtProxy.MeekLite, timeoutMs)
        if (port <= 0) throw IllegalStateException(UiText.get(R.string.ui_meek_ne_otkryl_port))

        val config = meekConfig(ctx)
        Authenticator.setDefault(object : Authenticator() {
            override fun getPasswordAuthentication(): PasswordAuthentication =
                PasswordAuthentication(config, "\u0000".toCharArray())
        })
        try {
            val timeout = timeoutMs.coerceIn(8_000, 20_000).toLong()
            val client = OkHttpClient.Builder()
                .proxy(Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", port)))
                .connectTimeout(timeout, TimeUnit.MILLISECONDS)
                .readTimeout(timeout, TimeUnit.MILLISECONDS)
                .writeTimeout(timeout, TimeUnit.MILLISECONDS)
                .build()
            return block(client)
        } finally {
            Authenticator.setDefault(null)
            runCatching { controller.stop(IPtProxy.MeekLite) }
        }
    }

    private fun meekConfig(ctx: Context): String {
        val line = BuiltinBridges.meek(ctx).firstOrNull() ?: return DEFAULT_MEEK_CONFIG
        val bridge = TorBridges.parse(line) ?: return DEFAULT_MEEK_CONFIG
        val url = bridge.url.takeIf { it.isNotBlank() } ?: return DEFAULT_MEEK_CONFIG
        val front = bridge.fronts.firstOrNull()
        return if (front.isNullOrBlank()) "url=$url" else "url=$url;front=$front"
    }

    private fun request(client: OkHttpClient, url: String, body: String): String {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Content-Type", JSON_API)
            .header("Accept", JSON_API)
            .post(body.toRequestBody(JSON_API.toMediaType()))
            .build()
        return client.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw IllegalStateException("Moat HTTP ${resp.code}")
            text
        }
    }

    private fun parse(text: String): Map<String, List<String>> {
        if (text.isBlank()) return emptyMap()
        val root = runCatching { JSONObject(text) }.getOrNull() ?: return emptyMap()
        val settings = root.optJSONArray("settings") ?: return emptyMap()
        val out = LinkedHashMap<String, MutableList<String>>()
        for (i in 0 until settings.length()) {
            val bridges = settings.optJSONObject(i)?.optJSONObject("bridges") ?: continue
            val type = normalizeType(bridges.optString("type"))
            val strings = bridges.optJSONArray("bridge_strings") ?: continue
            val lines = out.getOrPut(type) { mutableListOf() }
            for (j in 0 until strings.length()) {
                val line = strings.optString(j).trim()
                if (line.isNotEmpty() && line !in lines) lines.add(line)
            }
        }
        return out.filterValues { it.isNotEmpty() }
    }

    private fun normalizeType(type: String): String = when (type.lowercase()) {
        "meek", "meek_lite", "meek-azure" -> "meek"
        else -> type.lowercase()
    }

    private fun waitPort(controller: IPtProxy.Controller, name: String, timeoutMs: Int): Int {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            val port = controller.port(name).toInt()
            if (port in 1..65535) return port
            Thread.sleep(200)
        }
        return 0
    }
}
