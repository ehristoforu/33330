package dev.framecraft.app.connect
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

class MozillaApiException(
    message: String,
    val code: Int = 0,
) : IOException(message)

class MozillaClient(
    private val baseUrl: String,
    private val token: String,
) {
    private val http = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(150, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .build()

    private val jsonType = "application/json; charset=utf-8".toMediaType()

    fun health(): Boolean = runCatching {
        execute(Request.Builder().url("$baseUrl/health").get().build()).optBoolean("ok", false)
    }.getOrDefault(false)

    fun state(): MozillaState = MozillaState.fromJson(get("/state"))

    fun updateConfig(patch: JSONObject): MozillaState =
        MozillaState.fromJson(post("/config", patch))

    fun servers(): MozillaServerList =
        MozillaServerList.fromJson(get("/servers"))

    fun refreshServers(): MozillaServerList =
        MozillaServerList.fromJson(post("/servers/refresh", JSONObject()))

    fun connect(timeoutSeconds: Int = 90): MozillaState =
        MozillaState.fromJson(post("/proxy/connect", JSONObject().put("timeout_seconds", timeoutSeconds)))

    fun disconnect(): MozillaState =
        MozillaState.fromJson(post("/proxy/disconnect", JSONObject()))

    fun network(connected: Boolean, dnsServers: List<String>): MozillaState {
        val dns = JSONArray()
        dnsServers.forEach { dns.put(it) }
        return MozillaState.fromJson(
            post("/network", JSONObject().put("connected", connected).put("dns_servers", dns)),
        )
    }

    fun activateAccount(id: String): MozillaState =
        MozillaState.fromJson(post("/accounts/activate", JSONObject().put("id", id)))

    fun removeAccount(id: String): MozillaState =
        MozillaState.fromJson(post("/accounts/remove", JSONObject().put("id", id)))

    fun setAccountEnabled(id: String, enabled: Boolean): MozillaState =
        MozillaState.fromJson(post("/accounts/enabled", JSONObject().put("id", id).put("enabled", enabled)))

    fun setAccountOrder(ids: List<String>): MozillaState {
        val array = JSONArray()
        ids.forEach { array.put(it) }
        return MozillaState.fromJson(post("/accounts/order", JSONObject().put("ids", array)))
    }

    fun refreshQuota(id: String = ""): MozillaState =
        MozillaState.fromJson(post("/quota/refresh", JSONObject().put("id", id)))

    fun signInStart(email: String, password: String): MozillaSignIn =
        MozillaSignIn.fromJson(post("/signin/start", JSONObject().put("email", email).put("password", password)))

    fun signInBrowser(email: String, sessionToken: String): MozillaSignIn =
        MozillaSignIn.fromJson(
            post("/signin/browser", JSONObject().put("email", email).put("session_token", sessionToken)),
        )

    fun signInStatus(id: String): MozillaSignIn {
        val query = if (id.isBlank()) "" else "?id=" + URLEncoder.encode(id, "UTF-8")
        return MozillaSignIn.fromJson(get("/signin/status$query"))
    }

    fun signInAnswer(id: String, answer: String): MozillaSignIn =
        MozillaSignIn.fromJson(post("/signin/answer", JSONObject().put("id", id).put("answer", answer)))

    fun signInCancel(id: String): MozillaSignIn =
        MozillaSignIn.fromJson(post("/signin/cancel", JSONObject().put("id", id)))

    fun shutdown(): Boolean = runCatching {
        execute(Request.Builder().url("$baseUrl/shutdown").post(JSONObject().toString().toRequestBody(jsonType)).build())
        true
    }.getOrDefault(false)

    private fun get(path: String): JSONObject =
        execute(Request.Builder().url("$baseUrl$path").get().build())

    private fun post(path: String, body: JSONObject): JSONObject =
        execute(
            Request.Builder()
                .url("$baseUrl$path")
                .post(body.toString().toRequestBody(jsonType))
                .build(),
        )

    private fun execute(request: Request): JSONObject {
        val builder = request.newBuilder()
        if (token.isNotBlank()) builder.header("X-Framecraft-Token", token)
        http.newCall(builder.build()).execute().use { response ->
            val body = response.body?.string().orEmpty()
            val json = runCatching { if (body.isBlank()) JSONObject() else JSONObject(body) }.getOrNull()
            if (!response.isSuccessful) {
                val message = json?.optString("error", "").orEmpty().ifBlank { "HTTP ${response.code}" }
                throw MozillaApiException(message, response.code)
            }
            return json ?: throw MozillaApiException(UiText.get(R.string.ui_nekorrektnyy_otvet_api), response.code)
        }
    }
}
