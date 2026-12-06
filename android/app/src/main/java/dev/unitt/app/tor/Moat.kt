package dev.unitt.app.tor

import IPtProxy.IPtProxy
import android.content.Context
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.Authenticator
import java.net.InetSocketAddress
import java.net.PasswordAuthentication
import java.net.Proxy
import java.util.concurrent.TimeUnit

/**
 * Авто-конфигурация мостов через Moat — тот же путь, что в Orbot:
 * запрос уходит через meek-туннель к bridges.torproject.org/moat,
 * сервер отдаёт мосты, подходящие для страны.
 */
object Moat {
    private const val BASE = "https://bridges.torproject.org/moat/circumvention/"
    private const val MEEK_CONFIG = "url=https://1723079976.rsc.cdn77.org;front=www.phpmyadmin.net"
    private const val JSON_API = "application/vnd.api+json"

    fun fetch(ctx: Context): Result<List<String>> = runCatching {
        val text = withMeek(ctx, 20_000) { client ->
            val body = JSONObject()
                .put("country", JSONObject.NULL)
                .put(
                    "transports",
                    org.json.JSONArray(
                        listOf(IPtProxy.Webtunnel, IPtProxy.Snowflake, IPtProxy.Obfs4),
                    ),
                )
                .toString()
            val settings = request(client, BASE + "settings", body)
            if (parse(settings).isEmpty()) request(client, BASE + "defaults", body) else settings
        }
        val lines = parse(text)
        if (lines.isEmpty()) throw IllegalStateException("Moat не вернул мостов")
        lines
    }

    /** Обновление встроенных мостов: GET /builtin, сырой JSON как у Orbot. */
    fun fetchBuiltin(ctx: Context): Result<JSONObject> = runCatching {
        val text = withMeek(ctx, 12_000) { client ->
            val req = Request.Builder()
                .url(BASE + "builtin")
                .header("Accept", JSON_API)
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw IllegalStateException("Moat HTTP ${resp.code}")
                body
            }
        }
        JSONObject(text)
    }

    private fun <T> withMeek(ctx: Context, timeoutMs: Int, block: (OkHttpClient) -> T): T {
        val controller = TorEngine.sharedController(ctx)
            ?: throw IllegalStateException("IPtProxy не инициализировался")
        runCatching { controller.stop(IPtProxy.MeekLite) }
        controller.start(IPtProxy.MeekLite, null)
        val port = waitPort(controller, IPtProxy.MeekLite, timeoutMs)
        if (port <= 0) throw IllegalStateException("meek не открыл порт")

        Authenticator.setDefault(object : Authenticator() {
            override fun getPasswordAuthentication(): PasswordAuthentication =
                PasswordAuthentication(MEEK_CONFIG, "\u0000".toCharArray())
        })
        try {
            val client = OkHttpClient.Builder()
                .proxy(Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", port)))
                .connectTimeout(30, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .build()
            return block(client)
        } finally {
            Authenticator.setDefault(null)
            runCatching { controller.stop(IPtProxy.MeekLite) }
        }
    }

    private fun request(client: OkHttpClient, url: String, body: String): String {
        val req = Request.Builder()
            .url(url)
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

    private fun parse(text: String): List<String> {
        if (text.isBlank()) return emptyList()
        val root = runCatching { JSONObject(text) }.getOrNull() ?: return emptyList()
        val settings = root.optJSONArray("settings") ?: return emptyList()
        val webtunnel = mutableListOf<String>()
        val other = mutableListOf<String>()
        for (i in 0 until settings.length()) {
            val bridge = settings.optJSONObject(i)?.optJSONObject("bridges") ?: continue
            val type = bridge.optString("type")
            val strings = bridge.optJSONArray("bridge_strings") ?: continue
            for (j in 0 until strings.length()) {
                val line = strings.optString(j).trim()
                if (line.isEmpty()) continue
                if (type == IPtProxy.Webtunnel) webtunnel.add(line) else other.add(line)
            }
        }
        return if (webtunnel.isNotEmpty()) webtunnel else other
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
