package dev.framecraft.app.connect
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.Context
import com.mirrly.tgproxy.service.masque.MasqueNativeEngine
import com.mirrly.tgproxy.service.masque.MasqueServiceCallback
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

internal fun warpStartMasque(
    context: Context,
    deviceName: String = android.os.Build.MODEL ?: "Android",
): Result<String> = runCatching {
    if (!MasqueNativeEngine.ensureLoaded()) error(UiText.get(R.string.ui_biblioteka_masque_ne_zagruzhena))
    val saved = ModeSecrets.loadMasqueIdentity(context)
    if (!saved.isNullOrBlank()) {
        val inspected = runCatching { MasqueNativeEngine.nativeInspectIdentity(saved) }.getOrNull()
        if (warpIsInspectOk(inspected)) return@runCatching saved
    }
    val reply = runCatching { MasqueNativeEngine.nativeRegisterFree(deviceName) }.getOrNull()
        ?: error(UiText.get(R.string.ui_registratsiya_masque_ne_otvetila))
    val obj = runCatching { JSONObject(reply) }.getOrNull() ?: error(UiText.get(R.string.ui_nekorrektnyy_otvet_registratsii))
    if (!obj.optBoolean("ok", false)) {
        error(masqueStr(obj, "error").ifBlank { UiText.get(R.string.ui_registratsiya_masque_otklonena) })
    }
    val identity = masqueStr(obj, "identityJson")
    if (identity.isBlank()) error(UiText.get(R.string.ui_server_ne_vernul_profil_masque))
    ModeSecrets.saveMasqueIdentity(context, identity)
    identity
}

internal fun warpIsInspectOk(raw: String?): Boolean {
    if (raw.isNullOrBlank()) return false
    return runCatching { JSONObject(raw).optBoolean("ok", false) }.getOrDefault(false)
}

internal fun warpBuildMasqueConfig(
    settings: dev.framecraft.app.data.AppSettings,
    identityJson: String,
    transportOverride: String = "",
    portableJson: String = "",
): String {
    val addressSource = portableJson.ifBlank { identityJson }
    val ipv4Only = settings.warpIpv4Only || warpExtractIdentityAddress(addressSource).second.isNullOrBlank()
    val requested = transportOverride.ifBlank { settings.masqueTransport }
    val transport = when (requested) {
        "http2" -> "http2"
        else -> "http3"
    }
    val sni = settings.masqueSni.trim()
    val endpoint = BaseModeCatalog.endpointFor(settings)
    val (epV4, epV6) = warpSanitizeMasqueEndpoint(endpoint)
    val obj = JSONObject()
        .put("transport", transport)
        .put("tlsFingerprint", "chrome155")
        .put("congestionControl", "bbr3")
        .put("ipPolicy", if (ipv4Only) "ipv4_only" else "auto")
        .put("mtu", 1280)
        .put("allowLan", false)
    if (sni.isNotBlank()) obj.put("sni", sni)
    if (epV4 != null) obj.put("customEndpointV4", epV4)
    if (epV6 != null) obj.put("customEndpointV6", epV6)
    MasqueSmartDns.apply(obj, settings)
    return obj.toString()
}

private fun masqueStr(o: JSONObject?, key: String): String {
    if (o == null || !o.has(key) || o.isNull(key)) return ""
    return o.optString(key, "").takeIf { it != "null" }.orEmpty()
}

internal fun warpExtractIdentityAddress(identityJson: String): Pair<String, String?> {
    val root = runCatching { JSONObject(identityJson) }.getOrNull()
        ?: return "172.16.0.2" to null
    val iface = root.optJSONObject("interface")?.optJSONObject("addresses")
    val v4 = masqueStr(root, "ipv4").substringBefore('/').trim().ifBlank {
        masqueStr(iface, "v4").substringBefore('/').trim()
    }.takeIf { validIpv4(it) } ?: "172.16.0.2"
    val v6 = masqueStr(root, "ipv6").substringBefore('/').trim().ifBlank {
        masqueStr(iface, "v6").substringBefore('/').trim()
    }.takeIf { it.contains(':') && !it.startsWith("::") }
    return v4 to v6
}

