package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import dev.framecraft.app.connect.MozillaService
import dev.framecraft.app.connect.MozillaSignIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.concurrent.Executor
import kotlin.concurrent.thread

private const val FIREFOX_ANDROID_UA =
    "Mozilla/5.0 (Android 14; Mobile; rv:145.0) Gecko/145.0 Firefox/145.0"

private const val FXA_HOOK_JS = """
(function () {
  if (window.__framecraftHooked) return;
  window.__framecraftHooked = true;
  var send = function (o) { try { FramecraftFxa.postMessage(JSON.stringify(o)); } catch (e) {} };
  var onChannel = function (e) {
    var d = e.detail;
    if (typeof d === 'string') { try { d = JSON.parse(d); } catch (e) { return; } }
    if (d && d.message) send({ kind: 'webchannel', detail: d });
  };
  window.addEventListener('WebChannelMessageToChrome', onChannel);
  document.addEventListener('WebChannelMessageToChrome', onChannel);
  window.__framecraftReply = function (id, messageId, command, data) {
    var detail = { id: id, message: { messageId: messageId, command: command, data: data } };
    window.dispatchEvent(new CustomEvent('WebChannelMessageToContent', { detail: detail }));
    document.dispatchEvent(new CustomEvent('WebChannelMessageToContent', { detail: detail }));
  };
})();
"""

internal class FxaWebChannel {
    @Volatile var onSession: ((String, String) -> Unit)? = null
    @Volatile private var webView: WebView? = null
    private val main = Handler(Looper.getMainLooper())
    private var lastToken = ""

    fun attach(view: WebView?) {
        webView = view
    }

    @JavascriptInterface
    fun postMessage(raw: String) {
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return
        if (root.optString("kind") != "webchannel") return
        val detail = root.optJSONObject("detail") ?: return
        val message = detail.optJSONObject("message") ?: return
        val id = detail.optString("id", "")
        val command = message.optString("command", "")
        val rawMessageId = message.opt("messageId")
        val messageId = if (rawMessageId == null || rawMessageId == JSONObject.NULL) null else rawMessageId
        when (command) {
            "fxaccounts:fxa_status" -> {
                val data = JSONObject()
                    .put("capabilities", JSONObject())
                    .put("signedInUser", JSONObject.NULL)
                reply(id, messageId, command, data.toString())
            }
            "fxaccounts:can_link_account" -> {
                reply(id, messageId, command, JSONObject().put("ok", true).toString())
            }
            "fxaccounts:login", "fxaccounts:oauth_login" -> {
                val data = message.optJSONObject("data") ?: return
                val token = data.optString("sessionToken", "")
                    .ifBlank { data.optString("token", "") }
                    .lowercase()
                if (!Regex("^[0-9a-f]{64}$").matches(token)) return
                if (token == lastToken) return
                lastToken = token
                onSession?.invoke(data.optString("email", ""), token)
            }
        }
    }

