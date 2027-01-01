package dev.framecraft.app.connect
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

data class DohProvider(val id: String, val name: String, val url: String)

data class DohAnswer(val address: String, val provider: String)

object DohProviders {
    val all = listOf(
        DohProvider("cloudflare", "Cloudflare", "https://cloudflare-dns.com/dns-query"),
        DohProvider("google", "Google", "https://dns.google/resolve"),
        DohProvider("quad9", "Quad9", "https://dns.quad9.net:5053/dns-query"),
        DohProvider("adguard", "AdGuard", "https://dns.adguard-dns.com/dns-query"),
        DohProvider("mullvad", "Mullvad", "https://dns.mullvad.net/dns-query"),
        DohProvider("yandex", "Yandex", "https://common.dot.dns.yandex.net/dns-query"),
    )

    fun byId(id: String): DohProvider? = all.firstOrNull { it.id == id }
}

object DohJson {
    fun parse(text: String): List<String> {
        val root = runCatching { JSONObject(text) }.getOrNull() ?: return emptyList()
        val answers = root.optJSONArray("Answer") ?: return emptyList()
        return (0 until answers.length()).mapNotNull { i ->
            val a = answers.optJSONObject(i) ?: return@mapNotNull null
            if (a.optInt("type") != 1 && a.optInt("type") != 28) return@mapNotNull null
            a.optString("data").takeIf { Cidr.isIpv4(it) || Cidr.isIpv6(it) }
        }
    }
}

class CircuitBreaker(
    private val failures: Int = 2,
    private val cooldownMs: Long = 60_000,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private data class State(var count: Int = 0, var openUntil: Long = 0)

    private val states = HashMap<String, State>()

    @Synchronized
    fun available(id: String): Boolean = (states[id]?.openUntil ?: 0L) <= clock()

    @Synchronized
    fun success(id: String) {
        states.remove(id)
    }

    @Synchronized
    fun failure(id: String) {
        val s = states.getOrPut(id) { State() }
        s.count += 1
        if (s.count >= failures) {
            s.openUntil = clock() + cooldownMs
            s.count = 0
        }
    }

    @Synchronized
    fun reset() = states.clear()
}

class DohFailover(
    providers: List<DohProvider> = DohProviders.all,
    private val breaker: CircuitBreaker = CircuitBreaker(),
    private val sender: (DohProvider, String) -> List<String> = { p, h -> DefaultDohSender(p, h) },
) {
    private val providers = providers.toList()

    fun resolve(host: String): Result<DohAnswer> {
        val name = host.trim()
        if (name.isEmpty()) return Result.failure(IllegalArgumentException(UiText.get(R.string.ui_pustoy_host_7d56f8)))
        var last: Throwable? = null
        for (p in providers) {
            if (!breaker.available(p.id)) continue
            val answer = runCatching { sender(p, name) }.getOrElse { e ->
                breaker.failure(p.id)
                last = e
                emptyList()
            }
            val first = answer.firstOrNull()
            if (first != null) {
                breaker.success(p.id)
                return Result.success(DohAnswer(first, p.id))
            }
            breaker.failure(p.id)
        }
        return Result.failure(last ?: IOException(UiText.get(R.string.ui_ni_odin_doh_provayder_ne_otvetil)))
    }

    fun resolveAll(host: String): Result<List<DohAnswer>> {
        val name = host.trim()
        if (name.isEmpty()) return Result.failure(IllegalArgumentException(UiText.get(R.string.ui_pustoy_host_7d56f8)))
        var last: Throwable? = null
        for (p in providers) {
            if (!breaker.available(p.id)) continue
            val answer = runCatching { sender(p, name) }.getOrElse { e ->
                breaker.failure(p.id)
                last = e
                emptyList()
            }
            if (answer.isNotEmpty()) {
                breaker.success(p.id)
                return Result.success(answer.map { DohAnswer(it, p.id) })
            }
            breaker.failure(p.id)
        }
        return Result.failure(last ?: IOException(UiText.get(R.string.ui_ni_odin_doh_provayder_ne_otvetil)))
    }

    fun healthy(): List<String> = providers.filter { breaker.available(it.id) }.map { it.id }
}

object DefaultDohSender : (DohProvider, String) -> List<String> {
    private val client = OkHttpClient.Builder()
        .connectTimeout(3000, TimeUnit.MILLISECONDS)
        .readTimeout(3000, TimeUnit.MILLISECONDS)
        .build()

    override fun invoke(provider: DohProvider, host: String): List<String> {
        val url = "${provider.url}?name=${java.net.URLEncoder.encode(host, "UTF-8")}&type=A"
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/dns-json")
            .build()
        client.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("DoH ${provider.id}: HTTP ${resp.code}")
            val body = resp.body?.string() ?: throw IOException(UiText.get(R.string.ui_doh_pustoy_otvet, provider.id))
            return DohJson.parse(body)
        }
    }
}