private fun validIpv4(raw: String): Boolean {
    val parts = raw.split('.')
    if (parts.size != 4) return false
    return parts.all { p -> p.toIntOrNull()?.let { it in 0..255 } == true }
}

internal fun warpSanitizeMasqueEndpoint(raw: String): Pair<String?, String?> {
    val ep = raw.trim()
    if (ep.isEmpty()) return null to null
    if (ep.startsWith("[")) {
        val close = ep.indexOf(']')
        if (close > 1) {
            val host = ep.substring(1, close)
            val tail = ep.substring(close + 1)
            if (tail.isEmpty() || tail == ":443") return null to host
        }
        return null to null
    }
    val colons = ep.count { it == ':' }
    if (colons > 1) return null to ep
    if (colons == 1) {
        val host = ep.substringBefore(':').trim()
        val port = ep.substringAfter(':').trim()
        return if (port == "443" && host.matches(Regex("\\d{1,3}(\\.\\d{1,3}){3}"))) host to null else null to null
    }
    return if (ep.matches(Regex("\\d{1,3}(\\.\\d{1,3}){3}"))) ep to null else null to null
}

internal fun warpStartMasqueSession(
    context: Context,
    tunFd: Int,
    callback: MasqueServiceCallback,
    timeoutMs: Long = 8000L,
): Result<String> = runCatching {
    val identity = warpStartMasque(context).getOrThrow()
    val inspected = runCatching { MasqueNativeEngine.nativeInspectIdentity(identity) }.getOrNull().orEmpty()
    val settings = dev.framecraft.app.data.FrameCraftStore(context).load().settings
    val transports = when (settings.masqueTransport) {
        "http2" -> listOf("http2")
        else -> listOf("http3", "http2")
    }
    var lastError = ""
    for (transport in transports) {
        runCatching { MasqueNativeEngine.nativeStopSession() }
        val cfg = warpBuildMasqueConfig(settings, identity, transport, inspected)
        val rc = MasqueNativeEngine.nativeStartSession(identity, cfg, tunFd, callback)
        if (rc != MasqueNativeEngine.START_OK) {
            val status = runCatching { JSONObject(MasqueNativeEngine.nativeGetStatusJson()) }.getOrNull()
            val startMsg = status?.optString("errorMessage").orEmpty().let { if (it == "null") "" else it }
            lastError = UiText.get(R.string.ui_masque_ne_zapustilsya_kod, transport, rc) + startMsg.takeIf { it.isNotBlank() }?.let { ": $it" }.orEmpty() + ")"
            continue
        }
        val deadline = System.currentTimeMillis() + timeoutMs
        var transportError = ""
        while (System.currentTimeMillis() < deadline) {
            val status = runCatching { JSONObject(MasqueNativeEngine.nativeGetStatusJson()) }.getOrNull()
            val phase = status?.optString("phase").orEmpty()
            if (phase == "connected") return@runCatching phase
            val err = status?.optString("errorMessage").orEmpty().let { if (it == "null") "" else it }
            val code = status?.optString("errorCode").orEmpty().let { if (it == "null") "" else it }
            if (phase == "error" || err.isNotBlank() || code.isNotBlank()) {
                transportError = listOf(code, err, UiText.get(R.string.ui_oshibka_masque)).filter { it.isNotBlank() }.joinToString(" · ")
                break
            }
            Thread.sleep(250)
        }
        runCatching { MasqueNativeEngine.nativeStopSession() }
        lastError = "$transport: " + transportError.ifBlank { UiText.get(R.string.ui_masque_ne_otvetil_vovremya) }
    }
    error(lastError.ifBlank { UiText.get(R.string.ui_masque_ne_zapustilsya) })
}

internal fun warpStopMasque() {
    if (MasqueNativeEngine.isLoaded) runCatching { MasqueNativeEngine.nativeStopSession() }
}

internal fun warpMasqueStatusJson(): String = if (MasqueNativeEngine.isLoaded) {
    runCatching { MasqueNativeEngine.nativeGetStatusJson() }.getOrDefault("")
} else ""
