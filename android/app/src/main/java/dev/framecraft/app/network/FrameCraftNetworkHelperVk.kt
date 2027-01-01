package dev.framecraft.app.network
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.Context
import okhttp3.Request
import org.json.JSONObject

private const val VK_API_VERSION = "5.275"
private const val VK_APP_ID = "6287487"
private const val OK_APP_KEY_TURN = "CGMMEJLGDIHBABABA"
private const val OK_DEFAULT_BASE = "https://calls.okcdn.ru/"

internal fun fetchVkTurnCredsImpl(ctx: Context, vkToken: String, hash: String): Result<FrameCraftNetworkHelper.VkTurnCreds> = runCatching {
    val clean = hash.substringAfter("/call/join/").substringBefore("?").substringBefore("#").trim().trim('/')
    require(clean.isNotBlank()) { UiText.get(R.string.ui_pustoy_hesh_zvonka) }
    require(vkToken.isNotBlank()) { UiText.get(R.string.ui_net_tokena_vk) }
    val ua = android.webkit.WebSettings.getDefaultUserAgent(ctx)
    val deviceId = stableDeviceId(ctx, clean)

    val callResp = postVkForm(
        "https://api.vk.ru/method/messages.getCallToken?v=$VK_API_VERSION&client_id=$VK_APP_ID",
        mapOf("access_token" to vkToken, "env" to "production"), ua,
    )
    vkApiErr(callResp)?.let { error("getCallToken: $it") }
    val callObj = callResp.optJSONObject("response") ?: error(UiText.get(R.string.ui_getcalltoken_net_response))
    val callToken = callObj.optString("token").takeIf { it.isNotBlank() } ?: error(UiText.get(R.string.ui_getcalltoken_net_token))
    val endpoint = okEndpoint(callObj.optString("api_base_url"))

    val sessionData = JSONObject().apply {
        put("version", 3); put("device_id", deviceId)
        put("client_version", "1.0.1"); put("client_type", "SDK_JS")
        put("auth_token", callToken)
    }.toString()
    val login = postVkForm(
        endpoint,
        mapOf(
            "session_data" to sessionData, "method" to "auth.anonymLogin",
            "format" to "JSON", "application_key" to OK_APP_KEY_TURN,
            "device_id" to deviceId, "verification_supported" to "true",
            "verification_supported_v" to "1", "client" to "test",
            "gen_token" to "true",
        ), ua,
    )
    vkApiErr(login)?.let { error("anonymLogin: $it") }
    val sessionKey = login.optString("session_key").takeIf { it.isNotBlank() }
        ?: error(UiText.get(R.string.ui_anonymlogin_net_session_key))

    val joined = postVkForm(
        endpoint,
        mapOf(
            "joinLink" to clean, "isVideo" to "false", "protocolVersion" to "5",
            "capabilities" to "2F7F", "method" to "vchat.joinConversationByLink",
            "format" to "JSON", "application_key" to OK_APP_KEY_TURN,
            "session_key" to sessionKey,
        ), ua,
    )
    vkApiErr(joined)?.let { error("join: $it") }
    val ts = joined.optJSONObject("turn_server") ?: error(UiText.get(R.string.ui_join_net_turn_server))
    val user = ts.optString("username")
    val pass = ts.optString("credential").ifBlank { ts.optString("password") }
    val urls = buildList {
        ts.optJSONArray("urls")?.let { a -> for (i in 0 until a.length()) a.optString(i).takeIf { it.isNotBlank() }?.let(::add) }
        ts.optString("url").takeIf { it.isNotBlank() }?.let(::add)
    }
    require(user.isNotBlank() && pass.isNotBlank() && urls.isNotEmpty()) { UiText.get(R.string.ui_join_nepolnyy_turn_server) }
    FrameCraftNetworkHelper.VkTurnCreds(user, pass, urls)
}

private fun stableDeviceId(ctx: Context, hash: String): String {
    val androidId = android.provider.Settings.Secure.getString(
        ctx.contentResolver, android.provider.Settings.Secure.ANDROID_ID,
    ) ?: "unknown"
    return java.util.UUID.nameUUIDFromBytes("framecraft:$androidId:$hash".toByteArray()).toString()
}

private fun okEndpoint(apiBaseUrl: String): String {
    val host = runCatching { java.net.URI(apiBaseUrl).host }.getOrNull().orEmpty()
    val base = if (apiBaseUrl.startsWith("https://") &&
        (host.endsWith(".okcdn.ru") || host.endsWith(".ok.ru") || host == "ok.ru")
    ) apiBaseUrl else OK_DEFAULT_BASE
    return base.trimEnd('/') + "/fb.do"
}

private fun postVkForm(url: String, form: Map<String, String>, ua: String): JSONObject {
    val body = okhttp3.FormBody.Builder().apply { form.forEach { (k, v) -> add(k, v) } }.build()
    val req = Request.Builder().url(url)
        .header("User-Agent", ua)
        .header("Origin", "https://vk.ru")
        .header("Referer", "https://vk.ru/")
        .post(body).build()
    val text = networkHelperHttp.newCall(req).execute().use { it.body?.string().orEmpty() }
    return runCatching { JSONObject(text) }.getOrElse { error(UiText.get(R.string.ui_ne_json_simv, text.length)) }
}

private fun vkApiErr(json: JSONObject): String? {
    val raw = json.optJSONObject("error")?.let { "${it.optInt("error_code")} ${it.optString("error_msg")}" }
        ?: if (json.has("error_code")) "${json.optInt("error_code")} ${json.optString("error_msg")}" else null
    return raw?.replace(Regex("[A-Za-z0-9_$-]{32,}"), "<…>")?.take(120)
}