    private fun reply(id: String, messageId: Any?, command: String, data: String) {
        val idLiteral = JSONObject.quote(id)
        val messageLiteral = when (messageId) {
            null -> "null"
            is String -> JSONObject.quote(messageId)
            else -> messageId.toString()
        }
        val js = "window.__framecraftReply($idLiteral,$messageLiteral,${JSONObject.quote(command)},$data);"
        main.post { webView?.evaluateJavascript(js, null) }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun MozillaBrowserSignInDialog(
    context: Context,
    initialEmail: String = "",
    onDismiss: () -> Unit,
    onAdded: () -> Unit,
) {
    val ctx = context.applicationContext ?: context
    val scope = rememberCoroutineScope()
    val channel = remember { FxaWebChannel() }
    var webView by remember { mutableStateOf<WebView?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf("") }
    var signingIn by remember { mutableStateOf<MozillaSignIn?>(null) }
    var accepting by remember { mutableStateOf(false) }

    val current = signingIn
    LaunchedEffect(current?.id) {
        val id = current?.id ?: return@LaunchedEffect
        while (signingIn?.id == id && signingIn?.terminal != true) {
            delay(1000L)
            val result = withContext(Dispatchers.IO) { MozillaService.signInStatus(ctx, id) }
            val latest = result.getOrNull() ?: continue
            signingIn = latest
        }
    }
    LaunchedEffect(current?.step) {
        if (current?.step == "done") {
            delay(500L)
            onAdded()
            onDismiss()
        }
    }

    fun cancelActive() {
        val active = signingIn ?: return
        if (active.terminal) return
        thread(name = "framecraft-mozilla-signin-cancel", isDaemon = true) {
            runCatching { MozillaService.signInCancel(ctx, active.id) }
        }
    }

    channel.onSession = { email, token ->
        val address = email.trim().ifBlank { initialEmail.trim() }
        if (address.isBlank()) {
            error = UiText.get(R.string.ui_ne_udalos_opredelit_email_akkaunta)
        } else {
            scope.launch {
                if (accepting) return@launch
                accepting = true
                error = ""
                val result = withContext(Dispatchers.IO) {
                    MozillaService.signInBrowser(ctx, address, token)
                }
                accepting = false
                result.onSuccess { signingIn = it }
                    .onFailure { error = it.message ?: UiText.get(R.string.ui_ne_udalos_prinyat_sessiyu) }
            }
        }
    }

    val proxyAddress = remember { MozillaService.signInProxyAddress() }

    DisposableEffect(Unit) {
        onDispose {
            channel.attach(null)
            cancelActive()
            clearWebViewProxy()
            runCatching { webView?.destroy() }
            webView = null
        }
    }

    Dialog(
        onDismissRequest = {
            cancelActive()
            onDismiss()
        },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(
                modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding(),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 4.dp),
                ) {
                    Text(
                        UiText.get(R.string.ui_vhod_cherez_akkaunt_guardian),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = {
                        cancelActive()
                        onDismiss()
                    }) { Text(UiText.get(R.string.ui_zakryt)) }
                }
                if (loading || accepting) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { viewContext ->
                            WebView(viewContext).apply {
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                settings.databaseEnabled = true
                                settings.userAgentString = FIREFOX_ANDROID_UA
                                addJavascriptInterface(channel, "FramecraftFxa")
                                webViewClient = object : WebViewClient() {
                                    override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                                        view.evaluateJavascript(FXA_HOOK_JS, null)
                                    }

                                    override fun onPageFinished(view: WebView, url: String?) {
                                        view.evaluateJavascript(FXA_HOOK_JS, null)
                                        loading = false
                                    }

                                    override fun onReceivedError(
                                        view: WebView,
                                        request: WebResourceRequest,
                                        webError: WebResourceError,
                                    ) {
                                        if (request.isForMainFrame) {
                                            loading = false
                                            error = webError.description?.toString().orEmpty().ifBlank { UiText.get(R.string.ui_stranitsa_ne_zagruzilas) }
                                        }
                                    }
                                }
                                applyWebViewProxy(proxyAddress)
                                channel.attach(this)
                                webView = this
                                loadUrl(firefoxLoginUrl(initialEmail))
                            }
                        },
                    )
                }
                val active = signingIn
                Column(
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    val status = when {
                        active == null -> UiText.get(R.string.ui_voydite_v_akkaunt_guardian_na_stranitse_vyshe)
                        active.step == "done" -> UiText.get(R.string.ui_akkaunt_dobavlen)
                        active.step == "failed" -> active.error.ifBlank { UiText.get(R.string.ui_ne_udalos_voyti) }
                        active.step == "cancelled" -> UiText.get(R.string.ui_vhod_otmenen)
                        else -> UiText.get(R.string.ui_podtverzhdenie_vhoda)
                    }
                    Text(
                        status,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (active?.step == "failed" || error.isNotBlank()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 3,
                    )
                    if (error.isNotBlank() && error != status) {
                        Text(
                            error,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                            maxLines = 3,
                        )
                    }
                }
            }
        }
    }
}

private fun firefoxLoginUrl(email: String): String {
    val builder = Uri.Builder()
        .scheme("https")
        .authority("accounts.firefox.com")
        .path("/")
        .appendQueryParameter("context", "fx_desktop_v3")
        .appendQueryParameter("service", "sync")
        .appendQueryParameter("action", "email")
    val clean = email.trim()
    if (clean.isNotEmpty()) builder.appendQueryParameter("email", clean)
    return builder.build().toString()
}

private fun applyWebViewProxy(address: String): Boolean {
    if (address.isBlank()) return false
    if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) return false
    return runCatching {
        val config = ProxyConfig.Builder().addProxyRule(address).build()
        ProxyController.getInstance().setProxyOverride(config, Executor { it.run() }) {}
        true
    }.getOrDefault(false)
}

private fun clearWebViewProxy() {
    if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) return
    runCatching {
        ProxyController.getInstance().clearProxyOverride(Executor { it.run() }) {}
    }
}
